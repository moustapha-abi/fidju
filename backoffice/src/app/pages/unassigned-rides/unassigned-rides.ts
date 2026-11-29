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
  Signal,
  signal,
  untracked,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DispatchApi } from '../../api/dispatch-api.service';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { Ride } from '../../api/ride.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { FLEET_RIDES_TOPIC, RealtimeMode, RealtimeService } from '../../realtime/realtime.service';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { LiveMessage } from '../../shared/live-message';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { CancelRideForm } from '../rides/cancel-ride/cancel-ride-form';
import { KnownRides, mergeFirstPage, newerRide, rideFromFleetMessage } from '../rides/ride-feed';
import {
  exactXof,
  formatPhoneNumber,
  rideDriverName,
  rideOriginKey,
  rideStatusKey,
  isRideAnonymized,
  ridePlaceLabel,
} from '../rides/ride-format';
import { AssignRideForm, RideAssigned } from './assign-ride/assign-ride-form';
import {
  applyPushedToQueue,
  AWAITING_OPERATOR_FILTERS,
  isAwaitingOperator,
  newestQueueKey,
  QueueKey,
} from './unassigned-feed';
import { waitingTime } from './waiting-time';
import { BackHome } from '../../shared/back-home';

/**
 * Rôles du contrat (`x-roles`) de `listUnassignedRides` et `assignRideManually` : l'opérateur
 * seul. `cancelRide` est aussi réservé à l'opérateur au back-office.
 */
export const UNASSIGNED_RIDE_ROLES: readonly BackofficeRole[] = ['OPERATOR'];

/** Taille d'une page de demandes (`limit`, de 1 à 100 dans le contrat). */
export const UNASSIGNED_PAGE_SIZE = 20;

/**
 * Relecture automatique de la première page, en secondes. Choix d'affichage, pas une règle
 * métier : repli quand les mises à jour poussées par `/topic/fleet/rides` ne sont pas actives
 * (première connexion, coupure de plus de 5 secondes, abonnement refusé).
 */
export const UNASSIGNED_REFRESH_SECONDS = 30;

/**
 * Délai de regroupement des annonces de mises à jour poussées, en millisecondes : plusieurs
 * demandes ajoutées ou retirées de suite donnent une seule annonce, avec le nombre final.
 */
export const UNASSIGNED_PUSH_ANNOUNCE_MS = 2_000;

interface UnassignedState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Ride[];
  readonly nextCursor: string | null;
  /** Borne des pages lues (`newestQueueKey`) : une demande poussée plus récente attend « Afficher plus ». */
  readonly pageBound: QueueKey | null;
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

