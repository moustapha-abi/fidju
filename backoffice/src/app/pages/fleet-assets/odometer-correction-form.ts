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

import { FleetApi } from '../../api/fleet-api.service';
import {
  FLEET_LIMITS,
  ODOMETER_READING_SOURCES,
  OdometerReading,
  OdometerReadingCorrection,
  OdometerReadingCorrectionCreate,
  Vehicle,
} from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import { integerValidator, maxInteger, trimmed } from '../../shared/form-helpers';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';

type Step = 'edit' | 'confirm';

/** Échec après lequel le serveur a pu enregistrer la correction (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif depuis ce volet : action interdite au compte (`403`), relevé disparu (`404`)
 * ou déjà invalidé (`409 ODOMETER_READING_ALREADY_INVALIDATED`). Il ne reste qu'à fermer.
 */
function isFinalRefusal(error: ApiError): boolean {
  return (
    error.status === 403 ||
    error.status === 404 ||
    error.code === 'ODOMETER_READING_ALREADY_INVALIDATED'
  );
}

/**
 * Correction d'un relevé de kilométrage erroné (`correctOdometerReading`, gestionnaire de flotte
 * seul, L1-FLT-02), en deux temps : saisie du kilométrage correct et du motif (obligatoire, 1 à
 * 500 caractères), puis confirmation qui récapitule l'ancienne et la nouvelle valeur et le motif.
 *
 * Le relevé visé n'est pas supprimé : le serveur le passe `INVALIDATED` et crée un relevé de
 * remplacement à la même heure. La nouvelle valeur doit rester comprise entre les relevés
 * valides voisins : c'est le serveur qui le contrôle (`422 ODOMETER_INVALID`), l'écran n'en
 * déduit rien. Le serveur journalise l'auteur, l'heure, l'ancienne et la nouvelle valeur et le
 * motif.
 *
 * Une `Idempotency-Key` par saisie : la même à chaque renvoi de la même saisie après une coupure,
 * une erreur serveur ou une requête encore en cours ; une nouvelle après un refus mémorisé ou si
 * la saisie change. Le motif est un texte libre rendu par interpolation seule ; les messages
 * reçus du serveur ne sont jamais recopiés à l'écran.
 */
