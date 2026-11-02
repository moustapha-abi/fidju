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
import { DOCUMENT } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable } from 'rxjs';

import { DriverApi } from '../../../api/driver-api.service';
import {
  Driver,
  PLANNED_SHIFT_LIMITS,
  PlannedShift,
  PlannedShiftCreate,
  PlannedShiftUpdate,
} from '../../../api/driver.models';
import { Vehicle } from '../../../api/fleet.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { dakarDateTimeLocal, dakarDateTimeUtc } from '../../../shared/dakar-time';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { FieldMessage } from '../../../shared/field-message';
import { dateTimeValidator, endAfterStart } from '../../../shared/form-helpers';
import { plannedShiftDriverName, plannedShiftStatusKey } from './planning-format';

/** Champs du formulaire, nommés comme ceux de `PlannedShiftCreate` et `PlannedShiftUpdate`. */
type PlannedShiftField = 'driverId' | 'vehicleId' | 'startsAt' | 'endsAt' | 'note';

type FormValue = Record<PlannedShiftField, string>;

const FIELDS: readonly PlannedShiftField[] = [
  'driverId',
  'vehicleId',
  'startsAt',
  'endsAt',
  'note',
];

/**
 * Refus du serveur affichés sous un champ, sans message général : clé de `fr.json` par champ. Le
 * focus va au premier champ refusé (`fj-drawer`), qui porte seul l'annonce (anomalie #128).
 */
type FieldRefusals = Partial<Record<PlannedShiftField, string>>;

/** Échec après lequel le créneau a pu être créé ou modifié (ou l'est encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/** Valeurs du formulaire pour un créneau, début et fin à l'heure de Dakar. */
function formValueOf(shift: PlannedShift): FormValue {
  return {
    driverId: shift.driverId,
    vehicleId: shift.vehicle.id,
    startsAt: dakarDateTimeLocal(shift.startsAt),
    endsAt: dakarDateTimeLocal(shift.endsAt),
    note: shift.note ?? '',
  };
}

/**
 * Valeur saisie différente de la valeur de référence : début et fin comparés à la minute, à l'heure
 * de Dakar ; note comparée sans les espaces autour.
 */
function differs(field: PlannedShiftField, value: FormValue, reference: FormValue): boolean {
  return field === 'note'
    ? value.note.trim() !== reference.note.trim()
    : value[field] !== reference[field];
}

/** Champs présents dans un corps de modification sérialisé (`serializedUpdate`). */
function sentFields(serialized: string): Set<PlannedShiftField> {
  const { changes } = JSON.parse(serialized) as { changes: PlannedShiftUpdate | null };
  return new Set(FIELDS.filter((field) => changes !== null && field in changes));
}

/**
 * « Planifier un créneau » (`createPlannedShift`) et « Modifier le créneau »
 * (`updatePlannedShift`), L1-DRV-04 : chauffeur, véhicule, début et fin à l'heure de Dakar, note
 * facultative. Le serveur juge seul du début dans le passé (`422 PLANNED_SHIFT_START_IN_PAST`, à
 * l'heure du cœur) et du chevauchement (`409 PLANNED_SHIFT_CONFLICT`) : le formulaire ne vérifie
 * que ce qu'il sait sans le serveur (champs remplis, fin après le début, longueur de la note).
 *
 * Modification (`plannedShift` donné) : le formulaire est pré-rempli avec le créneau, et seuls les
 * champs changés sont envoyés (une note vidée est envoyée `null`, qui l'efface). Sans changement,
 * rien n'est envoyé. Après un refus `409 PLANNED_SHIFT_NOT_EDITABLE`, le créneau est relu
 * (`getPlannedShift`) pour montrer son statut à jour, et il ne reste qu'à fermer le volet.
 *
 * Une `Idempotency-Key` par saisie : la même à chaque renvoi du même corps après une coupure, une
 * erreur serveur ou une requête encore en cours ; une nouvelle après un refus mémorisé ou si la
 * saisie change. La note n'est ni journalisée par le back-office ni gardée dans le navigateur, et
 * les messages reçus du serveur ne sont jamais recopiés à l'écran.
 *
 * Modification dont l'issue est inconnue (coupure, 5xx, `429`, requête encore en cours) : le
 * serveur a pu appliquer les changements. Le même corps peut être renvoyé tel quel, avec la même
 * clé. Avant tout autre corps, le créneau est relu. Sont alors envoyés les champs que l'opérateur a
 * changés et ceux du corps resté sans réponse (le serveur a pu les appliquer : un champ remis à sa
 * valeur d'ouverture doit être renvoyé), avec la valeur saisie, sauf ceux dont la version relue a
 * déjà cette valeur. Les autres champs ne sont jamais envoyés, même s'ils diffèrent de la version
 * relue (un autre opérateur a pu les changer) : le formulaire prend leur valeur relue, pour montrer
 * l'état réel sans écraser la saisie. Relecture en échec : rien n'est envoyé.
 */
