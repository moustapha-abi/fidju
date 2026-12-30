import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, Subscription } from 'rxjs';

import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { RideApi, RideListQuery } from '../../api/ride-api.service';
import { isCancellable, Ride, RIDE_STATUSES, RideStatus } from '../../api/ride.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { FLEET_RIDES_TOPIC, RealtimeService } from '../../realtime/realtime.service';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { LiveMessage } from '../../shared/live-message';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { CreatedRideHandoff } from './created-ride-handoff';
import { RefundAlertRide, RefundAlerts } from './refund-alerts/refund-alerts';
import { CancelRideForm } from './cancel-ride/cancel-ride-form';
import { NewRideForm } from './new-ride/new-ride-form';
import { RideDetail } from './ride-detail/ride-detail';
import { RidesTabs } from './rides-tabs';
import {
  applyPushedRide,
  KnownRides,
  mergeFirstPage,
  newerRide,
  oldestCreatedAt,
  rideFromFleetMessage,
} from './ride-feed';
import {
  exactXof,
  formatPhoneNumber,
  REFUND_OUTCOME_ROLES,
  rideDriverName,
  rideOriginKey,
  isRideAnonymized,
  ridePlaceLabel,
  rideStatusKey,
} from './ride-format';
import { BackHome } from '../../shared/back-home';

/** Rôles du back-office dans le contrat (`x-roles`) de `listRides` : sans ADMIN. */
export const RIDE_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'];

/** Rôles du contrat (`x-roles`) de `createOperatorRide` : l'opérateur seul. */
export const RIDE_CREATE_ROLES: readonly BackofficeRole[] = ['OPERATOR'];

/** Rôles du back-office dans le contrat (`x-roles`) de `cancelRide` : l'opérateur seul. */
export const RIDE_CANCEL_ROLES: readonly BackofficeRole[] = ['OPERATOR'];

/** Taille d'une page de courses (`limit`, de 1 à 100 dans le contrat). */
export const RIDE_PAGE_SIZE = 20;

/**
 * Relecture automatique de la première page, en secondes (décision du product owner titulaire du
 * 2 novembre 2026, L1-RID-04) : même rythme que « Demandes sans chauffeur », en attendant la
 * diffusion des courses par WebSocket (`/topic/fleet/rides`), dont elle restera le repli.
 */
export const RIDES_REFRESH_SECONDS = 30;

/**
 * Délai de regroupement des annonces de mises à jour poussées, en millisecondes : plusieurs
 * courses ajoutées ou retirées de suite donnent une seule annonce, avec le nombre final.
 */
export const RIDES_PUSH_ANNOUNCE_MS = 2_000;

/** Filtres appliqués : paramètres de `listRides` sans curseur ni taille de page. */
type RideFilters = Pick<RideListQuery, 'status'>;

interface RidesState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Ride[];
  readonly nextCursor: string | null;
  /** Borne des pages lues (`oldestCreatedAt`) : une course poussée plus ancienne attend « Afficher plus ». */
  readonly pageBound: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
  /**
   * Plus d'une page affichée : la relecture automatique est suspendue, et une resynchronisation
   * revient à la première page.
   */
  readonly extraPages: boolean;
}

const INITIAL_RIDES: RidesState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  pageBound: null,
  error: null,
  retry: 'first',
  loadingMore: false,
  extraPages: false,
};

