import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import {
  FLEET_LIMITS,
  MaintenancePlan,
  MaintenancePlanCreate,
  MaintenancePlanUpdate,
  Vehicle,
} from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import {
  calendarDayValidator,
  integerValidator,
  maxInteger,
  trimmed,
} from '../../shared/form-helpers';
import { IntegerPipe } from '../../shared/format.pipes';

/** Champs numériques facultatifs du plan, dans l'ordre du schéma. */
const NUMBER_FIELDS = [
  'dueOdometerKm',
  'intervalKm',
  'intervalDays',
  'noticeKm',
  'noticeDays',
] as const;
type NumberField = (typeof NUMBER_FIELDS)[number];

/** Codes après lesquels la liste des véhicules ou des plans n'est plus à jour. */
const STALE_CODES = ['VEHICLE_NOT_AVAILABLE', 'RESOURCE_NOT_FOUND'];

/** `anyOf` de `MaintenancePlanCreate` : au moins une échéance, par kilométrage ou par date. */
function atLeastOneDue(group: AbstractControl): ValidationErrors | null {
  const km: unknown = group.get('dueOdometerKm')?.value;
  const day: unknown = group.get('dueDate')?.value;
  const hasKm = km !== null && km !== undefined && km !== '';
  const hasDay = typeof day === 'string' && day !== '';
  return hasKm || hasDay ? null : { dueRequired: true };
}

function numberValidators(min: number, max: number) {
  return [integerValidator, Validators.min(min), maxInteger(max)];
}

/**
 * Planification (`createMaintenancePlan`) ou modification (`updateMaintenancePlan`) d'un
 * entretien. Nature, seuils, périodicité et préavis sont saisis librement dans les bornes du
 * contrat : aucune valeur n'est proposée par défaut. Le véhicule d'un plan ne change pas.
 */
