import { DOCUMENT } from '@angular/common';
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
  input,
  OnInit,
  output,
  Signal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi } from '../../../api/payment-api.service';
import { Payment } from '../../../api/payment.models';
import { ApiError, toApiError } from '../../../api/problem';
import { Refund } from '../../../api/refund.models';
import { RideApi } from '../../../api/ride-api.service';
import { Ride } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import {
  RealtimeEnvelope,
  RealtimeMode,
  RealtimeService,
  rideStatusTopic,
} from '../../../realtime/realtime.service';
import { BackHome } from '../../../shared/back-home';
import { ErrorAlert } from '../../../shared/error-alert';
import { focusErrorAlertIn } from '../../../shared/error-focus';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { newerRide, rideFromRideMessage } from '../ride-feed';
import {
  exactXof,
  RIDE_DETAIL_REFRESH_SECONDS,
  rideCancelledByKey,
  rideDriverName,
  rideOriginKey,
  ridePaymentMethodKey,
  ridePaymentStatusClass,
  ridePaymentStatusKey,
  RIDE_PAYMENT_ROLES,
  RIDE_REFUND_ROLES,
  isRefundablePayment,
  isRideAnonymized,
  ridePaymentRefundBlock,
  ridePlaceLabel,
  rideStatusKey,
} from '../ride-format';
import { RefundForm } from './refund-form';
import { RefundOutcomeForm } from './refund-outcome-form';
import { RideHistory } from './ride-history';
import { RefundOffer, RidePayments } from './ride-payments';
import { PaymentChange, paymentFromMessage, RidePaymentsFeed } from './ride-payments-feed';
import { RideRefundList } from './ride-refunds';
import { RideRefunds } from './ride-refunds-store';

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly ride: Ride }
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * Annonce du volet : clé de traduction, paramètres et, pour un changement de statut (de la course
 * ou de son paiement), son libellé.
 */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
  /** Clé du libellé du statut atteint, traduit à l'affichage (paramètre `status`). */
  readonly statusKey?: string;
}

/** Refus d'accès : le direct est fermé et la course effacée de l'écran (comme « Courses »). */
function isAccessRefusal(error: ApiError): boolean {
  return error.status === 401 || error.status === 403;
}

/** Étapes de la course, dans l'ordre du cycle, avec leur horodatage dans le schéma `Ride`. */
const STEPS = [
  { field: 'createdAt', key: 'rides.detail.steps.createdAt' },
  { field: 'acceptedAt', key: 'rides.detail.steps.acceptedAt' },
  { field: 'arrivedAt', key: 'rides.detail.steps.arrivedAt' },
  { field: 'startedAt', key: 'rides.detail.steps.startedAt' },
  { field: 'completedAt', key: 'rides.detail.steps.completedAt' },
  { field: 'paidAt', key: 'rides.detail.steps.paidAt' },
  { field: 'cancelledAt', key: 'rides.detail.steps.cancelledAt' },
] as const satisfies readonly { field: keyof Ride; key: string }[];

