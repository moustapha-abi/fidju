import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { DriverApi } from '../../../api/driver-api.service';
import {
  CASH_HANDOVER_VALIDATION_LIMITS,
  CashHandover,
  CashHandoverValidation,
} from '../../../api/driver.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { IntegerPipe } from '../../../shared/format.pipes';
import {
  cashAmount,
  Gap,
  gapOf,
  parseReceivedAmount,
  receivedAmountValidator,
} from '../cash-format';

type Step = 'edit' | 'confirm';

/** Ce qui empêche encore la validation, dit sous le bouton. */
type Blocker = 'amount' | 'comment' | null;

/** Échec après lequel le serveur a pu valider la remise (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif : la remise ne peut pas être validée depuis ce volet (action interdite au
 * compte, remise disparue). Le bouton de confirmation est retiré ; la saisie reste affichée.
 */
function isFinalRefusal(error: ApiError): boolean {
  return error.status === 403 || error.status === 404;
}

/**
 * Validation d'une remise de caisse (L1-DRV-02, partie 3b, `validateCashHandover`, gestionnaire
 * de flotte seul), en deux temps : saisie du montant remis, avec l'écart affiché au fil de la
 * saisie et le commentaire exigé dès qu'il est non nul ; puis confirmation, qui récapitule le
 * montant attendu, le montant remis, l'écart et le commentaire, car une remise validée ne se
 * revalide pas.
 *
 * L'écart affiché est un calcul d'affichage (`montant remis - montant attendu`) : le serveur le
 * recalcule et reste l'autorité (`422 DISCREPANCY_COMMENT_REQUIRED`, par exemple si le montant
 * attendu a changé entre-temps ; la remise est alors relue).
 *
 * Une `Idempotency-Key` par saisie : la même à chaque renvoi de la même saisie après une coupure,
 * une erreur serveur ou une requête encore en cours, pour que la remise ne soit validée qu'une
 * fois ; une nouvelle après un refus mémorisé ou si la saisie change.
 *
 * Le commentaire est un texte libre : ni journalisé ni gardé dans le stockage du navigateur, rendu
 * par l'interpolation d'Angular seule (jamais `innerHTML`). Les messages reçus du serveur ne sont
 * jamais recopiés à l'écran : seul le champ refusé est signalé.
 */
