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
import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi, UnpaidRideQuery } from '../../../api/payment-api.service';
import { PAYMENT_STATUSES, UnpaidRide } from '../../../api/payment.models';
import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { PAYMENT_METHODS, PaymentMethod, Ride } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import {
  FLEET_RIDES_TOPIC,
  REALTIME_DESTINATION_ROLES,
  RealtimeMode,
  RealtimeService,
} from '../../../realtime/realtime.service';
import { Drawer } from '../../../shared/drawer';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { RideDetail } from '../ride-detail/ride-detail';
import { KnownRides, newerRide, rideFromFleetMessage } from '../ride-feed';
import { exactXof, rideDriverName, ridePaymentMethodKey } from '../ride-format';
import { RidesTabs, UNPAID_RIDE_ROLES } from '../rides-tabs';
import { RIDE_READ_ROLES, RIDES_REFRESH_SECONDS } from '../rides';
import { BackHome } from '../../../shared/back-home';
import {
  applyPaymentTimeout,
  applyPushedToUnpaid,
  isUnpaidStatus,
  PaymentTimeoutKey,
  paymentTimeoutFromMessage,
} from './unpaid-feed';

/** Taille d'une page de courses non payées (`limit`, de 1 à 100 dans le contrat). */
export const UNPAID_PAGE_SIZE = 20;

/**
 * Cadence du contrôle d'accès du volet de détail : la même que la relecture automatique de
 * « Courses » (`RIDES_REFRESH_SECONDS`, 30 secondes), dont elle reprend la valeur.
 */
export const UNPAID_ACCESS_CHECK_SECONDS = RIDES_REFRESH_SECONDS;

/**
 * Relecture automatique de la première page, en secondes : la même que « Courses »
 * (`RIDES_REFRESH_SECONDS`). Repli quand les mises à jour poussées par `/topic/fleet/rides` ne
 * sont pas actives (première connexion, coupure de plus de 5 secondes, abonnement refusé).
 */
export const UNPAID_REFRESH_SECONDS = RIDES_REFRESH_SECONDS;

/**
 * Délai de regroupement des annonces de mises à jour poussées, en millisecondes : plusieurs
 * retraits ou retards de suite donnent une seule annonce, avec les nombres finaux.
 */
export const UNPAID_PUSH_ANNOUNCE_MS = 2_000;

/** Rôles admis à `/topic/fleet/rides` (`RealtimeService`, `websocket.md` section 4). */
const FLEET_RIDES_ROLES = REALTIME_DESTINATION_ROLES[FLEET_RIDES_TOPIC];

/** Refus d'accès du serveur : session close (401) ou rôle retiré (403). */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/** Filtres appliqués : paramètres de `listUnpaidRides` sans curseur ni taille de page. */
type UnpaidFilters = Pick<UnpaidRideQuery, 'overdue' | 'paymentMethod'>;

interface UnpaidState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly UnpaidRide[];
  readonly nextCursor: string | null;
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

const INITIAL: UnpaidState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
  extraPages: false,
};

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Clé de traduction de l'état d'un paiement ; un état inconnu du client a un libellé fixe. */
export function paymentStatusKey(status: string): string {
  return (PAYMENT_STATUSES as readonly string[]).includes(status)
    ? `unpaidRides.paymentStatus.${status}`
    : 'unpaidRides.paymentStatus.unknown';
}

