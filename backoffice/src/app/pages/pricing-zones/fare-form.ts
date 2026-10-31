import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { IdempotencyKey } from '../../api/idempotency';
import { PricingApi } from '../../api/pricing-api.service';
import { Fare, FareRecord, FareUpdate, isExactAmount } from '../../api/pricing.models';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import { FareAmountPipe, fareAmountValidator, parseFareAmount } from './fare-amount';

type Step = 'edit' | 'confirm';

/** Échec après lequel le serveur a pu enregistrer le tarif (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Modification du tarif unique (`updateFare`, ADMIN seul, ADR 0007), en deux temps : saisie du
 * nouveau montant, puis confirmation qui montre l'ancien et le nouveau prix. Une clé
 * `Idempotency-Key` par saisie : la même pour chaque renvoi de la même confirmation (coupure,
 * erreur serveur), une nouvelle dès que le montant change ou que le volet est rouvert.
 */
@Component({
  selector: 'fj-fare-form',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
    FareAmountPipe,
  ],
  templateUrl: './fare-form.html',
  styleUrl: './fare-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FareForm {
  /** Tarif en vigueur affiché sur l'écran, relu par le parent après un conflit. */
  readonly currentFare = input.required<Fare>();
  readonly saved = output<FareRecord>();
  readonly cancelled = output<void>();
  /** Le tarif a pu changer entre-temps (`409`) : le parent relit le tarif en vigueur. */
  readonly stale = output<void>();
  /** Enregistrement en cours ou terminé : le parent empêche la fermeture du volet pendant ce temps. */
  readonly busy = output<boolean>();
  /**
   * Échec dont l'issue est inconnue (pas de réponse, `5xx`, `429`, requête encore en cours) : le
   * serveur a pu enregistrer le tarif ; le parent relit la page à la fermeture du volet.
   */
  readonly uncertain = output<void>();

  private readonly api = inject(PricingApi);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();

  protected readonly step = signal<Step>('edit');
  protected readonly newPrice = signal<number | null>(null);
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly unchanged = signal(false);
  /** Refus du serveur qui porte sur le montant (`400`, champ `priceXof`). */
  protected readonly serverRefused = signal(false);

  protected readonly form = inject(NonNullableFormBuilder).group({
    priceXof: ['', [fareAmountValidator]],
  });

  private readonly amountInput = viewChild<ElementRef<HTMLInputElement>>('amountInput');
  private readonly confirmHeading = viewChild<ElementRef<HTMLElement>>('confirmHeading');

  constructor() {
    this.form.controls.priceXof.valueChanges.subscribe(() => {
      this.unchanged.set(false);
      this.serverRefused.set(false);
    });
    // À l'ouverture du volet, le focus va au champ du montant (après celui du dialogue).
    this.focus(this.amountInput);
  }

  /** Étape 1 : montant valide et différent du tarif en vigueur, puis confirmation. */
  protected review(): void {
    this.unchanged.set(false);
    this.error.set(null);
    const control = this.form.controls.priceXof;
    if (control.invalid) {
      control.markAsTouched();
      this.focus(this.amountInput);
      return;
    }
    const price = parseFareAmount(control.value);
    if (price === null) {
      return;
    }
    if (this.isCurrentPrice(price)) {
      this.unchanged.set(true);
      return;
    }
    this.newPrice.set(price);
    this.step.set('confirm');
    this.focus(this.confirmHeading);
  }

  /** Retour à la saisie, le montant reste dans le champ. */
  protected back(): void {
    this.error.set(null);
    this.step.set('edit');
    this.focus(this.amountInput);
  }

  /** Étape 2 : envoi. Un renvoi après un échec reprend la même clé si le montant n'a pas changé. */
  protected confirm(): void {
    const price = this.newPrice();
    if (price === null || this.saving()) {
      return;
    }
    if (this.isCurrentPrice(price)) {
      // Le tarif en vigueur a été relu entre-temps et vaut déjà ce montant.
      this.unchanged.set(true);
      this.back();
      return;
    }
    const body: FareUpdate = { priceXof: price };
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.api.updateFare(body, this.key.for(body)).subscribe({
      next: (record) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(record);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  /**
   * Montant saisi égal au tarif en vigueur. Un tarif en vigueur non représentable exactement
   * n'est jamais égal à une saisie : sa valeur décodée est arrondie, la comparer serait faux.
   */
  private isCurrentPrice(price: number): boolean {
    const current = this.currentFare().priceXof;
    return isExactAmount(current) && price === current;
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    this.busy.emit(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    // Les messages reçus ne sont jamais affichés tels quels : seul le champ concerné est signalé.
    const onAmount = error.fieldErrors.some((fieldError) => fieldError.field === 'priceXof');
    this.error.set({ ...error, fieldErrors: [] });
    if (onAmount) {
      this.serverRefused.set(true);
      this.step.set('edit');
      this.focus(this.amountInput);
      return;
    }
    if (error.status === 409 && error.code !== 'IDEMPOTENCY_REQUEST_IN_PROGRESS') {
      this.stale.emit();
    }
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined): void {
    afterNextRender(() => target()?.nativeElement.focus(), { injector: this.injector });
  }
}