/**
 * Détail d'une course (L1-RID-04, partie 3 ; décision du product owner titulaire du 2 novembre
 * 2026) : la course est relue par son identifiant (`getRide`) à l'ouverture du volet, pour montrer
 * son état à jour, quelle que soit la ligne de la liste.
 *
 * Affiche ce que le contrat sert au back-office et qui sert à l'exploitation : statut, origine,
 * étapes horodatées (fuseau `Africa/Dakar`), départ et destination (libellés, jamais de
 * coordonnées), chauffeur et véhicule, montants en FCFA entiers et mode de paiement prévu. Ni la
 * note du chauffeur (ADR 0033), ni le client : la liste le montre déjà.
 *
 * Pour une course annulée, le bloc « Annulation » donne le motif, le rôle de l'auteur (jamais son
 * identifiant), le statut au moment de l'annulation et l'heure. Le motif est un texte libre : il
 * n'est rendu que par l'interpolation d'Angular (jamais `innerHTML`) et n'est jamais journalisé.
 *
 * Erreurs : message choisi par le statut, sans texte reçu du serveur ; réessai sauf refus 403 ou
 * course introuvable (404), reconnexion après un 401, « Retour à l'accueil » après un 403. Le volet
 * se ferme toujours par « Fermer ».
 *
 * Sous le récapitulatif du paiement, la section « Paiements » (`RidePayments`) liste les tentatives
 * de paiement de la course (`listRidePayments`) ; son échec reste dans sa section.
 *
 * Remboursement (L1-PAY-03), course `PAYEE`, pour le support et l'administrateur : « Rembourser »
 * sous chaque paiement réussi et section « Remboursements » (`RideRefundList`). La saisie
 * (`RefundForm`) prend la place du détail ; au retour, les paiements et les remboursements sont
 * relus, et aucune nouvelle demande n'est offerte avant ces deux lectures. Pour un remboursement
 * « à vérifier » dont les renvois sont épuisés, le support note l'issue (`RefundOutcomeForm`), qui
 * prend de même la place du détail ; au retour, la course, les paiements et les remboursements
 * sont relus.
 *
 * Sous les étapes, la section « Historique » (`RideHistory`) liste les transitions de la course
 * (`listRideEvents`), lues une fois la course affichée ; son échec reste dans sa section. Elle est
 * relue quand la `version` de la course avance.
 *
 * En direct (L1-RID-04) : tant que le volet est ouvert, il suit `/topic/rides/{rideId}/status`
 * (`RIDE_STATUS_CHANGED`, `RIDE_UPDATED` et les quatre messages du cycle du paiement
 * `PAYMENT_AWAITED`, `PAYMENT_STATUS_CHANGED`, `PAYMENT_TIMEOUT` et `PAYMENT_RECEIVED`,
 * `docs/api/websocket.md`, section 3.4). Le statut, le chauffeur, le véhicule, le motif
 * d'annulation, le récapitulatif du paiement (état, montant dû, échéance et retard), la liste des
 * paiements et l'historique se mettent à jour sans action de l'opérateur, et un changement de
 * statut de la course ou de son paiement est annoncé (zone `aria-live` polie, une seule annonce
 * par message). Règle de fusion de la section 2 : l'état de la course (`data.ride`, tous les
 * types) ne remplace l'état affiché que si sa `revision` est strictement supérieure ; une réponse
 * de `getRide` suit la même règle. Chaque paiement (`data.payment` de `PAYMENT_STATUS_CHANGED` et
 * de `PAYMENT_RECEIVED`) suit la règle 4 par `payment.revision`, indépendamment de la course
 * (`RidePaymentsFeed`) : un message écarté pour sa course met quand même son paiement à jour. Un
 * message reçu pendant la première lecture l'attend. À chaque
 * abonnement (ouverture, puis chaque reconnexion), la course est relue par `getRide` pour rattraper
 * ce qui a pu être perdu (section 5). Sans direct (connexion en cours au-delà du délai toléré,
 * abonnement refusé, rôle non admis), la course est relue toutes les 30 secondes, comme « Courses »,
 * et la ligne de mode le dit. Un refus 401 ou 403, de la lecture ou de la relecture, ferme le
 * direct, vide les paiements gardés et efface la course de l'écran. Aucune donnée de la course ni de
 * ses paiements n'est écrite dans la console ni gardée après la fermeture du volet.
 */