/**
 * « Courses » › « Non payées » (L1-PAY-02, partie 2 ; ADR 0009) : courses `TERMINEE` sans
 * paiement réussi (`listUnpaidRides`), des plus anciennes fins de course aux plus récentes, lues
 * page par page, filtrées par délai dépassé et par mode de paiement choisi. Une course sort de la
 * liste dès qu'elle passe `PAYEE`.
 *
 * Mises à jour poussées (L1-PAY-02, L1-RID-04) : abonnement à `/topic/fleet/rides` par
 * `RealtimeService`, comme « Courses » et « Demandes sans chauffeur » (`websocket.md`, 3.2).
 * `RIDE_STATUS_CHANGED` vers `TERMINEE` : la première page est relue (le message ne porte pas le
 * dernier paiement) ; vers `PAYEE` : la ligne sort ; `PAYMENT_TIMEOUT` : la ligne passe « Délai
 * dépassé ». Règle de fusion de la section 2 : `revision` strictement supérieure (`KnownRides`),
 * doublons écartés par `messageId` (`RealtimeService`). Session ouverte, la relecture toutes les
 * `UNPAID_REFRESH_SECONDS` secondes s'arrête ; elle reprend pendant une coupure (repli). À chaque
 * ouverture de session, la première page est relue (section 5). Volet de détail ouvert : aucune
 * ligne n'est retirée derrière lui, et la liste est relue à sa fermeture. « Actualiser » relit la
 * première page à tout moment. Le contrôle d'accès du volet (`UNPAID_ACCESS_CHECK_SECONDS`) est
 * inchangé ; un refus ferme aussi l'abonnement.
 *
 * Colonnes du critère d'acceptation : heure de fin, véhicule, chauffeur, montant dû, mode choisi,
 * état du dernier paiement, et délai dépassé (`overdue`, calculé par le serveur seul : aucun délai
 * n'est appliqué ici). Un champ que le serveur ne sert pas (chauffeur `null`, heure de fin
 * absente) est rendu par un tiret.
 *
 * Minimisation : ni le motif d'écart du dernier paiement (`discrepancyReason`, servi au seul
 * gestionnaire et à l'administrateur), ni le client (nom, numéro), ni aucune coordonnée. La date
 * ouvre le détail de la course existant (`RideDetail`, relu par `getRide`) pour les rôles qui le
 * lisent.
 */
