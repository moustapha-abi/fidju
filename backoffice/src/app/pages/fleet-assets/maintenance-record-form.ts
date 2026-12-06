import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import {
  FLEET_LIMITS,
  MaintenancePlan,
  MaintenanceRecord,
  MaintenanceRecordCreate,
  Vehicle,
} from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { dakarDateTimeUtc } from '../../shared/dakar-time';
import { dateBeforeCreationRefusal, RefusalText } from '../../shared/date-refusal';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import {
  dateTimeValidator,
  integerValidator,
  maxInteger,
  trimmed,
} from '../../shared/form-helpers';
import { IntegerPipe } from '../../shared/format.pipes';

/** Codes après lesquels la liste des véhicules ou des plans n'est plus à jour. */
const STALE_CODES = ['ODOMETER_INVALID', 'MAINTENANCE_PLAN_NOT_APPLICABLE', 'RESOURCE_NOT_FOUND'];

/** Plans du véhicule qu'un entretien peut clore : actifs et pas encore terminés. */
type PlansState =
  | { readonly kind: 'none' }
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly MaintenancePlan[] }
  | { readonly kind: 'error' };

/**
 * Enregistrement d'un entretien réalisé (`recordMaintenance`) : véhicule, date et heure de
 * réalisation (heure de Dakar), kilométrage, description et plan facultatif. Aucune valeur n'est
 * proposée par défaut. Le kilométrage devient un relevé du véhicule : le serveur refuse un
 * kilométrage inférieur au dernier relevé valide (`ODOMETER_INVALID`). Le statut du véhicule ne
 * change pas.
 */
@Component({
  selector: 'fj-maintenance-record-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton, IntegerPipe],
  templateUrl: './maintenance-record-form.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenanceRecordForm implements OnInit {
  /** Véhicules connus (liste de l'écran). */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Véhicule choisi d'avance (filtre de l'historique). */
  readonly preselectedVehicleId = input<string>('');
  readonly saved = output<MaintenanceRecord>();
  readonly cancelled = output<void>();
  /** Le serveur ne connaît plus le véhicule ou le plan, ou le kilométrage du véhicule a changé. */
  readonly stale = output<void>();
  /**
   * Enregistrement en cours : le parent garde le volet ouvert (`busy`), car la réponse doit
   * encore recharger la liste, et une nouvelle saisie identique partirait avec une autre clé.
   */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly destroyRef = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private plansRequest?: Subscription;

  protected readonly limits = FLEET_LIMITS;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly plans = signal<PlansState>({ kind: 'none' });

  protected readonly form = inject(NonNullableFormBuilder).group({
    vehicleId: ['', [Validators.required]],
    performedAt: ['', [Validators.required, dateTimeValidator]],
    odometerKm: [
      null as number | null,
      [
        Validators.required,
        integerValidator,
        Validators.min(FLEET_LIMITS.odometerKmMin),
        maxInteger(Number.MAX_SAFE_INTEGER),
      ],
    ],
    maintenancePlanId: [''],
    description: [
      '',
      [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.maintenanceDescriptionMax)],
    ],
  });

  private readonly vehicleId = toSignal(this.form.controls.vehicleId.valueChanges, {
    initialValue: '',
  });

  protected readonly selectedVehicle = computed(
    () => this.vehicles().find((vehicle) => vehicle.id === this.vehicleId()) ?? null,
  );

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => this.plansRequest?.unsubscribe());
    this.form.controls.vehicleId.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((vehicleId) => {
        this.form.controls.maintenancePlanId.setValue('');
        this.loadPlans(vehicleId);
      });
    const preselected = this.preselectedVehicleId();
    if (this.vehicles().some((vehicle) => vehicle.id === preselected)) {
      this.form.controls.vehicleId.setValue(preselected);
    }
  }

  protected submit(): void {
    if (this.saving()) {
      return;
    }
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const body = this.body();
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.api.recordMaintenance(body, this.key.for(body)).subscribe({
      next: (record) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(record);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        this.error.set(error);
        if (error.code && STALE_CODES.includes(error.code)) {
          this.stale.emit();
          if (error.code === 'MAINTENANCE_PLAN_NOT_APPLICABLE') {
            this.loadPlans(this.form.controls.vehicleId.value);
          }
        }
      },
    });
  }

  protected retryPlans(): void {
    this.loadPlans(this.form.controls.vehicleId.value);
  }

  /** Le refus porte sur le kilométrage : le message s'affiche sous le champ. */
  protected odometerRefused(): boolean {
    return this.error()?.code === 'ODOMETER_INVALID';
  }

  /** Le refus porte sur la date (antérieure à la création du véhicule) : message sous la date. */
  protected dateRefusal(): RefusalText | null {
    return this.error()?.code === 'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION'
      ? dateBeforeCreationRefusal(this.selectedVehicle()?.createdAt)
      : null;
  }

  /** Le refus porte sur le plan choisi : le message s'affiche sous le champ. */
  protected planRefused(): boolean {
    return this.error()?.code === 'MAINTENANCE_PLAN_NOT_APPLICABLE';
  }

  /**
   * Plans proposés : ceux du véhicule, actifs et pas encore terminés, car le serveur refuse un
   * plan inactif, terminé ou d'un autre véhicule (`MAINTENANCE_PLAN_NOT_APPLICABLE`).
   */
  private loadPlans(vehicleId: string): void {
    this.plansRequest?.unsubscribe();
    if (!vehicleId) {
      this.plans.set({ kind: 'none' });
      return;
    }
    this.plans.set({ kind: 'loading' });
    this.plansRequest = this.api.listAllMaintenancePlans({ vehicleId, active: true }).subscribe({
      next: (plans) =>
        this.plans.set({
          kind: 'loaded',
          items: plans.filter(
            (plan) => plan.vehicleId === vehicleId && plan.active && plan.dueStatus !== 'COMPLETED',
          ),
        }),
      error: () => this.plans.set({ kind: 'error' }),
    });
  }

  private body(): MaintenanceRecordCreate {
    const value = this.form.getRawValue();
    return {
      vehicleId: value.vehicleId,
      ...(value.maintenancePlanId ? { maintenancePlanId: value.maintenancePlanId } : {}),
      performedAt: dakarDateTimeUtc(value.performedAt) ?? value.performedAt,
      odometerKm: Number(value.odometerKm),
      description: value.description.trim(),
    };
  }
}