@Component({
  selector: 'fj-cash-handover-validation-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton, IntegerPipe],
  templateUrl: './cash-handover-validation-form.html',
  styleUrl: './cash-handover-validation-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CashHandoverValidationForm {
  /** Remise à valider, telle que le détail l'a lue (`PENDING_VALIDATION`). */
  readonly handover = input.required<CashHandover>();
  /** Remise validée : la réponse du serveur. */
  readonly validated = output<CashHandover>();
  /**
   * Refus `409 CASH_HANDOVER_ALREADY_VALIDATED` : la remise relue, déjà validée (par un autre
   * compte ou par un envoi précédent), avec l'erreur reçue, que le détail affiche.
   */
  readonly superseded = output<{ handover: CashHandover; error: ApiError }>();
  /** Remise relue après un refus (montant attendu changé, par exemple), toujours à valider. */
  readonly refreshed = output<CashHandover>();
  /** Envoi en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : la remise a pu être validée ; la liste sera relue. */
  readonly uncertain = output<void>();

  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();

  protected readonly limits = CASH_HANDOVER_VALIDATION_LIMITS;
  /**
   * Longueur maximale du commentaire dans l'aide (« 1 000 caractères au plus ») : séparateur des
   * milliers de `fjInteger`, en espace insécable ordinaire (U+00A0). L'espace fine U+202F n'est
   * presque pas visible dans le texte courant en Outfit (charte, `typography.spec.ts`).
   */
  protected readonly commentMaxText = new IntegerPipe()
    .transform(CASH_HANDOVER_VALIDATION_LIMITS.commentMax)
    .replace(/\u202f/g, '\u00a0');

  protected readonly form = inject(NonNullableFormBuilder).group({
    receivedAmountXof: ['', [receivedAmountValidator]],
    comment: ['', [Validators.maxLength(CASH_HANDOVER_VALIDATION_LIMITS.commentMax)]],
  });

  private readonly amountValue = toSignal(this.form.controls.receivedAmountXof.valueChanges, {
    initialValue: this.form.controls.receivedAmountXof.value,
  });
  private readonly commentValue = toSignal(this.form.controls.comment.valueChanges, {
    initialValue: this.form.controls.comment.value,
  });

  protected readonly step = signal<Step>('edit');
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Message qui remplace celui du code d'erreur, quand le formulaire en sait plus. */
  protected readonly errorMessage = signal<string | null>(null);
  /** Refus du serveur qui porte sur le montant (`400` ou `422`, champ `receivedAmountXof`). */
  protected readonly amountRefused = signal(false);
  /** Refus du serveur qui porte sur le commentaire (écart sans commentaire, ou champ `comment`). */
  protected readonly commentRefused = signal(false);
  /** Refus définitif : plus de confirmation possible depuis ce volet. */
  protected readonly closedOut = signal(false);

  /** Montant attendu exact reçu du serveur, ou `null` s'il n'est pas affichable. */
  protected readonly expected = computed(() => cashAmount(this.handover().expectedAmountXof));

  /** Montant remis valide, ou `null` tant que la saisie n'en est pas un. */
  protected readonly received = computed(() => parseReceivedAmount(this.amountValue()));

  /** Écart de la saisie avec le montant attendu, ou `null` s'il ne se calcule pas. */
  protected readonly gap = computed<Gap | null>(() => {
    const received = this.received();
    const expected = this.expected();
    return received === null || expected === null ? null : gapOf(received - expected);
  });

  /** Écart non nul : un commentaire est obligatoire avant la validation. */
  protected readonly commentRequired = computed(() => {
    const gap = this.gap();
    return gap !== null && gap.amount !== 0;
  });

  protected readonly trimmedComment = computed(() => this.commentValue().trim());

  /** Ce qui bloque la validation : montant à saisir, ou commentaire manquant pour un écart. */
  protected readonly blocker = computed<Blocker>(() => {
    if (this.received() === null) {
      return 'amount';
    }
    if (this.commentRequired() && this.trimmedComment() === '') {
      return 'comment';
    }
    return null;
  });

  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'cash.validate.confirm',
  );

  private readonly amountInput = viewChild<ElementRef<HTMLInputElement>>('amountInput');
  private readonly commentInput = viewChild<ElementRef<HTMLTextAreaElement>>('commentInput');
  private readonly confirmHeading = viewChild<ElementRef<HTMLElement>>('confirmHeading');

  constructor() {
    this.form.controls.receivedAmountXof.valueChanges.subscribe(() =>
      this.amountRefused.set(false),
    );
    this.form.controls.comment.valueChanges.subscribe(() => this.commentRefused.set(false));
  }

  /** Étape 1 : montant valide et commentaire présent si l'écart est non nul, puis confirmation. */
  protected review(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    const amount = this.form.controls.receivedAmountXof;
    const comment = this.form.controls.comment;
    if (amount.invalid || this.received() === null) {
      amount.markAsTouched();
      this.focus(this.amountInput);
      return;
    }
    if (comment.invalid || this.blocker() === 'comment') {
      comment.markAsTouched();
      this.focus(this.commentInput);
      return;
    }
    this.step.set('confirm');
    this.focus(this.confirmHeading);
  }

  /** Retour à la saisie : montant et commentaire restent dans les champs. */
  protected back(): void {
    this.error.set(null);
    this.errorMessage.set(null);
    this.step.set('edit');
    this.focus(this.amountInput);
  }

  /**
   * Étape 2 : envoi. Un renvoi après un échec reprend la même clé si la saisie n'a pas changé.
   */
  protected confirm(): void {
    const received = this.received();
    if (received === null || this.saving() || this.closedOut() || this.blocker() !== null) {
      return;
    }
    const comment = this.trimmedComment();
    const body: CashHandoverValidation = {
      receivedAmountXof: received,
      ...(comment ? { comment } : {}),
    };
    const cashHandoverId = this.handover().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.errorMessage.set(null);
    this.driverApi
      .validateCashHandover(cashHandoverId, body, this.key.for({ cashHandoverId, ...body }))
      .subscribe({
        next: (handover) => {
          this.key.reset();
          this.saving.set(false);
          this.validated.emit(handover);
          this.busy.emit(false);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Clé de l'aide sous le bouton bloqué, ou `null` s'il ne l'est pas. */
  protected blockerKey(): string | null {
    switch (this.blocker()) {
      case 'amount':
        return 'cash.validate.blockedAmount';
      case 'comment':
        return 'cash.validate.blockedComment';
      default:
        return null;
    }
  }

  private failed(error: ApiError): void {
    // Clé gardée sans réponse, après une 5xx, une 429 ou une requête encore en cours.
    this.key.afterFailure(error);
    if (error.code === 'CASH_HANDOVER_ALREADY_VALIDATED') {
      // La remise est relue pour montrer la validation enregistrée ; envoi toujours en cours,
      // pour une seule annonce de l'échec.
      this.driverApi.getCashHandover(this.handover().id).subscribe({
        next: (handover) => {
          this.saving.set(false);
          if (handover.status === 'PENDING_VALIDATION') {
            this.refreshed.emit(handover);
            this.showFailure(error, null);
            return;
          }
          this.superseded.emit({ handover, error: { ...error, fieldErrors: [] } });
          this.busy.emit(false);
        },
        error: () => {
          this.closedOut.set(true);
          this.showFailure(error, 'cash.validate.alreadyValidatedUnread');
        },
      });
      return;
    }
    if (error.code === 'DISCREPANCY_COMMENT_REQUIRED') {
      // Le montant attendu a pu changer depuis l'ouverture : la remise est relue avant d'afficher
      // le refus, pour que l'écart affiché soit celui du serveur.
      this.driverApi.getCashHandover(this.handover().id).subscribe({
        next: (handover) => {
          if (handover.status === 'PENDING_VALIDATION') {
            this.refreshed.emit(handover);
            this.showFailure(error, null);
            return;
          }
          this.saving.set(false);
          this.superseded.emit({ handover, error: { ...error, fieldErrors: [] } });
          this.busy.emit(false);
        },
        error: () => this.showFailure(error, null),
      });
      return;
    }
    this.showFailure(error, null);
  }

  private showFailure(error: ApiError, messageKey: string | null): void {
    this.saving.set(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    const onField = (field: string) =>
      (error.status === 400 || error.status === 422) &&
      error.fieldErrors.some((fieldError) => fieldError.field === field);
    const onAmount = onField('receivedAmountXof');
    const onComment = error.code === 'DISCREPANCY_COMMENT_REQUIRED' || onField('comment');
    this.amountRefused.set(onAmount);
    this.commentRefused.set(onComment);
    if (isFinalRefusal(error)) {
      this.closedOut.set(true);
    }
    // Les messages reçus ne sont jamais affichés tels quels.
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(messageKey ?? (error.status === 404 ? 'cash.validate.notFound' : null));
    if (onAmount || onComment) {
      // Retour à la saisie, sur le champ refusé ; la saisie est gardée.
      this.step.set('edit');
      if (onComment) {
        this.form.controls.comment.markAsTouched();
      }
      this.focus(onAmount ? this.amountInput : this.commentInput);
    }
    // Fin de l'envoi : le volet place le focus sur le message d'erreur, sauf si un champ refusé
    // l'a déjà ; c'est la seule annonce de l'échec.
    this.busy.emit(false);
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined): void {
    afterNextRender(() => target()?.nativeElement.focus(), { injector: this.injector });
  }
}
