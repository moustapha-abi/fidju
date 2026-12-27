import { computed, DestroyRef, inject, Injectable, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { ApiError, toApiError } from '../../api/problem';
import { AlertFeed, applyAlert } from '../../realtime/alert-feed';
import { ALERTS_TOPIC, RealtimeEnvelope, RealtimeService } from '../../realtime/realtime.service';
import { ListChangeAnnouncer, ListChanges, LiveMessage } from '../../shared/live-message';
import { heldSafetyCount, isLostHeldSafety } from './held-safety';

/** Type d'alerte du panneau « Tablettes silencieuses » (L1-TRK-02). */
export const SILENT_TABLET_ALERT_TYPE: AlertType = 'TABLET_SILENT';

/** Type d'alerte du bandeau « Alertes de sécurité » (L1-SAF-01, partie 3a). */
export const SAFETY_ALERT_TYPE: AlertType = 'SAFETY';

/** Alerte de sécurité gardée sur le téléphone, dans le même bandeau (L1-DRV-01, proposition 69). */
export const HELD_SAFETY_ALERT_TYPE: AlertType = 'HELD_SAFETY_ALERT';

/** Type d'alerte du panneau « Sorties de zone » (L1-TRK-03, partie 3b, ADR 0063). */
export const OUT_OF_ZONE_ALERT_TYPE: AlertType = 'OUT_OF_ZONE';

/** Types suivis par l'écran : une seule lecture et un seul abonnement pour les quatre. */
export const FLEET_ALERT_TYPES: readonly AlertType[] = [
  SILENT_TABLET_ALERT_TYPE,
  SAFETY_ALERT_TYPE,
  OUT_OF_ZONE_ALERT_TYPE,
  HELD_SAFETY_ALERT_TYPE,
];

type AlertsKind = 'loading' | 'loaded' | 'error';

export interface SilentTabletAlertsState {
  readonly kind: AlertsKind;
  /**
   * Alertes ouvertes ou prises en charge, de tous les types suivis (`FLEET_ALERT_TYPES`), de la
   * plus récente à la plus ancienne ; les panneaux lisent `FleetAlertsStore.silent` et
   * `FleetAlertsStore.safety`.
   */
  readonly items: readonly Alert[];
  /** Échec de la lecture affichée en erreur (premier chargement, ou refus 401 et 403). */
  readonly error: ApiError | null;
}

/** Annonce du panneau : clé de traduction et paramètres. */
export interface AlertNotice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Alerte gardée fermée par l'arrivée de l'alerte réelle : ligne verte du bandeau. */
export interface HeldReceivedLine {
  readonly id: string;
  /** Immatriculation seule, jamais le nom du chauffeur. */
  readonly plate: string;
}

/** Ce que le bandeau montre d'une alerte : un changement de l'un d'eux change sa liste. */
function bannerContent(items: readonly Alert[]): string {
  return items
    .filter((alert) => alert.type === SAFETY_ALERT_TYPE || alert.type === HELD_SAFETY_ALERT_TYPE)
    .map((alert) =>
      [
        alert.id,
        alert.status,
        alert.escalatedBySmsAt,
        alert.heldSafetyOutcome,
        alert.heldSince,
        alert.type === HELD_SAFETY_ALERT_TYPE ? heldSafetyCount(alert) : '',
      ].join(':'),
    )
    .join('|');
}

const INITIAL: SilentTabletAlertsState = { kind: 'loading', items: [], error: null };

function isOpenOutOfZone(alert: Alert): boolean {
  return alert.type === OUT_OF_ZONE_ALERT_TYPE && alert.status === 'OPEN';
}

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * Alertes « tablette silencieuse » (L1-TRK-02), alertes de sécurité `SAFETY` (L1-SAF-01) et
 * sorties de zone `OUT_OF_ZONE` (L1-TRK-03, ADR 0063), ouvertes (`OPEN`) ou prises en charge
 * (`ACKNOWLEDGED`), de la « Flotte en direct ». Fournie par l'écran, détruite avec lui. Un seul
 * abonnement et une seule lecture (`type=TABLET_SILENT`, `type=SAFETY` et `type=OUT_OF_ZONE`)
 * servent les trois panneaux : `silent`, `safety` et `outOfZone` les séparent, dans l'ordre
 * d'arrivée de la liste (de la plus récente à la plus ancienne).
 *
 * Mises à jour poussées : abonnement à `/topic/alerts` (`docs/api/websocket.md`, section 3.3) à
 * la création, désabonnement à la destruction. État initial par `listAlerts` (toutes les pages, en
 * une suite de requêtes, jamais une requête par alerte). Chaque `ALERT_RAISED` ou `ALERT_UPDATED`
 * d'une alerte suivie est ensuite appliqué aussitôt, sans relecture (`AlertFeed`) : une
 * nouvelle alerte apparaît, une alerte prise en charge prend son statut, son heure, le rôle de son
 * auteur et son commentaire, une alerte close (`RESOLVED`) disparaît. Un état plus ancien que
 * celui déjà appliqué est ignoré ; les autres types d'alerte (`MAINTENANCE_DUE`, `OFF_DUTY_MOVEMENT`…)
 * le sont aussi, sans erreur. Une sortie de zone prise en charge (`ACKNOWLEDGED`) est retirée de
 * l'écran : l'accusé de réception la ferme (ADR 0063, décision 4) mais le cœur la laisse
 * `ACKNOWLEDGED`, sans `RESOLVED`. Aucune fermeture au retour dans la zone ; la lecture reste
 * unique, le filtre est côté client (`outOfZone`, `shownItems`).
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
 * jamais de nom de chauffeur ni de coordonnée ; les sorties de zone ont leur propre zone polie,
 * `zoneAnnouncement` ; les alertes de sécurité leur annonce assertive, `urgent`), le premier échec d'une relecture et le retour à
 * la normale.
 *
 * Minimisation : seuls les champs affichés sont gardés (`projectAlert`), en mémoire de l'écran,
 * jamais dans le navigateur ; tout est vidé à sa destruction. Rien n'est écrit dans la console.
 */
