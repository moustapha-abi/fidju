import { computed, DestroyRef, inject, Injectable, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { ApiError, toApiError } from '../../api/problem';
import { AlertFeed, applyAlert } from '../../realtime/alert-feed';
import { ALERTS_TOPIC, RealtimeEnvelope, RealtimeService } from '../../realtime/realtime.service';
import { LiveMessage } from '../../shared/live-message';

/** Type d'alerte suivi par le panneau (L1-TRK-02). */
export const SILENT_TABLET_ALERT_TYPE: AlertType = 'TABLET_SILENT';

type AlertsKind = 'loading' | 'loaded' | 'error';

export interface SilentTabletAlertsState {
  readonly kind: AlertsKind;
  /** Alertes ouvertes ou prises en charge, de la plus récente à la plus ancienne. */
  readonly items: readonly Alert[];
  /** Échec de la lecture affichée en erreur (premier chargement, ou refus 401 et 403). */
  readonly error: ApiError | null;
}

/** Annonce du panneau : clé de traduction et paramètres. */
export interface AlertNotice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

const INITIAL: SilentTabletAlertsState = { kind: 'loading', items: [], error: null };

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * Alertes « tablette silencieuse » ouvertes (`OPEN`) ou prises en charge (`ACKNOWLEDGED`) de la
 * « Flotte en direct » (L1-TRK-02). Fournie par l'écran, détruite avec lui.
 *
 * Mises à jour poussées : abonnement à `/topic/alerts` (`docs/api/websocket.md`, section 3.3) à
 * la création, désabonnement à la destruction. État initial par `listAlerts` (toutes les pages, en
 * une suite de requêtes, jamais une requête par alerte). Chaque `ALERT_RAISED` ou `ALERT_UPDATED`
 * d'une alerte `TABLET_SILENT` est ensuite appliqué aussitôt, sans relecture (`AlertFeed`) : une
 * nouvelle alerte apparaît, une alerte prise en charge prend son statut, son heure, le rôle de son
 * auteur et son commentaire, une alerte close (`RESOLVED`) disparaît. Un état plus ancien que
 * celui déjà appliqué est ignoré ; les autres types d'alerte (`OUT_OF_ZONE`, `SAFETY`,
 * `MAINTENANCE_DUE`) le sont aussi, sans erreur.
 *
 * Resynchronisation (section 5) : à chaque abonnement (première connexion, reconnexion), la liste
 * est relue sans être effacée et fusionnée avec les messages reçus pendant la lecture. En échec,
 * elle est réessayée à chaque tour du minuteur (`poll`), même en direct, jusqu'à une lecture
 * réussie. En direct, le minuteur ne relit rien d'autre ; en repli (première connexion, coupure,
 * refus de l'abonnement), il relit la liste au rythme des positions (`LIVE_FLEET_REFRESH_SECONDS`).
 * Mêmes règles que la liste des véhicules : la liste affichée reste en cas d'échec d'une
 * relecture, qui n'est annoncé qu'une fois ; un refus (401, 403) efface la liste et arrête les
 * relectures ; jamais deux lectures à la fois.
 *
 * Annonces (zone polie du panneau) : le résultat d'une lecture de l'opérateur, les alertes
 * apparues ou closes, qu'elles viennent d'un message ou d'une relecture (par immatriculation,
 * jamais de nom de chauffeur ni de coordonnée), le premier échec d'une relecture et le retour à
 * la normale.
 *
 * Minimisation : seuls les champs affichés sont gardés (`projectAlert`), en mémoire de l'écran,
 * jamais dans le navigateur ; tout est vidé à sa destruction. Rien n'est écrit dans la console.
 */
@Injectable()
export class SilentTabletAlertsStore {
  private readonly api = inject(AlertApi);
  private readonly translate = inject(TranslateService);
  private readonly realtime = inject(RealtimeService);
  private readonly feed = new AlertFeed([SILENT_TABLET_ALERT_TYPE]);
  private request?: Subscription;
  /** Lecture en cours lancée par le minuteur ou une resynchronisation, pas par l'opérateur. */
  private silentRequest = false;
  /**
   * Resynchronisation due : posée à chaque abonnement, levée seulement par une lecture réussie
   * commencée après lui. Tant qu'elle est due, `poll` la réessaie, même en direct.
   */
  private resyncDue = false;
  /** Abonnement ouvert pendant le chargement : nouvelle lecture à sa réponse. */
  private resyncAfterRead = false;
  /** Nombre d'abonnements vus, et sa valeur au départ de la lecture en cours. */
  private sessionCount = 0;
  private readSession = 0;

