import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { DriverApi } from '../../../api/driver-api.service';
import { PlannedShift } from '../../../api/driver.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { plannedShiftStatusKey } from './planning-format';

/** Échec après lequel le serveur a pu annuler le créneau (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif : le créneau ne peut plus être annulé depuis ce volet (début atteint, service
 * rattaché, déjà annulé ; disparu ; action interdite au compte). Il ne reste qu'à fermer le volet.
 */
function isFinalRefusal(error: ApiError): boolean {
  return (
    error.code === 'PLANNED_SHIFT_NOT_EDITABLE' || error.status === 403 || error.status === 404
  );
}

/**
 * « Annuler le créneau » (L1-DRV-04) : confirmation avant `cancelPlannedShift`, avec le rappel du
 * créneau et de ce que l'annulation entraîne. Une `Idempotency-Key` par créneau, gardée pour un
 * renvoi après une coupure, une erreur serveur ou une requête encore en cours. Après un refus
 * `409 PLANNED_SHIFT_NOT_EDITABLE`, le créneau est relu (`getPlannedShift`) pour montrer son
 * statut à jour.
 */
@Component({
  selector: 'fj-cancel-planned-shift-form',
  imports: [TranslatePipe, ErrorAlert, BusyButton, DakarDateTimePipe],
  templateUrl: './cancel-planned-shift-form.html',
  styleUrl: './cancel-planned-shift-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CancelPlannedShiftForm {
  /** Créneau à annuler, tel qu'il est affiché dans la liste. */
  readonly plannedShift = input.required<PlannedShift>();
  /** Nom du chauffeur, déjà résolu par la liste ; `null` : l'identifiant est montré. */
  readonly driverName = input<string | null>(null);

  readonly saved = output<PlannedShift>();
  readonly dismissed = output<void>();
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : le créneau a pu être annulé ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** Créneau relu après un refus `PLANNED_SHIFT_NOT_EDITABLE`. */
  readonly refreshed = output<PlannedShift>();

  private readonly api = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly statusKey = plannedShiftStatusKey;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly closedOut = signal(false);

  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'plannedShifts.cancel.confirm',
  );

  protected submit(event: Event): void {
    // Aucun envoi natif du formulaire : la confirmation passe par l'API seulement.
    event.preventDefault();
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    const id = this.plannedShift().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.api.cancelPlannedShift(id, this.key.for({ cancel: id })).subscribe({
      next: (cancelled) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(cancelled);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    if (error.code === 'PLANNED_SHIFT_NOT_EDITABLE') {
      // Relecture pendant l'envoi : une seule annonce de l'échec, avec un message juste selon
      // l'issue de la relecture.
      this.api.getPlannedShift(this.plannedShift().id).subscribe({
        next: (current) => {
          this.refreshed.emit(current);
          this.showFailure(error, null);
        },
        error: () => this.showFailure(error, 'plannedShifts.cancel.notEditableUnread'),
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
    this.closedOut.set(isFinalRefusal(error));
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(messageKey);
    this.busy.emit(false);
  }
}
