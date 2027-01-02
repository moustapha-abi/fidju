import { DOCUMENT } from '@angular/common';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi } from '../../../api/payment-api.service';
import { Payment } from '../../../api/payment.models';
import { ApiError, toApiError } from '../../../api/problem';
import {
  Refund,
  REFUND_OUTCOME_LIMITS,
  RefundOutcomeRecord,
  RefundRecordedOutcome,
} from '../../../api/refund.models';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { trimmed } from '../../../shared/form-helpers';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { exactXof, ridePaymentMethodKey, rideRefundPaymentKey } from '../ride-format';
import { RideRefunds } from './ride-refunds-store';

/** Ce que propose l'écran après un échec. */
export type OutcomeRefusalAction = 'reread' | 'resend' | 'reconnect' | 'denied';

export interface OutcomeRefusal {
  readonly error: ApiError;
  readonly messageKey: string;
  readonly adviceKey: string | null;
  readonly action: OutcomeRefusalAction;
}

type OutcomeField = 'comment' | 'providerReference';

const KEYS = 'rides.detail.refunds.issue.refusal';

/**
 * Suite d'un échec de `recordRefundOutcome`. Sans réponse, erreur du serveur, `429` ou demande
 * encore en cours : l'issue a pu être enregistrée, la même saisie peut être renvoyée avec la même
 * clé. Sinon, la course se relit. Aucun texte reçu du serveur n'est affiché.
 */
export function refundOutcomeRefusal(error: ApiError): OutcomeRefusal {
  const refusal = (
    messageKey: string,
    action: OutcomeRefusalAction,
    adviceKey: string | null = null,
  ): OutcomeRefusal => ({ error, messageKey, adviceKey, action });
  const uncertain = (messageKey: string) => refusal(messageKey, 'resend', `${KEYS}.resendAdvice`);
  if (error.status === 0) {
    return uncertain(`${KEYS}.noResponse`);
  }
  if (error.status >= 500) {
    return uncertain(`${KEYS}.serverError`);
  }
  if (error.status === 429) {
    return uncertain('errors.rateLimited');
  }
  if (error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS') {
    return uncertain('errors.requestInProgress');
  }
  if (error.status === 401) {
    return refusal('errors.unauthenticated', 'reconnect');
  }
  if (error.status === 403) {
    return refusal(`${KEYS}.forbidden`, 'denied');
  }
  if (error.code === 'REFUND_OUTCOME_NOT_ALLOWED') {
    return refusal(`${KEYS}.notAllowed`, 'reread', `${KEYS}.notAllowedAdvice`);
  }
  return refusal(error.status === 404 ? `${KEYS}.notFound` : `${KEYS}.rejected`, 'reread');
}

/**
 * Saisie de l'issue d'un remboursement Wave resté « à vérifier » (L1-PAY-03, proposition 80),
 * par le support, dans le volet de la course : choix sans présélection, référence chez Wave pour
 * « Wave a remboursé » seulement, vérification obligatoire, confirmation dans les deux cas, puis
 * envoi et refus. Rien n'est envoyé ni mis en file sans réseau. La référence et la vérification ne
 * sont ni journalisées ni gardées après la fermeture de la saisie.
 */