const INITIAL_STATE: UnassignedState = {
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

/** Annonce de la page : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * « Demandes sans chauffeur » (L1-DSP-02, partie 2b) : courses au statut `DISPATCH_OPERATEUR`, des
 * plus anciennes aux plus récentes (`listUnassignedRides`), avec l'heure de la demande et
 * l'attente, le trajet, le client et le montant dû.
 *
 * L'opérateur attribue une course à un chauffeur disponible (volet « Attribuer la course »,
 * `assignRideManually`) ou l'annule avec un motif (volet d'annulation de L1-RID-04, réutilisé). La
 * course traitée quitte la liste.
 *
 * Mises à jour poussées (L1-DSP-02, L1-RID-04) : abonnement à `/topic/fleet/rides` par
 * `RealtimeService`, comme « Courses ». Session ouverte, une course qui passe à
 * `DISPATCH_OPERATEUR` entre dans la file à sa place (de la plus ancienne à la plus récente), une
 * course qui quitte ce statut en sort, et la relecture toutes les `UNASSIGNED_REFRESH_SECONDS`
 * secondes s'arrête ; elle reprend pendant une coupure (repli). Règle de fusion de la section 2 de
 * `websocket.md` : `revision` strictement supérieure (`KnownRides`, `unassigned-feed.ts`), doublons
 * écartés par `messageId` (`RealtimeService`). Volet ouvert : aucune ligne n'est ajoutée ni retirée
 * derrière lui, la ligne ouverte prend le nouvel état, et la liste est relue à la fermeture. À
 * chaque ouverture de session, la première page est relue et fusionnée.
 *
 * Mise à jour par relecture : bouton « Actualiser » et, en repli, relecture automatique de la
 * première page toutes les `UNASSIGNED_REFRESH_SECONDS` secondes, suspendue pendant qu'un volet
 * est ouvert, qu'une lecture est en cours, que plusieurs pages sont affichées ou que l'onglet est
 * masqué. Une relecture automatique n'efface pas la liste pendant la lecture ; elle n'est annoncée
 * au lecteur d'écran que si les demandes affichées ne sont plus les mêmes. Le premier échec après
 * une relecture réussie est annoncé une fois, sans alerte.
 *
 * Aucune coordonnée, aucune note de chauffeur (ADR 0033) ; le numéro du client n'est affiché que
 * si le serveur le sert, et n'est jamais journalisé.
 */
@Component({
  selector: 'fj-unassigned-rides',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    AssignRideForm,
    CancelRideForm,
  ],
  templateUrl: './unassigned-rides.html',
  styleUrls: ['../rides/rides.css', './unassigned-rides.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnassignedRides implements OnInit {
  private readonly dispatchApi = inject(DispatchApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly translate = inject(TranslateService);
  private readonly realtime = inject(RealtimeService);
  private request?: Subscription;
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
   * volet ouvert, levée seulement par une lecture réussie de la première page commencée après
   * elle. Tant qu'elle est due, le minuteur la réessaie en direct.
   */
  private resyncDue = false;
  private pushAnnounceTimer: ReturnType<typeof setTimeout> | undefined;
  /** Abonnements aux mises à jour poussées, `undefined` s'ils sont fermés (refus d'accès). */
  private liveSubscriptions: Subscription | undefined;
  /** Compte admis à la file (`x-roles`) : sans lui, aucun abonnement n'est demandé. */
  private readonly admitted = this.auth.hasAnyRole(UNASSIGNED_RIDE_ROLES);

  protected readonly refreshSeconds = UNASSIGNED_REFRESH_SECONDS;
  /**
   * Relecture automatique suspendue par un refus d'accès (401 ou 403) : l'indication de la
   * relecture toutes les 30 secondes laisserait croire qu'elle continue.
   */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.state().error));

  /**
   * Mode affiché : connexion en cours (`pending`), en direct (`live`) ou relecture (`fallback`),
   * celui de `/topic/fleet/rides`. Sans rôle admis, `fallback` et aucune connexion.
   */
  protected readonly mode: Signal<RealtimeMode> = this.admitted
    ? this.realtime.modeOf(FLEET_RIDES_TOPIC)
    : signal<RealtimeMode>('fallback').asReadonly();
  /** Mises à jour poussées actives : la relecture toutes les 30 secondes est arrêtée. */
  protected readonly live = computed(() => this.mode() === 'live');
  /** Annonce d'un changement de mode (zone `aria-live` polie de l'introduction). */
  protected readonly modeAnnouncement = new LiveMessage<Notice>();
  /** Dernier mode établi, `null` tant que la première connexion n'a pas abouti ni échoué. */
  private settledLive: boolean | null = null;

  protected readonly state = signal<UnassignedState>(INITIAL_STATE);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);
  /** Heure de référence de l'attente, avancée à chaque lecture et à chaque tour du minuteur. */
  protected readonly now = signal(new Date());
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);
  /** Texte annoncé par la zone `aria-live` du bloc (résumé de lecture ou changement). */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Course dont le volet « Attribuer la course » est ouvert (celle de l'ouverture). */
  protected readonly assigning = signal<Ride | null>(null);
  /** Course montrée dans le volet : la ligne de la liste, qui prend les états poussés. */
  protected readonly assignView = computed(() => {
    const target = this.assigning();
    if (!target) {
      return null;
    }
    return this.state().items.find((item) => item.id === target.id) ?? target;
  });
  /** La course du volet attend toujours l'opérateur. */
  protected readonly assignAwaiting = computed(() => {
    const view = this.assignView();
    return view === null || isAwaitingOperator(view);
  });
  protected readonly savingAssign = signal(false);
  /** Un envoi d'attribution a échoué sans issue connue : liste relue à la fermeture du volet. */
  protected assignOutcomeUnknown = false;

  /** Course dont le volet « Annuler la course » est ouvert. */
  protected readonly cancelling = signal<Ride | null>(null);
  /** Course relue par son identifiant après un refus `RIDE_NOT_CANCELLABLE` (`getRide`). */
  protected readonly cancelRefreshed = signal<Ride | null>(null);
  /** Course montrée dans le volet d'annulation : relue si possible, sinon celle de l'ouverture. */
  protected readonly cancelView = computed(() => {
    const target = this.cancelling();
    if (!target) {
      return null;
    }
    const refreshed = this.cancelRefreshed();
    if (refreshed?.id === target.id) {
      return refreshed;
    }
    return this.state().items.find((item) => item.id === target.id) ?? target;
  });
  /** La course du volet d'annulation attend toujours l'opérateur. */
  protected readonly cancelAwaiting = computed(() => {
    const view = this.cancelView();
    return view === null || isAwaitingOperator(view);
  });
  protected readonly savingCancel = signal(false);
  protected cancelOutcomeUnknown = false;

  /** Dernière attribution ou annulation réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<Notice | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly originKey = rideOriginKey;
  protected readonly statusKey = rideStatusKey;
  protected readonly phone = formatPhoneNumber;
  protected readonly xof = exactXof;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;

  constructor() {
    const timer = setInterval(() => this.tick(), UNASSIGNED_REFRESH_SECONDS * 1000);
    this.openLive();
    // Changement de mode annoncé une fois, sans annoncer le premier mode établi à l'ouverture de
    // la page (la ligne du mode le dit déjà).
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
              ? { key: 'unassigned.mode.announceLive' }
              : {
                  key: 'unassigned.mode.announceFallback',
                  params: { seconds: String(UNASSIGNED_REFRESH_SECONDS) },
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
      this.request?.unsubscribe();
      this.accessProbe?.unsubscribe();
      // Mémoire de la page vidée : ni dernier état connu, ni message en attente ne lui survivent.
      this.known.clear();
      this.received.clear();
    });
  }

  ngOnInit(): void {
    this.loadRides();
  }

  /**
   * Départ cité dans le nom accessible des actions : il distingue deux demandes de la même minute
   * sans nommer le client (minimisation).
   */
  protected pickupName(item: Ride): string {
    return ridePlaceLabel(item.pickup) || this.translate.instant('rides.table.noPlaceLabel');
  }

  /** Attente affichée pour une course, d'après l'heure de référence. */
  protected waiting(item: Ride) {
    return waitingTime(item.createdAt, this.now());
  }

  /**
   * Première page (aussi « Actualiser » et « Réessayer ») : liste effacée pendant la lecture, et
   * résumé annoncé à la fin. Toute requête encore en cours est abandonnée.
   */
  protected loadRides(): void {
    this.silentRequest = false;
    // Lecture complète, commencée maintenant : elle tient lieu de resynchronisation.
    this.resyncAfterRead = false;
    if (!this.drawerOpen()) {
      this.resyncAfterDrawer = false;
    }
    this.autoFailed.set(false);
    this.announce({ key: 'unassigned.loading' });
    // Lignes affichées avant la lecture : état complet repris si la réponse est plus ancienne.
    const shown = this.state().items;
    this.state.set({ ...INITIAL_STATE });
    this.request?.unsubscribe();
    this.request = this.dispatchApi.listUnassignedRides({ limit: UNASSIGNED_PAGE_SIZE }).subscribe({
      next: (page) => {
        // Vérifiée d'abord : une page incomplète rend la resynchronisation de nouveau due.
        this.firstPageVerified();
        const items = this.reconcile(page.items, shown);
        this.firstPageRead(items, page.nextCursor, newestQueueKey(page.items));
        this.announce(this.summary(items.length));
        this.openLive();
        this.readDone();
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          this.closeLive();
        }
        this.state.set({ ...INITIAL_STATE, kind: 'error', error });
        this.announce(null);
        this.readDone();
      },
    });
  }

  /**
   * Abonnement aux mises à jour poussées (sans effet s'il est déjà ouvert ou si le compte n'est
   * pas admis). Ouvert à l'ouverture de la page, et de nouveau quand une lecture complète
   * réussit après un refus d'accès (« Réessayer »).
   */
  private openLive(): void {
    if (!this.admitted || this.liveSubscriptions) {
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
   * Refus d'accès (401 ou 403) : désabonnement, dernier état connu et messages en attente vidés.
   * Plus aucun message ne parvient à la page ; « Réessayer » rouvre l'abonnement quand la lecture
   * complète réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.known.clear();
    this.received.clear();
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous la liste. */
  protected loadMore(): void {
    const current = this.state();
    if (current.kind !== 'loaded' || !current.nextCursor || current.loadingMore) {
      return;
    }
    const cursor = current.nextCursor;
    this.silentRequest = false;
    this.state.set({ ...current, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.dispatchApi
      .listUnassignedRides({ cursor, limit: UNASSIGNED_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          // Une demande déjà affichée (la file a avancé entre deux pages) n'est pas répétée.
          const shown = new Set(latest.items.map((item) => item.id));
          this.state.set({
            ...latest,
            items: [
              ...latest.items,
              ...this.reconcile(
                page.items.filter((item) => !shown.has(item.id)),
                latest.items,
              ),
            ],
            nextCursor: page.nextCursor,
            pageBound: newestQueueKey(page.items, latest.pageBound),
            loadingMore: false,
            extraPages: true,
          });
          // La note visible « relecture suspendue » n'est pas une zone annoncée : la suspension est
          // annoncée ici, en une seule annonce avec le chargement de la page suivante, la première
          // fois seulement (les pages suivantes ne la répètent pas). En mises à jour poussées,
          // rien n'est suspendu : rien à annoncer.
          if (!latest.extraPages && !this.live()) {
            this.announce({ key: 'unassigned.announce.morePaused' });
          }
          this.readDone();
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            // Refus de la page suivante : comme tout refus d'accès, abonnement fermé, liste et
            // données du client effacées (`accessRefused`).
            this.accessRefused(error);
            return;
          }
          this.state.set({
            ...this.state(),
            error,
            retry: 'more',
            loadingMore: false,
          });
          this.readDone();
        },
      });
  }

  protected retry(): void {
    if (this.state().retry === 'more') {
      this.loadMore();
    } else {
      this.loadRides();
    }
  }

  protected openAssign(item: Ride): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingAssign.set(false);
    this.assignOutcomeUnknown = false;
    this.assigning.set(item);
  }

  protected closeAssign(): void {
    const target = this.assigning();
    if (this.savingAssign() || !target) {
      return;
    }
    this.stopProbe();
    this.assigning.set(null);
    if (this.assignOutcomeUnknown) {
      this.assignOutcomeUnknown = false;
      this.loadRides();
    }
    this.drawerClosed();
    this.restoreFocus(target.id);
  }

  /** Course attribuée : elle quitte la liste, le volet se ferme et la page l'annonce. */
  protected rideAssigned({ ride, driver }: RideAssigned): void {
    const target = this.assigning();
    this.stopProbe();
    this.savingAssign.set(false);
    this.assignOutcomeUnknown = false;
    this.assigning.set(null);
    // La réponse du serveur est le dernier état connu : un message de l'attribution reçu avant elle
    // ou après elle ne remet pas la course dans la file.
    this.known.remember(ride);
    this.received.delete(ride.id);
    this.removeRide(ride.id);
    const name =
      rideDriverName(ride) || [driver.firstName, driver.lastName].filter(Boolean).join(' ');
    this.notice.set({ key: 'unassigned.notice.assigned', params: { driver: name } });
    this.drawerClosed();
    this.restoreFocus(target?.id ?? ride.id);
  }

  protected openCancel(item: Ride): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelRefreshed.set(null);
    this.cancelling.set(item);
  }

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

  /** Course annulée : elle quitte la liste, le volet se ferme et la page l'annonce. */
  protected rideCancelled(updated: Ride): void {
    const target = this.cancelling();
    this.stopProbe();
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.known.remember(updated);
    this.received.delete(updated.id);
    this.removeRide(updated.id);
    this.notice.set({ key: 'unassigned.notice.cancelled' });
    this.drawerClosed();
    this.restoreFocus(target?.id ?? updated.id);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Résumé de lecture : aucune, une ou plusieurs demandes en attente. */
  protected summaryKey(count: number): string {
    if (count === 0) {
      return 'unassigned.readAtNone';
    }
    return count === 1 ? 'unassigned.readAtOne' : 'unassigned.readAtMany';
  }

  /**
   * Tour du minuteur : l'attente avance, puis la première page est relue sans effacer la liste si
   * rien ne s'y oppose (volet ouvert, lecture en cours, y compris une relecture automatique
   * précédente encore sans réponse, plusieurs pages, onglet masqué). En mises à jour poussées, pas
   * de relecture périodique : seule une resynchronisation encore due (relecture de reconnexion ou
   * de fermeture du volet en échec) est réessayée, avec les mêmes suspensions sauf « plusieurs
   * pages » (elle ramène à la première page).
   */
  private tick(): void {
    this.now.set(new Date());
    // Volet ouvert : la liste n'est pas relue derrière lui, mais l'accès est contrôlé à la même
    // cadence, pour qu'un refus ne reste pas invisible.
    if (this.drawerOpen()) {
      this.probeAccess();
      return;
    }
    if (this.live()) {
      const blocked =
        this.state().kind !== 'loaded' ||
        this.reading() ||
        this.document.visibilityState === 'hidden';
      if (this.resyncDue && !blocked) {
        this.silentRefresh();
      }
      return;
    }
    const current = this.state();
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
   * Contrôle d'accès pendant qu'un volet est ouvert (« Attribuer » ou « Annuler la course ») : la
   * première ligne de la file est relue (`listUnassignedRides`, même rôle que l'attribution), et la
   * réponse est écartée : le volet et la liste ne changent pas. Sur un refus 401 ou 403 (rôle
   * retiré, session close), le volet est fermé, la liste et les données du client effacées de
   * l'écran (`accessRefused`). Toute autre erreur est ignorée : le tour suivant réessaie. Pas de
   * contrôle pendant un envoi : sa réponse dit déjà si l'accès est refusé.
   */
  private probeAccess(): void {
    if (
      this.accessProbe ||
      this.savingAssign() ||
      this.savingCancel() ||
      this.document.visibilityState === 'hidden'
    ) {
      return;
    }
    const watched = this.assigning() ?? this.cancelling();
    const probe = new Subscription();
    this.accessProbe = probe;
    const request = this.dispatchApi.listUnassignedRides({ limit: 1 }).subscribe({
      next: () => this.endProbe(probe),
      error: (failure: unknown) => {
        this.endProbe(probe);
        const error = toApiError(failure);
        const stillWatched = (this.assigning() ?? this.cancelling()) === watched;
        if (isAccessRefusal(error) && stillWatched && watched !== null) {
          this.accessRefused(error);
        }
      },
    });
    probe.add(request);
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
   * Refus d'accès (401 ou 403) venu d'un contrôle, d'un envoi ou d'une requête d'un volet : les
   * volets sont fermés (choix et motif abandonnés, jamais renvoyés), la liste et le nom et le
   * numéro du client effacés, et l'erreur affichée avec « Se reconnecter » (401) ou « Retour à
   * l'accueil » (403).
   */
  protected accessRefused(error: ApiError): void {
    this.stopProbe();
    this.assigning.set(null);
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.savingAssign.set(false);
    this.savingCancel.set(false);
    this.assignOutcomeUnknown = false;
    this.cancelOutcomeUnknown = false;
    this.notice.set(null);
    this.silentRequest = false;
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = undefined;
    this.resyncAfterDrawer = false;
    this.closeLive();
    this.request?.unsubscribe();
    this.request = undefined;
    this.state.set({ ...INITIAL_STATE, kind: 'error', error });
    this.announce(null);
    this.readDone();
  }

  /**
   * Une relecture automatique lancée avant l'ouverture d'un volet est abandonnée : sa réponse,
   * arrivée après une attribution ou une annulation, remettrait la course traitée dans la liste.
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
    this.request?.unsubscribe();
    this.request = undefined;
  }

  private silentRefresh(): void {
    const before =
      this.state().kind === 'loaded' ? this.state().items.map((item) => item.id) : null;
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.dispatchApi.listUnassignedRides({ limit: UNASSIGNED_PAGE_SIZE }).subscribe({
      next: (page) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        this.autoFailed.set(false);
        this.firstPageVerified();
        const focused = this.focusedRideId();
        const shown = this.state();
        // Plusieurs pages (resynchronisation seulement : le minuteur ne relit pas dans ce cas) :
        // les pages suivantes n'ont pas été relues, et des demandes ont pu y changer pendant la
        // coupure sans qu'aucun message ne soit rejoué. La liste revient à la première page,
        // seule relue ; « Afficher plus » relit les suivantes.
        const backToFirstPage = shown.extraPages;
        const items = mergeFirstPage(shown.items, this.reconcile(page.items, shown.items));
        this.firstPageRead(items, page.nextCursor, newestQueueKey(page.items));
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
          // l'opérateur en échec, la liste est effacée et l'erreur affichée (#175).
          this.closeLive();
          this.state.set({ ...INITIAL_STATE, kind: 'error', error });
          this.announce(null);
          this.readDone();
          return;
        }
        // La liste affichée reste. Le premier échec après une relecture réussie est annoncé une
        // fois, sans alerte ; un échec répété ne réannonce rien.
        if (this.state().kind === 'loaded' && !this.autoFailed()) {
          this.autoFailed.set(true);
          this.announce({ key: 'unassigned.autoFailed' });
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
   * Page REST rapprochée du dernier état connu (`KnownRides.reconcilePage`). Une demande plus
   * ancienne que son état connu prend l'état complet d'une ligne affichée (`shown`) ou d'un message
   * en attente ; à défaut, elle est retirée de la page plutôt que d'y paraître périmée, et si son
   * état connu est encore `DISPATCH_OPERATEUR`, la resynchronisation devient due : le minuteur
   * relit la première page au tour suivant, jusqu'à une lecture réussie.
   */
  private reconcile(items: readonly Ride[], shown: readonly Ride[]): Ride[] {
    const page = this.known.reconcilePage(items, AWAITING_OPERATOR_FILTERS, [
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
    return this.assigning() !== null || this.cancelling() !== null;
  }

  /** Lecture en cours : première page, page suivante ou relecture automatique. */
  private reading(): boolean {
    const current = this.state();
    return current.kind === 'loading' || current.loadingMore || this.silentRequest;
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
    if (this.state().kind === 'loaded') {
      this.silentRefresh();
    }
  }

  /** Fin d'une lecture : demandes reçues pendant la lecture appliquées, puis relecture demandée. */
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
   * Courses reçues appliquées à la file affichée (`applyPushedToQueue`). Pendant une lecture, elles
   * attendent sa réponse ; liste en échec, elles sont abandonnées (« Réessayer » relit tout). Une
   * mise à jour de ligne n'est pas annoncée ; un ajout ou un retrait l'est, regroupé.
   */
  private applyReceived(): void {
    if (this.received.size === 0 || this.reading()) {
      return;
    }
    const pending = Array.from(this.received.values());
    this.received.clear();
    const current = this.state();
    if (current.kind !== 'loaded') {
      return;
    }
    const focused = this.focusedRideId();
    let items = current.items;
    let changed = false;
    let rowsChanged = false;
    for (const received of pending) {
      // Une réponse REST arrivée entre-temps a pu apporter un état plus récent : la ligne l'a
      // déjà (lecture de page ou action du volet), le message est périmé.
      const known = this.known.get(received.id);
      if (known !== undefined && known.revision > received.revision) {
        continue;
      }
      const outcome = applyPushedToQueue(items, received, {
        nextCursor: current.nextCursor,
        pageBound: current.pageBound,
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
    this.state.set({ ...current, items });
    if (rowsChanged) {
      this.announcePushed();
    }
    if (focused !== null) {
      this.restoreFocus(focused);
    }
  }

  /** Une seule annonce pour des ajouts ou retraits rapprochés, avec le nombre de demandes final. */
  private announcePushed(): void {
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = setTimeout(() => {
      this.pushAnnounceTimer = undefined;
      const count = this.state().items.length;
      const key =
        count === 0
          ? 'unassigned.announce.pushedNone'
          : count === 1
            ? 'unassigned.announce.pushedOne'
            : 'unassigned.announce.pushedMany';
      this.announce({ key, params: { count: String(count) } });
    }, UNASSIGNED_PUSH_ANNOUNCE_MS);
  }

  /**
   * Demande de la ligne qui a le focus dans le tableau, ou chaîne vide si le focus est ailleurs
   * dans la page ; `null` si le focus est hors de la page.
   */
  private focusedRideId(): string | null {
    const active = this.document.activeElement;
    if (!active || active === this.document.body || !this.host.nativeElement.contains(active)) {
      return null;
    }
    const row = active.closest('tr')?.querySelector<HTMLElement>('[data-ride-row]');
    return row?.dataset['rideRow'] ?? '';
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
    pageBound: QueueKey | null,
  ): void {
    const at = new Date();
    this.readAt.set(at);
    this.now.set(at);
    this.state.set({ ...INITIAL_STATE, kind: 'loaded', items, nextCursor, pageBound });
  }

  private summary(count: number): Notice {
    return {
      key: this.summaryKey(count),
      params: { count: String(count), at: this.formatReadAt() },
    };
  }

  private backToFirstPage(count: number): Notice {
    const key =
      count === 0
        ? 'unassigned.announce.firstPageNone'
        : count === 1
          ? 'unassigned.announce.firstPageOne'
          : 'unassigned.announce.firstPageMany';
    return { key, params: { count: String(count) } };
  }

  private changed(count: number): Notice {
    const key =
      count === 0
        ? 'unassigned.announce.changedNone'
        : count === 1
          ? 'unassigned.announce.changedOne'
          : 'unassigned.announce.changedMany';
    return { key, params: { count: String(count) } };
  }

  private formatReadAt(): string {
    return formatDakarDateTime(this.readAt());
  }

  private removeRide(rideId: string): void {
    const current = this.state();
    this.state.set({ ...current, items: current.items.filter((item) => item.id !== rideId) });
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (course
   * attribuée ou annulée, liste relue), le focus va au premier « Attribuer » restant, ou à défaut
   * à « Actualiser ».
   */
  private restoreFocus(rideId: string): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-assign-ride]')).find(
            (item) => item.dataset['assignRide'] === rideId,
          ) ??
          root.querySelector<HTMLElement>('[data-assign-ride]') ??
          root.querySelector<HTMLElement>('[data-testid="unassigned-refresh"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }
}

/** Mêmes demandes, dans le même ordre, avant et après une relecture (états non comparés). */
function sameRides(before: readonly string[] | null, items: readonly Ride[]): boolean {
  return (
    before !== null &&
    before.length === items.length &&
    before.every((id, index) => items[index].id === id)
  );
}