@Component({
  selector: 'fj-ride-detail',
  imports: [
    BackHome,
    TranslatePipe,
    ErrorAlert,
    DakarDateTimePipe,
    IntegerPipe,
    RidePayments,
    RideHistory,
    RefundForm,
    RefundOutcomeForm,
    RideRefundList,
  ],
  templateUrl: './ride-detail.html',
  styleUrl: './ride-detail.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RideDetail implements OnInit {
  /** Identifiant de la course ouverte depuis la liste (lu à l'ouverture : un volet, une course). */
  readonly rideId = input.required<string>();
  /** Envoi d'un remboursement en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();
  /** Annonce du volet à la fin d'un envoi réussi (`Drawer.doneAnnouncement`). */
  readonly outcomeKey = output<string | null>();

  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly realtime = inject(RealtimeService);
  private readonly document = inject(DOCUMENT);
  /** Première lecture (aussi « Réessayer »). */
  private request?: Subscription;
  /** Relecture sans effacer la course : rattrapage d'une session, ou repli sans direct. */
  private silentRequest?: Subscription;
  /** Une session s'est ouverte pendant la relecture en cours : une autre la suit. */
  private rereadAfter = false;
  /** Sessions ouvertes depuis l'ouverture du volet (`connectedTo`). */
  private sessions = 0;
  /**
   * Rattrapage dû : posé à chaque abonnement, levé par une relecture réussie commencée après le
   * dernier. Tant qu'il est dû, le minuteur le réessaie en direct (rien n'est rejoué).
   */
  private resyncDue = false;
  /** Dernier état reçu pendant la première lecture, appliqué à sa réponse. */
  private received: Ride | null = null;
  /** Paiements de la course reçus par message, fusionnés avec la lecture de la section. */
  protected readonly paymentsFeed = new RidePaymentsFeed();
  /**
   * Un `PAYMENT_TIMEOUT` de la course a été reçu : le délai d'attente du paiement est dépassé,
   * même si la course affichée est déjà à jour (le message ne la modifie pas, section 3.4).
   */
  private readonly timedOut = signal(false);
  /** Remboursements de la course (support et administrateur), en mémoire du volet. */
  protected readonly refunds = new RideRefunds(inject(PaymentApi), () => this.rideId());
  private readonly paymentsSection = viewChild(RidePayments);
  /** Paiement en cours de remboursement : la saisie remplace alors le détail. */
  protected readonly refunding = signal<Payment | null>(null);
  /** Remboursement à vérifier dont l'issue est en cours de saisie, à la place du détail. */
  protected readonly recording = signal<Refund | null>(null);
  /** `outcome` vient d'une issue notée par le support, et non d'une demande. */
  protected readonly noted = signal(false);
  /** Remboursement qui vient d'être enregistré, dit en tête du détail jusqu'à la relecture. */
  protected readonly outcome = signal<Refund | null>(null);
  /** Les paiements affichés viennent d'être lus. */
  protected readonly paymentsRead = signal(false);
  protected readonly refundable = computed(() => {
    const state = this.state();
    return (
      state.kind === 'loaded' &&
      state.ride.status === 'PAYEE' &&
      this.auth.hasAnyRole(RIDE_REFUND_ROLES)
    );
  });
  /**
   * « Rembourser » sous un paiement réussi, ou la raison de son absence. Rien n'est offert tant que
   * les paiements et les remboursements ne sont pas lus : ni second remboursement ni demande à
   * l'aveugle.
   */
  protected readonly refundOffer = computed(() => {
    if (!this.refundable()) {
      return null;
    }
    const read = this.paymentsRead() && this.refunds.readable();
    const items = this.refunds.state().items;
    return (payment: Payment): RefundOffer | null => {
      if (!read || !isRefundablePayment(payment)) {
        return null;
      }
      const block = ridePaymentRefundBlock(payment, items);
      return block === null
        ? { kind: 'offer' }
        : { kind: 'blocked', messageKey: `rides.detail.refunds.blocked.${block}` };
    };
  });
  /** Heure de la dernière vérification de l'échéance (minuteur du volet et messages). */
  private readonly now = signal(Date.now());
  /** Abonnement au direct (messages et sessions) : `undefined` tant qu'il est fermé. */
  private liveSubscriptions: Subscription | undefined;

  protected readonly steps = STEPS;
  protected readonly statusKey = rideStatusKey;
  protected readonly originKey = rideOriginKey;
  protected readonly paymentMethodKey = ridePaymentMethodKey;
  protected readonly cancelledByKey = rideCancelledByKey;
  protected readonly paymentStatusKey = ridePaymentStatusKey;
  protected readonly paymentStatusClass = ridePaymentStatusClass;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;
  protected readonly driverName = rideDriverName;
  protected readonly xof = exactXof;
  protected readonly refreshSeconds = RIDE_DETAIL_REFRESH_SECONDS;

  protected readonly state = signal<DetailState>({ kind: 'loading' });
  /** Zone d'annonce du volet : chargement, détail affiché, changement de statut. */
  protected readonly announcement = new LiveMessage<Notice>();
  /** Annonce d'un changement de mode (zone `aria-live` polie de la ligne de mode). */
  protected readonly modeAnnouncement = new LiveMessage<Notice>();
  /** La dernière relecture a échoué : la course affichée peut ne plus être à jour. */
  protected readonly refreshFailed = signal(false);

  /**
   * Mode affiché : connexion en cours (`pending`), en direct (`live`) ou relecture (`fallback`),
   * celui de la destination de la course (un abonnement refusé ailleurs ne le touche pas).
   */
  protected readonly mode = computed<RealtimeMode>(() => this.modeSource()?.() ?? 'pending');
  /**
   * Signal du service, lu une seule fois à l'ouverture (`ngOnInit`) : le relire après la fermeture
   * du direct recréerait, dans le service, une entrée de mode que plus rien ne supprimerait.
   */
  private readonly modeSource = signal<Signal<RealtimeMode> | null>(null);
  private readonly live = computed(() => this.mode() === 'live');
  /** Dernier mode établi, `null` tant que la première connexion n'a pas abouti ni échoué. */
  private settledLive: boolean | null = null;

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');

  constructor() {
    // À l'ouverture, le focus va au détail, qui reste en place quel que soit l'état.
    afterNextRender(() => this.panel().nativeElement.focus());
    const timer = setInterval(() => this.tick(), RIDE_DETAIL_REFRESH_SECONDS * 1000);
    // Changement de mode annoncé une fois, sans annoncer le premier mode établi à l'ouverture
    // (la ligne de mode le dit déjà).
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
          if (this.state().kind !== 'loaded') {
            return;
          }
          this.modeAnnouncement.set(
            live
              ? { key: 'rides.detail.mode.announceLive' }
              : {
                  key: 'rides.detail.mode.announceFallback',
                  params: { seconds: String(RIDE_DETAIL_REFRESH_SECONDS) },
                },
          );
        }
      });
    });
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.closeLive();
      this.refunds.close();
      this.announcement.cancel();
      this.modeAnnouncement.cancel();
      this.request?.unsubscribe();
      this.silentRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    // Abonné avant la lecture : rien de ce qui change ensuite n'est manqué (la fusion par
    // `revision` écarte ce que la lecture a déjà).
    this.modeSource.set(this.realtime.modeOf(rideStatusTopic(this.rideId())));
    this.openLive();
    this.load();
  }

  /** Lecture de la course (aussi « Réessayer ») ; le focus revient au détail. */
  protected retry(): void {
    this.load();
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected startRefund(payment: Payment): void {
    this.outcome.set(null);
    this.outcomeKey.emit(null);
    this.paymentsRead.set(false);
    this.refunding.set(payment);
  }

  protected startOutcome(refund: Refund): void {
    this.outcome.set(null);
    this.outcomeKey.emit(null);
    this.paymentsRead.set(false);
    this.recording.set(refund);
  }

  /** Paiement d'un remboursement, s'il est affiché. */
  protected paymentOf(refund: Refund): Payment | null {
    return this.paymentsFeed.items().find((payment) => payment.id === refund.paymentId) ?? null;
  }

  /**
   * Retour de la saisie de l'issue : la course est relue, et les sections, recréées, relisent
   * paiements et remboursements.
   */
  protected endOutcome(refund: Refund | null = null): void {
    this.recording.set(null);
    this.noted.set(true);
    this.outcome.set(refund);
    this.outcomeKey.emit(refund ? refundNotedKey(refund) : null);
    this.refresh();
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  /** Retour au détail : les sections sont recréées et relisent paiements et remboursements. */
  protected endRefund(refund: Refund | null = null): void {
    this.refunding.set(null);
    this.noted.set(false);
    this.outcome.set(refund);
    this.outcomeKey.emit(refund ? refundOutcomeKey(refund) : null);
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  protected refundOutcome(refund: Refund): string {
    return this.noted() ? refundNotedKey(refund) : refundOutcomeKey(refund);
  }

  /** « Actualiser » : relit les paiements et les remboursements, l'annonce précédente retirée. */
  protected refreshRefunds(): void {
    this.outcome.set(null);
    this.paymentsSection()?.load();
    this.refunds.load();
  }

  /** Message de l'échec : une course introuvable a son propre message. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'rides.detail.notFound' : null;
  }

  /** Réessayer a un sens après une coupure, une erreur du serveur ou un refus passager. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  /**
   * Abonnement à `/topic/rides/{rideId}/status` (messages et sessions), sans effet s'il est déjà
   * ouvert. Sans rôle admis, le service n'ouvre aucune connexion et le mode est `fallback`.
   */
  private openLive(): void {
    if (this.liveSubscriptions) {
      return;
    }
    const topic = rideStatusTopic(this.rideId());
    const subscriptions = new Subscription();
    subscriptions.add(
      this.realtime.connectedTo(topic).subscribe(() => {
        this.sessions += 1;
        this.resyncDue = true;
        this.refresh();
      }),
    );
    subscriptions.add(this.realtime.watch(topic).subscribe((message) => this.onMessage(message)));
    this.liveSubscriptions = subscriptions;
  }

  /**
   * Refus d'accès (401 ou 403) ou fermeture du volet : désabonnement, et l'état reçu en attente
   * est oublié. Plus aucun message de la course ne parvient au volet.
   */
  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.received = null;
    this.paymentsFeed.close();
    this.timedOut.set(false);
  }

  /**
   * Message de `/topic/rides/{rideId}/status` : l'état de la course (`data.ride`, règle 3) et le
   * paiement (`data.payment`, règle 4) s'appliquent chacun selon sa règle, l'un sans l'autre. Un
   * message d'une autre course, ou dont l'un des deux objets n'est pas celui de cette course, est
   * ignoré en entier.
   */
  private onMessage(message: RealtimeEnvelope): void {
    const rideId = this.rideId();
    const claimed = message.data['rideId'];
    if (claimed !== undefined && claimed !== rideId) {
      return;
    }
    const ride = rideFromRideMessage(message);
    // Un message de paiement sans état de course valide pour cette course est mal formé : écarté
    // en entier, paiement compris (une course périmée, elle, reste valide et suit la règle 3).
    if (ride === null ? message.type.startsWith('PAYMENT_') : ride.id !== rideId) {
      return;
    }
    // Sans le rôle de `listRidePayments`, aucun paiement n'est gardé.
    const payment = this.auth.hasAnyRole(RIDE_PAYMENT_ROLES)
      ? paymentFromMessage(message, rideId)
      : null;
    if (message.type === 'PAYMENT_TIMEOUT') {
      this.timedOut.set(true);
    }
    const change = payment === null ? null : this.paymentsFeed.apply(payment, 'message');
    const current = this.state();
    if (current.kind === 'loading') {
      if (ride !== null) {
        this.received = newerRide(this.received ?? undefined, ride);
      }
    } else if (current.kind === 'loaded') {
      this.show(current.ride, ride, change);
    }
  }

  /**
   * Remplace la course affichée par `incoming` si sa `revision` est strictement supérieure. Une
   * seule annonce par changement : le statut de la course, sinon l'état de son paiement (de la
   * course, sinon du paiement reçu).
   */
  private show(shown: Ride, incoming: Ride | null, change: PaymentChange | null = null): void {
    const applied = incoming !== null && newerRide(shown, incoming) === incoming;
    if (applied) {
      this.state.set({ kind: 'loaded', ride: incoming });
      this.now.set(Date.now());
      if (incoming.status !== shown.status) {
        this.announcement.set({
          key: 'rides.detail.announce.status',
          statusKey: rideStatusKey(incoming.status),
        });
        return;
      }
      if (incoming.paymentStatus && incoming.paymentStatus !== shown.paymentStatus) {
        this.announcePayment(incoming.paymentStatus);
        return;
      }
    }
    if (change !== null && change.kind !== 'none' && change.from !== change.to) {
      this.announcePayment(change.to);
    }
  }

  private announcePayment(status: string): void {
    this.announcement.set({
      key: 'rides.detail.announce.paymentStatus',
      statusKey: ridePaymentStatusKey(status),
    });
  }

  /**
   * Paiement en retard : course terminée sans paiement réussi dont le délai d'attente est dépassé,
   * selon l'échéance de la course ou un `PAYMENT_TIMEOUT` reçu.
   */
  protected paymentOverdue(ride: Ride): boolean {
    if (ride.status !== 'TERMINEE' || ride.paymentStatus === 'SUCCEEDED') {
      return false;
    }
    if (this.timedOut()) {
      return true;
    }
    const deadline = ride.mobilePaymentDeadlineAt ? Date.parse(ride.mobilePaymentDeadlineAt) : NaN;
    return !Number.isNaN(deadline) && this.now() >= deadline;
  }

  private load(): void {
    this.request?.unsubscribe();
    this.silentRequest?.unsubscribe();
    this.silentRequest = undefined;
    this.rereadAfter = false;
    this.refreshFailed.set(false);
    this.state.set({ kind: 'loading' });
    this.announcement.set({ key: 'rides.detail.loading' });
    const startedAt = this.sessions;
    this.request = this.rideApi.getRide(this.rideId()).subscribe({
      next: (ride) => {
        // Un message reçu pendant la lecture, plus récent que la réponse, la remplace.
        const received = this.received;
        this.received = null;
        const shown = received !== null && received.revision > ride.revision ? received : ride;
        this.state.set({ kind: 'loaded', ride: shown });
        this.announcement.set({ key: 'rides.detail.loaded' });
        if (startedAt === this.sessions) {
          this.resyncDue = false;
        } else {
          // Une session s'est ouverte pendant la lecture : ce qu'elle a pu manquer est relu.
          this.refresh();
        }
      },
      error: (failure: unknown) => {
        // Les messages reçus du serveur ne sont jamais affichés tels quels.
        this.showError({ ...toApiError(failure), fieldErrors: [] });
      },
    });
  }

  /** Erreur affichée à la place de la course ; un refus d'accès ferme aussi le direct. */
  private showError(error: ApiError): void {
    if (isAccessRefusal(error)) {
      this.closeLive();
      this.refunds.close();
      this.refunding.set(null);
      this.recording.set(null);
      this.outcome.set(null);
      this.busy.emit(false);
    }
    this.state.set({ kind: 'error', error });
    // Le message d'erreur porte seul l'annonce, par le focus (`ErrorAlert` dans un volet).
    this.announcement.set(null);
    this.modeAnnouncement.set(null);
    afterNextRender(() => focusErrorAlertIn(this.panel().nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /**
   * Relecture de la course sans l'effacer : rattrapage après un abonnement (section 5, étape 5) ou
   * repli sans direct. La réponse suit la règle de fusion ; un refus 401 ou 403 efface la course
   * et ferme le direct, toute autre erreur laisse la course affichée avec une note.
   */
  private refresh(): void {
    if (this.state().kind !== 'loaded') {
      // Première lecture en cours (elle relit si une session s'ouvre pendant ce temps) ou en échec.
      return;
    }
    if (this.silentRequest) {
      this.rereadAfter = true;
      return;
    }
    const startedAt = this.sessions;
    this.silentRequest = this.rideApi.getRide(this.rideId()).subscribe({
      next: (ride) => {
        this.silentRequest = undefined;
        if (startedAt === this.sessions) {
          this.resyncDue = false;
        }
        this.refreshFailed.set(false);
        const current = this.state();
        if (current.kind === 'loaded') {
          this.show(current.ride, ride);
        }
        this.readDone();
      },
      error: (failure: unknown) => {
        this.silentRequest = undefined;
        const error: ApiError = { ...toApiError(failure), fieldErrors: [] };
        if (isAccessRefusal(error)) {
          this.showError(error);
          return;
        }
        // La course affichée reste ; le premier échec après une lecture réussie est annoncé une fois.
        if (!this.refreshFailed()) {
          this.refreshFailed.set(true);
          this.announcement.set({ key: 'rides.detail.refreshFailed' });
        }
        this.readDone();
      },
    });
  }

  private readDone(): void {
    if (this.rereadAfter) {
      this.rereadAfter = false;
      this.refresh();
    }
  }

  /**
   * Tour du minuteur : sans direct, la course est relue ; en direct, seul un rattrapage encore dû
   * (relecture d'abonnement en échec) est réessayé. Rien pendant une lecture ou onglet masqué.
   */
  private tick(): void {
    this.now.set(Date.now());
    if (
      this.state().kind !== 'loaded' ||
      this.silentRequest ||
      this.document.visibilityState === 'hidden'
    ) {
      return;
    }
    // Connexion en cours (au plus le délai toléré d'une coupure) : la course vient d'être lue.
    if (this.mode() === 'fallback' || (this.live() && this.resyncDue)) {
      this.refresh();
    }
  }
}

/** Phrase qui dit l'issue d'un remboursement enregistré, selon son statut. */
function refundOutcomeKey(refund: Refund): string {
  const status: string = refund.status;
  return ['PENDING', 'SUCCEEDED', 'FAILED', 'UNCONFIRMED'].includes(status)
    ? `rides.detail.refunds.outcome.${status}`
    : 'rides.detail.refunds.outcome.unknown';
}

/** Phrase qui dit l'issue notée par le support. */
function refundNotedKey(refund: Refund): string {
  return refund.status === 'SUCCEEDED' || refund.status === 'FAILED'
    ? `rides.detail.refunds.issue.noted.${refund.status}`
    : 'rides.detail.refunds.outcome.unknown';
}