@Injectable()
export class FleetAlertsStore {
  private readonly api = inject(AlertApi);
  private readonly translate = inject(TranslateService);
  private readonly realtime = inject(RealtimeService);
  private readonly feed = new AlertFeed(FLEET_ALERT_TYPES);
  private request?: Subscription;
  /** Abonnement à `/topic/alerts` (messages et sessions) : `undefined` tant qu'il est fermé. */
  private liveSubscriptions: Subscription | undefined;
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
  /**
   * Annonce assertive des alertes de sécurité apparues (ou closes), à lire par une zone
   * `aria-live="assertive"` : une alerte de sécurité interrompt le lecteur d'écran, pas une tablette
   * silencieuse.
   */
  readonly urgent = new LiveMessage<AlertNotice>();
  private readonly raised = signal<Alert | null>(null);
  /**
   * Dernière alerte de sécurité avec position apparue par un `ALERT_RAISED` sur la liste affichée :
   * l'écran recentre la carte sur elle si son repère est hors de la vue (proposition 67). Jamais
   * posée par une lecture de la liste ni par un `ALERT_UPDATED`.
   */
  readonly raisedSafety = this.raised.asReadonly();
  /** Annonce polie du panneau « Sorties de zone » (par immatriculation, sans coordonnée). */
  readonly zoneAnnouncement = new LiveMessage<AlertNotice>();
  /** Changements rapprochés (moins de `ANNOUNCE_DELAY_MS`) réunis en une annonce (#263). */
  private readonly changeAnnouncer = new ListChangeAnnouncer<Alert, AlertNotice>(
    this.announcement,
    (changes) => this.changesNotice(changes),
  );
  private readonly zoneAnnouncer = new ListChangeAnnouncer<Alert, AlertNotice>(
    this.zoneAnnouncement,
    (changes) => this.zoneNotice(changes),
  );
  private readonly safetyAnnouncer = new ListChangeAnnouncer<Alert, AlertNotice>(
    this.urgent,
    (changes) => this.safetyNotice(changes),
    // Alerte gardée devenue perdue sous le même identifiant : réception à accuser.
    (before, after) =>
      !isLostHeldSafety(before) && isLostHeldSafety(after) && after.status === 'OPEN',
  );