@Component({
  selector: 'fj-refund-outcome-form',
  imports: [
    BackHome,
    BusyButton,
    DakarDateTimePipe,
    ErrorAlert,
    IntegerPipe,
    ReactiveFormsModule,
    TranslatePipe,
  ],
  templateUrl: './refund-outcome-form.html',
  styleUrls: ['./ride-detail.css', './refund-form.css', './refund-outcome-form.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RefundOutcomeForm implements OnInit {
  /** Remboursement à vérifier, renvois épuisés. */
  readonly refund = input.required<Refund>();
  /** Paiement remboursé, s'il est affiché par la section « Paiements ». */
  readonly payment = input<Payment | null>(null);
  /** Porte la clé d'idempotence, gardée d'une saisie à l'autre. */
  readonly store = input.required<RideRefunds>();
  /** Retour à la course, sans issue connue : la course est relue. */
  readonly back = output<void>();
  /** Issue notée : le remboursement dans son nouvel état. */
  readonly saved = output<Refund>();
  /** Envoi en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();

  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

  protected readonly limits = REFUND_OUTCOME_LIMITS;
  protected readonly outcomes: readonly RefundRecordedOutcome[] = ['SUCCEEDED', 'FAILED'];
  protected readonly xof = exactXof;

  protected readonly form = inject(NonNullableFormBuilder).group({
    outcome: ['' as RefundRecordedOutcome | '', Validators.required],
    providerReference: [
      '',
      [Validators.required, trimmed, Validators.maxLength(REFUND_OUTCOME_LIMITS.referenceMax)],
    ],
    comment: [
      '',
      [Validators.required, trimmed, Validators.maxLength(REFUND_OUTCOME_LIMITS.commentMax)],
    ],
  });

  protected readonly step = signal<'form' | 'confirm' | 'refused'>('form');
  protected readonly sending = signal(false);
  protected readonly online = signal(true);
  protected readonly refusal = signal<OutcomeRefusal | null>(null);
  /** Champs refusés par le serveur (`400` ou `422 REFUND_PROVIDER_REFERENCE_REQUIRED`). */
  protected readonly refused = signal<ReadonlySet<OutcomeField>>(new Set());
  /** Corps de la saisie confirmée ; le renvoi porte exactement le même. */
  protected readonly body = signal<RefundOutcomeRecord | null>(null);

  constructor() {
    this.form.valueChanges.subscribe(() => this.refused.set(new Set()));
    // La référence n'a de sens que pour « Wave a remboursé » : elle n'est pas gardée autrement.
    this.form.controls.outcome.valueChanges.subscribe((outcome) => {
      if (outcome === 'FAILED') {
        this.form.controls.providerReference.reset();
      }
    });
    const view = inject(DOCUMENT).defaultView;
    const update = () => this.online.set(view?.navigator.onLine !== false);
    update();
    view?.addEventListener('online', update);
    view?.addEventListener('offline', update);
    inject(DestroyRef).onDestroy(() => {
      view?.removeEventListener('online', update);
      view?.removeEventListener('offline', update);
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.focus('[data-outcome-focus]');
  }

  protected methodKey(): string {
    const payment = this.payment();
    return payment ? rideRefundPaymentKey(payment) : ridePaymentMethodKey(this.refund().method);
  }

  protected edit(): void {
    this.step.set('form');
    this.focus('[data-outcome-focus]');
  }

  /** « Vérifier » : contrôle des champs, puis confirmation. */
  protected check(): void {
    if (!this.online()) {
      return;
    }
    const { outcome, providerReference, comment } = this.form.controls;
    const succeeded = outcome.value === 'SUCCEEDED';
    const invalid = [outcome, ...(succeeded ? [providerReference] : []), comment].filter(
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
      outcome: outcome.value as RefundRecordedOutcome,
      comment: comment.value.trim(),
      ...(succeeded ? { providerReference: providerReference.value.trim() } : {}),
    });
    this.step.set('confirm');
    this.focus('[data-outcome-confirm]');
  }

  /** Envoi, et renvoi de la même saisie après une réponse non reçue. */
  protected send(): void {
    const body = this.body();
    if (!body || this.sending() || !this.online()) {
      return;
    }
    const refundId = this.refund().id;
    const key = this.store().outcomeKey;
    this.sending.set(true);
    this.busy.emit(true);
    this.request = this.paymentApi
      .recordRefundOutcome(refundId, body, key.for({ refundId, ...body }))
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

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    this.store().outcomeKey.afterFailure(error);
    this.sending.set(false);
    const fields = new Set(error.fieldErrors.map((item) => item.field));
    if (error.code === 'REFUND_PROVIDER_REFERENCE_REQUIRED') {
      fields.add('providerReference');
    }
    const shown: readonly OutcomeField[] =
      this.body()?.outcome === 'SUCCEEDED' ? ['providerReference', 'comment'] : ['comment'];
    const flagged = shown.filter((field) => fields.has(field));
    if (flagged.length > 0 && (error.status === 400 || error.status === 422)) {
      this.refused.set(new Set(flagged));
      this.step.set('form');
      this.focus('[aria-invalid="true"]');
    } else {
      // Les messages reçus du serveur ne sont jamais affichés tels quels.
      this.refusal.set(refundOutcomeRefusal({ ...error, fieldErrors: [] }));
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
