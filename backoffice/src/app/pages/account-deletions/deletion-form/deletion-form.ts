import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { AccountDeletionApi } from '../../../api/account-deletion-api.service';
import { AccountDeletionRequest } from '../../../api/account-deletion.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { dakarDateTimeUtc } from '../../../shared/dakar-time';
import { ErrorAlert } from '../../../shared/error-alert';
import { phoneDigits } from '../../../shared/phone';
import { SupIcon } from '../sup-icon';
import { SupText } from '../sup-text';

/** `AccountDeletionRequestCreate.requestReference` : motif et longueur du contrat. */
export const REFERENCE_PATTERN = /^[A-Za-z0-9._#/-]+$/;
export const REFERENCE_MAX_LENGTH = 64;

/** Refus de la référence : hors du motif du contrat, ou reprenant le numéro du compte. */
export function referenceError(reference: string, phoneNumber: string): string | null {
  if (!reference) return null;
  if (!REFERENCE_PATTERN.test(reference)) return 'bo.sup.referenceInvalide';
  const digits = reference.replace(/\D/g, '');
  return digits.includes(phoneDigits(phoneNumber)) ? 'bo.sup.referenceNumero' : null;
}

/** Refus de la date de réception : illisible, ou dans le futur (`400 VALIDATION_ERROR`). */
export function receivedAtError(value: string, now: number = Date.now()): string | null {
  if (!value) return null;
  const utc = dakarDateTimeUtc(value);
  if (!utc) return 'form.dateTime';
  return Date.parse(utc) > now ? 'bo.sup.recuFutur' : null;
}

/**
 * Message d'un échec de `createAccountDeletionRequest`. `doubt` : un envoi précédent est resté
 * sans réponse ; une erreur du serveur n'affirme alors plus que le compte est actif. Les erreurs
 * `502` et `504` viennent du frontal : la demande a pu être traitée.
 */
export function failureMessageKey(error: ApiError, doubt: boolean): string | null {
  switch (error.code) {
    case 'ACCOUNT_DELETION_RIDE_IN_PROGRESS':
      return 'bo.sup.courseActive';
    case 'ACCOUNT_DELETION_RIDE_UNPAID':
      return 'bo.sup.courseImpayee';
    case 'ACCOUNT_DELETION_IN_PROGRESS':
      return 'bo.sup.dejaLancee';
  }
  if (isUnanswered(error)) return 'bo.sup.incertain';
  if (error.status === 404) return 'bo.sup.aucun';
  if (error.status === 401 || error.status === 429) return null;
  return doubt && error.status >= 500 ? 'bo.sup.incertain' : 'bo.sup.erreur';
}

/** La réponse n'établit pas le résultat de l'envoi. */
export function isUnanswered(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status === 502 ||
    error.status === 504 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Volet « Supprimer ce compte passager » : canal « courriel », date de réception et référence
 * (contrat), vérification du titulaire cochée. Le courriel n'est jamais saisi.
 */
@Component({
  selector: 'fj-deletion-form',
  imports: [BusyButton, ErrorAlert, ReactiveFormsModule, SupIcon, SupText, TranslatePipe],
  templateUrl: './deletion-form.html',
  styleUrl: './deletion-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeletionForm {
  readonly userId = input.required<string>();
  /** Numéro du compte (E.164), pour refuser une référence qui le reprend. */
  readonly phoneNumber = input.required<string>();
  readonly idempotency = input.required<IdempotencyKey>();
  readonly launched = output<AccountDeletionRequest>();
  readonly cancelled = output<void>();
  readonly busy = output<boolean>();
  readonly uncertain = output<void>();
  /** Refus 403 : la page efface ses données. */
  readonly accessRefused = output<ApiError>();

  private readonly api = inject(AccountDeletionApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly maxLength = REFERENCE_MAX_LENGTH;
  protected readonly form = new FormGroup({
    receivedAt: new FormControl('', { nonNullable: true, validators: Validators.required }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFERENCE_MAX_LENGTH)],
    }),
    verified: new FormControl(false, { nonNullable: true, validators: Validators.requiredTrue }),
  });
  private readonly value = toSignal(this.form.valueChanges, { initialValue: this.form.value });

  protected readonly sending = signal(false);
  protected readonly failure = signal<{ error: ApiError; key: string | null } | null>(null);
  private doubt = false;

  protected referenceError(): string | null {
    return referenceError(this.value().reference ?? '', this.phoneNumber());
  }

  protected receivedAtError(): string | null {
    return receivedAtError(this.value().receivedAt ?? '');
  }

  protected ready(): boolean {
    this.value();
    return this.form.getRawValue().verified && this.body() !== null;
  }

  protected submit(): void {
    const body = this.body();
    if (this.sending() || !this.form.getRawValue().verified || !body) {
      return;
    }
    this.sending.set(true);
    this.failure.set(null);
    this.busy.emit(true);
    this.api
      .create(body, this.idempotency().for(body))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (request) => {
          this.idempotency().reset();
          this.sending.set(false);
          this.busy.emit(false);
          this.launched.emit(request);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  /** Une méthode sans retour : un gestionnaire qui rend `false` annulerait le clic. */
  protected lockWhileSending(event: Event): void {
    if (this.sending()) {
      event.preventDefault();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Corps de la requête, ou `null` tant que la saisie ne le permet pas. */
  private body() {
    const { receivedAt, reference } = this.form.getRawValue();
    const utc = dakarDateTimeUtc(receivedAt);
    if (
      !utc ||
      !reference ||
      reference.length > REFERENCE_MAX_LENGTH ||
      referenceError(reference, this.phoneNumber()) ||
      receivedAtError(receivedAt)
    ) {
      return null;
    }
    return {
      userId: this.userId(),
      channel: 'EMAIL' as const,
      requestReference: reference,
      receivedAt: utc,
    };
  }

  private failed(error: ApiError): void {
    this.sending.set(false);
    this.busy.emit(false);
    this.idempotency().afterFailure(error);
    if (error.status === 403) {
      this.accessRefused.emit(error);
      return;
    }
    const key = failureMessageKey(error, this.doubt);
    if (isUnanswered(error) || error.status >= 500) {
      // La liste est relue à la fermeture : la demande a pu être enregistrée.
      this.doubt = this.doubt || isUnanswered(error);
      this.uncertain.emit();
    } else if (error.status !== 401 && error.status !== 429) {
      this.doubt = false;
      if (error.code === 'ACCOUNT_DELETION_IN_PROGRESS') {
        this.uncertain.emit();
      }
    }
    this.failure.set({ error: { ...error, fieldErrors: [], traceId: error.traceId }, key });
  }
}