  /** Tablettes silencieuses ouvertes ou prises en charge. */
  readonly silent = computed(() =>
    this.current().items.filter((alert) => alert.type === SILENT_TABLET_ALERT_TYPE),
  );
  /** Alertes de sécurité ouvertes ou prises en charge, dans l'ordre d'arrivée de la liste. */
  readonly safety = computed(() =>
    this.current().items.filter((alert) => alert.type === SAFETY_ALERT_TYPE),
  );
  /** Alertes de sécurité gardées sur un téléphone, à traiter ou prises en charge. */
  readonly heldSafety = computed(() =>
    this.current().items.filter((alert) => alert.type === HELD_SAFETY_ALERT_TYPE),
  );
  private readonly receivedLines = signal<readonly HeldReceivedLine[]>([]);
  /**
   * Alertes gardées fermées par l'arrivée de l'alerte réelle, jusqu'au changement suivant du
   * bandeau. Connues par le message de fermeture seul : une fermeture découverte par une relecture
   * n'en dit pas l'issue et ne fait pas de ligne.
   */
  readonly heldReceived = this.receivedLines.asReadonly();
  /**
   * Sorties de zone à traiter (`OPEN`), dans l'ordre d'arrivée de la liste : une sortie prise en
   * charge n'est plus affichée (ADR 0063, décision 4 : l'accusé la ferme).
   */
  readonly outOfZone = computed(() => this.current().items.filter(isOpenOutOfZone));
  /** Alertes affichées sur la carte et mises en avant : sans les sorties de zone prises en charge. */
  readonly shownItems = computed(() =>
    this.current().items.filter(
      (alert) => alert.type !== OUT_OF_ZONE_ALERT_TYPE || alert.status === 'OPEN',
    ),
  );
  /** Mode de `/topic/alerts`. */
  readonly mode = this.realtime.modeOf(ALERTS_TOPIC);
  /** Alertes poussées : le minuteur ne relit plus la liste. */
  readonly live = computed(() => this.mode() === 'live');

  constructor() {
    this.openLive();
    inject(DestroyRef).onDestroy(() => {
      // Mémoire de l'écran vidée (`closeLive`) : aucune alerte reçue ne lui survit.
      this.closeLive();
      this.announcement.cancel();
      this.urgent.cancel();
      this.zoneAnnouncement.cancel();
      this.request?.unsubscribe();
    });
  }