  private readonly current = signal<SilentTabletAlertsState>(INITIAL);
  private readonly lastRead = signal<Date | null>(null);
  private readonly failed = signal(false);

  readonly state = this.current.asReadonly();
  /** Heure de la dernière lecture réussie. */
  readonly readAt = this.lastRead.asReadonly();
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  readonly autoFailed = this.failed.asReadonly();
  readonly announcement = new LiveMessage<AlertNotice>();
  /** Mode de `/topic/alerts`. */
  readonly mode = this.realtime.modeOf(ALERTS_TOPIC);
  /** Alertes poussées : le minuteur ne relit plus la liste. */
  readonly live = computed(() => this.mode() === 'live');

  constructor() {
    // Abonnement ouvert (première connexion, reconnexion) : liste relue et fusionnée, après
    // l'abonnement pour ne rien manquer entre les deux (section 5).
    const sessions = this.realtime.connectedTo(ALERTS_TOPIC).subscribe(() => {
      this.sessionCount += 1;
      this.resyncDue = true;
      this.resync();
    });
    const pushed = this.realtime.watch(ALERTS_TOPIC).subscribe((message) => this.receive(message));
    inject(DestroyRef).onDestroy(() => {
      sessions.unsubscribe();
      pushed.unsubscribe();
      this.announcement.cancel();
      this.request?.unsubscribe();
      // Mémoire de l'écran vidée : aucune alerte reçue ne lui survit.
      this.feed.clear();
    });
  }

