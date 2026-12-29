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
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi } from '../../../api/payment-api.service';
import { Payment } from '../../../api/payment.models';
import { ApiError, toApiError } from '../../../api/problem';
import { Refund, REFUND_LIMITS, RefundCreate, RefundMode } from '../../../api/refund.models';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { trimmed } from '../../../shared/form-helpers';
import { IntegerPipe } from '../../../shared/format.pipes';
import { canRefundThroughProvider, rideRefundModeKey, rideRefundPaymentKey } from '../ride-format';
import { RideRefunds } from './ride-refunds-store';

/** Ce que propose l'écran après un échec. */
export type RefusalAction = 'reread' | 'resend' | 'manual' | 'reconnect' | 'denied';

export interface Refusal {
  readonly error: ApiError;
  readonly messageKey: string;
  readonly adviceKey: string | null;
  readonly action: RefusalAction;
}

/** Refus du contrat : message propre et suite proposée. */
const REFUSALS: Readonly<Record<string, Omit<Refusal, 'error'>>> = {
  REFUND_PENDING: {
    messageKey: 'rides.detail.refunds.refusal.pending',
    adviceKey: 'rides.detail.refunds.refusal.pendingAdvice',
    action: 'reread',
  },
  REFUND_ALREADY_REFUNDED: {
    messageKey: 'rides.detail.refunds.refusal.alreadyRefunded',
    adviceKey: null,
    action: 'reread',
  },
  REFUND_NOT_ALLOWED: {
    messageKey: 'rides.detail.refunds.refusal.notAllowed',
    adviceKey: null,
    action: 'reread',
  },
  REFUND_PARTIAL_NOT_ALLOWED: {
    messageKey: 'rides.detail.refunds.refusal.partial',
    adviceKey: null,
    action: 'reread',
  },
  REFUND_PROVIDER_NOT_SUPPORTED: {
    messageKey: 'rides.detail.refunds.refusal.provider',
    adviceKey: 'rides.detail.refunds.refusal.providerAdvice',
    action: 'manual',
  },
};

/**
 * Suite d'un échec de `createRefund`. Sans réponse, erreur du serveur, `429` ou demande encore en
 * cours : le remboursement a pu être enregistré, seule la même demande est renvoyée, avec la même
 * clé. Aucun texte reçu du serveur n'est affiché.
 */
export function refundRefusal(error: ApiError): Refusal {
  const uncertain = (messageKey: string): Refusal => ({
    error,
    messageKey,
    adviceKey: 'rides.detail.refunds.refusal.resendAdvice',
    action: 'resend',
  });
  if (error.status === 0) {
    return uncertain('rides.detail.refunds.refusal.noResponse');
  }
  if (error.status >= 500) {
    return uncertain('rides.detail.refunds.refusal.serverError');
  }
  if (error.status === 429) {
    return uncertain('errors.rateLimited');
  }
  if (error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS') {
    return uncertain('errors.requestInProgress');
  }
  const simple = (messageKey: string, action: RefusalAction): Refusal => ({
    error,
    messageKey,
    adviceKey: null,
    action,
  });
  if (error.status === 401) {
    return simple('errors.unauthenticated', 'reconnect');
  }
  if (error.status === 403) {
    return simple('rides.detail.refunds.refusal.forbidden', 'denied');
  }
  const known = error.code ? REFUSALS[error.code] : undefined;
  if (known) {
    return { error, ...known };
  }
  return simple(
    error.status === 404
      ? 'rides.detail.refunds.refusal.notFound'
      : 'rides.detail.refunds.refusal.rejected',
    'reread',
  );
}

/**
 * Remboursement d'un paiement (L1-PAY-03, maquette 12) : saisie, confirmation, envoi et refus,
 * dans le volet de la course. Montant total, non modifiable ; choix du mode pour un paiement Wave
 * en ligne seulement, sans présélection ; motif obligatoire ; détail obligatoire pour un
 * remboursement noté à la main. Le motif et le détail ne sont ni journalisés ni gardés après la
 * fermeture de la saisie.
 */