@Component({
  selector: 'fj-odometer-correction-form',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
    DakarDateTimePipe,
  ],
  templateUrl: './odometer-correction-form.html',
  styleUrl: './odometer-correction-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OdometerCorrectionForm {
  readonly vehicle = input.required<Vehicle>();
  /** Relevé à corriger, au statut `VALID`, tel que la liste l'affiche. */
  readonly reading = input.required<OdometerReading>();
  readonly corrected = output<OdometerReadingCorrection>();
  readonly cancelled = output<void>();
  /** Relevé déjà corrigé, disparu, ou relevés voisins changés : la liste est relue. */
  readonly stale = output<void>();
  /** Échec dont l'issue est inconnue : la correction a pu être enregistrée. */
  readonly uncertain = output<void>();
  /** Envoi en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();

  protected readonly limits = FLEET_LIMITS;

  protected readonly form = inject(NonNullableFormBuilder).group({
    odometerKm: [
      null as number | null,
      [
        Validators.required,
        integerValidator,
        Validators.min(FLEET_LIMITS.odometerKmMin),
        maxInteger(Number.MAX_SAFE_INTEGER),
      ],
    ],
    reason: [
      '',
      [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.odometerReasonMax)],
    ],
  });

  private readonly kmValue = toSignal(this.form.controls.odometerKm.valueChanges, {
    initialValue: this.form.controls.odometerKm.value,
  });
  private readonly reasonValue = toSignal(this.form.controls.reason.valueChanges, {
    initialValue: this.form.controls.reason.value,
  });

  protected readonly step = signal<Step>('edit');
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Message qui remplace celui du code d'erreur, quand le formulaire en sait plus. */
  protected readonly errorMessage = signal<string | null>(null);
  /** Refus du serveur qui porte sur le kilométrage (`ODOMETER_INVALID`, ou champ `odometerKm`). */
  protected readonly kmRefused = signal<string | null>(null);
  /** Refus du serveur qui porte sur le motif (champ `reason`). */
  protected readonly reasonRefused = signal(false);
  /** Refus définitif : plus de correction possible depuis ce volet. */
  protected readonly closedOut = signal(false);

  protected readonly newKm = computed(() => {
    const value = this.kmValue();
    return value === null || (value as unknown) === '' ? null : Number(value);
  });
  protected readonly trimmedReason = computed(() => this.reasonValue().trim());

  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'odometer.correction.confirm',
  );

  private readonly kmInput = viewChild<ElementRef<HTMLInputElement>>('kmInput');
  private readonly reasonInput = viewChild<ElementRef<HTMLTextAreaElement>>('reasonInput');
  private readonly confirmHeading = viewChild<ElementRef<HTMLElement>>('confirmHeading');

  constructor() {
    this.form.controls.odometerKm.valueChanges.subscribe(() => this.kmRefused.set(null));
    this.form.controls.reason.valueChanges.subscribe(() => this.reasonRefused.set(false));
  }

  protected sourceKey(): string {
    const source = this.reading().source;
    return ODOMETER_READING_SOURCES.includes(source)
      ? `odometer.source.${source}`
      : 'odometer.source.unknown';
  }

  /** Étape 1 : kilométrage valide et motif présent, puis confirmation. */
  protected review(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    const km = this.form.controls.odometerKm;
    const reason = this.form.controls.reason;
    if (km.invalid) {
      this.form.markAllAsTouched();
      this.focus(this.kmInput);
      return;
    }
    if (reason.invalid) {
      reason.markAsTouched();
      this.focus(this.reasonInput);
      return;
    }
    this.step.set('confirm');
    this.focus(this.confirmHeading);
  }

  /** Retour à la saisie : kilométrage et motif restent dans les champs. */
  protected back(): void {
    this.error.set(null);
    this.errorMessage.set(null);
    this.step.set('edit');
    this.focus(this.kmInput);
  }

  /** Étape 2 : envoi. Un renvoi après un échec reprend la même clé si la saisie n'a pas changé. */
  protected confirm(): void {
    const odometerKm = this.newKm();
    if (odometerKm === null || this.form.invalid || this.saving() || this.closedOut()) {
      return;
    }
    const body: OdometerReadingCorrectionCreate = { odometerKm, reason: this.trimmedReason() };
    const vehicleId = this.vehicle().id;
    const readingId = this.reading().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.errorMessage.set(null);
    this.api
      .correctOdometerReading(
        vehicleId,
        readingId,
        body,
        this.key.for({ vehicleId, readingId, ...body }),
      )
      .subscribe({
        next: (result) => {
          this.key.reset();
          this.saving.set(false);
          this.corrected.emit(result);
          this.busy.emit(false);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    // Clé gardée sans réponse, après une 5xx, une 429 ou une requête encore en cours.
    this.key.afterFailure(error);
    this.saving.set(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    const onField = (field: string) =>
      (error.status === 400 || error.status === 422) &&
      error.fieldErrors.some((fieldError) => fieldError.field === field);
    const kmKey =
      error.code === 'ODOMETER_INVALID'
        ? 'odometer.correction.odometerInvalid'
        : onField('odometerKm')
          ? 'odometer.correction.fieldRefused'
          : null;
    const onReason = onField('reason');
    this.kmRefused.set(kmKey);
    this.reasonRefused.set(onReason);
    if (isFinalRefusal(error)) {
      this.closedOut.set(true);
    }
    if (
      error.code === 'ODOMETER_INVALID' ||
      error.code === 'ODOMETER_READING_ALREADY_INVALIDATED' ||
      error.status === 404
    ) {
      // Relevés voisins ou relevé visé changés entre-temps : la liste derrière le volet est relue.
      this.stale.emit();
    }
    // Les messages reçus ne sont jamais affichés tels quels.
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(this.messageKey(error));
    if (kmKey || onReason) {
      // Retour à la saisie, sur le champ refusé ; la saisie est gardée.
      this.step.set('edit');
      if (onReason) {
        this.form.controls.reason.markAsTouched();
      }
      this.focus(kmKey ? this.kmInput : this.reasonInput);
    }
    // Fin de l'envoi : le volet place le focus sur le message d'erreur, sauf si un champ refusé
    // l'a déjà ; c'est la seule annonce de l'échec.
    this.busy.emit(false);
  }

  /** Message propre à la correction quand l'écran en sait plus que le code ou le statut. */
  private messageKey(error: ApiError): string | null {
    if (error.code === 'ODOMETER_INVALID') {
      return 'odometer.correction.odometerInvalidSummary';
    }
    if (error.code === 'ODOMETER_READING_ALREADY_INVALIDATED') {
      return 'odometer.correction.alreadyInvalidated';
    }
    if (error.status === 404) {
      return 'odometer.correction.notFound';
    }
    if (error.status === 403 && (error.code === null || error.code === 'FORBIDDEN')) {
      return 'odometer.correction.forbidden';
    }
    return null;
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined): void {
    afterNextRender(() => target()?.nativeElement.focus(), { injector: this.injector });
  }
}
