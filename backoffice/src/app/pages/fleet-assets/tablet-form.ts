import {
  ChangeDetectionStrategy,
  Component,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import { FLEET_LIMITS, Tablet, TabletCreate, TabletUpdate } from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { FieldMessage } from '../../shared/field-message';
import { trimmed } from '../../shared/form-helpers';

/**
 * Enregistrement (`createTablet`) ou modification (`updateTablet`) d'une tablette. L'IMEI ne
 * se modifie pas ; l'association à un véhicule se fait à part (`assignTabletToVehicle`).
 */
@Component({
  selector: 'fj-tablet-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton],
  templateUrl: './tablet-form.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TabletForm implements OnInit {
  /** Tablette à modifier ; absente pour un enregistrement. */
  readonly tablet = input<Tablet | null>(null);
  readonly saved = output<Tablet>();
  readonly cancelled = output<void>();
  /**
   * Enregistrement en cours : le parent garde le volet ouvert (`busy`), car la réponse doit
   * encore recharger la liste, et une nouvelle saisie identique partirait avec une autre clé.
   */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly key = new IdempotencyKey();

  protected readonly limits = FLEET_LIMITS;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly unchanged = signal(false);

  protected readonly form = inject(NonNullableFormBuilder).group({
    imei: ['', [Validators.required, Validators.pattern(FLEET_LIMITS.imeiPattern)]],
    model: ['', [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.modelMax)]],
    simNumber: [
      '',
      [Validators.required, trimmed, Validators.maxLength(FLEET_LIMITS.simNumberMax)],
    ],
    appVersion: ['', [Validators.maxLength(FLEET_LIMITS.appVersionMax)]],
  });

  ngOnInit(): void {
    const tablet = this.tablet();
    if (tablet) {
      this.form.patchValue({
        imei: tablet.imei,
        model: tablet.model,
        simNumber: tablet.simNumber,
        appVersion: tablet.appVersion ?? '',
      });
      this.form.controls.imei.disable();
      // `TabletUpdate.appVersion` n'accepte pas `null` : une version connue ne peut pas être vidée.
      if (tablet.appVersion) {
        this.form.controls.appVersion.addValidators(notEmptied);
      }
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
    const tablet = this.tablet();
    if (tablet) {
      const body = this.updateBody(tablet);
      if (Object.keys(body).length === 0) {
        this.unchanged.set(true);
        return;
      }
      this.send(this.api.updateTablet(tablet.id, body, this.key.for({ id: tablet.id, body })));
    } else {
      const body = this.createBody();
      this.send(this.api.createTablet(body, this.key.for(body)));
    }
  }

  protected imeiTaken(): boolean {
    return this.error()?.code === 'TABLET_IMEI_ALREADY_EXISTS';
  }

  private send(request: ReturnType<FleetApi['createTablet']>): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    request.subscribe({
      next: (tablet) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(tablet);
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

  private createBody(): TabletCreate {
    const value = this.form.getRawValue();
    const appVersion = value.appVersion.trim();
    return {
      imei: value.imei.trim(),
      model: value.model.trim(),
      simNumber: value.simNumber.trim(),
      ...(appVersion ? { appVersion } : {}),
    };
  }

  private updateBody(tablet: Tablet): TabletUpdate {
    const value = this.form.getRawValue();
    const body: TabletUpdate = {};
    const model = value.model.trim();
    const simNumber = value.simNumber.trim();
    const appVersion = value.appVersion.trim();
    if (model !== tablet.model) body.model = model;
    if (simNumber !== tablet.simNumber) body.simNumber = simNumber;
    if (appVersion && appVersion !== (tablet.appVersion ?? '')) body.appVersion = appVersion;
    return body;
  }
}

function notEmptied(control: AbstractControl): ValidationErrors | null {
  return typeof control.value === 'string' && control.value.trim() === ''
    ? { required: true }
    : null;
}
