import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  ErrorHandler,
  inject,
  OnInit,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { Alert } from '../../api/alert.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { TrackingApi } from '../../api/tracking-api.service';
import { VehicleLiveStatus } from '../../api/tracking.models';
import { ZoneApi } from '../../api/zone-api.service';
import { Position, Zone } from '../../api/zone.models';
import { AuthService } from '../../auth/auth.service';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { FLEET_POSITIONS_TOPIC, RealtimeService } from '../../realtime/realtime.service';
import { Drawer } from '../../shared/drawer';
import { LiveMessage } from '../../shared/live-message';
import {
  applyPushedPosition,
  KnownPositions,
  newerUpdate,
  positionFromFleetMessage,
  reconcileFleet,
  VehiclePositionUpdate,
} from './fleet-feed';
import { AlertMapMarker, FleetMapMarker } from './fleet-map-adapter';
import { FleetMap } from './fleet-map';
import {
  availabilityKey,
  driverName,
  formatPositionTime,
  markerState,
  positionAge,
} from './live-fleet-format';
import { OutOfZoneAlerts } from './out-of-zone-alerts';
import { SafetyAlerts } from './safety-alerts';
import { safetyMapHeight } from './safety-map-height';
import { SilentTabletAlerts } from './silent-tablet-alerts';
import { UnassignedSummary } from './unassigned-summary';
import { UNASSIGNED_RIDE_ROLES } from '../unassigned-rides/unassigned-rides';
import { NewRideForm } from '../rides/new-ride/new-ride-form';
import { RIDE_CREATE_ROLES } from '../rides/rides';
import { CreatedRideHandoff } from '../rides/created-ride-handoff';
import { FleetAlertsStore } from './fleet-alerts-store';
import { HeldActions } from './held-actions';
import { HELD_ACTIONS_ROLES, HeldActionsStore } from './held-actions-store';
import { BackHome } from '../../shared/back-home';

/** Rôles du contrat (`x-roles`) de `listLatestVehiclePositions` : tous ceux du back-office. */
export const LIVE_FLEET_READ_ROLES: readonly BackofficeRole[] = BACKOFFICE_ROLES;

/**
 * Relecture automatique de l'état des véhicules en repli, et des alertes « tablette silencieuse »,
 * en secondes.
 *
 * Critère de L1-TRK-01 : « La position affichée au back-office a moins de 10 s de retard quand le
 * réseau est disponible et que le tricycle est en service. » En direct, chaque position est poussée
 * par `/topic/fleet/positions` (`docs/api/websocket.md`, section 3.1) dès que le cœur la reçoit :
 * le retard est celui de la tablette (cadence d'envoi en service, puis réseau et traitement par le
 * cœur). En repli (session coupée, refusée, ou pas encore ouverte), cette relecture reprend : le
 * retard ajoute alors au plus un intervalle de relecture, plus la durée de la requête ; 5 secondes
 * laissent l'autre moitié du budget de 10 s à la tablette. Une lecture coûte une requête légère
 * (3 tricycles au pilote, une seule page).
 *
 * Les alertes « tablette silencieuse » (L1-TRK-02) sont poussées par `/topic/alerts`
 * (`docs/api/websocket.md` § 3.3) ; elles ne sont relues à ce rythme qu'en repli de cette
 * destination (`FleetAlertsStore.poll`). L'ancienneté des positions avance à chaque tour.
 */
export const LIVE_FLEET_REFRESH_SECONDS = 5;

/**
 * Relecture de contrôle de l'état des véhicules en direct, en secondes. `/topic/fleet/positions`
 * ne pousse que des positions en service : le passage hors service à la fermeture d'un service
 * (aucune position publiée ensuite, ADR 0011) et la tablette silencieuse (`silent`) ne sont portés
 * par aucun message. Sans cette relecture, un tricycle dont le service est fermé resterait affiché
 * « Disponible » au lieu d'être grisé (ADR 0043). La liste est aussi relue aussitôt quand la liste
 * des tablettes silencieuses change.
 */
export const LIVE_FLEET_LIVE_CHECK_SECONDS = 30;

type FleetKind = 'loading' | 'loaded' | 'error';

interface FleetState {
  readonly kind: FleetKind;
  readonly items: readonly VehicleLiveStatus[];
  /** Échec de la lecture affichée en erreur (premier chargement, ou refus 401 et 403). */
  readonly error: ApiError | null;
}

const INITIAL: FleetState = { kind: 'loading', items: [], error: null };