/** Refus d'accès : la relecture automatique les traite comme une lecture de l'opérateur (#175). */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/** Annonce du bloc : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * « Courses » (L1-RID-03, partie 3) : toutes les courses, de la plus récente à la plus ancienne,
 * avec leur origine (hélée, opérateur, app), filtrées par statut et lues page par page.
 *
 * Mise à jour (L1-RID-04, décision du 2 novembre 2026) : bouton « Actualiser » et relecture
 * automatique de la première page, avec les filtres appliqués, toutes les `RIDES_REFRESH_SECONDS`
 * secondes, comme « Demandes sans chauffeur ». Elle est suspendue pendant qu'un volet est ouvert,
 * qu'une lecture est en cours, que plusieurs pages sont affichées ou que l'onglet est masqué. Une
 * relecture automatique n'efface pas la liste pendant la lecture, ne touche ni au filtre en cours
 * de saisie ni au focus, et n'est annoncée au lecteur d'écran que si les courses affichées ne sont
 * plus les mêmes (une course apparaît ou sort de la page), même à nombre de courses constant. Le
 * premier échec après une relecture réussie est annoncé une fois, sans alerte.
 *
 * Aucune coordonnée, aucune note du chauffeur (ADR 0033) ; le numéro du client n'est affiché que
 * si le serveur le sert au rôle connecté, et n'est jamais journalisé.
 *
 * L'opérateur crée ici une course pour un client qui appelle (L1-RID-02, partie 3) : volet
 * « Nouvelle course », puis liste relue sans filtre, la nouvelle course en tête.
 *
 * Il annule une course jusqu'à la prise en charge (L1-RID-04, partie 2) : action « Annuler la
 * course » sur les seules lignes annulables, volet de confirmation avec motif obligatoire, puis
 * ligne mise à jour avec la course renvoyée par le serveur, sans relire la liste.
 *
 * Chaque course s'ouvre par sa date dans un volet de détail (L1-RID-04, partie 3 ; décision du
 * 2 novembre 2026), relu par son identifiant (`getRide`), avec le motif d'une course annulée.
 *
 * Mises à jour poussées (L1-RID-04) : abonnement à `/topic/fleet/rides`. Session ouverte, chaque
 * `RIDE_STATUS_CHANGED` est appliqué à la liste par la règle de fusion (`revision`, `ride-feed.ts`)
 * et la relecture toutes les 30 secondes s'arrête ; elle reprend pendant une coupure (repli). Le
 * dernier état connu de chaque course (`KnownRides`) est gardé hors des lignes affichées : un état
 * plus ancien ne fait jamais réapparaître une course sortie du filtre, ni une réponse REST revenir
 * en arrière. À chaque ouverture de session, la première page est relue et fusionnée
 * (resynchronisation) ; avec plusieurs pages affichées, la liste revient à la première page, seule
 * relue, et le retour est annoncé.
 */