@Component({
  selector: 'fj-refund-form',
  imports: [
    BackHome,
    BusyButton,
    ErrorAlert,
    FieldMessage,
    IntegerPipe,
    ReactiveFormsModule,
    TranslatePipe,
  ],
  templateUrl: './refund-form.html',
  styleUrls: ['./ride-detail.css', './refund-form.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RefundForm implements OnInit {
  /** Paiement réussi à rembourser, en totalité. */
  readonly payment = input.required<Payment>();
  /** Porte la clé d'idempotence, gardée d'une saisie à l'autre. */
  readonly store = input.required<RideRefunds>();
  /** Retour à la course, sans remboursement connu. */
  readonly back = output<void>();
  /** Réponse `201` : le remboursement, dans son état du moment. */
  readonly saved = output<Refund>();
  /** Envoi en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();

  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

  protected readonly limits = REFUND_LIMITS;
  protected readonly paymentKey = rideRefundPaymentKey;
  protected readonly modeKey = rideRefundModeKey;

  protected readonly form = inject(NonNullableFormBuilder).group({
    mode: ['' as RefundMode | '', Validators.required],
    reason: ['', [Validators.required, trimmed, Validators.maxLength(REFUND_LIMITS.reasonMax)]],
    manualDetails: [
      '',
      [Validators.required, trimmed, Validators.maxLength(REFUND_LIMITS.detailsMax)],
    ],
  });

  private readonly mode = toSignal(this.form.controls.mode.valueChanges, { initialValue: '' });
  protected readonly choiceOpen = computed(() => canRefundThroughProvider(this.payment()));
  protected readonly manual = computed(() => !this.choiceOpen() || this.mode() === 'MANUAL');

  protected readonly step = signal<'form' | 'confirm' | 'refused'>('form');
  protected readonly sending = signal(false);
  protected readonly refusal = signal<Refusal | null>(null);
  /** Champs refusés par le serveur (`400` ou `422 REFUND_DETAILS_REQUIRED`). */
  protected readonly refused = signal<ReadonlySet<string>>(new Set());
  /** Corps de la demande confirmée ; le renvoi porte exactement le même. */
  protected readonly body = signal<RefundCreate | null>(null);

  constructor() {
    this.form.valueChanges.subscribe(() => this.refused.set(new Set()));
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  ngOnInit(): void {
    if (!this.choiceOpen()) {
      this.form.controls.mode.setValue('MANUAL');
    }
    this.focus('[data-refund-focus]');
  }

  protected edit(): void {
    this.step.set('form');
    this.focus('[data-refund-focus]');
  }

  /** « Vérifier » : contrôle des champs, puis confirmation. */
  protected check(): void {
    const { mode, reason, manualDetails } = this.form.controls;
    const invalid = [mode, reason, ...(this.manual() ? [manualDetails] : [])].filter(
      (control) => control.invalid,
    );
    if (invalid.length > 0) {
      for (const control of invalid) {
        control.markAsTouched();
      }
      this.focus('[aria-invalid="true"]');
      return;
    }
    this.body.set({
      amountXof: this.payment().amountXof,
      reason: reason.value.trim(),
      mode: mode.value as RefundMode,
      ...(this.manual() ? { manualDetails: manualDetails.value.trim() } : {}),
    });
    this.step.set('confirm');
    this.focus('[data-refund-confirm]');
  }

  /** Envoi, et renvoi de la même demande après une réponse non reçue. */
  protected send(): void {
    const body = this.body();
    if (!body || this.sending()) {
      return;
    }
    const paymentId = this.payment().id;
    const key = this.store().key;
    this.sending.set(true);
    this.busy.emit(true);
    this.request = this.paymentApi
      .createRefund(paymentId, body, key.for({ paymentId, ...body }))
      .subscribe({
        next: (refund) => {
          key.reset();
          this.sending.set(false);
          this.busy.emit(false);
          this.saved.emit(refund);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  /** Wave indisponible : le motif est gardé, le remboursement se note à la main. */
  protected noteByHand(): void {
    this.form.controls.mode.setValue('MANUAL');
    this.form.controls.manualDetails.reset('');
    this.edit();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    this.store().key.afterFailure(error);
    this.sending.set(false);
    const fields = new Set(error.fieldErrors.map((item) => item.field));
    if (error.code === 'REFUND_DETAILS_REQUIRED') {
      fields.add('manualDetails');
    }
    const flagged = ['reason', 'manualDetails'].filter((field) => fields.has(field));
    if (flagged.length > 0 && (error.status === 400 || error.status === 422)) {
      this.refused.set(new Set(flagged));
      this.step.set('form');
      this.focus('[aria-invalid="true"]');
    } else {
      // Les messages reçus du serveur ne sont jamais affichés tels quels.
      this.refusal.set(refundRefusal({ ...error, fieldErrors: [] }));
      this.step.set('refused');
    }
    // Fin de l'envoi : le volet place le focus sur le message ou le champ refusé.
    this.busy.emit(false);
  }

  private focus(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }
}
