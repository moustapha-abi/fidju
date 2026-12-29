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
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { IdempotencyKey } from '../../api/idempotency';
import { isExactAmount } from '../../api/pricing.models';
import { PricingApi } from '../../api/pricing-api.service';
import { ApiError, isAccessDenied, toApiError } from '../../api/problem';
import { PromoCodeApi } from '../../api/promo-code-api.service';
import { PROMO_CODE_LIMITS, PromoCode, PromoDiscountType } from '../../api/promo-code.models';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { formatInteger } from '../../shared/format.pipes';
import { isOutcomeUnknown } from './promo-code-format';
import {
  createBody,
  emptyInput,
  inputFrom,
  PromoErrors,
  PromoField,
  PromoInput,
  updateBody,
  validateInput,
} from './promo-code-input';

/** Champ du formulaire d'un champ refusé par le serveur (`Problem.errors[].field`). */
const SERVER_FIELDS: Record<string, PromoField> = {
  code: 'code',
  description: 'description',
  discountAmountXof: 'discount',
  discountPercent: 'discount',
  validFrom: 'validFrom',
  validUntil: 'validUntil',
  maxTotalUses: 'maxTotalUses',
  maxUsesPerPassenger: 'maxUsesPerPassenger',
};

/**
 * Création (`createPromoCode`) ou modification (`updatePromoCode`) d'un code promotionnel dans un
 * volet, administrateur seul (L1-PRC-02). En modification, le code et le type ne changent pas, et
 * la réduction est verrouillée dès le premier usage (contrat). Le tarif en vigueur est lu pour
 * borner un montant fixe ; sans lui, seul le refus du serveur le signale.
 */
