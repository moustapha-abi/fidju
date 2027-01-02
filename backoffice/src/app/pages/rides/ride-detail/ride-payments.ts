import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi } from '../../../api/payment-api.service';
import { Payment } from '../../../api/payment.models';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { declaredGap, Gap } from '../../cash-handovers/cash-format';
import {
  exactXof,
  RIDE_PAYMENT_REASON_ROLES,
  RIDE_PAYMENT_ROLES,
  ridePaymentChannel,
  ridePaymentFailureKey,
  ridePaymentMethodKey,
  ridePaymentStatusClass,
  ridePaymentStatusKey,
  ridePaymentVehicleLabel,
} from '../ride-format';
import { reducedRestPayment, RidePaymentsFeed } from './ride-payments-feed';

/** Sous un paiement : le bouton « Rembourser », ou la raison pour laquelle il n'y en a pas. */
export type RefundOffer =
  { readonly kind: 'offer' } | { readonly kind: 'blocked'; readonly messageKey: string };

/** Taille d'une page des paiements (`limit`, de 1 à 100 dans le contrat) : une course en a peu. */
export const RIDE_PAYMENTS_PAGE_SIZE = 50;

interface PaymentsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly nextCursor: string | null;
  /** Échec de la première page ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL: PaymentsState = {
  kind: 'loading',
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * Paiements d'une course (L1-PAY-01), dans son volet de détail : une carte par tentative lue par
 * `listRidePayments`, de la plus ancienne à la plus récente, page par page.
 *
 * Chaque carte donne le mode (espèces, Wave, Orange Money), l'état du paiement, le montant en FCFA
 * entiers, l'heure de création et, une fois le paiement terminé, l'heure de fin (fuseau
 * `Africa/Dakar`). Pour un encaissement en espèces dont le montant dû est connu, l'écart avec le
 * montant encaissé est dit en clair ; le montant remboursé n'est montré que s'il n'est pas nul.
 *
 * Le motif d'écart (`discrepancyReason`) est un texte libre saisi par le chauffeur : il n'est
 * montré qu'au gestionnaire de flotte et à l'administrateur, seuls rôles auxquels le contrat le
 * sert, par l'interpolation d'Angular (jamais `innerHTML`), et il n'est jamais journalisé.
 * Minimisation : ni référence du fournisseur, ni adresse de paiement, ni identifiant de paiement,
 * ni identifiant de compte n'est affiché. L'auteur n'est montré (nom affiché du chauffeur) que pour
 * une déclaration « payé par Wave » par le QR du tricycle (`channel` à `MERCHANT_QR_DECLARATION`,
 * L1-RID-03), avec son tricycle et ses deux heures ; `recordedBy` est réduit au rôle et au nom
 * affiché dès la lecture REST, comme pour les messages.
 *
 * En direct (L1-RID-04, L1-PAY-02) : la liste affichée est celle du flux `RidePaymentsFeed` que le
 * volet alimente avec les `PAYMENT_STATUS_CHANGED` et `PAYMENT_RECEIVED` de la course
 * (`docs/api/websocket.md`, section 3.4) et que les réponses de `listRidePayments` alimentent aussi,
 * selon la même règle de fusion par `payment.revision` (section 2, règle 4) : un paiement reçu par
 * message pendant la première lecture est gardé, un paiement inconnu est ajouté à sa place, un état
 * plus ancien est ignoré, et le motif d'écart reçu par REST n'est jamais effacé par un message. Ces
 * changements sont annoncés par le volet (zone `aria-live` du détail), pas par cette section. Un
 * refus 401 ou 403 d'une page (première ou suivante) ferme le flux : plus aucun paiement n'est gardé ni affiché.
 *
 * La section n'existe pas, et la route n'est pas appelée, pour un compte sans l'un des rôles de
 * `listRidePayments`. Un échec reste dans cette section : le reste du volet est déjà affiché. Le
 * message s'annonce de lui-même (`role="alert"`), sans prendre le focus.
 */
