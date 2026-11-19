import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { Ride, RIDE_CANCELLATION_LIMITS, RideCancellation } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { trimmed } from '../../../shared/form-helpers';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { ridePlaceLabel, rideDriverName, rideStatusKey } from '../ride-format';

/** Échec après lequel le serveur a pu annuler la course (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif : la course ne peut plus être annulée depuis ce volet (déjà prise en charge,
 * terminée ou annulée ; disparue ; action interdite au compte). Le bouton de confirmation est
 * retiré, il ne reste qu'à fermer le volet.
 */
function isFinalRefusal(error: ApiError): boolean {
  return error.code === 'RIDE_NOT_CANCELLABLE' || error.status === 403 || error.status === 404;
}

/**
 * « Annuler la course » (L1-RID-04, partie 2) : l'opérateur annule une course jusqu'à la prise en
 * charge (`cancelRide`), avec un motif obligatoire, après avoir vu de quelle course il s'agit et
 * ce que l'annulation entraîne.
 *
 * Une `Idempotency-Key` par tentative : la même à chaque renvoi du même motif après une coupure,
 * une erreur serveur ou une requête encore en cours, pour que la course ne soit annulée qu'une
 * fois ; une nouvelle après un refus mémorisé ou si le motif change.
 *
 * Le motif est un texte libre : il n'est ni journalisé ni gardé dans le stockage du navigateur,
 * et il n'est rendu que par l'interpolation d'Angular (jamais `innerHTML`). Les messages reçus du
 * serveur ne sont pas recopiés à l'écran : seul le champ refusé est signalé.
 */
@Component({
  selector: 'fj-cancel-ride-form',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    DakarDateTimePipe,
  ],
  templateUrl: './cancel-ride-form.html',
  styleUrl: './cancel-ride-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CancelRideForm {
  /** Course à annuler, telle qu'elle est affichée dans la liste. */
  readonly ride = input.required<Ride>();
  /** Course annulée : la réponse du serveur, au statut `ANNULEE`. */
  readonly saved = output<Ride>();
  /** L'opérateur renonce, ou ferme le volet après un refus définitif. */
  readonly dismissed = output<void>();
  /** Envoi en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : la course a pu être annulée ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** La course a changé entre-temps (`409 RIDE_NOT_CANCELLABLE`) : le parent relit la liste. */
  readonly stale = output<void>();
  /**
   * Après ce refus, la course relue par son identifiant (`getRide`) : le parent la montre dans le
   * volet, même si les filtres ou la pagination l'écartent de la liste relue.
   */
  readonly refreshed = output<Ride>();
  /**
   * Refus d'accès (401 ou 403) d'une requête du volet : le parent ferme le volet et efface les
   * données de l'écran ; le motif saisi n'est jamais renvoyé.
   */
  readonly denied = output<ApiError>();

  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly limits = RIDE_CANCELLATION_LIMITS;
  protected readonly statusKey = rideStatusKey;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly driverName = rideDriverName;

  protected readonly form = inject(NonNullableFormBuilder).group({
    reason: [
      '',
      [Validators.required, trimmed, Validators.maxLength(RIDE_CANCELLATION_LIMITS.reasonMax)],
    ],
  });

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /**
   * Message qui remplace celui du code d'erreur : après un refus `RIDE_NOT_CANCELLABLE` dont la
   * relecture a échoué, le volet n'affirme pas que le statut affiché est à jour.
   */
  protected readonly errorMessage = signal<string | null>(null);
  /** Refus du serveur qui porte sur le motif (`400`, champ `reason`). */
  protected readonly reasonRefused = signal(false);
  /** Refus définitif : plus de confirmation possible depuis ce volet. */
  protected readonly closedOut = signal(false);

  /** Un seul libellé par état : celui du bouton occupé est celui qu'annonce le volet (#145). */
  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'rides.cancel.confirm',
  );

  private readonly reasonInput = viewChild.required<ElementRef<HTMLTextAreaElement>>('reasonInput');

  constructor() {
    this.form.controls.reason.valueChanges.subscribe(() => this.reasonRefused.set(false));
    // À l'ouverture du volet, le focus va au motif, seul champ à remplir.
    afterNextRender(() => this.reasonInput().nativeElement.focus());
  }

  protected submit(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    const control = this.form.controls.reason;
    if (control.invalid) {
      control.markAsTouched();
      this.reasonInput().nativeElement.focus();
      return;
    }
    const rideId = this.ride().id;
    const body: RideCancellation = { reason: control.value.trim() };
    this.saving.set(true);
    this.busy.emit(true);
    this.rideApi.cancelRide(rideId, body, this.key.for({ rideId, ...body })).subscribe({
      next: (ride) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(ride);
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
    if (isAccessDenied(error)) {
      this.refused(error);
      return;
    }
    if (error.code === 'RIDE_NOT_CANCELLABLE') {
      // Le parent relit la liste ; la course est relue ici par son identifiant, envoi toujours en
      // cours : une seule annonce de l'échec, avec un message juste selon l'issue de la relecture.
      this.stale.emit();
      this.rideApi.getRide(this.ride().id).subscribe({
        next: (ride) => {
          this.refreshed.emit(ride);
          this.showFailure(error, null);
        },
        error: (unread: unknown) => {
          const refusal = toApiError(unread);
          if (isAccessDenied(refusal)) {
            this.refused(refusal);
            return;
          }
          this.showFailure(error, 'rides.cancel.notCancellableUnread');
        },
      });
      return;
    }
    this.showFailure(error, null);
  }

  /** Refus 401 ou 403 : rien n'est affiché dans le volet, la page prend le relais. */
  private refused(error: ApiError): void {
    this.saving.set(false);
    this.busy.emit(false);
    this.denied.emit(error);
  }

  private showFailure(error: ApiError, messageKey: string | null): void {
    this.saving.set(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    const onReason =
      error.status === 400 && error.fieldErrors.some((fieldError) => fieldError.field === 'reason');
    this.reasonRefused.set(onReason);
    this.closedOut.set(isFinalRefusal(error));
    // Les messages reçus ne sont jamais affichés tels quels.
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(messageKey);
    // Fin de l'envoi : le volet place le focus sur le message d'erreur, seule annonce de l'échec.
    this.busy.emit(false);
  }
}