@Component({
  selector: 'fj-promo-code-form',
  imports: [ReactiveFormsModule, TranslatePipe, ErrorAlert, BusyButton],
  templateUrl: './promo-code-form.html',
  styleUrls: ['./promo-code-form.css', './segments.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PromoCodeForm implements OnInit {
  /** Code à modifier ; `null` pour une création. */
  readonly promo = input<PromoCode | null>(null);
  readonly saved = output<PromoCode>();
  readonly cancelled = output<void>();
  readonly busy = output<boolean>();
  /**
   * Données à relire à la fermeture : issue inconnue (le serveur a pu enregistrer) ou code utilisé
   * entre-temps.
   */
  readonly uncertain = output<void>();
  /** Session close (401) ou droit retiré (403) : le parent ferme le volet et efface les données. */
  readonly accessLost = output<ApiError>();

  private readonly api = inject(PromoCodeApi);
  private readonly pricing = inject(PricingApi);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly key = new IdempotencyKey();

  protected readonly limits = PROMO_CODE_LIMITS;
  protected readonly form = new FormGroup({
    code: text(),
    description: text(),
    discountType: new FormControl<PromoDiscountType>('FIXED_AMOUNT', { nonNullable: true }),
    discount: text(),
    validFrom: text(),
    validUntil: text(),
    maxTotalUses: text(),
    maxUsesPerPassenger: text(),
    active: new FormControl(true, { nonNullable: true }),
  });

  protected readonly editing = computed(() => this.promo() !== null);
  /** Réduction non modifiable : code déjà utilisé, à l'ouverture ou d'après un refus du serveur. */
  protected readonly locked = signal(false);
  protected readonly percent = signal(false);
  protected readonly saving = signal(false);
  protected readonly errors = signal<PromoErrors>({});
  /** Tarif en vigueur, en FCFA ; `null` tant qu'il n'est pas lu ou s'il ne peut pas l'être. */
  private readonly fare = signal<number | null>(null);
  /** Plus grand montant fixe admis, mis en forme ; `null` sans tarif lu. */
  protected readonly amountMax = computed(() => {
    const fare = this.fare();
    return fare === null ? null : formatInteger(fare - 1);
  });
  protected readonly errorCount = computed(() => Object.keys(this.errors()).length);
  protected readonly error = signal<ApiError | null>(null);
  /** Refus ou échec dont le volet connaît un texte précis ; `null` : message du statut. */
  protected readonly errorText = signal<string | null>(null);

  /** « Réessayer » seulement quand un renvoi de la même saisie peut aboutir. */
  protected readonly canRetry = computed(() => {
    const error = this.error();
    return error !== null && isOutcomeUnknown(error);
  });

  private initial: PromoInput = emptyInput();

  constructor() {
    // Le message d'un champ disparaît dès que ce champ change.
    for (const [name, control] of Object.entries<AbstractControl>(this.form.controls)) {
      control.valueChanges.subscribe(() => {
        const field = (name === 'discountType' ? 'discount' : name) as PromoField;
        if (this.errors()[field]) {
          const rest = { ...this.errors() };
          delete rest[field];
          this.errors.set(rest);
        }
      });
    }
    this.form.controls.discountType.valueChanges.subscribe((type) =>
      this.percent.set(type === 'PERCENTAGE'),
    );
  }

  ngOnInit(): void {
    const promo = this.promo();
    this.initial = promo ? inputFrom(promo) : emptyInput();
    this.form.setValue(this.initial);
    this.locked.set(promo !== null && promo.usageCount > 0);
    if (!this.locked() && promo?.discountType !== 'PERCENTAGE') {
      this.loadFare();
    }
    this.focus(promo ? '#promo-description' : '#promo-code');
  }

  protected submit(event: Event): void {
    event.preventDefault();
    if (this.saving()) {
      return;
    }
    this.error.set(null);
    const value = this.form.getRawValue();
    // En modification, seule une réduction changée est envoyée, donc contrôlée.
    const discount =
      !this.locked() && (!this.editing() || value.discount.trim() !== this.initial.discount);
    const errors = validateInput(value, { code: !this.editing(), discount }, this.fare());
    // Une date à moitié saisie vaut « vide » pour le navigateur : elle ne doit ni effacer la fin
    // ni passer pour « sans date de fin ».
    for (const field of ['validFrom', 'validUntil'] as const) {
      if (this.element(`#promo-${field}`)?.validity?.badInput) {
        errors[field] = 'promoCodes.form.errors.date';
      }
    }
    this.errors.set(errors);
    if (Object.keys(errors).length > 0) {
      this.focusFirstInvalid();
      return;
    }
    this.send(value);
  }

  private loadFare(): void {
    this.pricing
      .getCurrentFare()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ priceXof }) => this.fare.set(isExactAmount(priceXof) ? priceXof : null),
        error: (failure: unknown) => {
          const error = toApiError(failure);
          this.fare.set(null);
          if (isAccessDenied(error)) {
            this.accessLost.emit(error);
          }
        },
      });
  }

  private send(value: PromoInput): void {
    const promo = this.promo();
    let request;
    if (promo) {
      const body = updateBody(this.initial, value);
      if (Object.keys(body).length === 0) {
        // `minProperties: 1` : rien à envoyer, rien à annoncer.
        this.cancelled.emit();
        return;
      }
      request = this.api.updatePromoCode(promo.id, body, this.key.for(body));
    } else {
      const body = createBody(value);
      request = this.api.createPromoCode(body, this.key.for(body));
    }
    this.saving.set(true);
    this.busy.emit(true);
    request.subscribe({
      next: (result) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(result);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    this.busy.emit(false);
    if (error.status === 401 || error.status === 403) {
      this.accessLost.emit(error);
      return;
    }
    // Les données sont à relire à la fermeture : issue inconnue, ou code changé entre-temps.
    if (isOutcomeUnknown(error) || error.code === 'PROMO_CODE_NOT_EDITABLE') {
      this.uncertain.emit();
    }
    // Les textes reçus ne sont jamais affichés : seuls les champs refusés sont signalés.
    const errors: PromoErrors = {};
    for (const { field } of error.fieldErrors) {
      const name = SERVER_FIELDS[field];
      if (name && !(this.editing() && name === 'code')) {
        errors[name] = 'promoCodes.form.errors.server';
      }
      // Seul refus possible d'un montant déjà contrôlé ici : il n'est pas sous le tarif, qui a pu
      // changer depuis sa lecture.
      if (field === 'discountAmountXof' && error.status === 400) {
        errors.discount = 'promoCodes.form.errors.amountRefused';
        this.loadFare();
      }
    }
    if (error.code === 'PROMO_CODE_ALREADY_EXISTS') {
      errors.code = 'promoCodes.form.errors.codeTaken';
    }
    this.errors.set(errors);
    this.errorText.set(this.failureKey(error));
    this.error.set({ ...error, fieldErrors: [] });
    if (error.code === 'PROMO_CODE_NOT_EDITABLE') {
      this.locked.set(true);
      this.form.controls.discount.setValue(this.initial.discount);
    }
  }

  private failureKey(error: ApiError): string | null {
    if (error.status === 0) {
      return this.editing() ? 'promoCodes.form.uncertainEdit' : 'promoCodes.form.uncertainCreate';
    }
    return error.status >= 500 ? 'promoCodes.form.serverError' : null;
  }

  private element(selector: string): HTMLInputElement | null {
    return this.host.nativeElement.querySelector<HTMLInputElement>(selector);
  }

  private focus(selector: string): void {
    afterNextRender(() => this.element(selector)?.focus(), { injector: this.injector });
  }

  private focusFirstInvalid(): void {
    this.focus('input[aria-invalid="true"]');
  }
}

function text(): FormControl<string> {
  return new FormControl('', { nonNullable: true });
}
