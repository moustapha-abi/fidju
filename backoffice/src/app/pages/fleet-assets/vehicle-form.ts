import {
  ChangeDetectionStrategy,
  Component,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import {
  FLEET_LIMITS,
  Vehicle,
  VEHICLE_STATUSES,
  VehicleCreate,
  VehicleStatus,
  VehicleUpdate,
} from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { integerValidator, trimmed } from '../../shared/form-helpers';
import { FieldMessage } from '../../shared/field-message';

/**
 * Création (`createVehicle`) ou modification (`updateVehicle`) d'un véhicule. Le kilométrage
 * ne se saisit qu'à la création : ensuite, il vient des relevés de service (L1-FLT-02).
 */
@Component({
  selector: 'fj-vehicle-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton],
  templateUrl: './vehicle-form.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VehicleForm implements OnInit {
  /** Véhicule à modifier ; absent pour une création. */
  readonly vehicle = input<Vehicle | null>(null);
  readonly saved = output<Vehicle>();
  readonly cancelled = output<void>();
  /**
   * Enregistrement en cours : le parent garde le volet ouvert (`busy`), car la réponse doit
   * encore recharger la liste, et une nouvelle saisie identique partirait avec une autre clé.
   */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly key = new IdempotencyKey();

  protected readonly statuses = VEHICLE_STATUSES;
  protected readonly limits = FLEET_LIMITS;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly unchanged = signal(false);

  protected readonly form = inject(NonNullableFormBuilder).group({
    plateNumber: [
      '',
      [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.plateNumberMax)],
    ],
    fleetNumber: ['', [Validators.maxLength(FLEET_LIMITS.fleetNumberMax)]],
    model: ['', [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.modelMax)]],
    seatCapacity: [
      3 as number | null,
      [Validators.required, integerValidator, Validators.min(FLEET_LIMITS.seatCapacityMin)],
    ],
    odometerKm: [
      0 as number | null,
      [Validators.required, integerValidator, Validators.min(FLEET_LIMITS.odometerKmMin)],
    ],
    status: ['ACTIVE' as VehicleStatus],
  });

  ngOnInit(): void {
    const vehicle = this.vehicle();
    if (vehicle) {
      this.form.patchValue({
        plateNumber: vehicle.plateNumber,
        fleetNumber: vehicle.fleetNumber ?? '',
        model: vehicle.model,
        seatCapacity: vehicle.seatCapacity,
        status: vehicle.status,
      });
      // Le kilométrage n'est pas modifiable par cette route (`VehicleUpdate`).
      this.form.controls.odometerKm.disable();
    }
  }

  protected submit(): void {
    if (this.saving()) {
      return;
    }
    this.unchanged.set(false);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const vehicle = this.vehicle();
    if (vehicle) {
      const body = this.updateBody(vehicle);
      if (Object.keys(body).length === 0) {
        this.unchanged.set(true);
        return;
      }
      this.send(this.api.updateVehicle(vehicle.id, body, this.key.for({ id: vehicle.id, body })));
    } else {
      const body = this.createBody();
      this.send(this.api.createVehicle(body, this.key.for(body)));
    }
  }

  private send(request: ReturnType<FleetApi['createVehicle']>): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    request.subscribe({
      next: (vehicle) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(vehicle);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        this.error.set(error);
      },
    });
  }

  private createBody(): VehicleCreate {
    const value = this.form.getRawValue();
    const fleetNumber = value.fleetNumber.trim();
    return {
      plateNumber: value.plateNumber.trim(),
      ...(fleetNumber ? { fleetNumber } : {}),
      model: value.model.trim(),
      seatCapacity: Number(value.seatCapacity),
      odometerKm: Number(value.odometerKm),
      status: value.status,
    };
  }

  /** Seuls les champs modifiés sont envoyés ; un numéro de tricycle vidé est envoyé à `null`. */
  private updateBody(vehicle: Vehicle): VehicleUpdate {
    const value = this.form.getRawValue();
    const body: VehicleUpdate = {};
    const plateNumber = value.plateNumber.trim();
    const fleetNumber = value.fleetNumber.trim();
    const model = value.model.trim();
    const seatCapacity = Number(value.seatCapacity);
    if (plateNumber !== vehicle.plateNumber) body.plateNumber = plateNumber;
    if (fleetNumber !== (vehicle.fleetNumber ?? '')) body.fleetNumber = fleetNumber || null;
    if (model !== vehicle.model) body.model = model;
    if (seatCapacity !== vehicle.seatCapacity) body.seatCapacity = seatCapacity;
    if (value.status !== vehicle.status) body.status = value.status;
    return body;
  }

  /** Le refus porte sur l'immatriculation : le message s'affiche sous le champ. */
  protected plateTaken(): boolean {
    return this.error()?.code === 'VEHICLE_PLATE_ALREADY_EXISTS';
  }
}
