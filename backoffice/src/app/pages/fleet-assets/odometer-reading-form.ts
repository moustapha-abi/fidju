import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import {
  FLEET_LIMITS,
  OdometerReading,
  OdometerReadingCreate,
  Vehicle,
} from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BusyButton } from '../../shared/busy-button';
import { dakarDateTimeUtc } from '../../shared/dakar-time';
import { dateBeforeCreationRefusal, RefusalText } from '../../shared/date-refusal';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import { dateTimeValidator, integerValidator, maxInteger } from '../../shared/form-helpers';
import { IntegerPipe } from '../../shared/format.pipes';

/** Codes après lesquels le kilométrage du véhicule ou la liste des relevés n'est plus à jour. */
const STALE_CODES = ['ODOMETER_INVALID', 'RESOURCE_NOT_FOUND'];

/**
 * Saisie d'un relevé de kilométrage manuel (`recordOdometerReading`, gestionnaire de flotte et
 * administrateur) : relevé de contrôle ou relevé oublié. Le serveur refuse un kilométrage
 * inférieur au dernier relevé valide du véhicule (`422 ODOMETER_INVALID`) ; un relevé erroné ne
 * se rattrape pas par une saisie, il se corrige par `correctOdometerReading`. Aucune valeur n'est
 * proposée par défaut. Une `Idempotency-Key` par saisie, gardée pour un renvoi après une coupure.
 */
@Component({
  selector: 'fj-odometer-reading-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton, IntegerPipe],
  templateUrl: './odometer-reading-form.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OdometerReadingForm {
  readonly vehicle = input.required<Vehicle>();
  readonly saved = output<OdometerReading>();
  readonly cancelled = output<void>();
  /** Le kilométrage du véhicule a changé, ou le véhicule a disparu : listes relues. */
  readonly stale = output<void>();
  /** Enregistrement en cours : le parent garde le volet ouvert. */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly limits = FLEET_LIMITS;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);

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
    recordedAt: ['', [dateTimeValidator]],
    note: ['', [Validators.maxLength(FLEET_LIMITS.odometerNoteMax)]],
  });

  protected submit(): void {
    if (this.saving()) {
      return;
    }
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const body = this.body();
    const vehicleId = this.vehicle().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.api
      .recordOdometerReading(vehicleId, body, this.key.for({ vehicleId, ...body }))
      .subscribe({
        next: (reading) => {
          this.key.reset();
          this.saving.set(false);
          this.busy.emit(false);
          this.saved.emit(reading);
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          this.key.afterFailure(error);
          this.saving.set(false);
          this.error.set(error);
          if (error.code && STALE_CODES.includes(error.code)) {
            this.stale.emit();
          }
          this.busy.emit(false);
        },
      });
  }

  /** Le refus porte sur le kilométrage : le message s'affiche sous le champ. */
  protected odometerRefused(): boolean {
    return this.error()?.code === 'ODOMETER_INVALID';
  }

  /** Le refus porte sur la date du relevé (antérieure à la création du véhicule) : message sous la date. */
  protected dateRefusal(): RefusalText | null {
    return this.error()?.code === 'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION'
      ? dateBeforeCreationRefusal(this.vehicle().createdAt)
      : null;
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private body(): OdometerReadingCreate {
    const value = this.form.getRawValue();
    const note = value.note.trim();
    const recordedAt = value.recordedAt ? dakarDateTimeUtc(value.recordedAt) : null;
    return {
      odometerKm: Number(value.odometerKm),
      ...(note ? { note } : {}),
      ...(recordedAt ? { recordedAt } : {}),
    };
  }
}