/** Annonce de la page : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Refus d'accès : la relecture automatique les traite comme une lecture de l'opérateur (#175). */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * « Flotte en direct » (maquette 5, L1-TRK-01 partie 2b) : carte de Ziguinchor avec la zone de
 * service et un repère par tricycle qui a une position, et liste des véhicules à côté
 * (immatriculation, chauffeur, état, heure et ancienneté de la dernière position, badge « Tablette
 * silencieuse »). Un clic sur un véhicule de la liste centre la carte sur lui.
 *
 * Mises à jour poussées (L1-TRK-01) : abonnement à `/topic/fleet/positions` à l'ouverture de la
 * page, désabonnement à sa sortie. État initial par `listLatestVehiclePositions` (toutes les
 * pages) ; chaque `VEHICLE_POSITION` déplace ensuite le repère du véhicule s'il est plus récent que
 * celui affiché (`recordedAt`, jamais de retour en arrière), avec l'état du véhicule. Un véhicule
 * absent de la liste, ou un autre chauffeur que celui affiché, fait relire la liste (`fleet-feed.ts`).
 * À chaque abonnement (première connexion, reconnexion), la liste est relue et fusionnée
 * (resynchronisation, `docs/api/websocket.md` section 5) ; en direct, la relecture toutes les
 * `LIVE_FLEET_REFRESH_SECONDS` secondes laisse place à une relecture de contrôle toutes les
 * `LIVE_FLEET_LIVE_CHECK_SECONDS` secondes. En repli (coupure, refus de l'abonnement, première
 * connexion), elle reprend. La ligne du mode, sous l'introduction, dit lequel est actif.
 *
 * Relecture : tous les véhicules sont relus sans effacer la liste. Elle est suspendue tant que
 * l'onglet est masqué (et reprend aussitôt à son retour), arrêtée quand la page est quittée, et
 * jamais lancée tant que la précédente n'a pas répondu. Elle ne touche ni au focus ni au
 * défilement, et ne crée aucun événement de l'utilisateur. Une relecture refusée (401, 403) est
 * traitée comme une lecture de l'opérateur : liste effacée, message d'erreur, et « Se reconnecter »
 * pour une 401 (#175). Tout autre échec garde la liste et n'est annoncé qu'une fois.
 *
 * Annonces mesurées : le résultat du chargement, le premier échec d'une relecture, le retour à la
 * normale, les changements d'état d'un véhicule (pas ses déplacements), qu'ils viennent d'une
 * relecture ou d'un message, et les changements de mode (zone propre). Jamais de nom de chauffeur
 * ni de coordonnée dans une annonce.
 *
 * Aucune note du chauffeur (ADR 0018 et 0033), aucune coordonnée brute affichée. Les positions
 * hors service ne sont jamais servies par l'API (ADR 0011) : un tricycle hors service garde sa
 * dernière position de service, grisée sur la carte.
 *
 * Tablettes silencieuses (L1-TRK-02) : panneau au-dessus de la liste des véhicules
 * (`SilentTabletAlerts`), mis à jour par `/topic/alerts` et relu au même rythme que les véhicules
 * en repli seulement (`FleetAlertsStore`), et dernière position connue de chaque alerte
 * dessinée sur la carte par un cercle en pointillé ; choisir une alerte centre la carte sur cette
 * position. Le panneau annonce lui-même les tablettes devenues silencieuses ou de nouveau actives :
 * la liste des véhicules ne les annonce plus, pour ne pas les dire deux fois. Chaque alerte à
 * traiter porte « Prendre en charge » (`acknowledgeAlert`), sauf pour le support.
 *
 * Alertes de sécurité (L1-SAF-01, issue #771) : bandeau compact `SafetyAlerts` au-dessus de la
 * carte, alimenté par le même `FleetAlertsStore` (mêmes messages de `/topic/alerts`, même lecture),
 * position de chaque alerte dessinée sur la carte par un repère rouge distinct, au-dessus des
 * tricycles. Tant que le bandeau est affiché, la carte prend la hauteur restante de la fenêtre
 * (`safetyMapHeight`).
 *
 * Demandes sans chauffeur (L1-DSP-02, maquette 5) : résumé `UnassignedSummary` en tête de la colonne
 * de droite, pour l'opérateur seul (`UNASSIGNED_RIDE_ROLES`) : nombre de demandes en attente,
 * attente de la plus ancienne et lien vers l'écran « Demandes sans chauffeur », qui garde le détail
 * et l'attribution. Les autres rôles ne voient pas le résumé et n'appellent pas l'API.
 *
 * Course pour un client qui appelle (L1-RID-02, maquette 5) : bouton dans l'en-tête, pour
 * l'opérateur seul (`RIDE_CREATE_ROLES`), qui ouvre ici le volet « Nouvelle course » de « Courses »
 * (`NewRideForm`). La flotte reste affichée et relue dessous. Après la création, l'opérateur est
 * renvoyé vers « Courses », qui affiche la course en tête et le message de création ; il y est
 * aussi renvoyé à la fermeture du volet après un envoi d'issue inconnue, pour voir si la course
 * existe avant de la ressaisir. Un refus 401 ou 403, du volet ou de la lecture de la flotte, ferme
 * le volet.
 *
 * Hors de cet écran pour le moment (maquette 5) : remises de caisse, autres alertes et bouton
 * « Appeler ».
 */
@Component({
  selector: 'fj-live-fleet',
  imports: [
    BackHome,
    Drawer,
    NewRideForm,
    TranslatePipe,
    FleetMap,
    HeldActions,
    OutOfZoneAlerts,
    SafetyAlerts,
    SilentTabletAlerts,
    UnassignedSummary,
  ],
  providers: [FleetAlertsStore, HeldActionsStore],
  templateUrl: './live-fleet.html',
  styleUrls: ['./live-fleet.css', './live-fleet-header.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LiveFleet implements OnInit {
  private readonly trackingApi = inject(TrackingApi);
  private readonly zoneApi = inject(ZoneApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly createdRide = inject(CreatedRideHandoff);
  private readonly errorHandler = inject(ErrorHandler);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly map = viewChild(FleetMap);
  private readonly mapElement = viewChild(FleetMap, { read: ElementRef<HTMLElement> });
  private readonly header = viewChild<ElementRef<HTMLElement>>('header');
  private readonly safetyBanner = viewChild(SafetyAlerts);
  private readonly safetyElement = viewChild(SafetyAlerts, { read: ElementRef<HTMLElement> });
  /** Hauteur de la carte pendant une alerte de sécurité ; `null` : sans bandeau, inchangée. */
  protected readonly mapHeight = signal<number | null>(null);
  /** Position d'une alerte de sécurité arrivée, à montrer si elle est hors de la carte. */
  protected readonly reveal = signal<Position | null>(null);
  /** Dernière alerte arrivée déjà passée à la carte. */
  private passedArrival: Alert | null = null;
  /** Alertes « tablette silencieuse » ouvertes ou prises en charge. */
  private readonly alerts = inject(FleetAlertsStore);
  private readonly realtime = inject(RealtimeService);
  /** Actions gardées sur un téléphone : démarré pour le seul gestionnaire de flotte. */
  private readonly heldActions = inject(HeldActionsStore);
  private request?: Subscription;
  private zonesRequest?: Subscription;
  /** Lecture en cours lancée par le minuteur ou par une resynchronisation, pas par l'opérateur. */
  private silentRequest = false;
  /** Dernière position poussée retenue pour chaque véhicule (règle 5 de la section 2). */
  private readonly known = new KnownPositions();
  /**
   * Positions reçues sans liste affichée (lecture en cours), appliquées à sa réponse (la plus
   * récente par véhicule).
   */
  private readonly received = new Map<string, VehiclePositionUpdate>();
  /** Abonnement au direct (messages et sessions) : `undefined` tant qu'il est fermé. */
  private liveSubscriptions: Subscription | undefined;
  /**
   * Resynchronisation due : posée à chaque abonnement et à chaque message qui demande une relecture
   * (véhicule inconnu, autre chauffeur), levée seulement par une lecture réussie commencée après
   * elle. Tant qu'elle est due, le minuteur la réessaie en direct.
   */
  private resyncDue = false;
  /** Abonnement ouvert ou relecture demandée pendant une lecture : nouvelle lecture à sa réponse. */
  private resyncAfterRead = false;
  /** Véhicules des tablettes silencieuses à la dernière lecture des alertes (`null` : pas lue). */
  private silentVehicles: string | null = null;
  /** Dernier mode établi, `null` tant que la première connexion n'a ni abouti ni échoué. */
  private settledLive: boolean | null = null;

  protected readonly refreshSeconds = LIVE_FLEET_REFRESH_SECONDS;
  protected readonly checkSeconds = LIVE_FLEET_LIVE_CHECK_SECONDS;

  /**
   * Mode affiché : connexion en cours (`pending`), en direct (`live`) ou relecture (`fallback`).
   * Celui de `/topic/fleet/positions` : un refus de cet abonnement ne touche pas aux autres
   * destinations de la session (`/topic/fleet/rides`), et inversement.
   */
  protected readonly mode = this.realtime.modeOf(FLEET_POSITIONS_TOPIC);
  /** Positions poussées actives : la relecture toutes les 5 secondes est arrêtée. */
  protected readonly live = computed(() => this.mode() === 'live');
  /** Résumé des demandes sans chauffeur : rôles de `listUnassignedRides` seulement. */
  protected readonly canSeeUnassigned = computed(() => this.auth.hasAnyRole(UNASSIGNED_RIDE_ROLES));
  /** Panneau « Actions gardées sur un téléphone » : gestionnaire de flotte seulement. */
  protected readonly canSeeHeldActions = computed(() => this.auth.hasAnyRole(HELD_ACTIONS_ROLES));
  /** Bouton « Créer une course pour un client » : rôles de `createOperatorRide` seulement. */
  protected readonly canCreate = computed(() => this.auth.hasAnyRole(RIDE_CREATE_ROLES));
  /** Volet « Nouvelle course » ouvert. */
  protected readonly creating = signal(false);
  /** Création en cours : le volet ne se ferme pas. */
  protected readonly savingRide = signal(false);
  /** Un envoi du volet ouvert a une issue inconnue : la course a pu être créée. */
  protected outcomeUnknown = false;
  /** Accès refusé (401 ou 403) : la relecture est arrêtée, la ligne du mode ne l'annonce plus. */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.fleet().error));
  /** Annonce d'un changement de mode (zone `aria-live` polie de l'introduction). */
  protected readonly modeAnnouncement = new LiveMessage<Notice>();

  protected readonly fleet = signal<FleetState>(INITIAL);
  /** Heure de la dernière lecture réussie. */
  protected readonly readAt = signal<Date | null>(null);
  /** Heure de référence des anciennetés, avancée à chaque tour du minuteur. */
  protected readonly now = signal(new Date());
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);
  /** Véhicule choisi dans la liste ou sur la carte. */
  protected readonly selectedId = signal<string | null>(null);
  /** Alerte choisie dans le panneau des tablettes silencieuses. */
  private readonly chosenAlertId = signal<string | null>(null);
  /** Alerte choisie, tant qu'elle est encore affichée avec une position. */
  protected readonly selectedAlertId = computed(() => {
    const chosen = this.chosenAlertId();
    return this.alerts.shownItems().some((alert) => alert.id === chosen && alert.position)
      ? chosen
      : null;
  });
  /** Zones de service dessinées sur la carte. */
  protected readonly zones = signal<readonly Zone[]>([]);
  protected readonly zonesFailed = signal(false);
  /**
   * Noms des zones de service, donnés par la légende : la carte ne les écrit plus au centre de la
   * zone, où ils chevauchaient les repères des tricycles (#263). Vide tant qu'aucune zone n'est lue.
   */
  protected readonly zoneNames = computed(() =>
    this.zones()
      .map((zone) => zone.name.trim())
      .filter((name) => name !== '')
      .join(', '),
  );
  /** Zone annoncée des données de la page (`aria-live` polie) ; le mode a la sienne. */
  protected readonly announcement = new LiveMessage<Notice>();

  protected readonly errorKey = errorMessageKey;
  protected readonly stateKey = availabilityKey;
  protected readonly stateClass = markerState;
  protected readonly driverName = driverName;

  /** Nombre de véhicules sans position, pour la note sous la carte. */
  protected readonly withoutPosition = computed(
    () => this.fleet().items.filter((item) => !item.lastPosition).length,
  );

  /** Repères de la carte : véhicules qui ont une position, états écrits en clair. */
  protected readonly markers = computed<readonly FleetMapMarker[]>(() => {
    const now = this.now();
    return this.fleet()
      .items.filter((item) => item.lastPosition)
      .map((item) => this.marker(item, now));
  });

  /** Dernières positions connues des tablettes silencieuses ; aucune pour une alerte sans position. */
  protected readonly alertMarkers = computed<readonly AlertMapMarker[]>(() => {
    const now = this.now();
    return this.alerts
      .shownItems()
      .filter((alert) => alert.position)
      .map((alert) => this.alertMarker(alert, now));
  });

  constructor() {
    const timer = setInterval(() => this.tick(), LIVE_FLEET_REFRESH_SECONDS * 1000);
    // Retour sur l'onglet : relecture aussitôt, sans attendre le tour suivant du minuteur.
    const onVisibility = () => {
      if (this.document.visibilityState === 'visible') {
        this.tick();
      }
    };
    this.document.addEventListener('visibilitychange', onVisibility);
    this.followMapHeight();
    this.openLive();
    // Ni lecture ni abonnement pour les autres rôles ; arrêt si le rôle est retiré en cours de
    // session.
    effect(() => {
      const allowed = this.canSeeHeldActions();
      untracked(() => (allowed ? this.heldActions.start() : this.heldActions.stop()));
    });
    // Changement de mode annoncé une fois, sans annoncer le premier mode établi à l'ouverture de
    // la page (il est déjà dans l'introduction), comme « Courses ».
    effect(() => {
      const live = this.live();
      const settled = this.mode() !== 'pending';
      untracked(() => {
        if (this.settledLive === null) {
          if (settled) {
            this.settledLive = live;
          }
          return;
        }
        if (live !== this.settledLive) {
          this.settledLive = live;
          if (this.refreshPaused()) {
            // Accès refusé : aucune relecture n'a lieu, le changement de mode n'est pas annoncé.
            return;
          }
          this.modeAnnouncement.set(
            live
              ? { key: 'liveFleet.mode.announceLive' }
              : {
                  key: 'liveFleet.mode.announceFallback',
                  params: { seconds: String(LIVE_FLEET_REFRESH_SECONDS) },
                },
          );
        }
      });
    });
    // Tablettes silencieuses : le badge de la liste (`silent`) vient de `listLatestVehiclePositions`,
    // qu'aucun message ne porte. En direct, la liste des véhicules est relue dès que les véhicules
    // des alertes changent ; en relecture, le prochain tour s'en charge.
    effect(() => {
      const state = this.alerts.state();
      if (state.kind !== 'loaded') {
        return;
      }
      const vehicles = this.alerts
        .silent()
        .map((alert) => alert.vehicle?.id ?? '')
        .sort()
        .join(' ');
      untracked(() => {
        const changed = this.silentVehicles !== null && this.silentVehicles !== vehicles;
        this.silentVehicles = vehicles;
        if (changed && this.live()) {
          this.resyncDue = true;
          this.resync();
        }
      });
    });
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.document.removeEventListener('visibilitychange', onVisibility);
      // Mémoire de la page vidée (`closeLive`) : aucune position reçue ne lui survit.
      this.closeLive();
      this.announcement.cancel();
      this.modeAnnouncement.cancel();
      this.request?.unsubscribe();
      this.zonesRequest?.unsubscribe();
    });
  }

  /**
   * Carte à la hauteur restante de la fenêtre tant que le bandeau des alertes de sécurité est
   * affiché : remesurée après chaque changement qui peut déplacer son haut (alertes, dépliage,
   * texte du mode), à chaque changement de taille du haut de l'écran et de la fenêtre.
   *
   * La position d'une alerte arrivée (`raisedSafety`) est passée à la carte en même temps que la
   * nouvelle hauteur : elle n'est comparée à la vue qu'après le redimensionnement.
   */
  private followMapHeight(): void {
    const measure = () => this.measureMapHeight();
    afterRenderEffect(() => {
      this.alerts.state();
      this.alerts.safety();
      this.alerts.heldSafety();
      this.alerts.heldReceived();
      this.safetyBanner()?.expandedId();
      this.mode();
      this.zonesFailed();
      const arrival = this.alerts.raisedSafety();
      untracked(() => {
        measure();
        if (arrival !== this.passedArrival) {
          this.passedArrival = arrival;
          const position = arrival?.position;
          this.reveal.set(position ? [position.lng, position.lat] : null);
        }
      });
    });
    const view = this.document.defaultView;
    view?.addEventListener('resize', measure);
    const observer =
      typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(() => measure());
    effect(() => {
      for (const element of [this.header(), this.safetyElement()]) {
        if (element) {
          observer?.observe(element.nativeElement);
        }
      }
    });
    inject(DestroyRef).onDestroy(() => {
      view?.removeEventListener('resize', measure);
      observer?.disconnect();
    });
  }

  private measureMapHeight(): void {
    const view = this.document.defaultView;
    const map = this.mapElement()?.nativeElement as HTMLElement | undefined;
    const banner = this.safetyElement()?.nativeElement as HTMLElement | undefined;
    if (!view || !map || !banner?.querySelector('[data-testid="safety-alerts"]')) {
      this.mapHeight.set(null);
      return;
    }
    const top = map.getBoundingClientRect().top + view.scrollY;
    const extra = this.safetyBanner()?.expandedExtra() ?? 0;
    this.mapHeight.set(safetyMapHeight(view.innerHeight, top, extra));
  }

  /**
   * « Voir sur la carte » d'une alerte de sécurité : la carte est centrée, puis amenée à l'écran si
   * le bandeau de plus de trois lignes l'a poussée sous le pli. Le focus ne bouge pas.
   */
  protected locateSafetyAlert(alert: Alert): void {
    this.locateAlert(alert);
    const map = this.mapElement()?.nativeElement as HTMLElement | undefined;
    map?.scrollIntoView?.({ block: 'nearest' });
  }

  /**
   * Abonnement aux positions poussées de `/topic/fleet/positions` (messages et suivi des sessions),
   * sans effet s'il est déjà ouvert. Ouvert à la création de la page, et de nouveau quand une
   * lecture réussit après un refus d'accès (`read`).
   */
  private openLive(): void {
    if (this.liveSubscriptions) {
      return;
    }
    const subscriptions = new Subscription();
    // Abonnement ouvert (première connexion, reconnexion) : liste relue et fusionnée, après
    // l'abonnement pour ne rien manquer entre les deux (section 5).
    subscriptions.add(
      this.realtime.connectedTo(FLEET_POSITIONS_TOPIC).subscribe(() => {
        this.resyncDue = true;
        this.resync();
      }),
    );
    subscriptions.add(
      this.realtime.watch(FLEET_POSITIONS_TOPIC).subscribe((message) => {
        const update = positionFromFleetMessage(message);
        if (!update) {
          return;
        }
        if (update.availability === 'OFF_DUTY') {
          // Jamais publié (section 3.1) : rien n'est affiché ni gardé, l'état est relu par REST.
          this.resyncDue = true;
          this.resync();
          return;
        }
        // Plus ancien ou identique à la dernière position reçue pour ce véhicule : ignoré.
        if (this.known.accept(update)) {
          this.received.set(
            update.vehicleId,
            newerUpdate(this.received.get(update.vehicleId), update),
          );
          this.applyReceived();
        }
      }),
    );
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou destruction de la page : désabonnement, dernières positions
   * connues et positions en attente vidées. Plus aucun message ne parvient à la page et aucune
   * session ouverte ne relance de requête ; `read` rouvre l'abonnement quand une lecture réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.known.clear();
    this.received.clear();
  }

  ngOnInit(): void {
    this.load();
    this.alerts.load();
    this.loadZones();
  }

  /**
   * Lecture de tous les véhicules par l'opérateur (ouverture de la page, « Réessayer ») : liste
   * effacée pendant la lecture, résultat annoncé à la fin. Une relecture automatique en cours est
   * abandonnée.
   */
  protected load(): void {
    this.silentRequest = false;
    // Lecture complète, commencée maintenant : elle tient lieu de resynchronisation.
    this.resyncAfterRead = false;
    this.autoFailed.set(false);
    this.announce({ key: 'liveFleet.loading' });
    this.fleet.set(INITIAL);
    this.request?.unsubscribe();
    this.request = this.trackingApi.listAllLatestVehiclePositions().subscribe({
      next: (items) => {
        this.verified();
        this.read(items);
        this.announce(this.summary(items.length));
        this.readDone();
      },
      error: (failure: unknown) => {
        this.fail(toApiError(failure));
        this.readDone();
      },
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected openCreate(): void {
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(true);
  }

  /**
   * Fermeture refusée pendant la création. Le volet rend le focus au bouton, sauf après un envoi
   * d'issue inconnue : renvoi vers « Courses », sans rien envoyer.
   */
  protected closeCreate(): void {
    if (this.savingRide()) {
      return;
    }
    this.creating.set(false);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      void this.router.navigate(['/courses']);
    }
  }

  /** Course créée : volet fermé et renvoi vers « Courses », sans rien de la course dans l'URL. */
  protected rideCreated(): void {
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(false);
    this.createdRide.leave();
    // Renvoi refusé ou en échec : « Courses » n'est pas affiché, le message n'est plus dû (il
    // serait périmé à une ouverture ultérieure).
    void this.router.navigate(['/courses']).then(
      (arrived) => {
        if (!arrived) {
          this.createdRide.take();
        }
      },
      (error: unknown) => {
        this.createdRide.take();
        this.errorHandler.handleError(error);
      },
    );
  }

  /**
   * Refus d'accès (401 ou 403) d'une requête du volet, comme sur « Courses » : volet fermé, saisie
   * abandonnée, données de la page effacées et erreur affichée. Une relecture en cours est
   * abandonnée : sa réponse ne les réafficherait pas.
   */
  protected accessRefused(error: ApiError): void {
    this.silentRequest = false;
    this.resyncAfterRead = false;
    this.request?.unsubscribe();
    this.fail(error);
  }

  /** Ligne de la liste choisie : la carte se centre sur le véhicule, s'il a une position. */
  protected select(item: VehicleLiveStatus): void {
    const position = item.lastPosition?.point;
    if (!position) {
      return;
    }
    this.chosenAlertId.set(null);
    this.selectedId.set(item.vehicle.id);
    this.map()?.centerOn([position.lng, position.lat]);
  }

  /** Alerte choisie dans le panneau : la carte se centre sur sa dernière position connue. */
  protected locateAlert(alert: Alert): void {
    const position = alert.position;
    if (!position) {
      return;
    }
    this.selectedId.set(null);
    this.chosenAlertId.set(alert.id);
    this.map()?.centerOn([position.lng, position.lat]);
  }

  /** Repère choisi sur la carte : la ligne du véhicule est mise en avant, sans déplacer le focus. */
  protected vehicleClicked(vehicleId: string): void {
    this.chosenAlertId.set(null);
    this.selectedId.set(vehicleId);
  }

  protected positionTime(item: VehicleLiveStatus): string {
    return formatPositionTime(item.lastPosition?.recordedAt, this.now());
  }

  protected positionAge(item: VehicleLiveStatus) {
    return positionAge(item.lastPosition?.recordedAt, this.now());
  }

  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'liveFleet.readAtNone';
    }
    return count === 1 ? 'liveFleet.readAtOne' : 'liveFleet.readAtMany';
  }

  protected readAtText(): string {
    return formatPositionTime(this.readAt()?.toISOString(), this.now());
  }

  /**
   * Tour du minuteur : l'ancienneté des positions avance ; puis les alertes et les véhicules sont
   * relus en repli, sans effacer les listes, sauf si l'onglet est masqué. Chaque liste est
   * passée si sa lecture est en cours (y compris la relecture précédente encore sans réponse :
   * jamais deux requêtes à la fois) ou si son accès a été refusé (l'opérateur se reconnecte ou
   * change de page). En direct, les véhicules ne sont relus que si une resynchronisation est due
   * (relecture de reconnexion en échec, message à relire), si la liste est en échec, ou pour la
   * relecture de contrôle (`LIVE_FLEET_LIVE_CHECK_SECONDS`).
   */
  private tick(): void {
    this.now.set(new Date());
    if (this.document.visibilityState === 'hidden') {
      return;
    }
    this.alerts.poll();
    this.heldActions.poll();
    const current = this.fleet();
    const busy = current.kind === 'loading' || this.silentRequest || isAccessRefusal(current.error);
    if (busy) {
      return;
    }
    if (this.live() && current.kind === 'loaded' && !this.resyncDue && !this.checkDue()) {
      return;
    }
    this.silentRefresh();
  }

  /** Relecture de contrôle due en direct : dernière lecture réussie trop ancienne. */
  private checkDue(): boolean {
    const at = this.readAt();
    return at === null || Date.now() - at.getTime() >= LIVE_FLEET_LIVE_CHECK_SECONDS * 1000;
  }

  /** Lecture en cours : chargement par l'opérateur, relecture ou resynchronisation. */
  private reading(): boolean {
    return this.fleet().kind === 'loading' || this.silentRequest;
  }

  /**
   * Resynchronisation (section 5 de `websocket.md`) : liste relue et fusionnée, sans l'effacer.
   * Lecture en cours (commencée avant l'abonnement ou le message) : à sa réponse. Liste en échec
   * ou refusée : rien ; « Réessayer » ou le minuteur relira.
   */
  private resync(): void {
    if (this.reading()) {
      this.resyncAfterRead = true;
      return;
    }
    if (this.fleet().kind === 'loaded') {
      this.silentRefresh();
    }
  }

  /**
   * Lecture réussie : la resynchronisation n'est plus due, sauf si un abonnement s'est ouvert ou un
   * message a demandé une relecture pendant la lecture (`resyncAfterRead`).
   */
  private verified(): void {
    if (!this.resyncAfterRead) {
      this.resyncDue = false;
    }
  }

  /** Fin d'une lecture : positions reçues pendant la lecture appliquées, puis relecture demandée. */
  private readDone(): void {
    this.applyReceived();
    if (this.resyncAfterRead && !this.reading()) {
      this.resyncAfterRead = false;
      this.resync();
    }
  }

  /**
   * Positions reçues appliquées à la liste affichée (`applyPushedPosition`). Liste affichée, elles
   * s'appliquent aussitôt, même pendant une relecture en arrière-plan (contrôle, resynchronisation) :
   * une requête REST lente ne fige pas la carte (L1-TRK-01). Leur copie dans `known` est fusionnée
   * avec la réponse (`read`), qui ne fait donc pas reculer le repère ; un message à relire
   * (véhicule inconnu, autre chauffeur) demande une relecture après la lecture en cours
   * (`resyncAfterRead`), jamais en parallèle. Sans liste affichée (premier chargement, « Réessayer »,
   * relecture après un échec), elles attendent la réponse ; liste en échec sans lecture, elles sont
   * abandonnées (la lecture suivante rend les positions enregistrées par le cœur). Un déplacement
   * n'est pas annoncé ; un changement d'état l'est, comme après une relecture.
   */
  private applyReceived(): void {
    if (this.received.size === 0) {
      return;
    }
    const state = this.fleet();
    if (state.kind !== 'loaded') {
      if (!this.reading()) {
        this.received.clear();
      }
      return;
    }
    const pending = Array.from(this.received.values());
    this.received.clear();
    let items = state.items;
    let resync = false;
    for (const update of pending) {
      const outcome = applyPushedPosition(items, update);
      items = outcome.items;
      resync ||= outcome.resync;
    }
    if (items !== state.items) {
      const changes = this.changes(state.items, items);
      // Ancienneté recalculée à la réception, sans attendre le tour du minuteur.
      this.now.set(new Date());
      this.fleet.set({ ...state, items });
      if (changes.length > 0) {
        this.announce({
          key: 'liveFleet.announce.changed',
          params: { changes: changes.join(' ; ') },
        });
      }
    }
    if (resync) {
      this.resyncDue = true;
      this.resync();
    }
  }

  private silentRefresh(): void {
    const before = this.fleet();
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.trackingApi.listAllLatestVehiclePositions().subscribe({
      next: (items) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        this.verified();
        const recovered = this.autoFailed();
        this.autoFailed.set(false);
        // Liste affichée au moment de la réponse : des messages ont pu la changer depuis le départ.
        const shown = this.fleet();
        this.read(items);
        const after = this.fleet().items;
        if (before.kind !== 'loaded') {
          // Relecture réussie après un échec du chargement : la liste apparaît, résultat annoncé.
          this.announce(this.summary(after.length));
          this.readDone();
          return;
        }
        const changes = this.changes(shown.items, after);
        if (changes.length > 0) {
          this.announce({
            key: 'liveFleet.announce.changed',
            params: { changes: changes.join(' ; ') },
          });
        } else if (recovered) {
          this.announce({ key: 'liveFleet.announce.recovered' });
        }
        this.readDone();
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          // Rôle retiré ou session close pendant que la page est ouverte : les données déjà lues ne
          // restent pas à l'écran (#175).
          this.fail(error);
          this.readDone();
          return;
        }
        // La liste affichée reste. Le premier échec après une lecture réussie est annoncé une fois,
        // sans alerte ; un échec répété ne réannonce rien.
        if (this.fleet().kind === 'loaded' && !this.autoFailed()) {
          this.autoFailed.set(true);
          this.announce({ key: 'liveFleet.autoFailed' });
        }
        this.readDone();
      },
    });
  }

  /**
   * Lecture réussie : liste remplacée, rapprochée des positions poussées plus récentes que la
   * réponse (jamais de repère qui recule), choix gardé si le véhicule est toujours là.
   */
  private read(response: readonly VehicleLiveStatus[]): void {
    this.known.keepOnly(new Set(response.map((item) => item.vehicle.id)));
    const { items, incomplete } = reconcileFleet(response, this.known.values());
    if (incomplete) {
      // Position poussée d'un autre chauffeur, plus récente que la réponse : relue au tour suivant.
      this.resyncDue = true;
    }
    const at = new Date();
    this.readAt.set(at);
    this.now.set(at);
    this.fleet.set({ kind: 'loaded', items, error: null });
    // Lecture réussie : le direct, fermé par un refus d'accès, est rouvert (une seule fois).
    this.openLive();
    const selected = this.selectedId();
    if (selected && !items.some((item) => item.vehicle.id === selected && item.lastPosition)) {
      this.selectedId.set(null);
    }
  }

  /**
   * Échec affiché en erreur : liste et choix effacés, et direct fermé si l'accès est refusé (401,
   * 403, #463). Le message d'erreur (`role="alert"`) s'annonce
   * de lui-même : la zone d'annonce est vidée, pour une seule annonce par échec.
   */
  private fail(error: ApiError): void {
    this.autoFailed.set(false);
    this.selectedId.set(null);
    this.fleet.set({ kind: 'error', items: [], error });
    this.announce(null);
    if (isAccessRefusal(error)) {
      // Saisie du client abandonnée, jamais envoyée après un refus.
      this.creating.set(false);
      this.savingRide.set(false);
      this.outcomeUnknown = false;
      // Plus aucune position ne doit être reçue ni gardée, ni aucune requête relancée par le direct.
      this.closeLive();
    }
  }

  private loadZones(): void {
    this.zonesRequest = this.zoneApi.listAllZones().subscribe({
      next: (zones) => this.zones.set(zones.filter((zone) => zone.type === 'SERVICE')),
      error: () => this.zonesFailed.set(true),
    });
  }

  private announce(notice: Notice | null): void {
    this.announcement.set(notice);
  }

  private summary(count: number): Notice {
    return { key: this.readAtKey(count), params: { count: String(count), at: this.readAtText() } };
  }

  /**
   * Changements à annoncer après une relecture : état d'un véhicule, véhicules ajoutés ou retirés.
   * Les déplacements ne sont pas annoncés, ni la tablette silencieuse, annoncée par son panneau.
   */
  private changes(
    before: readonly VehicleLiveStatus[],
    after: readonly VehicleLiveStatus[],
  ): string[] {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const previous = new Map(before.map((item) => [item.vehicle.id, item]));
    const changes: string[] = [];
    for (const item of after) {
      const old = previous.get(item.vehicle.id);
      if (!old) {
        continue;
      }
      const plate = item.vehicle.plateNumber;
      if (markerState(old.availability) !== markerState(item.availability)) {
        const state = t(`liveFleet.announce.state.${markerState(item.availability)}`);
        changes.push(t('liveFleet.announce.vehicle', { plate, change: state }));
      }
    }
    const sameSet =
      before.length === after.length && after.every((item) => previous.has(item.vehicle.id));
    if (!sameSet) {
      const key =
        after.length === 0
          ? 'liveFleet.announce.countNone'
          : after.length === 1
            ? 'liveFleet.announce.countOne'
            : 'liveFleet.announce.countMany';
      changes.push(t(key, { count: String(after.length) }));
    }
    return changes;
  }

  private marker(item: VehicleLiveStatus, now: Date): FleetMapMarker {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const point = item.lastPosition?.point ?? { lat: 0, lng: 0 };
    const state = markerState(item.availability);
    const stateText = t(availabilityKey(item.availability));
    return {
      id: item.vehicle.id,
      position: [point.lng, point.lat],
      fleetNumber: item.vehicle.fleetNumber || null,
      plateNumber: item.vehicle.plateNumber,
      state,
      stateText,
      silentText: item.silent ? t('liveFleet.silent') : null,
      dimmed: state === 'OFF_DUTY' || item.silent,
      title: t('liveFleet.map.markerTitle', {
        plate: item.vehicle.plateNumber,
        state: stateText,
        at: formatPositionTime(item.lastPosition?.recordedAt, now),
      }),
    };
  }

  private alertMarker(alert: Alert, now: Date): AlertMapMarker {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const point = alert.position ?? { lat: 0, lng: 0 };
    const plate = alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const at = formatPositionTime(alert.positionRecordedAt, now);
    if (alert.type === 'SAFETY') {
      return {
        id: alert.id,
        kind: 'safety',
        position: [point.lng, point.lat],
        label: t('liveFleet.safety.map.label'),
        title: at
          ? t('liveFleet.safety.map.title', { plate, at })
          : t('liveFleet.safety.map.titleNoTime', { plate }),
      };
    }
    if (alert.type === 'OUT_OF_ZONE') {
      return {
        id: alert.id,
        kind: 'zone',
        position: [point.lng, point.lat],
        label: t('liveFleet.zone.map.label'),
        title: at
          ? t('liveFleet.zone.map.title', { plate, at })
          : t('liveFleet.zone.map.titleNoTime', { plate }),
      };
    }
    return {
      id: alert.id,
      position: [point.lng, point.lat],
      label: t('liveFleet.alerts.map.label'),
      title: at
        ? t('liveFleet.alerts.map.title', { plate, at })
        : t('liveFleet.alerts.map.titleNoTime', { plate }),
    };
  }
}