@Component({
  selector: 'fj-maintenance-plan-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton, IntegerPipe],
  templateUrl: './maintenance-plan-form.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenancePlanForm implements OnInit {
  /** Plan à modifier ; absent pour une planification. */
  readonly plan = input<MaintenancePlan | null>(null);
  /** Véhicules connus (liste de l'écran). */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Véhicule choisi d'avance à la planification (filtre de la liste). */
  readonly preselectedVehicleId = input<string>('');
  readonly saved = output<MaintenancePlan>();
  readonly cancelled = output<void>();
  /** Le serveur ne connaît plus le plan ou le véhicule, ou le véhicule a changé de statut. */
  readonly stale = output<void>();
  /**
   * Enregistrement en cours : le parent garde le volet ouvert (`busy`), car la réponse doit
   * encore recharger la liste, et une nouvelle planification partirait avec une autre clé.
   */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly key = new IdempotencyKey();

  protected readonly limits = FLEET_LIMITS;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly unchanged = signal(false);
  /** Une tentative d'enregistrement a eu lieu : le message « au moins une échéance » s'affiche. */
  protected readonly submitted = signal(false);

  protected readonly form = inject(NonNullableFormBuilder).group(
    {
      vehicleId: ['', [Validators.required]],
      label: [
        '',
        [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.maintenanceLabelMax)],
      ],
      dueOdometerKm: [
        null as number | null,
        numberValidators(FLEET_LIMITS.maintenanceKmMin, Number.MAX_SAFE_INTEGER),
      ],
      dueDate: ['', [calendarDayValidator]],
      intervalKm: [
        null as number | null,
        numberValidators(FLEET_LIMITS.maintenanceIntervalMin, Number.MAX_SAFE_INTEGER),
      ],
      intervalDays: [
        null as number | null,
        numberValidators(FLEET_LIMITS.maintenanceIntervalMin, FLEET_LIMITS.int32Max),
      ],
      noticeKm: [
        null as number | null,
        numberValidators(FLEET_LIMITS.maintenanceKmMin, Number.MAX_SAFE_INTEGER),
      ],
      noticeDays: [
        null as number | null,
        numberValidators(FLEET_LIMITS.maintenanceNoticeDaysMin, FLEET_LIMITS.int32Max),
      ],
      active: [true],
    },
    { validators: [atLeastOneDue] },
  );

  private readonly vehicleId = toSignal(this.form.controls.vehicleId.valueChanges, {
    initialValue: '',
  });

  /** Véhicules proposés : un véhicule sorti de la flotte est refusé par le contrat. */
  protected readonly selectableVehicles = computed(() =>
    this.vehicles().filter((vehicle) => vehicle.status !== 'RETIRED'),
  );

  /** Véhicule du plan, ou véhicule choisi : son kilométrage aide à fixer le seuil. */
  protected readonly selectedVehicle = computed(() => {
    const id = this.plan()?.vehicleId ?? this.vehicleId();
    return this.vehicles().find((vehicle) => vehicle.id === id) ?? null;
  });

  ngOnInit(): void {
    const plan = this.plan();
    if (plan) {
      this.form.patchValue({
        vehicleId: plan.vehicleId,
        label: plan.label,
        dueOdometerKm: plan.dueOdometerKm ?? null,
        dueDate: plan.dueDate ?? '',
        intervalKm: plan.intervalKm ?? null,
        intervalDays: plan.intervalDays ?? null,
        noticeKm: plan.noticeKm ?? null,
        noticeDays: plan.noticeDays ?? null,
        active: plan.active,
      });
      // `MaintenancePlanUpdate` n'a pas de champ véhicule.
      this.form.controls.vehicleId.disable();
    } else {
      const preselected = this.preselectedVehicleId();
      if (this.selectableVehicles().some((vehicle) => vehicle.id === preselected)) {
        this.form.controls.vehicleId.setValue(preselected);
      }
    }
  }

  protected submit(): void {
    if (this.saving()) {
      return;
    }
    this.unchanged.set(false);
    this.submitted.set(true);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const plan = this.plan();
    if (plan) {
      const body = this.updateBody(plan);
      if (Object.keys(body).length === 0) {
        this.unchanged.set(true);
        return;
      }
      this.send(this.api.updateMaintenancePlan(plan.id, body, this.key.for({ id: plan.id, body })));
    } else {
      const body = this.createBody();
      this.send(this.api.createMaintenancePlan(body, this.key.for(body)));
    }
  }

  protected dueMissing(): boolean {
    return this.submitted() && this.form.hasError('dueRequired');
  }

  /** Le refus porte sur le véhicule (sorti de la flotte) : message sous le champ. */
  protected vehicleRefused(): boolean {
    return this.error()?.code === 'VEHICLE_NOT_AVAILABLE';
  }

  private send(request: ReturnType<FleetApi['createMaintenancePlan']>): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    request.subscribe({
      next: (plan) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(plan);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        this.error.set(error);
        if (error.code && STALE_CODES.includes(error.code)) {
          this.stale.emit();
        }
      },
    });
  }

  private createBody(): MaintenancePlanCreate {
    const value = this.form.getRawValue();
    const body: MaintenancePlanCreate = {
      vehicleId: value.vehicleId,
      label: value.label.trim(),
    };
    for (const field of NUMBER_FIELDS) {
      const number = this.numberOf(field);
      if (number !== null) {
        body[field] = number;
      }
    }
    if (value.dueDate) {
      body.dueDate = value.dueDate;
    }
    return body;
  }

  /** Seuls les champs modifiés sont envoyés ; un champ vidé est envoyé à `null` (effacé). */
  private updateBody(plan: MaintenancePlan): MaintenancePlanUpdate {
    const value = this.form.getRawValue();
    const body: MaintenancePlanUpdate = {};
    const label = value.label.trim();
    if (label !== plan.label) body.label = label;
    for (const field of NUMBER_FIELDS) {
      const number = this.numberOf(field);
      if (number !== (plan[field] ?? null)) {
        body[field] = number;
      }
    }
    const dueDate = value.dueDate || null;
    if (dueDate !== (plan.dueDate ?? null)) body.dueDate = dueDate;
    if (value.active !== plan.active) body.active = value.active;
    return body;
  }

  private numberOf(field: NumberField): number | null {
    const value: unknown = this.form.controls[field].value;
    return value === null || value === undefined || value === '' ? null : Number(value);
  }
}
