import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  OnInit,
  output,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { Payment } from '../../../api/payment.models';
import { ApiError } from '../../../api/problem';
import { Refund } from '../../../api/refund.models';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import {
  exactXof,
  isAwaitingSupport,
  isRefundablePayment,
  REFUND_OUTCOME_ROLES,
  rideCancelledByKey,
  rideRefundFailureKey,
  ridePaymentMethodKey,
  ridePaymentRefundBlock,
  rideRefundModeKey,
  rideRefundPaymentKey,
  rideRefundStatusClass,
  rideRefundStatusKey,
  rideRefundUnconfirmedKey,
} from '../ride-format';
import { RideRefunds } from './ride-refunds-store';

/** Carte d'un remboursement, avec le paiement concerné s'il est affiché et la nouvelle tentative. */
interface RefundCard {
  readonly refund: Refund;
  readonly payment: Payment | null;
  /** Paiement à rembourser de nouveau après cet échec, ou `null`. */
  readonly retry: Payment | null;
  /** « À vérifier » : ce que dit l'encadré, et la saisie de l'issue offerte ou non. */
  readonly check: RefundCheck | null;
}

/** Encadré d'un remboursement « à vérifier ». */
interface RefundCheck {
  readonly helpKey: string;
  /** Renvois épuisés, lu par un rôle qui ne note pas l'issue. */
  readonly supportOnly: boolean;
  readonly recordable: boolean;
}

/**
 * Section « Remboursements » du détail d'une course payée (L1-PAY-03), pour le support et
 * l'administrateur : une carte par demande, la plus récente en tête. Le motif, le détail et les
 * causes ne sont rendus que par l'interpolation d'Angular.
 */
@Component({
  selector: 'fj-ride-refunds',
  imports: [BackHome, BusyButton, DakarDateTimePipe, ErrorAlert, IntegerPipe, TranslatePipe],
  templateUrl: './ride-refunds.html',
  styleUrls: ['./ride-detail.css', './ride-payments.css', './ride-refunds.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RideRefundList implements OnInit {
  readonly store = input.required<RideRefunds>();
  /** Paiements de la course affichés par la section « Paiements ». */
  readonly payments = input<readonly Payment[]>([]);
  /** Les paiements viennent d'être lus : sans cela, aucune nouvelle tentative n'est offerte. */
  readonly paymentsRead = input(false);
  /** « Nouvelle tentative » après un échec. */
  readonly refundRequested = output<Payment>();
  /** « Noter l'issue » d'un remboursement à vérifier. */
  readonly outcomeRequested = output<Refund>();
  /** « Actualiser » ou « Réessayer » : le parent relit les paiements et les remboursements. */
  readonly refreshRequested = output<void>();

  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  protected readonly state = computed(() => this.store().state());
  protected readonly statusKey = rideRefundStatusKey;
  protected readonly statusClass = rideRefundStatusClass;
  protected readonly modeKey = rideRefundModeKey;
  protected readonly unconfirmedKey = rideRefundUnconfirmedKey;
  protected readonly failureKey = rideRefundFailureKey;
  protected readonly roleKey = rideCancelledByKey;
  protected readonly xof = exactXof;

  protected readonly cards = computed<readonly RefundCard[]>(() => {
    const items = this.state().items;
    const listRead = this.store().readable();
    const readable = listRead && this.paymentsRead();
    const support = this.auth.hasAnyRole(REFUND_OUTCOME_ROLES);
    return items.map((refund, index) => {
      const payment = this.payments().find((known) => known.id === refund.paymentId) ?? null;
      // Seulement sur la demande la plus récente du paiement, et si plus rien ne s'y oppose.
      const latest = items.findIndex((other) => other.paymentId === refund.paymentId) === index;
      const retry =
        refund.status === 'FAILED' &&
        latest &&
        readable &&
        payment !== null &&
        isRefundablePayment(payment) &&
        ridePaymentRefundBlock(payment, items) === null
          ? payment
          : null;
      return { refund, payment, retry, check: refundCheck(refund, support, listRead) };
    });
  });

  ngOnInit(): void {
    this.store().load();
  }

  protected methodKey(card: RefundCard): string {
    return card.payment
      ? rideRefundPaymentKey(card.payment)
      : ridePaymentMethodKey(card.refund.method);
  }

  /** « Actualiser » n'a de sens que tant que le résultat n'est pas connu. */
  protected awaiting(refund: Refund): boolean {
    return refund.status !== 'SUCCEEDED' && refund.status !== 'FAILED';
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected canRetryRead(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }
}

/**
 * Pendant les renvois à Wave, rien à noter. Ensuite, le support note l'issue, sur une liste à
 * jour seulement ; les autres lisent que seul le support le peut.
 */
function refundCheck(refund: Refund, support: boolean, listRead: boolean): RefundCheck | null {
  if (refund.status !== 'UNCONFIRMED') {
    return null;
  }
  const due = isAwaitingSupport(refund);
  const help = !due ? 'retrying' : support ? 'support' : 'other';
  return {
    helpKey: `rides.detail.refunds.unconfirmedHelp.${help}`,
    supportOnly: due && !support,
    recordable: due && support && listRead,
  };
}
