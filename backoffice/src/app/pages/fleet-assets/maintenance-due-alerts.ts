import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { AlertFeed, applyAlert } from '../../realtime/alert-feed';
import { ALERTS_TOPIC, RealtimeEnvelope, RealtimeService } from '../../realtime/realtime.service';
import { Drawer } from '../../shared/drawer';
import { DakarDateTimePipe, formatDakarDateTime } from '../../shared/format.pipes';
import { ListChangeAnnouncer, ListChanges, LiveMessage } from '../../shared/live-message';
import {
  ALERT_ACKNOWLEDGE_ROLES,
  acknowledgementComment,
  acknowledgerRoleKey,
} from '../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../alert-acknowledgement/alert-acknowledgement-form';
import { maintenanceDueLines } from './maintenance-due-format';
import { MAINTENANCE_ROLES } from './maintenance-plans';
import { BackHome } from '../../shared/back-home';

/** Type d'alerte suivi par la section (L1-FLT-02, partie 6c). */
export const MAINTENANCE_DUE_ALERT_TYPE: AlertType = 'MAINTENANCE_DUE';

/**
 * Rôles du contrat (`x-roles`) de `listAlerts` ; le serveur sert `MAINTENANCE_DUE` à chacun d'eux
 * (seuls `DRIVER_LICENSE_EXPIRING`, `OFF_DUTY_MOVEMENT` et `OFF_SCHEDULE_SHIFT` sont restreints).
 */
export const ALERT_READ_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/** Plan d'entretien visé par « Voir le plan d'entretien ». */
export interface MaintenancePlanTarget {
  readonly vehicleId: string;
  readonly planId: string;
}

interface DueAlertsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Alertes ouvertes ou prises en charge, dans l'ordre du serveur (plus récente d'abord). */
  readonly items: readonly Alert[];
  readonly error: ApiError | null;
}

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

const INITIAL: DueAlertsState = { kind: 'loading', items: [], error: null };

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * « Entretiens dus » (L1-FLT-02, partie 6c), en tête de « Véhicules et tablettes » : une carte
 * par alerte `MAINTENANCE_DUE` ouverte (`OPEN`) ou prise en charge (`ACKNOWLEDGED`), avec le
 * véhicule (immatriculation et numéro), l'échéance recopiée par le serveur (kilométrage et/ou date)
 * et l'heure d'ouverture de l'alerte, à l'heure de Dakar. Mêmes cartes jaunes que les tablettes
 * silencieuses de « Flotte en direct ».
 *
 * Rôles : la section suit `listAlerts` (les quatre rôles du back-office) et ne s'affiche pas, sans
 * requête, pour un compte sans aucun de ces rôles. La nature de l'entretien vient de l'alerte
 * elle-même (`Alert.maintenancePlanLabel`, contrat 3.6.0) : les quatre rôles la voient, sans
 * aucune lecture des plans d'entretien. Seul « Voir le plan d'entretien » reste réservé au
 * gestionnaire de flotte et à l'administrateur, qui ont accès aux plans (`listMaintenancePlans`).
 * Libellé absent (`null` ou vide, hors contrat pour ce type) : une ligne sobre « nature non
 * indiquée », sans masquer l'alerte.
 *
 * Mises à jour poussées (L1-TRK-02) : abonnement à `/topic/alerts` (`docs/api/websocket.md`,
 * section 3.3) à la création de la section, pour les rôles qui la voient, désabonnement à sa
 * destruction. Chaque `ALERT_RAISED` ou `ALERT_UPDATED` d'une alerte `MAINTENANCE_DUE` est
 * appliqué aussitôt, sans relecture (`AlertFeed`) : une nouvelle alerte apparaît, une alerte prise
 * en charge (depuis ce poste ou un autre) prend son statut, son heure, le rôle de son auteur et
 * son commentaire, une alerte close (`RESOLVED`) disparaît. Un état plus ancien que celui déjà
 * appliqué est ignoré ; les autres types d'alerte le sont aussi, sans erreur. À chaque abonnement
 * (première connexion, reconnexion), la liste est relue sans être effacée et fusionnée avec les
 * messages reçus pendant la lecture (resynchronisation, section 5). Si un message retire
 * l'élément qui avait le focus, le focus va à la carte de l'alerte, ou au titre de la section si
 * la carte a disparu (`keepFocus`).
 *
 * Annonces (zone polie de la section, #263) : le résultat d'une lecture demandée (ouverture,
 * « Actualiser »), une prise en charge faite depuis la section, et les entretiens dus apparus ou
 * fermés, qu'ils viennent d'un message ou d'une relecture de repli, par immatriculation seulement.
 * Rien n'est annoncé quand une relecture ne change pas la liste.
 *
 * Lecture : à l'ouverture de la page, avec « Actualiser », à chaque abonnement, et quand la page
 * le demande par `refresh()` (entretien enregistré, relevé saisi ou corrigé, plan modifié). Pas de
 * minuteur, en direct comme en repli : la page n'en a pas, et une relecture périodique
 * renouvellerait la session sans geste de l'utilisateur (30 minutes sans activité, ADR 0034,
 * point 2). En repli, le serveur ouvrant et fermant les alertes après coup (traitement
 * asynchrone), une alerte peut n'apparaître ou ne disparaître qu'à la lecture suivante. Un refus
 * (401, 403) efface la liste. L'introduction dit lequel des deux modes est actif.
 *
 * Minimisation : seuls les champs affichés sont gardés (`projectAlert`), en mémoire de la section,
 * jamais dans le navigateur ; tout est vidé à sa destruction.
 *
 * Prise en charge (`acknowledgeAlert`, L1-TRK-02) : chaque alerte `OPEN` porte « Prendre en
 * charge » pour les rôles du contrat (`ALERT_ACKNOWLEDGE_ROLES` : opérateur, gestionnaire de
 * flotte, administrateur ; pas le support, qui recevrait `403`). Le contrat ne restreint pas
 * `MAINTENANCE_DUE` à certains de ces rôles. Le bouton ouvre le volet commun
 * (`AlertAcknowledgementForm`), comme dans « Flotte en direct ». Après succès, la carte prend
 * l'alerte rendue par le serveur (« Prise en charge », rôle de l'auteur, date et heure à Dakar,
 * commentaire), la prise en charge est annoncée, le focus va à la carte et la liste est relue.
 * Après un refus qui dit que l'alerte a changé (`409`, `404`), la liste est relue aussitôt ; après
 * un échec d'issue inconnue, à la fermeture du volet.
 *
 * Aucune règle d'échéance n'est calculée ici : seul le serveur ouvre l'alerte. Les textes reçus du
 * serveur (commentaire compris) passent par l'interpolation d'Angular, jamais par `innerHTML`.
 */