@Component({
  selector: 'fj-rides',
  imports: [
    BackHome,
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    NewRideForm,
    CancelRideForm,
    RideDetail,
    RidesTabs,
    RefundAlerts,
  ],
  templateUrl: './rides.html',
  styleUrl: './rides.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Rides implements OnInit {
  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly realtime = inject(RealtimeService);
  private ridesRequest?: Subscription;
  /** Contrôle d'accès du volet ouvert (`probeAccess`), sans effet sur la liste. */
  private accessProbe?: Subscription;
  /** Lecture en cours lancée par le minuteur, pas par l'opérateur. */
  private silentRequest = false;
  /** Courses reçues pendant une lecture, appliquées à sa réponse (la plus récente par course). */
  private readonly received = new Map<string, Ride>();
  /** Dernier état connu de chaque course, affichée ou non (règle de fusion, section 2). */
  private readonly known = new KnownRides();
  /** Liste à relire à la fermeture du volet (message retenu, ou resynchronisation abandonnée). */
  private resyncAfterDrawer = false;
  /** Session ouverte pendant une lecture commencée avant elle : nouvelle lecture à sa réponse. */
  private resyncAfterRead = false;
  /**
   * Resynchronisation due : posée à chaque ouverture de session et à chaque message retenu par un
   * volet ouvert (ajout ou retrait), levée seulement par une lecture réussie de la première page
   * commencée après elle. Tant qu'elle est due, le minuteur la réessaie en direct (une relecture de
   * reconnexion ou de fermeture du volet a pu échouer, et rien n'est rejoué).
   */
  private resyncDue = false;
  private pushAnnounceTimer: ReturnType<typeof setTimeout> | undefined;
  /** Abonnement au direct (messages et sessions) : `undefined` tant qu'il est fermé. */
  private liveSubscriptions: Subscription | undefined;

  /**
   * Relecture automatique suspendue par un refus d'accès (401 ou 403) : la liste est en erreur et
   * le minuteur ne relit plus. Remplace l'indication du mode, qui laisserait croire le contraire.
   */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.rides().error));

  /** Mises à jour poussées actives : la relecture toutes les 30 secondes est arrêtée. */
  protected readonly live = computed(() => this.mode() === 'live');
  /**
   * Mode affiché : connexion en cours (`pending`), en direct (`live`) ou relecture (`fallback`).
   * Celui de `/topic/fleet/rides` : un abonnement refusé à une autre destination de la session
   * (`/topic/fleet/positions`) ne le touche pas.
   */
  protected readonly mode = this.realtime.modeOf(FLEET_RIDES_TOPIC);
  /** Annonce d'un changement de mode (zone `aria-live` polie de l'introduction). */
  protected readonly modeAnnouncement = new LiveMessage<Notice>();
  /** Dernier mode établi, `null` tant que la première connexion n'a pas abouti ni échoué. */
  private settledLive: boolean | null = null;

  protected readonly refreshSeconds = RIDES_REFRESH_SECONDS;

  protected readonly statuses = RIDE_STATUSES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    status: '' as RideStatus | '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus » et « Actualiser ». */
  private applied: RideFilters = {};
  protected readonly filtered = signal(false);

  protected readonly rides = signal<RidesState>(INITIAL_RIDES);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);
  /** Texte annoncé par la zone `aria-live` du bloc (résumé de lecture ou changement). */
  protected readonly announcement = new LiveMessage<Notice>();

  protected readonly canCreate = computed(() => this.auth.hasAnyRole(RIDE_CREATE_ROLES));
  /** Volet « Nouvelle course » ouvert. */
  protected readonly creating = signal(false);
  /** Création en cours : le volet ne peut pas être fermé. */
  protected readonly savingRide = signal(false);
  /**
   * Un envoi du volet ouvert a échoué sans issue connue : la course a pu être créée, la liste est
   * relue à la fermeture du volet.
   */
  protected outcomeUnknown = false;

  protected readonly canCancel = computed(() => this.auth.hasAnyRole(RIDE_CANCEL_ROLES));
  /** Course dont le volet « Annuler la course » est ouvert. */
  protected readonly cancelling = signal<Ride | null>(null);
  /** Course relue par son identifiant après un refus `RIDE_NOT_CANCELLABLE` (`getRide`). */
  protected readonly cancelRefreshed = signal<Ride | null>(null);
  /**
   * Course montrée dans le volet : d'abord celle relue par son identifiant après un refus
   * `RIDE_NOT_CANCELLABLE` (à jour, quels que soient les filtres et la pagination), puis celle de
   * la liste si elle y est, sinon celle de l'ouverture du volet.
   */
  protected readonly cancelView = computed(() => {
    const target = this.cancelling();
    if (!target) {
      return null;
    }
    const refreshed = this.cancelRefreshed();
    if (refreshed?.id === target.id) {
      return refreshed;
    }
    return this.rides().items.find((item) => item.id === target.id) ?? target;
  });
  /** Annulation en cours : le volet ne peut pas être fermé. */
  protected readonly savingCancel = signal(false);
  /** Un envoi d'annulation a échoué sans issue connue : liste relue à la fermeture du volet. */
  protected cancelOutcomeUnknown = false;

  /** Course dont le volet de détail est ouvert (lu par OPERATOR, FLEET_MANAGER et SUPPORT). */
  protected readonly detailing = signal<RefundAlertRide | null>(null);
  /** Bandeau des remboursements à vérifier : support seul. */
  protected readonly seesRefundAlerts = computed(() => this.auth.hasAnyRole(REFUND_OUTCOME_ROLES));
  private readonly refundAlerts = viewChild(RefundAlerts);
  /** Envoi d'un remboursement depuis le volet de détail, et son annonce de fin (L1-PAY-03). */
  protected readonly savingRefund = signal(false);
  protected readonly refundOutcomeKey = signal<string | null>(null);

  /** Dernière création ou annulation réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<string | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly statusKey = rideStatusKey;
  protected readonly originKey = rideOriginKey;
  protected readonly phone = formatPhoneNumber;
  protected readonly xof = exactXof;
  protected readonly driverName = rideDriverName;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;

  constructor() {
    const timer = setInterval(() => this.tick(), RIDES_REFRESH_SECONDS * 1000);
    this.openLive();
    // Course créée depuis « Flotte en direct » : message écrit après le premier rendu, dans la zone
    // annoncée déjà présente.
    if (inject(CreatedRideHandoff).take()) {
      afterNextRender(() => this.notice.set('rides.notice.created'));
    }
    // Changement de mode annoncé une fois, sans annoncer le premier mode établi à l'ouverture de
    // la page (il est déjà dans l'introduction).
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
              ? { key: 'rides.mode.announceLive' }
              : {
                  key: 'rides.mode.announceFallback',
                  params: { seconds: String(RIDES_REFRESH_SECONDS) },
                },
          );
        }
      });
    });
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      clearTimeout(this.pushAnnounceTimer);
      this.closeLive();
      this.announcement.cancel();
      this.modeAnnouncement.cancel();
      this.ridesRequest?.unsubscribe();
      this.accessProbe?.unsubscribe();
      // Mémoire de la page vidée (`closeLive`) : ni dernier état connu, ni message en attente ne lui
      // survivent.
    });
  }

  /**
   * Abonnement aux mises à jour poussées de `/topic/fleet/rides` (messages et suivi des sessions),
   * sans effet s'il est déjà ouvert. Ouvert à la création de la page, et de nouveau quand une
   * lecture complète réussit après un refus d'accès (`firstPageRead`).
   */
  private openLive(): void {
    if (this.liveSubscriptions) {
      return;
    }
    const subscriptions = new Subscription();
    subscriptions.add(
      this.realtime.connectedTo(FLEET_RIDES_TOPIC).subscribe(() => {
        this.resyncDue = true;
        this.resync();
      }),
    );
    subscriptions.add(
      this.realtime.watch(FLEET_RIDES_TOPIC).subscribe((message) => {
        const ride = rideFromFleetMessage(message);
        // Plus ancien ou identique au dernier état connu, même d'une course qui n'est plus affichée.
        if (ride && this.known.accept(ride)) {
          this.received.set(ride.id, newerRide(this.received.get(ride.id), ride));
          this.applyReceived();
        }
      }),
    );
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou destruction de la page : désabonnement, dernier état connu et
   * messages en attente vidés. Plus aucun message ne parvient à la page, et aucune course (nom et
   * numéro du client) ne peut s'y ajouter ; `firstPageRead` rouvre l'abonnement quand une lecture
   * complète réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.known.clear();
    this.received.clear();
  }

  ngOnInit(): void {
    this.loadRides();
  }

  /**
   * Première page avec les filtres appliqués (aussi « Actualiser » et « Réessayer ») : liste
   * effacée pendant la lecture, et résumé annoncé à la fin. Toute requête encore en cours
   * (« Afficher plus » ou relecture automatique compris) est abandonnée : ses lignes ne rejoignent
   * jamais la nouvelle liste.
   */
  protected loadRides(): void {
    this.silentRequest = false;
    // Lecture complète, commencée maintenant : elle tient lieu de resynchronisation.
    this.resyncAfterRead = false;
    if (!this.drawerOpen()) {
      this.resyncAfterDrawer = false;
    }
    this.autoFailed.set(false);
    this.announce({ key: 'rides.loading' });
    // Lignes affichées avant la lecture : état complet repris si la réponse est plus ancienne.
    const shown = this.rides().items;
    this.rides.set({ ...INITIAL_RIDES });
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = this.rideApi
      .listRides({ ...this.applied, limit: RIDE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          // Vérifiée d'abord : une page incomplète rend la resynchronisation de nouveau due.
          this.firstPageVerified();
          const items = this.reconcile(page.items, shown);
          this.firstPageRead(items, page.nextCursor, oldestCreatedAt(page.items));
          this.announce(this.summary(items.length));
          this.readDone();
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            this.accessRefused(error);
            return;
          }
          this.rides.set({ ...INITIAL_RIDES, kind: 'error', error });
          this.announce(null);
          this.readDone();
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.rides();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.silentRequest = false;
    this.rides.set({ ...state, error: null, loadingMore: true });
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = this.rideApi
      .listRides({ ...this.applied, cursor, limit: RIDE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.rides();
          this.rides.set({
            ...latest,
            items: [...latest.items, ...this.reconcile(page.items, latest.items)],
            nextCursor: page.nextCursor,
            pageBound: oldestCreatedAt(page.items, latest.pageBound),
            loadingMore: false,
            extraPages: true,
          });
          // La note visible « relecture suspendue » n'est pas une zone annoncée : la suspension est
          // annoncée ici, en une seule annonce avec le chargement de la page suivante, la première
          // fois seulement (les pages suivantes ne la répètent pas). En mises à jour poussées, rien
          // n'est suspendu : rien à annoncer.
          if (!latest.extraPages && !this.live()) {
            this.announce({ key: 'rides.announce.morePaused' });
          }
          this.readDone();
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            // Refus 401 ou 403 de la page suivante : comme tout refus d'accès, la liste et les
            // données du client sont effacées et le direct est fermé.
            this.accessRefused(error);
            return;
          }
          this.rides.set({
            ...this.rides(),
            error,
            retry: 'more',
            loadingMore: false,
          });
          this.readDone();
        },
      });
  }

  protected retryRides(): void {
    if (this.rides().retry === 'more') {
      this.loadMore();
    } else {
      this.loadRides();
    }
  }

  protected applyFilters(): void {
    const { status } = this.filters.getRawValue();
    this.applied = status ? { status: [status] } : {};
    this.filtered.set(Object.keys(this.applied).length > 0);
    this.loadRides();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadRides();
  }

  protected openCreate(): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(true);
  }

  /** Fermeture refusée pendant la création ; après un échec d'issue inconnue, liste relue. */
  protected closeCreate(): void {
    if (this.savingRide()) {
      return;
    }
    this.stopProbe();
    this.creating.set(false);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      this.loadRides();
    }
    this.drawerClosed();
  }

  /**
   * Course créée : volet fermé, filtre effacé (la course est `DEMANDEE` ou déjà `RECHERCHE`) et
   * liste relue, la nouvelle course en tête. Le numéro du client n'est pas repris dans l'annonce.
   */
  protected rideCreated(): void {
    this.stopProbe();
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(false);
    this.notice.set('rides.notice.created');
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadRides();
  }

  /** Action « Annuler la course » : opérateur, et course encore avant la prise en charge. */
  protected canCancelRide(item: Ride): boolean {
    return this.canCancel() && isCancellable(item.status);
  }

  protected openCancel(item: Ride): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelRefreshed.set(null);
    this.cancelling.set(item);
  }

  /** Fermeture refusée pendant l'envoi ; après un échec d'issue inconnue, liste relue. */
  protected closeCancel(): void {
    const target = this.cancelling();
    if (this.savingCancel() || !target) {
      return;
    }
    this.stopProbe();
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    if (this.cancelOutcomeUnknown) {
      this.cancelOutcomeUnknown = false;
      this.loadRides();
    }
    this.drawerClosed();
    this.restoreFocus(target.id);
  }

  /**
   * Course annulée : sa ligne prend la course renvoyée par le serveur (statut « Annulée »), sans
   * relire la liste ; le volet se ferme et la page annonce l'annulation. Le motif n'est pas repris.
   */
  protected rideCancelled(updated: Ride): void {
    const target = this.cancelling();
    this.stopProbe();
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    const state = this.rides();
    // Un état plus récent reçu entre-temps (`revision` supérieure) n'est pas remplacé : la ligne
    // l'a déjà, ou le prendra du message en attente.
    if (this.known.remember(updated)) {
      this.rides.set({
        ...state,
        items: state.items.map((item) =>
          item.id === updated.id && item.revision <= updated.revision ? updated : item,
        ),
      });
    }
    this.notice.set('rides.notice.cancelled');
    this.drawerClosed();
    this.restoreFocus(target?.id ?? updated.id);
  }

  /** Volet de détail : la course est relue par son identifiant à l'ouverture. */
  protected openDetail(item: RefundAlertRide): void {
    this.savingRefund.set(false);
    this.refundOutcomeKey.set(null);
    this.dropSilentRefresh();
    this.notice.set(null);
    this.detailing.set(item);
  }

  protected closeDetail(): void {
    const target = this.detailing();
    if (!target) {
      return;
    }
    this.stopProbe();
    this.detailing.set(null);
    this.drawerClosed();
    // Une issue notée dans le volet a pu fermer une alerte, même sans direct.
    this.refundAlerts()?.reload();
    this.restoreFocus(target.id, 'rideDetail');
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (course
   * annulée, liste relue), le focus va à l'action préférée de la ligne (annulation, ou date qui
   * ouvre le détail), à la ligne de la course, ou à défaut à « Actualiser ».
   */
  private restoreFocus(
    rideId: string,
    preferred: 'cancelRide' | 'rideDetail' = 'cancelRide',
  ): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const attribute = preferred === 'cancelRide' ? 'data-cancel-ride' : 'data-ride-detail';
        const target =
          Array.from(root.querySelectorAll<HTMLElement>(`[${attribute}]`)).find(
            (item) => item.dataset[preferred] === rideId,
          ) ??
          Array.from(root.querySelectorAll<HTMLElement>('[data-ride-row]')).find(
            (item) => item.dataset['rideRow'] === rideId,
          ) ??
          root.querySelector<HTMLElement>('[data-testid="rides-refresh"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Résumé de lecture : aucune, une ou plusieurs courses affichées. */
  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'rides.readAtNone';
    }
    return count === 1 ? 'rides.readAtOne' : 'rides.readAtMany';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /**
   * Tour du minuteur : la première page est relue sans effacer la liste si rien ne s'y oppose
   * (volet ouvert, lecture en cours, y compris une relecture automatique précédente encore sans
   * réponse, plusieurs pages, onglet masqué). En mises à jour poussées, pas de relecture
   * périodique : seule une resynchronisation encore due (relecture de reconnexion ou de fermeture
   * du volet en échec) est réessayée, avec les mêmes suspensions sauf « plusieurs pages » (elle
   * ramène à la première page).
   */
  private tick(): void {
    // Volet ouvert : la liste n'est pas relue derrière lui, mais l'accès est contrôlé à la même
    // cadence, pour qu'un refus ne reste pas invisible.
    if (this.drawerOpen()) {
      this.probeAccess();
      return;
    }
    if (this.live()) {
      const blocked =
        this.rides().kind !== 'loaded' ||
        this.reading() ||
        this.drawerOpen() ||
        this.document.visibilityState === 'hidden';
      if (this.resyncDue && !blocked) {
        this.silentRefresh();
      }
      return;
    }
    const current = this.rides();
    const busy =
      current.kind === 'loading' ||
      isAccessRefusal(current.error) ||
      this.silentRequest ||
      current.loadingMore ||
      current.extraPages ||
      this.document.visibilityState === 'hidden';
    if (busy) {
      return;
    }
    this.silentRefresh();
  }

  /**
   * Contrôle d'accès pendant qu'un volet est ouvert (détail, « Nouvelle course » ou « Annuler la
   * course ») : la course du volet est relue par son identifiant (`getRide`), ou, pour la création,
   * la première ligne de la liste (`listRides`) ; la réponse est écartée :
   * le volet et la liste ne changent pas. Sur un refus 401 ou 403 (rôle retiré, session close),
   * tous les volets sont fermés, leurs données effacées de l'écran, et la liste passe à l'état
   * d'erreur de #335 (`accessRefused`). Toute autre erreur est ignorée : le volet garde ses
   * données, le tour suivant réessaie.
   *
   * Limite : `getRide` et `listRides` admettent plus de rôles (OPERATOR, FLEET_MANAGER, SUPPORT)
   * que `createOperatorRide` et `cancelRide` (OPERATOR seul). Un compte passé d'OPERATOR à
   * SUPPORT ou FLEET_MANAGER garde donc le volet ouvert jusqu'à l'envoi, qui reçoit le 403, ferme
   * le volet et efface tout (`denied`). Pas de contrôle pendant un envoi : sa réponse dit déjà si
   * l'accès est refusé (`saved`, `denied`), et le volet ne peut pas être fermé sous lui.
   */
  private probeAccess(): void {
    if (
      this.accessProbe ||
      this.savingRide() ||
      this.savingCancel() ||
      this.document.visibilityState === 'hidden'
    ) {
      return;
    }
    const watched = this.detailing() ?? this.cancelling();
    const probe = new Subscription();
    this.accessProbe = probe;
    const check: Observable<unknown> = watched
      ? this.rideApi.getRide(watched.id)
      : this.rideApi.listRides({ limit: 1 });
    const request = check.subscribe({
      next: () => this.endProbe(probe),
      error: (failure: unknown) => {
        this.endProbe(probe);
        const error = toApiError(failure);
        // Volet fermé ou changé pendant le contrôle : sa réponse ne dit plus rien de l'écran.
        const stillWatched = (this.detailing() ?? this.cancelling()) === watched;
        if (isAccessRefusal(error) && stillWatched && this.drawerOpen()) {
          this.accessRefused(error);
        }
      },
    });
    probe.add(request);
  }

  /**
   * Refus d'accès (401 ou 403) venu d'un contrôle, d'un envoi ou d'une requête d'un volet : tous
   * les volets sont fermés (saisie abandonnée, jamais renvoyée), la liste et les données du client
   * effacées, et l'erreur affichée avec « Se reconnecter » (401) ou « Retour à l'accueil » (403).
   */
  protected accessRefused(error: ApiError): void {
    this.stopProbe();
    this.creating.set(false);
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.detailing.set(null);
    this.savingRide.set(false);
    this.savingCancel.set(false);
    this.outcomeUnknown = false;
    this.cancelOutcomeUnknown = false;
    this.notice.set(null);
    this.dropSilentRefresh();
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = undefined;
    this.resyncAfterDrawer = false;
    this.closeLive();
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = undefined;
    this.silentRequest = false;
    this.rides.set({ ...INITIAL_RIDES, kind: 'error', error });
    this.announce(null);
    this.readDone();
  }

  /** Volet fermé : le contrôle d'accès en cours n'a plus d'objet, il est abandonné. */
  private stopProbe(): void {
    this.accessProbe?.unsubscribe();
    this.accessProbe = undefined;
  }

  private endProbe(probe: Subscription): void {
    if (this.accessProbe === probe) {
      this.accessProbe = undefined;
    }
  }

  /**
   * Une relecture automatique lancée avant l'ouverture d'un volet est abandonnée : sa réponse,
   * arrivée après une annulation, remettrait l'ancien statut de la course dans la liste.
   */
  private dropSilentRefresh(): void {
    if (!this.silentRequest) {
      return;
    }
    if (this.live()) {
      // Resynchronisation abandonnée : elle est refaite à la fermeture du volet.
      this.resyncAfterDrawer = true;
    }
    this.silentRequest = false;
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = undefined;
  }

  /**
   * Relecture automatique de la première page, avec les filtres appliqués. Le filtre en cours de
   * saisie n'est pas touché. Si l'élément qui avait le focus disparaît (action d'annulation d'une
   * course qui n'est plus annulable, ligne sortie de la page), le focus va à la ligne de la course,
   * ou à défaut à « Actualiser », au lieu de retomber en haut de la page.
   */
  private silentRefresh(): void {
    const before =
      this.rides().kind === 'loaded' ? this.rides().items.map((item) => item.id) : null;
    this.silentRequest = true;
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = this.rideApi
      .listRides({ ...this.applied, limit: RIDE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          if (!this.silentRequest) {
            return;
          }
          this.silentRequest = false;
          this.autoFailed.set(false);
          this.firstPageVerified();
          const focused = this.focusedRideId();
          const shown = this.rides();
          // Plusieurs pages (resynchronisation seulement : le minuteur ne relit pas dans ce cas) :
          // les pages suivantes n'ont pas été relues, et des courses ont pu y changer pendant la
          // coupure sans qu'aucun message ne soit rejoué. La liste revient à la première page,
          // seule relue ; « Afficher plus » relit les suivantes.
          const backToFirstPage = shown.extraPages;
          const items = mergeFirstPage(shown.items, this.reconcile(page.items, shown.items));
          this.firstPageRead(items, page.nextCursor, oldestCreatedAt(page.items));
          if (backToFirstPage) {
            this.announce(this.backToFirstPage(items.length));
          } else if (!sameRides(before, items)) {
            this.announce(this.changed(items.length));
          }
          if (focused !== null) {
            this.restoreFocus(focused);
          }
          this.readDone();
        },
        error: (failure: unknown) => {
          this.silentRequest = false;
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            // Rôle retiré ou session close pendant que la page est ouverte : comme une lecture de
            // l'opérateur en échec, la liste est effacée, l'erreur affichée (#175) et le direct fermé.
            this.accessRefused(error);
            return;
          }
          // La liste affichée reste. Le premier échec après une relecture réussie est annoncé une
          // fois, sans alerte ; un échec répété ne réannonce rien.
          if (this.rides().kind === 'loaded' && !this.autoFailed()) {
            this.autoFailed.set(true);
            this.announce({ key: 'rides.autoFailed' });
          }
          this.readDone();
        },
      });
  }

  /**
   * Première page relue avec succès : la resynchronisation n'est plus due, sauf si une session
   * s'est ouverte pendant la lecture (`resyncAfterRead`) — la nouvelle lecture la lèvera.
   */
  private firstPageVerified(): void {
    if (!this.resyncAfterRead) {
      this.resyncDue = false;
    }
  }

  /**
   * Page REST rapprochée du dernier état connu (`KnownRides.reconcilePage`). Une course plus
   * ancienne que son état connu prend l'état complet d'une ligne affichée (`shown`) ou d'un message
   * en attente ; à défaut, elle est retirée de la page plutôt que d'y paraître périmée, et si son
   * état connu correspond au filtre, la resynchronisation devient due : le minuteur relit la
   * première page au tour suivant, jusqu'à une lecture réussie.
   */
  private reconcile(items: readonly Ride[], shown: readonly Ride[]): Ride[] {
    const page = this.known.reconcilePage(items, this.applied, [
      ...shown,
      ...this.received.values(),
    ]);
    if (page.incomplete) {
      this.resyncDue = true;
    }
    return page.items;
  }

  /** Un volet est ouvert : aucune ligne n'est ajoutée ni retirée derrière lui. */
  private drawerOpen(): boolean {
    return this.creating() || this.cancelling() !== null || this.detailing() !== null;
  }

  /** Lecture en cours : première page, page suivante ou relecture automatique. */
  private reading(): boolean {
    const state = this.rides();
    return state.kind === 'loading' || state.loadingMore || this.silentRequest;
  }

  /**
   * Resynchronisation à l'ouverture d'une session (section 5 de `websocket.md`) : première page
   * relue et fusionnée, sans effacer la liste. Volet ouvert : à sa fermeture. Lecture en cours
   * (commencée avant la session) : à sa réponse. Liste en échec : « Réessayer » la relira.
   */
  private resync(): void {
    if (this.drawerOpen()) {
      this.resyncAfterDrawer = true;
      return;
    }
    if (this.reading()) {
      this.resyncAfterRead = true;
      return;
    }
    if (this.rides().kind === 'loaded') {
      this.silentRefresh();
    }
  }

  /** Fin d'une lecture : courses reçues pendant la lecture appliquées, puis relecture demandée. */
  private readDone(): void {
    this.applyReceived();
    if (this.resyncAfterRead && !this.reading()) {
      this.resyncAfterRead = false;
      this.resync();
    }
  }

  private drawerClosed(): void {
    if (this.resyncAfterDrawer && !this.drawerOpen()) {
      this.resyncAfterDrawer = false;
      this.resync();
    }
  }

  /**
   * Courses reçues appliquées à la liste affichée (`applyPushedRide`). Pendant une lecture, elles
   * attendent sa réponse ; liste en échec, elles sont abandonnées (« Réessayer » relit tout). Une
   * mise à jour de statut n'est pas annoncée ; un ajout ou un retrait l'est, regroupé.
   */
  private applyReceived(): void {
    if (this.received.size === 0 || this.reading()) {
      return;
    }
    const pending = Array.from(this.received.values());
    this.received.clear();
    const state = this.rides();
    if (state.kind !== 'loaded') {
      return;
    }
    const focused = this.focusedRideId();
    let items = state.items;
    let changed = false;
    let rowsChanged = false;
    for (const received of pending) {
      // Une réponse REST arrivée entre-temps a pu apporter un état plus récent : la ligne l'a
      // déjà (lecture de page ou annulation), le message est périmé.
      const known = this.known.get(received.id);
      if (known !== undefined && known.revision > received.revision) {
        continue;
      }
      const outcome = applyPushedRide(items, received, {
        filters: this.applied,
        nextCursor: state.nextCursor,
        pageBound: state.pageBound,
        holdRows: this.drawerOpen(),
      });
      if (outcome.resync) {
        // Relecture à la fermeture du volet, due jusqu'à une lecture réussie : si elle échoue, le
        // minuteur la réessaie en direct, comme une resynchronisation de reconnexion.
        this.resyncAfterDrawer = true;
        this.resyncDue = true;
      }
      if (outcome.change !== 'none') {
        items = outcome.items;
        changed = true;
        rowsChanged ||= outcome.change !== 'updated';
      }
    }
    if (!changed) {
      return;
    }
    this.rides.set({ ...state, items });
    if (rowsChanged) {
      this.announcePushed();
    }
    if (focused !== null) {
      this.restoreFocus(focused);
    }
  }

  /** Une seule annonce pour des ajouts ou retraits rapprochés, avec le nombre de courses final. */
  private announcePushed(): void {
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = setTimeout(() => {
      this.pushAnnounceTimer = undefined;
      const count = this.rides().items.length;
      const key =
        count === 0
          ? 'rides.announce.pushedNone'
          : count === 1
            ? 'rides.announce.pushedOne'
            : 'rides.announce.pushedMany';
      this.announce({ key, params: { count: String(count) } });
    }, RIDES_PUSH_ANNOUNCE_MS);
  }

  /**
   * Zone d'annonce du bloc : vidée, puis remplie après un court délai, pour qu'un message
   * identique au précédent soit annoncé de nouveau (`LiveMessage`).
   */
  private announce(notice: Notice | null): void {
    this.announcement.set(notice);
  }

  private firstPageRead(
    items: readonly Ride[],
    nextCursor: string | null,
    pageBound: string | null,
  ): void {
    this.readAt.set(new Date());
    this.rides.set({ ...INITIAL_RIDES, kind: 'loaded', items, nextCursor, pageBound });
    // Lecture complète réussie : le direct, fermé par un refus d'accès, est rouvert (une seule fois).
    this.openLive();
  }

  /**
   * Course de la ligne qui a le focus dans le tableau, ou chaîne vide si le focus est ailleurs dans
   * la page ; `null` si le focus est hors de la page.
   */
  private focusedRideId(): string | null {
    const active = this.document.activeElement;
    if (!active || active === this.document.body || !this.host.nativeElement.contains(active)) {
      return null;
    }
    const row = active.closest('tr')?.querySelector<HTMLElement>('[data-ride-row]');
    return row?.dataset['rideRow'] ?? '';
  }

  private summary(count: number): Notice {
    return {
      key: this.readAtKey(count),
      params: { count: String(count), at: formatDakarDateTime(this.readAt()) },
    };
  }

  private backToFirstPage(count: number): Notice {
    const key =
      count === 0
        ? 'rides.announce.firstPageNone'
        : count === 1
          ? 'rides.announce.firstPageOne'
          : 'rides.announce.firstPageMany';
    return { key, params: { count: String(count) } };
  }

  private changed(count: number): Notice {
    const key =
      count === 0
        ? 'rides.announce.changedNone'
        : count === 1
          ? 'rides.announce.changedOne'
          : 'rides.announce.changedMany';
    return { key, params: { count: String(count) } };
  }
}

/** Mêmes courses, dans le même ordre, avant et après une relecture (statuts non comparés). */
function sameRides(before: readonly string[] | null, items: readonly Ride[]): boolean {
  return (
    before !== null &&
    before.length === items.length &&
    before.every((id, index) => items[index].id === id)
  );
}