  /**
   * Abonnement à `/topic/alerts` (messages et suivi des sessions), sans effet s'il est déjà ouvert.
   * Ouvert à la création du magasin, et de nouveau quand une lecture réussit après un refus d'accès
   * (`loaded`).
   */
  private openLive(): void {
    if (this.liveSubscriptions) {
      return;
    }
    const subscriptions = new Subscription();
    // Abonnement ouvert (première connexion, reconnexion) : liste relue et fusionnée, après
    // l'abonnement pour ne rien manquer entre les deux (section 5).
    subscriptions.add(
      this.realtime.connectedTo(ALERTS_TOPIC).subscribe(() => {
        this.sessionCount += 1;
        this.resyncDue = true;
        this.resync();
      }),
    );
    subscriptions.add(
      this.realtime.watch(ALERTS_TOPIC).subscribe((message) => this.receive(message)),
    );
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou destruction de l'écran : désabonnement, mémoire des alertes reçues
   * vidée (`AlertFeed`). Plus aucun message ne parvient au magasin et aucune session ouverte ne
   * relance de requête ; `loaded` rouvre l'abonnement quand une lecture réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.feed.clear();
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
    this.receivedLines.set([]);
    this.announcement.set(null);
    this.zoneAnnouncement.set(null);
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        this.verified();
        this.loaded(items);
        this.announcement.set(this.summary());
        this.zoneAnnouncement.set(this.zoneSummary());
        this.announcePendingSafety();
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
          this.zoneAnnouncement.set(this.zoneSummary());
          this.announcePendingSafety();
          return;
        }
        if (!this.announceChanges(shown, this.current().items) && recovered) {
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
      this.followReceived(state.items, items, retained);
    }
  }

  /** Annonce d'une action faite depuis le panneau (prise en charge enregistrée). */
  announce(notice: AlertNotice): void {
    this.announcement.set(notice);
  }

  /** Annonce d'une action faite depuis le panneau « Sorties de zone ». */
  announceZone(notice: AlertNotice): void {
    this.zoneAnnouncement.set(notice);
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
    this.followReceived(state.items, outcome.items, alert);
    if (
      message.type === 'ALERT_RAISED' &&
      outcome.change === 'added' &&
      alert.type === SAFETY_ALERT_TYPE &&
      alert.position
    ) {
      this.raised.set(alert);
    }
    this.announceChanges(state.items, outcome.items);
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

  /**
   * Ligne verte du bandeau : posée quand une alerte gardée affichée se ferme par l'arrivée de
   * l'alerte réelle (`closing`), retirée au changement suivant du bandeau.
   */
  private followReceived(before: readonly Alert[], after: readonly Alert[], closing?: Alert): void {
    if (bannerContent(before) === bannerContent(after)) {
      return;
    }
    const arrived =
      closing?.type === HELD_SAFETY_ALERT_TYPE &&
      closing.status === 'RESOLVED' &&
      closing.heldSafetyOutcome === 'SAFETY_ALERT_RECEIVED' &&
      before.some((alert) => alert.id === closing.id);
    this.receivedLines.set(arrived ? [{ id: closing.id, plate: this.heldPlate(closing) }] : []);
  }

  private heldPlate(alert: Alert): string {
    return (
      alert.vehicle?.plateNumber ||
      (this.translate.instant('liveFleet.heldSafety.unknownVehicle') as string)
    );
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
      type: FLEET_ALERT_TYPES,
    });
  }

  /** Réponse fusionnée avec les messages déjà appliqués ou reçus pendant la lecture. */
  private loaded(response: readonly Alert[]): void {
    const before = this.current();
    const items = this.feed.reconcile(response, before.items);
    if (before.kind === 'loaded') {
      this.followReceived(before.items, items);
    }
    this.lastRead.set(new Date());
    this.current.set({ kind: 'loaded', items, error: null });
    // Lecture réussie : le direct, fermé par un refus d'accès, est rouvert (une seule fois).
    this.openLive();
  }

  /**
   * Échec affiché en erreur : liste effacée, et direct fermé si l'accès est refusé (401, 403, #465) ;
   * le message (`aria-live="assertive"`) s'annonce de lui-même.
   */
  private fail(error: ApiError): void {
    this.failed.set(false);
    this.raised.set(null);
    this.receivedLines.set([]);
    this.current.set({ kind: 'error', items: [], error });
    this.announcement.set(null);
    this.zoneAnnouncement.set(null);
    if (isAccessRefusal(error)) {
      this.closeLive();
    }
  }

  /** Résultat d'une lecture réussie, annoncé après `loaded()`. */
  private summary(): AlertNotice {
    const shown = this.silent().length;
    if (shown === 0) {
      return { key: 'liveFleet.alerts.announce.none' };
    }
    return {
      key: shown === 1 ? 'liveFleet.alerts.announce.one' : 'liveFleet.alerts.announce.many',
      params: { count: String(shown) },
    };
  }

  /** Résultat d'une lecture réussie pour le panneau « Sorties de zone ». */
  private zoneSummary(): AlertNotice {
    const shown = this.outOfZone().length;
    if (shown === 0) {
      return { key: 'liveFleet.zone.announce.none' };
    }
    return {
      key: shown === 1 ? 'liveFleet.zone.announce.one' : 'liveFleet.zone.announce.many',
      params: { count: String(shown) },
    };
  }

  /**
   * Alertes de sécurité à accuser et alertes gardées à traiter (`OPEN`) présentes à la première liste affichée (lecture de
   * l'opérateur, ou relecture réussie après un échec du chargement) : reçues pendant la lecture,
   * que `receive` ne pouvait pas annoncer faute de liste, ou rendues par le serveur. Rien n'en a
   * été annoncé jusque-là : pas de doublon avec le flux. Résumé sans nom ni position ; rien si
   * toutes sont accusées. Les relectures suivantes annoncent les seules différences
   * (`announceChanges`).
   */
  private announcePendingSafety(): void {
    const pending = this.safety().filter((alert) => alert.status === 'OPEN').length;
    const held = this.heldSafety().filter((alert) => alert.status === 'OPEN').length;
    if (held > 0) {
      const t = (key: string, params?: Record<string, string>) =>
        this.translate.instant(key, params) as string;
      const parts = [
        ...(pending === 0
          ? []
          : [
              t(`liveFleet.safety.summary${pending === 1 ? 'One' : 'Many'}`, {
                count: String(pending),
              }),
            ]),
        t(`liveFleet.heldSafety.summary${held === 1 ? 'One' : 'Many'}`, { count: String(held) }),
      ];
      this.urgent.set({
        key: 'liveFleet.safety.announce.changed',
        params: { changes: parts.join(' ; ') },
      });
      return;
    }
    if (pending === 0) {
      return;
    }
    this.urgent.set({
      key:
        pending === 1
          ? 'liveFleet.safety.announce.pendingOne'
          : 'liveFleet.safety.announce.pendingMany',
      params: { count: String(pending) },
    });
  }

  /**
   * Annonce des alertes apparues ou closes : les tablettes silencieuses dans la zone polie, les
   * alertes de sécurité dans la zone assertive. Rend `true` si une annonce de tablette
   * silencieuse est en attente (sert à ne pas annoncer le retour à la normale par-dessus).
   */
  private announceChanges(before: readonly Alert[], after: readonly Alert[]): boolean {
    const only = (type: AlertType) => (list: readonly Alert[]) =>
      list.filter((alert) => alert.type === type);
    const silent = only(SILENT_TABLET_ALERT_TYPE);
    const safety = (list: readonly Alert[]) =>
      list.filter(
        (alert) => alert.type === SAFETY_ALERT_TYPE || alert.type === HELD_SAFETY_ALERT_TYPE,
      );
    this.zoneAnnouncer.announce(before.filter(isOpenOutOfZone), after.filter(isOpenOutOfZone));
    this.safetyAnnouncer.announce(safety(before), safety(after));
    return this.changeAnnouncer.announce(silent(before), silent(after));
  }

  /**
   * Sorties de zone closes puis apparues, par immatriculation du véhicule : « Sorties de zone :
   * DEMO-ZG-02 : sortie de zone. » Jamais de nom de chauffeur ni de coordonnée.
   */
  private zoneNotice({ raised, closed }: ListChanges<Alert>): AlertNotice {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const plate = (alert: Alert) =>
      alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    // Retirée de la liste : prise en charge (toujours connue, `ACKNOWLEDGED`) ou close (`RESOLVED`).
    const handled = (alert: Alert) =>
      this.current().items.some((item) => item.id === alert.id && item.status === 'ACKNOWLEDGED');
    const changes = [
      ...closed.map((alert) =>
        t(handled(alert) ? 'liveFleet.zone.announce.handled' : 'liveFleet.zone.announce.closed', {
          plate: plate(alert),
        }),
      ),
      ...raised.map((alert) => t('liveFleet.zone.announce.raised', { plate: plate(alert) })),
    ];
    return {
      key: 'liveFleet.zone.announce.changed',
      params: { changes: changes.join(' ; ') },
    };
  }

  /**
   * Alertes de sécurité closes puis apparues, par immatriculation du véhicule : « Alerte de
   * sécurité : DEMO-ZG-02, déclenchée par le passager. » Jamais de nom ni de coordonnée. Une
   * alerte gardée devenue perdue, sous le même identifiant ou remplacée par une nouvelle alerte en
   * attente d'accusé, dit que sa réception est à accuser ; l'alerte remplacée n'est pas dite close.
   */
  private safetyNotice({ raised, closed, changed }: ListChanges<Alert>): AlertNotice {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const plate = (alert: Alert) =>
      alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const held = (alert: Alert) => alert.type === HELD_SAFETY_ALERT_TYPE;
    // Alerte gardée : immatriculation seule, comme les autres annonces.
    const heldClosed = (alert: Alert) =>
      this.receivedLines().some((line) => line.id === alert.id)
        ? t('liveFleet.heldSafety.received', { plate: this.heldPlate(alert) })
        : t('liveFleet.held.announce.closed', { plate: this.heldPlate(alert) });
    const lost = (alert: Alert) => isLostHeldSafety(alert) && alert.status === 'OPEN';
    const heldLost = (alert: Alert) =>
      t('liveFleet.heldSafety.announceLost', { plate: this.heldPlate(alert) });
    // Alerte gardée prise en charge puis perdue : le cœur la ferme et en ouvre une autre.
    const replaced = (old: Alert) =>
      held(old) &&
      !isLostHeldSafety(old) &&
      !this.receivedLines().some((line) => line.id === old.id) &&
      raised.some((next) => lost(next) && !!old.driver && next.driver?.id === old.driver.id);
    const gone = closed.filter((alert) => !replaced(alert));
    const changes = [
      ...gone.map((alert) =>
        held(alert)
          ? heldClosed(alert)
          : t('liveFleet.safety.announce.closed', { plate: plate(alert) }),
      ),
      ...changed.map(heldLost),
      ...raised.map((alert) => {
        if (lost(alert)) {
          return heldLost(alert);
        }
        if (held(alert)) {
          return t('liveFleet.heldSafety.announce', { plate: this.heldPlate(alert) });
        }
        return t(
          alert.raisedBy?.role === 'DRIVER'
            ? 'liveFleet.safety.announce.raisedByDriver'
            : alert.raisedBy?.role === 'PASSENGER'
              ? 'liveFleet.safety.announce.raisedByPassenger'
              : 'liveFleet.safety.announce.raised',
          { plate: plate(alert) },
        );
      }),
    ];
    return {
      // Alertes gardées seules : la phrase se lit sans le préfixe des alertes de sécurité.
      key: [...gone, ...changed, ...raised].every(held)
        ? 'liveFleet.heldSafety.announceOnly'
        : 'liveFleet.safety.announce.changed',
      params: { changes: changes.join(' ; ') },
    };
  }

  /**
   * Alertes closes puis alertes apparues, par immatriculation : une alerte remplacée (fermée puis
   * rouverte) se lit dans l'ordre, état final en dernier. Changements rapprochés réunis par
   * `ListChangeAnnouncer`.
   */
  private changesNotice({ raised, closed }: ListChanges<Alert>): AlertNotice {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const plate = (alert: Alert) =>
      alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const changes = [
      ...closed.map((alert) => t('liveFleet.alerts.announce.closed', { plate: plate(alert) })),
      ...raised.map((alert) => t('liveFleet.alerts.announce.raised', { plate: plate(alert) })),
    ];
    return {
      key: 'liveFleet.alerts.announce.changed',
      params: { changes: changes.join(' ; ') },
    };
  }
}