@Component({
  selector: 'fj-maintenance-due-alerts',
  imports: [BackHome, TranslatePipe, DakarDateTimePipe, Drawer, AlertAcknowledgementForm],
  templateUrl: './maintenance-due-alerts.html',
  styleUrls: ['./fleet-assets.css', './maintenance-due-alerts.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenanceDueAlerts implements OnInit {
  /** « Voir le plan d'entretien » : la page affiche le plan dans sa section. */
  readonly planRequested = output<MaintenancePlanTarget>();

  private readonly alerts = inject(AlertApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly realtime = inject(RealtimeService);
  private readonly feed = new AlertFeed([MAINTENANCE_DUE_ALERT_TYPE]);
  private request?: Subscription;
  /** Abonnement à `/topic/alerts` (messages et sessions) : `undefined` tant qu'il est fermé. */
  private liveSubscriptions: Subscription | undefined;
  /** Une lecture abandonnée devait annoncer son résultat : la suivante l'annonce à sa place. */
  private announcePending = false;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(ALERT_READ_ROLES));
  /** Alertes poussées par `/topic/alerts` : phrase « en direct » de l'introduction. */
  protected readonly live = computed(() => this.realtime.modeOf(ALERTS_TOPIC)() === 'live');
  protected readonly canSeePlans = computed(() => this.auth.hasAnyRole(MAINTENANCE_ROLES));
  /** « Prendre en charge » proposé au compte (rôles du contrat de `acknowledgeAlert`). */
  protected readonly canAcknowledge = computed(() => this.auth.hasAnyRole(ALERT_ACKNOWLEDGE_ROLES));

  /** Alerte dont le volet de prise en charge est ouvert. */
  protected readonly acknowledging = signal<Alert | null>(null);
  protected readonly acknowledgeBusy = signal(false);
  /** L'alerte a pu changer pendant que le volet était ouvert : la liste est relue à la fermeture. */
  private rereadOnClose = false;

  protected readonly state = signal<DueAlertsState>(INITIAL);
  protected readonly readAt = signal<Date | null>(null);
  /** Lecture en cours alors qu'une liste est déjà affichée. */
  protected readonly reading = signal(false);
  protected readonly announcement = new LiveMessage<Notice>();
  /** Changements rapprochés (moins de `ANNOUNCE_DELAY_MS`) réunis en une annonce (#263). */
  private readonly changeAnnouncer = new ListChangeAnnouncer<Alert, Notice>(
    this.announcement,
    (changes) => this.changesNotice(changes),
  );

  /** Véhicules qui ont un entretien dû : badge sur leur ligne du tableau des véhicules. */
  readonly dueVehicleIds = computed(
    () =>
      new Set(
        this.state()
          .items.map((alert) => alert.vehicle?.id)
          .filter((id): id is string => !!id),
      ) as ReadonlySet<string>,
  );

  protected readonly errorKey = errorMessageKey;
  protected readonly dueLines = maintenanceDueLines;
  protected readonly acknowledgementComment = acknowledgementComment;

  constructor() {
    this.openLive();
    inject(DestroyRef).onDestroy(() => {
      // Mémoire de la section vidée (`closeLive`) : aucune alerte reçue ne lui survit.
      this.closeLive();
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  /**
   * Abonnement à `/topic/alerts` (messages et suivi des sessions), pour les rôles qui voient la
   * section, sans effet s'il est déjà ouvert. Ouvert à la création, et de nouveau quand une lecture
   * réussit après un refus d'accès (`read`).
   */
  private openLive(): void {
    if (this.liveSubscriptions || !this.allowed()) {
      return;
    }
    const subscriptions = new Subscription();
    // Abonnement ouvert (première connexion, reconnexion) : liste relue et fusionnée, après
    // l'abonnement pour ne rien manquer entre les deux (section 5).
    subscriptions.add(this.realtime.connectedTo(ALERTS_TOPIC).subscribe(() => this.refresh()));
    subscriptions.add(
      this.realtime.watch(ALERTS_TOPIC).subscribe((message) => this.receive(message)),
    );
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou destruction de la section : désabonnement, mémoire des alertes
   * reçues vidée (`AlertFeed`). Plus aucun message ne parvient à la section et aucune session
   * ouverte ne relance de requête ; `read` rouvre l'abonnement quand une lecture réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.feed.clear();
  }

  ngOnInit(): void {
    if (this.allowed()) {
      this.read(true);
    }
  }

  /**
   * Relecture demandée par la page après un changement qui peut ouvrir ou fermer une alerte. La
   * liste affichée reste pendant la lecture ; sans effet après un refus d'accès.
   */
  refresh(): void {
    if (this.allowed() && !isAccessRefusal(this.state().error)) {
      this.read(false);
    }
  }

  /** « Actualiser » et « Réessayer » : relecture annoncée ; sans effet pendant une lecture. */
  protected reload(): void {
    if (!this.reading()) {
      this.read(true);
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected showPlan(alert: Alert): void {
    const vehicleId = alert.vehicle?.id;
    const planId = alert.maintenancePlanId;
    if (vehicleId && planId) {
      this.planRequested.emit({ vehicleId, planId });
    }
  }

  protected openAcknowledgement(alert: Alert): void {
    this.rereadOnClose = false;
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(alert);
  }

  /** « Annuler », « Fermer » ou Échap : le volet se ferme, le focus revient au bouton. */
  protected closeAcknowledgement(): void {
    if (this.acknowledgeBusy()) {
      return;
    }
    const alertId = this.acknowledging()?.id ?? null;
    this.acknowledging.set(null);
    if (this.rereadOnClose) {
      this.rereadOnClose = false;
      this.refresh();
    }
    this.restoreFocus(alertId);
  }

  /** Prise en charge enregistrée : carte à jour, annonce, focus sur la carte, liste relue. */
  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(null);
    this.rereadOnClose = false;
    this.replace(alert);
    this.announcement.set({
      key: 'maintenanceDue.announce.acknowledged',
      params: { plate: this.plateOf(alert) },
    });
    this.refresh();
    this.restoreFocus(alert.id);
  }

  /** `409` ou `404` : la liste est relue tout de suite ; le volet garde le message. */
  protected staleAcknowledgement(): void {
    this.refresh();
  }

  /** Échec d'issue inconnue : la liste sera relue à la fermeture du volet. */
  protected uncertainAcknowledgement(): void {
    this.rereadOnClose = true;
  }

  /** Immatriculation, ou « Véhicule inconnu ». */
  protected plateOf(alert: Alert): string {
    return (
      alert.vehicle?.plateNumber ||
      (this.translate.instant('maintenanceDue.unknownVehicle') as string)
    );
  }

  /** Nom accessible du bouton : véhicule, et nature de l'entretien quand l'alerte la porte. */
  protected acknowledgeLabel(alert: Alert): { key: string; params: Record<string, string> } {
    const nature = this.natureOf(alert);
    return nature
      ? {
          key: 'maintenanceDue.acknowledgeLabelNature',
          params: { plate: this.plateOf(alert), nature },
        }
      : { key: 'maintenanceDue.acknowledgeLabel', params: { plate: this.plateOf(alert) } };
  }

  /** Sous-titre du volet : véhicule, nature de l'entretien, date et heure de l'alerte à Dakar. */
  protected acknowledgeSubtitle(alert: Alert): string {
    const nature = this.natureOf(alert);
    const params = {
      plate: this.plateOf(alert),
      nature: nature ?? '',
      at: formatDakarDateTime(alert.createdAt),
    };
    return this.translate.instant(
      nature ? 'maintenanceDue.acknowledgeSubtitleNature' : 'maintenanceDue.acknowledgeSubtitle',
      params,
    ) as string;
  }

  /** Ligne « Prise en charge » : date et heure à Dakar et rôle de l'auteur, quand ils sont servis. */
  protected ackLine(alert: Alert): { key: string; params: Record<string, string> } {
    const at = formatDakarDateTime(alert.acknowledgedAt);
    const roleKey = acknowledgerRoleKey(alert);
    const role = roleKey ? (this.translate.instant(roleKey) as string) : '';
    if (at) {
      return {
        key: role ? 'maintenanceDue.ackAtBy' : 'maintenanceDue.ackAt',
        params: { at, role },
      };
    }
    return {
      key: role ? 'maintenanceDue.ackBy' : 'maintenanceDue.ackNoTime',
      params: { role },
    };
  }

  /** Nature de l'entretien portée par l'alerte ; `null` si le serveur ne l'indique pas. */
  protected natureOf(alert: Alert): string | null {
    return alert.maintenancePlanLabel?.trim() || null;
  }

  protected statusKey(alert: Alert): string {
    return alert.status === 'OPEN' || alert.status === 'ACKNOWLEDGED'
      ? `maintenanceDue.status.${alert.status}`
      : 'maintenanceDue.status.unknown';
  }

  /**
   * Lit les alertes, nature de l'entretien comprise. Une lecture en cours est abandonnée : sa
   * réponse ne remplace jamais la nouvelle, qui annonce son résultat à sa place si elle devait le
   * faire. La réponse est fusionnée avec les messages reçus pendant la lecture (`AlertFeed`).
   */
  private read(announce: boolean): void {
    this.request?.unsubscribe();
    this.announcePending ||= announce;
    if (this.state().kind !== 'loaded') {
      this.state.set(INITIAL);
    } else {
      this.reading.set(true);
    }
    if (announce) {
      this.announcement.set(null);
    }
    this.feed.beginRead();
    this.request = this.alerts
      .listAllAlerts({
        status: ACTIVE_ALERT_STATUSES,
        type: [MAINTENANCE_DUE_ALERT_TYPE],
      })
      .subscribe({
        next: (response) => {
          const shown = this.state();
          const items = this.feed.reconcile(response, shown.kind === 'loaded' ? shown.items : []);
          this.reading.set(false);
          this.readAt.set(new Date());
          this.state.set({ kind: 'loaded', items, error: null });
          // Lecture réussie : le direct, fermé par un refus d'accès, est rouvert (une seule fois).
          this.openLive();
          if (this.announcePending) {
            this.announcePending = false;
            this.announcement.set(this.summary());
          } else if (shown.kind === 'loaded') {
            // Relecture sans annonce de résultat (resynchronisation, demande de la page) : seuls les
            // entretiens dus apparus ou fermés sont annoncés ; rien si la liste n'a pas changé.
            this.announceChanges(shown.items, items);
          }
        },
        error: (failure: unknown) => {
          this.feed.endRead();
          this.announcePending = false;
          this.reading.set(false);
          this.announcement.set(null);
          // Le message (`role="alert"`) s'annonce de lui-même.
          const error = toApiError(failure);
          this.state.set({ kind: 'error', items: [], error });
          if (isAccessRefusal(error)) {
            this.closeLive();
          }
        },
      });
  }

  /**
   * Message de `/topic/alerts` : appliqué aussitôt à la liste affichée s'il est plus récent que
   * l'état connu ; un entretien dû apparu ou fermé est annoncé (`announceChanges`), une prise en
   * charge faite ailleurs ne l'est pas. Sans liste affichée, il
   * attend la réponse de la lecture en cours, ou il est abandonné si aucune lecture n'est en cours.
   */
  private receive(message: RealtimeEnvelope): void {
    const alert = this.feed.accept(message);
    const state = this.state();
    if (!alert || state.kind !== 'loaded') {
      return;
    }
    const outcome = applyAlert(state.items, alert);
    if (outcome.change === 'none') {
      return;
    }
    const active = this.document.activeElement;
    const focused =
      active instanceof HTMLElement && this.host.nativeElement.contains(active) ? active : null;
    this.state.set({ ...state, items: outcome.items });
    this.announceChanges(state.items, outcome.items);
    if (focused) {
      this.keepFocus(focused);
    }
  }

  /**
   * Entretiens dus fermés puis apparus entre deux listes, annoncés en une phrase par la zone polie
   * de la section, par immatriculation seulement (ni nom, ni coordonnée, ni commentaire), comme les
   * « Tablettes silencieuses ». Les changements poussés à moins de `ANNOUNCE_DELAY_MS` d'intervalle
   * (fermeture puis ouverture d'un plan remplacé, plusieurs plans réévalués ensemble) sont réunis
   * dans la même annonce, sans doublon (`ListChangeAnnouncer`). Une prise en charge (alerte
   * toujours affichée) n'est pas annoncée ici : elle l'est par le poste qui la fait. Rien si aucune
   * alerte n'est apparue ni n'a disparu.
   */
  private announceChanges(before: readonly Alert[], after: readonly Alert[]): void {
    this.changeAnnouncer.announce(before, after);
  }

  /** Fermés puis apparus : un plan remplacé se lit dans l'ordre, état final en dernier. */
  private changesNotice({ raised, closed }: ListChanges<Alert>): Notice {
    const t = (key: string, params: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const changes = [
      ...closed.map((alert) => t('maintenanceDue.announce.closed', { plate: this.plateOf(alert) })),
      ...raised.map((alert) => t('maintenanceDue.announce.raised', { plate: this.plateOf(alert) })),
    ];
    return {
      key: 'maintenanceDue.announce.changed',
      // Espace insécable devant le point-virgule (#177).
      params: { changes: changes.join('\u00a0; ') },
    };
  }

  /**
   * Un message a pu retirer l'élément qui avait le focus (« Prendre en charge » d'une alerte
   * prise en charge ailleurs, carte d'une alerte fermée) : le focus va à la carte de l'alerte, ou,
   * si elle a disparu, au titre de la section, pour ne pas retomber au début de la page. Rien si
   * l'élément est toujours là ou si le focus est déjà ailleurs.
   */
  private keepFocus(focused: HTMLElement): void {
    const alertId = focused.closest<HTMLElement>('[data-alert]')?.dataset['alert'] ?? null;
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (
          focused.isConnected ||
          (active instanceof HTMLElement && active !== this.document.body && active.isConnected)
        ) {
          return;
        }
        const root = this.host.nativeElement;
        const card = Array.from(root.querySelectorAll<HTMLElement>('li[data-alert]')).find(
          (item) => alertId !== null && item.dataset['alert'] === alertId,
        );
        (card ?? root.querySelector<HTMLElement>('#maintenance-due-title'))?.focus();
      },
      { injector: this.injector },
    );
  }

  /**
   * Alerte rendue par le serveur après une prise en charge : elle remplace la carte affichée (ou
   * la retire si elle n'est plus à suivre), sans attendre la relecture. Ignorée si un état plus
   * avancé a déjà été appliqué (alerte close entre-temps).
   */
  private replace(alert: Alert): void {
    const state = this.state();
    const retained = state.kind === 'loaded' ? this.feed.remember(alert) : null;
    if (!retained) {
      return;
    }
    const { items } = applyAlert(state.items, retained);
    this.state.set({ ...state, items });
  }

  /**
   * Après la fermeture du volet : le volet rend le focus au bouton qui l'a ouvert ; si ce bouton a
   * disparu (alerte prise en charge, close ou relue entre-temps), le focus va à la carte de
   * l'alerte, ou à défaut au titre de la section.
   */
  private restoreFocus(alertId: string | null): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = this.document.activeElement;
        if (
          active instanceof HTMLElement &&
          active !== this.document.body &&
          root.contains(active)
        ) {
          return;
        }
        const card = Array.from(root.querySelectorAll<HTMLElement>('li[data-alert]')).find(
          (item) => alertId !== null && item.dataset['alert'] === alertId,
        );
        (card ?? root.querySelector<HTMLElement>('#maintenance-due-title'))?.focus();
      },
      { injector: this.injector },
    );
  }

  private summary(): Notice {
    const count = this.state().items.length;
    if (count === 0) {
      return { key: 'maintenanceDue.announce.none' };
    }
    return {
      key: count === 1 ? 'maintenanceDue.announce.one' : 'maintenanceDue.announce.many',
      params: { count: String(count) },
    };
  }
}