  /**
   * Lecture par l'opérateur (ouverture de la page, « Réessayer ») : liste effacée pendant la
   * lecture, résultat annoncé à la fin. Une relecture automatique en cours est abandonnée.
   */
  load(): void {
    this.silentRequest = false;
    // Lecture complète, commencée maintenant : elle tient lieu de resynchronisation.
    this.resyncAfterRead = false;
    this.failed.set(false);
    this.current.set(INITIAL);
    this.announcement.set(null);
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        this.verified();
        this.loaded(items);
        this.announcement.set(this.summary());
        this.readDone();
      },
      error: (failure: unknown) => {
        this.feed.endRead();
        this.fail(toApiError(failure));
        this.readDone();
      },
    });
  }

  /**
   * Tour du minuteur de l'écran : en direct, rien n'est relu, sauf une resynchronisation due ou une
   * liste en échec ; en repli, la liste est relue (`refresh`).
   */
  poll(): void {
    if (this.live() && !this.resyncDue && this.current().kind === 'loaded') {
      return;
    }
    this.refresh();
  }

  /**
   * Relecture sans effacer la liste. Sans effet pendant une lecture (jamais deux requêtes à la
   * fois) ou après un refus d'accès. `force` (resynchronisation, prise en charge, ou refus qui dit
   * que l'alerte a changé) abandonne la relecture en cours, dont la réponse a pu partir avant le
   * changement, et en lance une nouvelle.
   */
  refresh(force = false): void {
    const before = this.current();
    if (before.kind === 'loading' || isAccessRefusal(before.error)) {
      return;
    }
    if (this.silentRequest && !force) {
      return;
    }
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        this.verified();
        const recovered = this.failed();
        this.failed.set(false);
        // Liste affichée au moment de la réponse : des messages ont pu la changer depuis le départ.
        const shown = this.current().items;
        this.loaded(items);
        if (before.kind !== 'loaded') {
          // Relecture réussie après un échec du chargement : la liste apparaît, résultat annoncé.
          this.announcement.set(this.summary());
          return;
        }
        const changes = this.changes(shown, this.current().items);
        if (changes.length > 0) {
          this.announcement.set({
            key: 'liveFleet.alerts.announce.changed',
            params: { changes: changes.join(' ; ') },
          });
        } else if (recovered) {
          this.announcement.set({ key: 'liveFleet.alerts.announce.recovered' });
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        this.feed.endRead();
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          this.fail(error);
          return;
        }
        if (this.current().kind === 'loaded' && !this.failed()) {
          this.failed.set(true);
          this.announcement.set({ key: 'liveFleet.alerts.autoFailed' });
        }
      },
    });
  }

  /**
   * Alerte rendue par le serveur après une prise en charge : elle remplace la ligne affichée
   * (ou la retire si elle n'est plus à suivre), sans attendre la relecture suivante. Ignorée si un
   * état plus avancé a déjà été appliqué (alerte close entre-temps).
   */
  replace(alert: Alert): void {
    const state = this.current();
    if (state.kind !== 'loaded') {
      return;
    }
    const retained = this.feed.remember(alert);
    if (!retained) {
      return;
    }
    const { items } = applyAlert(state.items, retained);
    if (items !== state.items) {
      this.current.set({ ...state, items });
    }
  }

  /** Annonce d'une action faite depuis le panneau (prise en charge enregistrée). */
  announce(notice: AlertNotice): void {
    this.announcement.set(notice);
  }

  /**
   * Message de `/topic/alerts` : appliqué aussitôt à la liste affichée s'il est plus récent que
   * l'état connu. Sans liste affichée, il attend la réponse de la lecture en cours (`AlertFeed`),
   * ou il est abandonné si aucune lecture n'est en cours (la suivante rend l'état du serveur).
   */
  private receive(message: RealtimeEnvelope): void {
    const alert = this.feed.accept(message);
    const state = this.current();
    if (!alert || state.kind !== 'loaded') {
      return;
    }
    const outcome = applyAlert(state.items, alert);
    if (outcome.change === 'none') {
      return;
    }
    this.current.set({ ...state, items: outcome.items });
    const changes = this.changes(state.items, outcome.items);
    if (changes.length > 0) {
      this.announcement.set({
        key: 'liveFleet.alerts.announce.changed',
        params: { changes: changes.join(' ; ') },
      });
    }
  }

  /**
   * Resynchronisation (section 5) : liste relue sans l'effacer. Chargement en cours (commencé avant
   * l'abonnement) : nouvelle lecture à sa réponse. Une relecture déjà partie est abandonnée et
   * relancée. Après un refus d'accès, rien.
   */
  private resync(): void {
    if (this.current().kind === 'loading') {
      this.resyncAfterRead = true;
      return;
    }
    this.refresh(true);
  }

  /** Lecture réussie : la resynchronisation n'est plus due si la lecture a suivi l'abonnement. */
  private verified(): void {
    if (this.readSession === this.sessionCount) {
      this.resyncDue = false;
    }
  }

  /** Fin du chargement : resynchronisation demandée pendant la lecture. */
  private readDone(): void {
    if (this.resyncAfterRead) {
      this.resyncAfterRead = false;
      this.refresh(true);
    }
  }

  private read() {
    this.feed.beginRead();
    this.readSession = this.sessionCount;
    return this.api.listAllAlerts({
      status: ACTIVE_ALERT_STATUSES,
      type: [SILENT_TABLET_ALERT_TYPE],
    });
  }

  /** Réponse fusionnée avec les messages déjà appliqués ou reçus pendant la lecture. */
  private loaded(response: readonly Alert[]): void {
    const items = this.feed.reconcile(response, this.current().items);
    this.lastRead.set(new Date());
    this.current.set({ kind: 'loaded', items, error: null });
  }

  /** Échec affiché en erreur : liste effacée ; le message (`role="alert"`) s'annonce de lui-même. */
  private fail(error: ApiError): void {
    this.failed.set(false);
    this.current.set({ kind: 'error', items: [], error });
    this.announcement.set(null);
  }

  /** Résultat d'une lecture réussie, annoncé après `loaded()`. */
  private summary(): AlertNotice {
    const shown = this.current().items.length;
    if (shown === 0) {
      return { key: 'liveFleet.alerts.announce.none' };
    }
    return {
      key: shown === 1 ? 'liveFleet.alerts.announce.one' : 'liveFleet.alerts.announce.many',
      params: { count: String(shown) },
    };
  }

  /** Alertes apparues puis alertes closes, par immatriculation. */
  private changes(before: readonly Alert[], after: readonly Alert[]): string[] {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const plate = (alert: Alert) =>
      alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const beforeIds = new Set(before.map((alert) => alert.id));
    const afterIds = new Set(after.map((alert) => alert.id));
    return [
      ...after
        .filter((alert) => !beforeIds.has(alert.id))
        .map((alert) => t('liveFleet.alerts.announce.raised', { plate: plate(alert) })),
      ...before
        .filter((alert) => !afterIds.has(alert.id))
        .map((alert) => t('liveFleet.alerts.announce.closed', { plate: plate(alert) })),
    ];
  }
}