@Component({
  selector: 'fj-planned-shift-form',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    DakarDateTimePipe,
  ],
  templateUrl: './planned-shift-form.html',
  styleUrl: './planned-shift-recap.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PlannedShiftForm implements OnInit {
  /** Créneau à modifier, tel qu'il est affiché dans la liste ; `null` : création. */
  readonly plannedShift = input<PlannedShift | null>(null);
  /** Chauffeurs connus (`listDrivers`) ; seuls les comptes actifs sont proposés. */
  readonly drivers = input<readonly Driver[]>([]);
  readonly driversFailed = input(false);
  /** Véhicules connus (`listVehicles`) ; un véhicule sorti de la flotte n'est pas proposé. */
  readonly vehicles = input<readonly Vehicle[]>([]);
  readonly vehiclesFailed = input(false);

  readonly saved = output<PlannedShift>();
  readonly cancelled = output<void>();
  /** Envoi en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : le créneau a pu être enregistré ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** Chauffeur refusé ou inconnu : le parent relit la liste des chauffeurs. */
  readonly staleDrivers = output<void>();
  /** Véhicule refusé ou inconnu : le parent relit la liste des véhicules. */
  readonly staleVehicles = output<void>();
  /** Créneau relu après un refus `PLANNED_SHIFT_NOT_EDITABLE` (modification seulement). */
  readonly refreshed = output<PlannedShift>();

  private readonly api = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly document = inject(DOCUMENT);
  private readonly key = new IdempotencyKey();
  /**
   * Valeurs du créneau contre lesquelles les changements sont calculés : celles de l'ouverture du
   * volet, puis celles du créneau relu après un envoi dont l'issue est inconnue. Après la relecture,
   * les champs ni changés par l'opérateur ni présents dans le corps resté sans réponse prennent
   * dans le formulaire la valeur relue : ils restent égaux à cette référence et ne sont pas envoyés.
   */
  private base: FormValue | null = null;
  /** Corps de la dernière modification envoyée (sérialisé), pour reconnaître un renvoi. */
  private lastSent: string | null = null;
  /** Corps envoyé dont l'issue est inconnue : le serveur a pu l'appliquer. */
  private uncertainSent: string | null = null;

  protected readonly limits = PLANNED_SHIFT_LIMITS;
  protected readonly statusKey = plannedShiftStatusKey;
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Message à la place de celui du code d'erreur (relecture du créneau en échec). */
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly refusals = signal<FieldRefusals>({});
  /** Envoi demandé sans aucun champ changé (modification). */
  protected readonly unchanged = signal(false);
  /**
   * Créneau devenu non modifiable : champs retirés au profit du créneau relu, il ne reste qu'à
   * fermer le volet.
   */
  protected readonly closedOut = signal(false);
  /** Créneau relu après un refus ; à défaut, celui de l'ouverture du volet. */
  private readonly reread = signal<PlannedShift | null>(null);
  protected readonly current = computed(() => this.reread() ?? this.plannedShift());

  protected readonly form = inject(NonNullableFormBuilder).group({
    driverId: ['', [Validators.required]],
    vehicleId: ['', [Validators.required]],
    startsAt: ['', [Validators.required, dateTimeValidator]],
    endsAt: ['', [Validators.required, dateTimeValidator, endAfterStart('startsAt')]],
    note: ['', [Validators.maxLength(PLANNED_SHIFT_LIMITS.noteMax)]],
  });

  protected readonly driverOptions = computed(() =>
    this.drivers().filter((driver) => driver.enabled),
  );

  protected readonly vehicleOptions = computed(() =>
    this.vehicles().filter((vehicle) => vehicle.status !== 'RETIRED'),
  );

  /**
   * Chauffeur du créneau modifié absent des chauffeurs proposés (compte désactivé, liste pas
   * encore lue) : gardé dans la liste pour que le champ montre la valeur actuelle.
   */
  protected readonly keptDriver = computed(() => {
    const shift = this.current();
    if (!shift || this.driverOptions().some((driver) => driver.id === shift.driverId)) {
      return null;
    }
    const known = this.drivers().find((driver) => driver.id === shift.driverId);
    return {
      id: shift.driverId,
      name: plannedShiftDriverName(shift, this.drivers()) ?? shift.driverId,
      /** Compte connu et désactivé ; un chauffeur absent de la liste n'est pas qualifié. */
      disabled: known?.enabled === false,
    };
  });

  /** Véhicule du créneau modifié absent des véhicules proposés : gardé, comme le chauffeur. */
  protected readonly keptVehicle = computed(() => {
    const shift = this.current();
    if (!shift || this.vehicleOptions().some((vehicle) => vehicle.id === shift.vehicle.id)) {
      return null;
    }
    const known = this.vehicles().find((vehicle) => vehicle.id === shift.vehicle.id);
    return { vehicle: shift.vehicle, retired: known?.status === 'RETIRED' };
  });

  /** Nom du chauffeur du créneau affiché, pour le récapitulatif ; `null` : l'identifiant. */
  protected readonly currentDriverName = computed(() => {
    const shift = this.current();
    return shift ? plannedShiftDriverName(shift, this.drivers()) : null;
  });

  /** Un seul libellé par état : celui du bouton occupé est celui qu'annonce le volet (#128). */
  protected readonly submitKey = computed(() => {
    if (this.saving()) {
      return 'common.saving';
    }
    return this.plannedShift() ? 'plannedShifts.edit.submit' : 'plannedShifts.form.submit';
  });

  ngOnInit(): void {
    const shift = this.plannedShift();
    if (shift) {
      this.base = formValueOf(shift);
      this.form.setValue(this.base);
    }
    this.form.controls.startsAt.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.form.controls.endsAt.updateValueAndValidity());
    // Un refus du serveur disparaît dès que l'on corrige le champ concerné. Début et fin vont
    // ensemble : changer l'un lève le refus de l'autre.
    for (const field of FIELDS) {
      this.form.controls[field].valueChanges
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(() => {
          this.clearRefusal(field);
          this.unchanged.set(false);
        });
    }
  }

  protected submit(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    this.refusals.set({});
    this.unchanged.set(false);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    const shift = this.plannedShift();
    const uncertainSent = this.uncertainSent;
    if (
      shift &&
      uncertainSent !== null &&
      this.serializedUpdate(shift.id, this.changes()) !== uncertainSent
    ) {
      this.rereadBeforeSending(shift, uncertainSent);
      return;
    }
    this.send();
  }

  private send(): void {
    const request = this.request();
    if (!request) {
      if (this.saving()) {
        this.saving.set(false);
        this.busy.emit(false);
      }
      this.unchanged.set(true);
      return;
    }
    if (!this.saving()) {
      this.saving.set(true);
      this.busy.emit(true);
    }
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

  /**
   * Issue d'un envoi inconnue et corps différent : relecture du créneau, puis changements calculés
   * contre la version relue (`adoptReread`). Créneau devenu non modifiable : même chemin qu'un refus
   * `PLANNED_SHIFT_NOT_EDITABLE`. Relecture en échec : rien n'est envoyé.
   */
  private rereadBeforeSending(shift: PlannedShift, uncertainSent: string): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.api.getPlannedShift(shift.id).subscribe({
      next: (latest) => {
        this.uncertainSent = null;
        this.key.reset();
        this.reread.set(latest);
        this.refreshed.emit(latest);
        if (latest.status !== 'PLANNED') {
          this.showFailure(
            { status: 409, code: 'PLANNED_SHIFT_NOT_EDITABLE', fieldErrors: [], traceId: null },
            null,
          );
          return;
        }
        this.adoptReread(latest, sentFields(uncertainSent));
        if (this.form.invalid) {
          // Valeurs relues incompatibles avec la saisie (fin avant le début) : rien n'est envoyé.
          this.saving.set(false);
          this.busy.emit(false);
          this.form.markAllAsTouched();
          this.focusFirstInvalid();
          return;
        }
        this.send();
      },
      error: (failure: unknown) => {
        this.saving.set(false);
        this.error.set({ ...toApiError(failure), fieldErrors: [] });
        this.errorMessage.set('plannedShifts.edit.uncertainUnread');
        this.busy.emit(false);
      },
    });
  }

  /**
   * Créneau relu après un envoi dont l'issue est inconnue : il devient la référence des changements.
   * Les champs changés par l'opérateur (par rapport à l'ancienne référence) et ceux du corps resté
   * sans réponse gardent la valeur saisie ; les autres prennent la valeur relue, et ne seront donc
   * pas envoyés.
   */
  private adoptReread(latest: PlannedShift, uncertainFields: ReadonlySet<PlannedShiftField>): void {
    const previous = this.base;
    const reread = formValueOf(latest);
    const value = this.form.getRawValue();
    const untouched = FIELDS.filter(
      (field) =>
        !uncertainFields.has(field) && (previous === null || !differs(field, value, previous)),
    );
    this.base = reread;
    if (untouched.length > 0) {
      this.form.patchValue(
        Object.fromEntries(untouched.map((field) => [field, reread[field]])) as Partial<FormValue>,
      );
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Clé de traduction du refus du serveur sur un champ, ou `null`. */
  protected refusal(field: PlannedShiftField): string | null {
    return this.refusals()[field] ?? null;
  }

  protected invalid(field: PlannedShiftField): boolean {
    const control = this.form.controls[field];
    return this.refusal(field) !== null || (control.invalid && control.touched);
  }

  /** Requête à envoyer : création, ou modification des seuls champs changés (`null` : aucun). */
  private request(): Observable<PlannedShift> | null {
    const shift = this.plannedShift();
    if (!shift) {
      const body = this.createBody();
      return this.api.createPlannedShift(body, this.key.for(body));
    }
    const changes = this.changes();
    if (!changes) {
      return null;
    }
    this.lastSent = this.serializedUpdate(shift.id, changes);
    return this.api.updatePlannedShift(
      shift.id,
      changes,
      this.key.for({ plannedShiftId: shift.id, changes }),
    );
  }

  private serializedUpdate(plannedShiftId: string, changes: PlannedShiftUpdate | null): string {
    return JSON.stringify({ plannedShiftId, changes });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    const shift = this.plannedShift();
    // Issue inconnue : ce corps a pu être appliqué. Refus du serveur : il ne l'a pas été.
    this.uncertainSent = shift && isOutcomeUnknown(error) ? this.lastSent : null;
    if (shift && error.code === 'PLANNED_SHIFT_NOT_EDITABLE') {
      // Relecture pendant l'envoi : une seule annonce de l'échec, avec un message juste selon
      // l'issue de la relecture.
      this.api.getPlannedShift(shift.id).subscribe({
        next: (latest) => {
          this.reread.set(latest);
          this.refreshed.emit(latest);
          this.showFailure(error, null);
        },
        error: () => this.showFailure(error, 'plannedShifts.edit.notEditableUnread'),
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
    const refusals = this.fieldRefusals(error);
    this.refusals.set(refusals);
    if (error.code === 'DRIVER_NOT_AVAILABLE') {
      this.staleDrivers.emit();
    }
    if (error.code === 'VEHICLE_NOT_AVAILABLE') {
      this.staleVehicles.emit();
    }
    if (error.code === 'RESOURCE_NOT_FOUND') {
      this.staleDrivers.emit();
      this.staleVehicles.emit();
    }
    if (error.code === 'PLANNED_SHIFT_NOT_EDITABLE') {
      this.closedOut.set(true);
      this.form.disable({ emitEvent: false });
    }
    // Refus porté par un champ : pas de message général, le champ refusé reçoit le focus.
    // Sinon, message général sans les messages reçus du serveur.
    this.error.set(Object.keys(refusals).length > 0 ? null : { ...error, fieldErrors: [] });
    this.errorMessage.set(messageKey);
    // Fin de l'envoi : le volet place le focus sur le message ou le premier champ refusé.
    this.busy.emit(false);
  }

  private fieldRefusals(error: ApiError): FieldRefusals {
    switch (error.code) {
      case 'PLANNED_SHIFT_START_IN_PAST':
        return { startsAt: 'plannedShifts.form.startInPast' };
      case 'DRIVER_NOT_AVAILABLE':
        return { driverId: 'plannedShifts.form.driverNotAvailable' };
      case 'VEHICLE_NOT_AVAILABLE':
        return { vehicleId: 'plannedShifts.form.vehicleNotAvailable' };
    }
    if (error.status !== 400) {
      return {};
    }
    const refusals: FieldRefusals = {};
    for (const fieldError of error.fieldErrors) {
      const field = FIELDS.find((name) => name === fieldError.field);
      if (field) {
        refusals[field] =
          field === 'endsAt' ? 'plannedShifts.form.endRefused' : 'plannedShifts.form.fieldRefused';
      }
    }
    return refusals;
  }

  private clearRefusal(field: PlannedShiftField): void {
    const current = this.refusals();
    const linked: readonly PlannedShiftField[] =
      field === 'startsAt' || field === 'endsAt' ? ['startsAt', 'endsAt'] : [field];
    if (!linked.some((name) => current[name])) {
      return;
    }
    const next = { ...current };
    for (const name of linked) {
      delete next[name];
    }
    this.refusals.set(next);
  }

  private focusFirstInvalid(): void {
    const field = FIELDS.find((name) => this.form.controls[name].invalid);
    if (field) {
      this.document.getElementById(`planned-shift-${field}`)?.focus();
    }
  }

  private createBody(): PlannedShiftCreate {
    const value = this.form.getRawValue();
    const note = value.note.trim();
    return {
      driverId: value.driverId,
      vehicleId: value.vehicleId,
      startsAt: dakarDateTimeUtc(value.startsAt) ?? value.startsAt,
      endsAt: dakarDateTimeUtc(value.endsAt) ?? value.endsAt,
      ...(note ? { note } : {}),
    };
  }

  /**
   * Champs changés depuis l'ouverture du volet, ou depuis la dernière relecture après un envoi dont
   * l'issue est inconnue (« Seuls les champs présents sont modifiés ») : comparaison de `differs`,
   * note envoyée `null` quand elle est vidée. `null` si rien n'a changé.
   */
  private changes(): PlannedShiftUpdate | null {
    const base = this.base;
    if (!base) {
      return null;
    }
    const value = this.form.getRawValue();
    const changes: PlannedShiftUpdate = {};
    if (differs('driverId', value, base)) {
      changes.driverId = value.driverId;
    }
    if (differs('vehicleId', value, base)) {
      changes.vehicleId = value.vehicleId;
    }
    if (differs('startsAt', value, base)) {
      changes.startsAt = dakarDateTimeUtc(value.startsAt) ?? value.startsAt;
    }
    if (differs('endsAt', value, base)) {
      changes.endsAt = dakarDateTimeUtc(value.endsAt) ?? value.endsAt;
    }
    if (differs('note', value, base)) {
      changes.note = value.note.trim() || null;
    }
    return Object.keys(changes).length > 0 ? changes : null;
  }
}