@Component({
  selector: 'fj-ride-payments',
  imports: [BackHome, TranslatePipe, ErrorAlert, DakarDateTimePipe, IntegerPipe, BusyButton],
  templateUrl: './ride-payments.html',
  // Sections, titres, récapitulatifs et états communs avec le détail de la course.
  styleUrls: ['./ride-detail.css', './ride-payments.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RidePayments implements OnInit {
  /** Course affichée dans le volet. */
  readonly rideId = input.required<string>();
  /**
   * Flux des paiements de la course, alimenté par le volet avec les messages reçus. Absent : la
   * section n'a que ses propres lectures.
   */
  readonly feed = input<RidePaymentsFeed | undefined>(undefined);
  /**
   * Remboursement d'un paiement (L1-PAY-03) : `null` ou absent, rien n'est montré sous le paiement
   * (rôle sans l'action, course non payée).
   */
  readonly refundOffer = input<((payment: Payment) => RefundOffer | null) | null>(null);
  /** « Rembourser » sur un paiement. */
  readonly refundRequested = output<Payment>();
  /** La première page vient d'être lue (`true`) ou se relit (`false`). */
  readonly read = output<boolean>();

  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

  protected readonly state = signal<PaymentsState>(INITIAL);
  private readonly ownFeed = new RidePaymentsFeed();
  private readonly source = computed(() => this.feed() ?? this.ownFeed);
  /** Paiements affichés, par date de création croissante, une fois la première page lue. */
  protected readonly items = computed<readonly Payment[]>(() =>
    this.state().kind === 'loaded' ? this.source().items() : [],
  );
  /** Zone d'annonce de la section : chargement, puis nombre de paiements affichés. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Le compte lit les paiements d'une course (`x-roles` de `listRidePayments`). */
  protected readonly allowed = computed(() => this.auth.hasAnyRole(RIDE_PAYMENT_ROLES));
  /** Le compte reçoit le motif d'écart (gestionnaire de flotte, administrateur). */
  protected readonly canSeeReason = computed(() => this.auth.hasAnyRole(RIDE_PAYMENT_REASON_ROLES));

  protected readonly methodKey = ridePaymentMethodKey;
  protected readonly failureKey = ridePaymentFailureKey;
  protected readonly statusKey = ridePaymentStatusKey;
  protected readonly statusClass = ridePaymentStatusClass;
  protected readonly xof = exactXof;
  protected readonly vehicleLabel = ridePaymentVehicleLabel;

  private readonly moreButton = viewChild<ElementRef<HTMLButtonElement>>('moreButton');

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  protected countKey(count: number): string {
    return count === 1 ? 'rides.detail.payments.countOne' : 'rides.detail.payments.countMany';
  }

  /**
   * Première page (aussi « Réessayer » après l'échec de la première page, et la relecture demandée
   * par la section « Remboursements »).
   */
  load(): void {
    this.request?.unsubscribe();
    if (!this.allowed()) {
      return;
    }
    this.state.set(INITIAL);
    this.read.emit(false);
    this.announcement.set({ key: 'rides.detail.payments.loading' });
    this.request = this.paymentApi
      .listRidePayments(this.rideId(), { limit: RIDE_PAYMENTS_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          // Les paiements déjà reçus par message gardent leur état s'il est plus récent (règle 4).
          this.absorb(page.items);
          this.state.set({ ...INITIAL, kind: 'loaded', nextCursor: page.nextCursor });
          this.read.emit(true);
          this.announcement.set(this.summary(this.source().items().length));
        },
        error: (failure: unknown) => {
          // Les messages reçus du serveur ne sont jamais affichés tels quels.
          const error = cleaned(failure);
          this.refuseAccess(error);
          this.state.set({ ...INITIAL, kind: 'error', error });
          // Le message d'erreur s'annonce de lui-même (`role="alert"`).
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous les paiements déjà affichés. */
  protected loadMore(): void {
    const state = this.state();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    const firstNew = this.source().items().length;
    this.state.set({ ...state, error: null, loadingMore: true });
    this.announcement.set({ key: 'rides.detail.payments.loadingMore' });
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listRidePayments(this.rideId(), { cursor, limit: RIDE_PAYMENTS_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          this.absorb(page.items);
          const buttonHadFocus = hasFocus(this.moreButton()?.nativeElement);
          this.state.set({ ...latest, nextCursor: page.nextCursor, loadingMore: false });
          this.announcement.set(this.summary(this.source().items().length));
          // Le bouton a disparu avec la dernière page : le focus va au premier paiement ajouté.
          if (buttonHadFocus && !page.nextCursor) {
            this.focusItem(firstNew);
          }
        },
        error: (failure: unknown) => {
          const error = cleaned(failure);
          if (this.refuseAccess(error)) {
            // Refus d'accès : plus aucun paiement n'est gardé ni affiché, comme pour la première page.
            this.state.set({ ...INITIAL, kind: 'error', error });
          } else {
            this.state.set({ ...this.state(), error, retry: 'more', loadingMore: false });
          }
          this.announcement.set(null);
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

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Message de l'échec : des paiements introuvables (404) ont leur propre message, neutre. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'rides.detail.payments.notFound' : null;
  }

  /** Réessayer a un sens après une coupure ou une erreur du serveur. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  /**
   * Écart d'un encaissement en espèces : montant encaissé moins montant dû, calcul d'affichage
   * seulement. `null` pour un paiement mobile (le montant demandé est le montant dû) ou si l'un
   * des montants manque ou n'est pas un entier exact.
   */
  protected gap(payment: Payment): Gap | null {
    return payment.method === 'CASH' ? declaredGap(payment.amountXof, payment.amountDueXof) : null;
  }

  /**
   * Paiement Wave déclaré par le chauffeur avec le QR fixe du marchand (`channel` à
   * `MERCHANT_QR_DECLARATION`), non confirmé par Wave. Un canal absent se lit selon le mode ; un
   * canal inconnu du client s'affiche comme un paiement ordinaire.
   */
  protected isDeclaration(payment: Payment): boolean {
    return ridePaymentChannel(payment) === 'MERCHANT_QR_DECLARATION';
  }

  /** Auteur de la déclaration, par son nom affiché ; jamais son identifiant de compte. */
  protected recorder(payment: Payment): string | null {
    const name = payment.recordedBy?.displayName;
    return typeof name === 'string' && name.trim() !== '' ? name : null;
  }

  /** Une déclaration réussie se dit « Déclaré payé », pas « Réussi » : Wave ne l'a pas confirmée. */
  protected statusLabelKey(payment: Payment): string {
    return this.isDeclaration(payment) && payment.status === 'SUCCEEDED'
      ? 'rides.detail.payments.declaration.status'
      : ridePaymentStatusKey(payment.status);
  }

  /** Motif d'écart à montrer : seulement aux rôles qui le reçoivent, et seulement s'il existe. */
  protected reason(payment: Payment): string | null {
    const reason = payment.discrepancyReason;
    return this.canSeeReason() && typeof reason === 'string' && reason.trim() !== ''
      ? reason
      : null;
  }

  /** Réponse REST fusionnée avec ce que les messages ont déjà apporté (règle 4). */
  private absorb(page: readonly Payment[]): void {
    for (const payment of page) {
      this.source().apply(reducedRestPayment(payment), 'rest');
    }
  }

  /** Refus 401 ou 403 : plus aucun paiement n'est gardé, ni reçu par message ensuite. */
  private refuseAccess(error: ApiError): boolean {
    const refused = error.status === 401 || error.status === 403;
    if (refused) {
      this.source().close();
    }
    return refused;
  }

  private summary(count: number): Notice {
    if (count === 0) {
      return { key: 'rides.detail.payments.empty' };
    }
    return { key: this.countKey(count), params: { count: String(count) } };
  }

  private focusItem(index: number): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelectorAll<HTMLElement>('[data-ride-payment]')
          .item(index)
          ?.focus(),
      { injector: this.injector },
    );
  }
}

/** Erreur sans les messages de champ reçus du serveur. */
function cleaned(failure: unknown): ApiError {
  return { ...toApiError(failure), fieldErrors: [] };
}

function hasFocus(element: HTMLElement | undefined): boolean {
  return !!element && element.ownerDocument.activeElement === element;
}