@Component({
  selector: 'fj-unpaid-rides',
  imports: [
    BackHome,
    NgTemplateOutlet,
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    RideDetail,
    RidesTabs,
  ],
  templateUrl: './unpaid-rides.html',
  styleUrls: ['../rides.css', './unpaid-rides.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnpaidRides implements OnInit {
  private readonly realtime = inject(RealtimeService);
  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly rideApi = inject(RideApi);
  private readonly document = inject(DOCUMENT);
  private request?: Subscription;
  /** Contrôle d'accès en vol du volet de détail ; un seul à la fois. */
  private accessCheck?: Subscription;
  /** Minuteur du contrôle d'accès, actif seulement pendant qu'un volet est ouvert. */
  private accessTimer: ReturnType<typeof setInterval> | undefined;
  /** Lecture en cours lancée par le minuteur ou une resynchronisation, pas par l'opérateur. */
  private silentRequest = false;
  /** Courses reçues pendant une lecture, appliquées à sa réponse (la plus récente par course). */
  private readonly received = new Map<string, Ride>();
  /**
   * Retards reçus pendant une lecture, appliqués à sa réponse : identifiant et révision de la
   * course seulement (le plus récent par course), jamais l'objet `Ride` du message.
   */
  private readonly timeouts = new Map<string, PaymentTimeoutKey>();
  /** Dernier état connu de chaque course, affichée ou non (règle de fusion, section 2). */
  private readonly known = new KnownRides();
  /** Liste à relire à la fermeture du volet (course retenue par le volet, ou lecture abandonnée). */
  private resyncAfterDrawer = false;
  /** Session ouverte pendant une lecture commencée avant elle : nouvelle lecture à sa réponse. */
  private resyncAfterRead = false;
  /**
   * Resynchronisation due : posée à chaque ouverture de session et à chaque message qui demande une
   * relecture, levée seulement par une lecture réussie de la première page commencée après elle.
   * Tant qu'elle est due, le minuteur la réessaie en direct.
   */
  private resyncDue = false;
  private pushAnnounceTimer: ReturnType<typeof setTimeout> | undefined;
  /** Abonnements aux mises à jour poussées, `undefined` s'ils sont fermés (refus d'accès). */
  private liveSubscriptions: Subscription | undefined;

  protected readonly methods = PAYMENT_METHODS;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    overdue: '' as '' | 'true' | 'false',
    paymentMethod: '' as PaymentMethod | '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus » et « Actualiser ». */
  private applied: UnpaidFilters = {};
  protected readonly filtered = signal(false);

  protected readonly refreshSeconds = UNPAID_REFRESH_SECONDS;
  /**
   * Relecture automatique suspendue par un refus d'accès (401 ou 403) : l'indication de la
   * relecture toutes les 30 secondes laisserait croire qu'elle continue.
   */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.state().error));

  /**
   * Mode affiché : connexion en cours (`pending`), en direct (`live`) ou relecture (`fallback`),
   * celui de `/topic/fleet/rides` (`fallback` aussi sans rôle admis à cette destination).
   */
  protected readonly mode: Signal<RealtimeMode> = this.realtime.modeOf(FLEET_RIDES_TOPIC);
  /** Mises à jour poussées actives : la relecture toutes les 30 secondes est arrêtée. */
  protected readonly live = computed(() => this.mode() === 'live');
  /** Annonce d'un changement de mode (zone `aria-live` polie de l'introduction). */
  protected readonly modeAnnouncement = new LiveMessage<Notice>();
  /** Dernier mode établi, `null` tant que la première connexion n'a pas abouti ni échoué. */
  private settledLive: boolean | null = null;
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);

  protected readonly state = signal<UnpaidState>(INITIAL);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);
  /** Résumé annoncé par la zone `aria-live` du bloc. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Rôles de `listUnpaidRides` : sans eux, aucune lecture n'est lancée et rien n'est affiché. */
  protected readonly canRead = computed(() => this.auth.hasAnyRole(UNPAID_RIDE_ROLES));
  /** Rôles de `getRide` : la date ouvre le détail de la course. */
  protected readonly canOpenDetail = computed(() => this.auth.hasAnyRole(RIDE_READ_ROLES));
  /** Course dont le volet de détail est ouvert. */
  protected readonly detailing = signal<Ride | null>(null);
  /** Envoi d'un remboursement depuis le volet de détail, et son annonce de fin (L1-PAY-03). */
  protected readonly savingRefund = signal(false);
  protected readonly refundOutcomeKey = signal<string | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly xof = exactXof;
  protected readonly driverName = rideDriverName;
  protected readonly methodKey = ridePaymentMethodKey;
  protected readonly statusKey = paymentStatusKey;

  constructor() {
    const timer = setInterval(() => this.tick(), UNPAID_REFRESH_SECONDS * 1000);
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
              ? { key: 'unpaidRides.mode.announceLive' }
              : {
                  key: 'unpaidRides.mode.announceFallback',
                  params: { seconds: String(UNPAID_REFRESH_SECONDS) },
                },
          );
        }
      });
    });
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      clearTimeout(this.pushAnnounceTimer);
      this.closeLive();
      this.stopAccessCheck();
      this.request?.unsubscribe();
      this.announcement.cancel();
      this.modeAnnouncement.cancel();
      // Mémoire de la page vidée : ni dernier état connu, ni message en attente ne lui survivent.
      this.known.clear();
      this.received.clear();
      this.timeouts.clear();
    });
  }

  ngOnInit(): void {
    if (this.canRead()) {
      this.load();
    }
  }

  /** Première page avec les filtres appliqués (aussi « Actualiser » et « Réessayer »). */
  protected load(): void {
    this.silentRequest = false;
    // Lecture complète, commencée maintenant : elle tient lieu de resynchronisation.
    this.resyncAfterRead = false;
    if (!this.detailing()) {
      this.resyncAfterDrawer = false;
    }
    this.autoFailed.set(false);
    this.announcement.set({ key: 'unpaidRides.loading' });
    // Lignes affichées avant la lecture : état complet repris si la réponse est plus ancienne.
    const shown = this.state().items;
    this.state.set(INITIAL);
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listUnpaidRides({ ...this.applied, limit: UNPAID_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          // Vérifiée d'abord : une page incomplète rend la resynchronisation de nouveau due.
          this.firstPageVerified();
          const items = this.reconcile(page.items, shown);
          this.firstPageRead(items, page.nextCursor);
          this.announcement.set(this.summary(items.length));
          this.openLive();
          this.readDone();
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            this.accessRefused(error);
            return;
          }
          this.state.set({ ...INITIAL, kind: 'error', error });
          this.announcement.set(null);
          this.readDone();
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const current = this.state();
    if (current.kind !== 'loaded' || !current.nextCursor || current.loadingMore) {
      return;
    }
    const cursor = current.nextCursor;
    this.silentRequest = false;
    this.state.set({ ...current, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listUnpaidRides({ ...this.applied, cursor, limit: UNPAID_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          // Une course déjà affichée (passée entre deux pages) n'est pas répétée.
          const shown = new Set(latest.items.map((item) => item.ride.id));
          this.state.set({
            ...latest,
            items: [
              ...latest.items,
              ...this.reconcile(
                page.items.filter((item) => !shown.has(item.ride.id)),
                latest.items,
              ),
            ],
            nextCursor: page.nextCursor,
            loadingMore: false,
            extraPages: true,
          });
          // Relecture automatique suspendue tant que plusieurs pages sont affichées : annoncée une
          // seule fois, avec le chargement de la page suivante. En direct, rien n'est suspendu.
          if (!latest.extraPages && !this.live()) {
            this.announcement.set({ key: 'unpaidRides.announce.morePaused' });
          }
          this.readDone();
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessRefusal(error)) {
            // Refus de la page suivante : comme tout refus d'accès, abonnement fermé, liste et
            // données effacées.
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
      this.load();
    }
  }

  protected applyFilters(): void {
    const { overdue, paymentMethod } = this.filters.getRawValue();
    const applied: UnpaidFilters = {};
    if (overdue) {
      applied.overdue = overdue === 'true';
    }
    if (paymentMethod) {
      applied.paymentMethod = paymentMethod;
    }
    this.applied = applied;
    this.filtered.set(Object.keys(applied).length > 0);
    this.load();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.load();
  }

  protected openDetail(item: UnpaidRide): void {
    this.dropSilentRefresh();
    this.savingRefund.set(false);
    this.refundOutcomeKey.set(null);
    this.detailing.set(item.ride);
    this.stopAccessCheck();
    this.accessTimer = setInterval(
      () => this.checkDetailAccess(),
      UNPAID_ACCESS_CHECK_SECONDS * 1000,
    );
  }

  /**
   * Contrôle d'accès à chaque tour du minuteur, volet ouvert : la course du volet est relue par
   * `getRide` (mêmes rôles que la liste) et la réponse est jetée. Sur 401 ou 403, le volet est
   * fermé (`RideDetail` détruit), la liste et les données qu'elle porte sont effacées de l'écran
   * et de l'état, et l'état d'erreur de la page s'affiche, sans autre contrôle. Toute autre
   * erreur laisse le volet ouvert : le tour suivant réessaie. Aucun contrôle onglet masqué.
   */
  private checkDetailAccess(): void {
    const target = this.detailing();
    if (!target || this.accessCheck || this.document.visibilityState === 'hidden') {
      return;
    }
    const check = new Subscription();
    this.accessCheck = check;
    check.add(
      this.rideApi.getRide(target.id).subscribe({
        next: () => this.endCheck(check),
        error: (failure: unknown) => {
          this.endCheck(check);
          const error = toApiError(failure);
          if (!isAccessRefusal(error) || this.detailing()?.id !== target.id) {
            return;
          }
          this.accessRefused(error);
          this.focusError();
        },
      }),
    );
  }

  /**
   * Refus d'accès (401 ou 403) venu d'une lecture, de la page suivante ou du contrôle du volet : le
   * volet est fermé, le contrôle d'accès arrêté, l'abonnement fermé, le dernier état connu, les
   * messages en attente et l'annonce groupée vidés, la liste effacée de l'écran et de l'état, et
   * l'erreur affichée (« Se reconnecter » pour 401, « Retour à l'accueil » pour 403).
   */
  private accessRefused(error: ApiError): void {
    this.stopAccessCheck();
    this.detailing.set(null);
    this.silentRequest = false;
    this.resyncAfterRead = false;
    this.resyncAfterDrawer = false;
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = undefined;
    this.closeLive();
    this.request?.unsubscribe();
    this.request = undefined;
    this.state.set({ ...INITIAL, kind: 'error', error });
    this.readAt.set(null);
    this.announcement.set(null);
  }

  /** Volet fermé par un refus : le focus passe au message d'erreur (`role="alert"`), pas à `body`. */
  private focusError(): void {
    afterNextRender(
      () => {
        this.host.nativeElement.querySelector<HTMLElement>('[data-testid="unpaid-error"]')?.focus();
      },
      { injector: this.injector },
    );
  }

  private endCheck(check: Subscription): void {
    if (this.accessCheck === check) {
      this.accessCheck = undefined;
    }
  }

  /** Arrête le minuteur et abandonne le contrôle en vol. */
  private stopAccessCheck(): void {
    clearInterval(this.accessTimer);
    this.accessTimer = undefined;
    this.accessCheck?.unsubscribe();
    this.accessCheck = undefined;
  }

  /** Volet fermé : le focus revient à la date de la course, ou à défaut à « Actualiser ». */
  protected closeDetail(): void {
    const target = this.detailing();
    if (!target) {
      return;
    }
    this.stopAccessCheck();
    this.detailing.set(null);
    this.drawerClosed();
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = root.ownerDocument.activeElement;
        if (active && active !== root.ownerDocument.body && root.contains(active)) {
          return;
        }
        const button =
          Array.from(root.querySelectorAll<HTMLElement>('[data-unpaid-detail]')).find(
            (item) => item.dataset['unpaidDetail'] === target.id,
          ) ?? root.querySelector<HTMLElement>('[data-testid="unpaid-refresh"]');
        button?.focus();
      },
      { injector: this.injector },
    );
  }

  /**
   * Abonnement aux mises à jour poussées (sans effet s'il est déjà ouvert). Ouvert à la création de
   * la page, et de nouveau quand une lecture complète réussit après un refus d'accès. Sans rôle
   * admis à la destination, `RealtimeService` n'ouvre aucune connexion et la page reste en
   * relecture.
   */
  private openLive(): void {
    // Confort : le cœur reste la seule garantie. Sans rôle admis à la destination (ADMIN), aucun
    // abonnement : la page reste en relecture.
    if (this.liveSubscriptions || !this.auth.hasAnyRole(FLEET_RIDES_ROLES)) {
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
        const timeout = paymentTimeoutFromMessage(message);
        const ride = timeout ? timeout.ride : rideFromFleetMessage(message);
        let touched = false;
        // Plus ancien ou identique au dernier état connu, même d'une course qui n'est plus affichée.
        if (ride && this.known.accept(ride)) {
          this.received.set(ride.id, newerRide(this.received.get(ride.id), ride));
          touched = true;
        }
        if (timeout) {
          const held = this.timeouts.get(timeout.rideId);
          if (!held || held.revision < timeout.revision) {
            this.timeouts.set(timeout.rideId, {
              rideId: timeout.rideId,
              revision: timeout.revision,
            });
          }
          touched = true;
        }
        if (touched) {
          this.applyReceived();
        }
      }),
    );
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou destruction de la page : désabonnement, dernier état connu et
   * messages en attente vidés. Plus aucun message ne parvient à la page ; « Réessayer » rouvre
   * l'abonnement quand la lecture complète réussit.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.known.clear();
    this.received.clear();
    this.timeouts.clear();
  }

  /**
   * Tour du minuteur : la première page est relue sans effacer la liste si rien ne s'y oppose
   * (volet ouvert, lecture en cours, plusieurs pages, onglet masqué, accès refusé). En direct, pas
   * de relecture périodique : seule une resynchronisation encore due est réessayée. Volet ouvert,
   * la liste n'est jamais relue derrière lui ; le contrôle d'accès du volet a son propre minuteur.
   */
  private tick(): void {
    if (this.detailing()) {
      return;
    }
    const current = this.state();
    if (this.live()) {
      const blocked =
        current.kind !== 'loaded' || this.reading() || this.document.visibilityState === 'hidden';
      if (this.resyncDue && !blocked) {
        this.silentRefresh();
      }
      return;
    }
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

  /** Relecture automatique d'avant l'ouverture du volet : abandonnée, refaite à sa fermeture. */
  private dropSilentRefresh(): void {
    if (!this.silentRequest) {
      return;
    }
    if (this.live()) {
      this.resyncAfterDrawer = true;
    }
    this.silentRequest = false;
    this.request?.unsubscribe();
    this.request = undefined;
  }

  private silentRefresh(): void {
    const before =
      this.state().kind === 'loaded' ? this.state().items.map((item) => item.ride.id) : null;
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listUnpaidRides({ ...this.applied, limit: UNPAID_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          if (!this.silentRequest) {
            return;
          }
          this.silentRequest = false;
          this.autoFailed.set(false);
          this.firstPageVerified();
          const focused = this.focusedRideId();
          const shown = this.state();
          // Plusieurs pages (resynchronisation seulement) : les suivantes n'ont pas été relues, la
          // liste revient à la première page, seule relue ; « Afficher plus » relit les suivantes.
          const items = this.reconcile(page.items, shown.items);
          this.firstPageRead(items, page.nextCursor);
          if (shown.extraPages) {
            this.announcePage('unpaidRides.announce.firstPage', items.length);
          } else if (
            before === null ||
            before.length !== items.length ||
            before.some((id, index) => items[index].ride.id !== id)
          ) {
            this.announcePage('unpaidRides.announce.changed', items.length);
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
            // l'opérateur en échec, la liste est effacée et l'erreur affichée.
            this.accessRefused(error);
            return;
          }
          // La liste affichée reste. Le premier échec après une relecture réussie est annoncé une
          // fois, sans alerte ; un échec répété ne réannonce rien.
          if (this.state().kind === 'loaded' && !this.autoFailed()) {
            this.autoFailed.set(true);
            this.announcement.set({ key: 'unpaidRides.autoFailed' });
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
   * Page REST rapprochée du dernier état connu. Une course plus ancienne que son état connu est
   * retirée de la page si cet état n'est plus `TERMINEE` (payée depuis) ; sinon elle prend l'état
   * complet d'une ligne affichée ou d'un message en attente, et la resynchronisation redevient due
   * (son dernier paiement n'est pas à jour) : le minuteur relit alors la première page en direct.
   */
  private reconcile(items: readonly UnpaidRide[], shown: readonly UnpaidRide[]): UnpaidRide[] {
    const fresher = new Map<string, Ride>();
    for (const candidate of [...shown.map((item) => item.ride), ...this.received.values()]) {
      const held = fresher.get(candidate.id);
      if (held === undefined || held.revision < candidate.revision) {
        fresher.set(candidate.id, candidate);
      }
    }
    const kept: UnpaidRide[] = [];
    for (const item of items) {
      if (this.known.remember(item.ride)) {
        kept.push(item);
        continue;
      }
      const stamp = this.known.get(item.ride.id);
      if (stamp === undefined || !isUnpaidStatus(stamp)) {
        continue;
      }
      const replacement = fresher.get(item.ride.id);
      if (replacement !== undefined && replacement.revision > item.ride.revision) {
        kept.push({ ...item, ride: replacement });
      }
      this.resyncDue = true;
    }
    return kept;
  }

  /** Volet de détail ouvert : aucune ligne n'est retirée derrière lui. */
  private drawerOpen(): boolean {
    return this.detailing() !== null;
  }

  /** Lecture en cours : première page, page suivante ou relecture automatique. */
  private reading(): boolean {
    const current = this.state();
    return current.kind === 'loading' || current.loadingMore || this.silentRequest;
  }

  /**
   * Resynchronisation à l'ouverture d'une session ou sur demande d'un message (section 5 de
   * `websocket.md`) : première page relue et fusionnée, sans effacer la liste. Volet ouvert : à sa
   * fermeture. Lecture en cours : à sa réponse. Liste en échec : « Réessayer » la relira.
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

  /** Fin d'une lecture : messages reçus pendant la lecture appliqués, puis relecture demandée. */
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
   * Messages reçus appliqués à la liste affichée (`applyPushedToUnpaid`, `applyPaymentTimeout`).
   * Pendant une lecture, ils attendent sa réponse ; liste en échec, ils sont abandonnés
   * (« Réessayer » relit tout). Un retrait ou un retard est annoncé, regroupé ; une entrée ou une
   * mise à jour de ligne qui demande une relecture la déclenche aussitôt.
   */
  private applyReceived(): void {
    if ((this.received.size === 0 && this.timeouts.size === 0) || this.reading()) {
      return;
    }
    const rides = Array.from(this.received.values());
    const lates = Array.from(this.timeouts.values());
    this.received.clear();
    this.timeouts.clear();
    const current = this.state();
    if (current.kind !== 'loaded') {
      return;
    }
    const focused = this.focusedRideId();
    const holdRows = this.drawerOpen();
    let items = current.items;
    let changed = false;
    let announce = false;
    let wantsResync = false;
    for (const received of rides) {
      // Une réponse REST arrivée entre-temps a pu apporter un état plus récent : la ligne l'a déjà.
      const known = this.known.get(received.id);
      if (known !== undefined && known.revision > received.revision) {
        continue;
      }
      const outcome = applyPushedToUnpaid(items, received, {
        nextCursor: current.nextCursor,
        holdRows,
        filtered: this.filtered(),
      });
      wantsResync ||= outcome.resync;
      if (outcome.change !== 'none') {
        items = outcome.items;
        changed = true;
        announce ||= outcome.change === 'removed';
      }
    }
    for (const late of lates) {
      const known = this.known.get(late.rideId);
      if (known !== undefined && known.revision > late.revision) {
        continue;
      }
      const outcome = applyPaymentTimeout(items, late, { filtered: this.filtered() });
      wantsResync ||= outcome.resync;
      if (outcome.change !== 'none') {
        items = outcome.items;
        changed = true;
        announce = true;
      }
    }
    if (changed) {
      this.state.set({ ...current, items });
    }
    if (announce) {
      this.announcePushed();
    }
    if (focused !== null && changed) {
      this.restoreFocus(focused);
    }
    if (wantsResync) {
      // Relecture due jusqu'à une lecture réussie : si elle échoue, le minuteur la réessaie.
      this.resyncDue = true;
      this.resync();
    }
  }

  /** Une seule annonce pour des retraits ou retards rapprochés, avec les nombres finaux. */
  private announcePushed(): void {
    clearTimeout(this.pushAnnounceTimer);
    this.pushAnnounceTimer = setTimeout(() => {
      this.pushAnnounceTimer = undefined;
      const items = this.state().items;
      const count = items.length;
      const key =
        count === 0
          ? 'unpaidRides.announce.pushedNone'
          : count === 1
            ? 'unpaidRides.announce.pushedOne'
            : 'unpaidRides.announce.pushedMany';
      this.announcement.set({
        key,
        params: {
          count: String(count),
          late: String(items.filter((item) => item.overdue).length),
        },
      });
    }, UNPAID_PUSH_ANNOUNCE_MS);
  }

  /** Annonce de relecture : aucune, une ou plusieurs courses, selon le suffixe de la clé. */
  private announcePage(prefix: string, count: number): void {
    const suffix = count === 0 ? 'None' : count === 1 ? 'One' : 'Many';
    this.announcement.set({ key: `${prefix}${suffix}`, params: { count: String(count) } });
  }

  /**
   * Course de la ligne qui a le focus (lien de détail), chaîne vide si le focus est ailleurs dans
   * la page ; `null` si le focus est hors de la page.
   */
  private focusedRideId(): string | null {
    const active = this.document.activeElement;
    if (!active || active === this.document.body || !this.host.nativeElement.contains(active)) {
      return null;
    }
    return active.closest<HTMLElement>('[data-unpaid-detail]')?.dataset['unpaidDetail'] ?? '';
  }

  /** Le focus qui a quitté la page avec sa ligne revient au lien de la course, ou à « Actualiser ». */
  private restoreFocus(rideId: string): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-unpaid-detail]')).find(
            (item) => item.dataset['unpaidDetail'] === rideId,
          ) ?? root.querySelector<HTMLElement>('[data-testid="unpaid-refresh"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }

  private firstPageRead(items: readonly UnpaidRide[], nextCursor: string | null): void {
    this.readAt.set(new Date());
    this.state.set({ ...INITIAL, kind: 'loaded', items, nextCursor });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Résumé de lecture : aucune, une ou plusieurs courses affichées. */
  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'unpaidRides.readAtNone';
    }
    return count === 1 ? 'unpaidRides.readAtOne' : 'unpaidRides.readAtMany';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  private summary(count: number): Notice {
    return {
      key: this.readAtKey(count),
      params: { count: String(count), at: formatDakarDateTime(this.readAt()) },
    };
  }
}
