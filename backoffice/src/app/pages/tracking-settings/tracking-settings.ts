import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import {
  FormArray,
  FormControl,
  FormGroup,
  NonNullableFormBuilder,
  ReactiveFormsModule,
} from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, Subscription } from 'rxjs';

import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../api/problem';
import { TrackingApi } from '../../api/tracking-api.service';
import {
  DAYS_OF_WEEK,
  DayOfWeek,
  OPERATING_TIME_ZONE,
  TrackingSettings,
} from '../../api/tracking-settings.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { BackHome } from '../../shared/back-home';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { focusErrorAlertIn } from '../../shared/error-focus';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import {
  canonicalSettings,
  daysValidator,
  isValidTrackingSettings,
  localTimeValidator,
  parseLocalTime,
  parsePositiveInteger,
  positiveIntegerValidator,
  sortedDays,
} from './tracking-settings-format';

/**
 * Rôles de cet écran : `updateTrackingSettings` est réservé à ADMIN (`x-roles`), qui seul voit le
 * formulaire. `getTrackingSettings` est ouvert à FLEET_MANAGER et ADMIN : le gestionnaire de flotte
 * lit les paramètres en lecture seule.
 */
export const TRACKING_SETTINGS_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];
export const TRACKING_SETTINGS_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/** Champs entiers du formulaire, dans l'ordre de l'écran. */
export type NumberFieldName =
  | 'idleSeconds'
  | 'onRideSeconds'
  | 'offDutySeconds'
  | 'silentTabletThresholdSeconds'
  | 'maxBatchSize'
  | 'offDutyMovementThresholdMeters';

export interface NumberField {
  readonly name: NumberFieldName;
  /** Chemin du champ dans le contrat (`errors[].field` d'un `400`). */
  readonly path: string;
  /** Clé de traduction sous `trackingSettings.fields.` (libellé, aide et unité). */
  readonly key: string;
  /** Obligatoire mais sans effet pendant le pilote (collecte hors service suspendue). */
  readonly noEffect: boolean;
}

export const CADENCE_FIELDS: readonly NumberField[] = [
  { name: 'idleSeconds', path: 'reportingIntervals.idleSeconds', key: 'idle', noEffect: false },
  {
    name: 'onRideSeconds',
    path: 'reportingIntervals.onRideSeconds',
    key: 'onRide',
    noEffect: false,
  },
  {
    name: 'offDutySeconds',
    path: 'reportingIntervals.offDutySeconds',
    key: 'offDuty',
    noEffect: true,
  },
];

export const THRESHOLD_FIELDS: readonly NumberField[] = [
  {
    name: 'silentTabletThresholdSeconds',
    path: 'silentTabletThresholdSeconds',
    key: 'silent',
    noEffect: false,
  },
  { name: 'maxBatchSize', path: 'maxBatchSize', key: 'batch', noEffect: false },
  {
    name: 'offDutyMovementThresholdMeters',
    path: 'offDutyMovementThresholdMeters',
    key: 'movement',
    noEffect: true,
  },
];

type SettingsState =
  | { readonly kind: 'loading' }
  /** `404 TRACKING_SETTINGS_NOT_SET` : aucune saisie n'a jamais réussi. */
  | { readonly kind: 'notSet' }
  | { readonly kind: 'loaded'; readonly settings: TrackingSettings }
  | { readonly kind: 'error'; readonly error: ApiError };

type Notice = 'saved' | 'replayed';

type SlotGroup = FormGroup<{
  days: FormControl<DayOfWeek[]>;
  opensAt: FormControl<string>;
  closesAt: FormControl<string>;
}>;

/**
 * « Paramètres de suivi » (L1-TRK-01) : cadences d'envoi des positions, heures d'ouverture, seuil
 * de déplacement hors service, délai de la tablette silencieuse et taille maximale d'un lot.
 * Consultation pour FLEET_MANAGER et ADMIN (`getTrackingSettings`), saisie réservée à ADMIN
 * (`updateTrackingSettings`). Le contrat ne fixe aucune valeur par défaut, aucune borne haute ni
 * aucun ordre entre les cadences : tant que rien n'a été saisi, les champs sont vides et l'écran
 * n'en suggère aucune. Les cinq valeurs partent toujours ensemble. Une clé `Idempotency-Key` par
 * saisie : la même pour chaque renvoi du même envoi, une nouvelle dès que les valeurs changent ou
 * après un refus.
 */
@Component({
  selector: 'fj-tracking-settings',
  imports: [
    BackHome,
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
  ],
  templateUrl: './tracking-settings.html',
  styleUrl: './tracking-settings.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TrackingSettingsPage implements OnInit {
  private readonly api = inject(TrackingApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly cadenceFields = CADENCE_FIELDS;
  protected readonly thresholdFields = THRESHOLD_FIELDS;
  protected readonly days = DAYS_OF_WEEK;
  protected readonly timeZone = OPERATING_TIME_ZONE;
  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(TRACKING_SETTINGS_ADMIN_ROLES));
  protected readonly canRead = computed(() => this.auth.hasAnyRole(TRACKING_SETTINGS_READ_ROLES));

  protected readonly state = signal<SettingsState>({ kind: 'loading' });
  protected readonly saving = signal(false);
  /** Relecture alors que la page affiche déjà des valeurs (après un rejeu) : pas d'envoi tant qu'elle dure. */
  protected readonly refreshing = signal(false);
  protected readonly busy = computed(() => this.saving() || this.refreshing());
  protected readonly saveError = signal<ApiError | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Champs sur lesquels le serveur a refusé la valeur (`400`, `errors[].field`). */
  protected readonly refusedFields = signal<ReadonlySet<string>>(new Set());

  protected readonly form = this.fb.group({
    idleSeconds: ['', [positiveIntegerValidator]],
    onRideSeconds: ['', [positiveIntegerValidator]],
    offDutySeconds: ['', [positiveIntegerValidator]],
    silentTabletThresholdSeconds: ['', [positiveIntegerValidator]],
    maxBatchSize: ['', [positiveIntegerValidator]],
    offDutyMovementThresholdMeters: ['', [positiveIntegerValidator]],
    slots: this.fb.array<SlotGroup>([this.newSlot()]),
  });
  protected readonly slots: FormArray<SlotGroup> = this.form.controls.slots;

  private readonly formValues = toSignal(this.form.valueChanges.pipe(startWith(null)));

  protected readonly current = computed(() => {
    const state = this.state();
    return state.kind === 'loaded' ? state.settings : null;
  });
  protected readonly loadError = computed(() => {
    const state = this.state();
    return state.kind === 'error' ? state.error : null;
  });

  /** Valeurs saisies, quand tout est valide ; sinon `null`. */
  private readonly entered = computed((): TrackingSettings | null => {
    this.formValues();
    if (this.form.invalid) {
      return null;
    }
    const raw = this.form.getRawValue();
    const idleSeconds = parsePositiveInteger(raw.idleSeconds);
    const onRideSeconds = parsePositiveInteger(raw.onRideSeconds);
    const offDutySeconds = parsePositiveInteger(raw.offDutySeconds);
    const silentTabletThresholdSeconds = parsePositiveInteger(raw.silentTabletThresholdSeconds);
    const maxBatchSize = parsePositiveInteger(raw.maxBatchSize);
    const offDutyMovementThresholdMeters = parsePositiveInteger(raw.offDutyMovementThresholdMeters);
    const slots = raw.slots.map((slot) => ({
      daysOfWeek: sortedDays(slot.days),
      opensAt: parseLocalTime(slot.opensAt),
      closesAt: parseLocalTime(slot.closesAt),
    }));
    if (
      idleSeconds === null ||
      onRideSeconds === null ||
      offDutySeconds === null ||
      silentTabletThresholdSeconds === null ||
      maxBatchSize === null ||
      offDutyMovementThresholdMeters === null ||
      slots.some((slot) => slot.opensAt === null || slot.closesAt === null)
    ) {
      return null;
    }
    const settings: TrackingSettings = {
      reportingIntervals: { idleSeconds, onRideSeconds, offDutySeconds },
      operatingHours: {
        timeZone: OPERATING_TIME_ZONE,
        slots: slots.map((slot) => ({
          daysOfWeek: slot.daysOfWeek,
          opensAt: slot.opensAt as string,
          closesAt: slot.closesAt as string,
        })),
      },
      offDutyMovementThresholdMeters,
      silentTabletThresholdSeconds,
      maxBatchSize,
    };
    return isValidTrackingSettings(settings) ? settings : null;
  });

  /** Valeurs valides et différentes de celles en vigueur (ou rien n'a jamais été saisi). */
  protected readonly changed = computed(() => {
    const entered = this.entered();
    if (entered === null) {
      return false;
    }
    const current = this.current();
    return (
      current === null ||
      JSON.stringify(canonicalSettings(entered)) !== JSON.stringify(canonicalSettings(current))
    );
  });
  protected readonly unchanged = computed(
    () => this.current() !== null && this.entered() !== null && !this.changed(),
  );
  protected readonly incomplete = computed(() => this.entered() === null);
  protected readonly canRemoveSlot = computed(() => {
    this.formValues();
    return this.slots.length > 1;
  });
  protected readonly slotsRefused = computed(() =>
    [...this.refusedFields()].some((field) => field.startsWith('operatingHours')),
  );
  protected readonly fieldLabels: Record<string, string> = {
    'reportingIntervals.idleSeconds': 'trackingSettings.fields.idle.label',
    'reportingIntervals.onRideSeconds': 'trackingSettings.fields.onRide.label',
    'reportingIntervals.offDutySeconds': 'trackingSettings.fields.offDuty.label',
    offDutyMovementThresholdMeters: 'trackingSettings.fields.movement.label',
    silentTabletThresholdSeconds: 'trackingSettings.fields.silent.label',
    maxBatchSize: 'trackingSettings.fields.batch.label',
    operatingHours: 'trackingSettings.hours.title',
  };

  protected readonly errorKey = errorMessageKey;

  constructor() {
    this.form.valueChanges.subscribe(() => {
      this.refusedFields.set(new Set());
      this.saveError.set(null);
    });
  }

  ngOnInit(): void {
    // Lecture pour FLEET_MANAGER et ADMIN : sans l'un de ces rôles (la route le refuse déjà), aucun appel.
    if (this.canRead()) {
      this.load();
    }
  }

  /** `onSettled` : appelé à la fin de la lecture, succès comme erreur (déverrouillage après un rejeu). */
  protected load(onSettled?: () => void): void {
    if (this.state().kind !== 'loaded') {
      this.state.set({ kind: 'loading' });
      this.refreshing.set(false);
    } else {
      this.refreshing.set(true);
    }
    this.request?.unsubscribe();
    this.request = this.api.getTrackingSettings().subscribe({
      next: (settings) => {
        this.refreshing.set(false);
        this.state.set({ kind: 'loaded', settings });
        if (this.isAdmin()) {
          this.fill(settings);
        }
        onSettled?.();
      },
      error: (failure: unknown) => {
        this.refreshing.set(false);
        const error = toApiError(failure);
        if (isAccessDenied(error)) {
          this.clearForm();
        }
        if (error.status === 404 && error.code === 'TRACKING_SETTINGS_NOT_SET') {
          this.state.set({ kind: 'notSet' });
        } else {
          this.state.set({ kind: 'error', error });
        }
        onSettled?.();
      },
    });
  }

  protected retry(): void {
    this.notice.set(null);
    this.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected addSlot(): void {
    if (this.saving()) {
      return;
    }
    this.slots.push(this.newSlot());
    afterNextRender(() => this.focusSlot(this.slots.length - 1), { injector: this.injector });
  }

  protected removeSlot(index: number): void {
    if (this.saving() || !this.canRemoveSlot()) {
      return;
    }
    this.slots.removeAt(index);
    afterNextRender(() => this.focusSlot(Math.min(index, this.slots.length - 1)), {
      injector: this.injector,
    });
  }

  protected hasDay(slot: SlotGroup, day: DayOfWeek): boolean {
    return slot.controls.days.value.includes(day);
  }

  protected toggleDay(slot: SlotGroup, day: DayOfWeek, checked: boolean): void {
    if (this.saving()) {
      return;
    }
    const days = slot.controls.days;
    const without = days.value.filter((item) => item !== day);
    days.setValue(checked ? sortedDays([...without, day]) : without);
    days.markAsTouched();
    days.markAsDirty();
  }

  protected control(name: NumberFieldName): FormControl<string> {
    return this.form.controls[name];
  }

  protected isRefused(path: string): boolean {
    return this.refusedFields().has(path);
  }

  /** Les cinq valeurs partent ensemble ; un renvoi après un échec reprend la même clé. */
  protected save(): void {
    if (this.busy() || !this.isAdmin()) {
      return;
    }
    const body = this.entered();
    if (body === null) {
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    if (!this.changed()) {
      return;
    }
    this.saving.set(true);
    // Tout le formulaire est verrouillé pendant l'envoi : une saisie faite entre-temps serait
    // écrasée par la réponse. `emitEvent: false` : ni relecture des valeurs ni effacement d'erreur.
    this.form.disable({ emitEvent: false });
    this.saveError.set(null);
    this.notice.set(null);
    this.refusedFields.set(new Set());
    this.api.updateTrackingSettings(body, this.key.for(body)).subscribe({
      next: ({ settings, replayed }) => {
        this.key.reset();
        if (replayed) {
          // La réponse rejouée rend les valeurs de la requête d'origine, pas celles en vigueur :
          // elles ne sont jamais affichées, les paramètres sont relus. Le formulaire reste verrouillé
          // (`saving` vrai) jusqu'à la fin de la relecture, sinon `fill` effacerait une saisie faite entre-temps.
          this.notice.set('replayed');
          this.load(() => this.unlock());
          return;
        }
        this.unlock();
        this.state.set({ kind: 'loaded', settings });
        this.fill(settings);
        this.notice.set('saved');
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.unlock();
    if (isAccessDenied(error)) {
      this.clearForm();
      this.state.set({ kind: 'error', error });
      return;
    }
    this.refusedFields.set(new Set(error.fieldErrors.map((fieldError) => fieldError.field)));
    this.saveError.set(error);
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /** `422 IDEMPOTENCY_KEY_REUSED` a son propre texte. */
  protected saveErrorOverride(error: ApiError): string | null {
    return error.code === 'IDEMPOTENCY_KEY_REUSED' ? 'trackingSettings.errors.keyReused' : null;
  }

  private newSlot(days: DayOfWeek[] = [], opensAt = '', closesAt = ''): SlotGroup {
    return this.fb.group({
      days: this.fb.control<DayOfWeek[]>(days, [daysValidator]),
      opensAt: [opensAt, [localTimeValidator]],
      closesAt: [closesAt, [localTimeValidator]],
    });
  }

  /** Fin de l'envoi (succès ou erreur) : le formulaire redevient modifiable avant toute mise à jour des valeurs. */
  private unlock(): void {
    this.form.enable({ emitEvent: false });
    this.saving.set(false);
  }

  private fill(settings: TrackingSettings): void {
    this.slots.clear({ emitEvent: false });
    for (const slot of settings.operatingHours.slots) {
      this.slots.push(this.newSlot(sortedDays(slot.daysOfWeek), slot.opensAt, slot.closesAt), {
        emitEvent: false,
      });
    }
    this.form.patchValue(
      {
        idleSeconds: String(settings.reportingIntervals.idleSeconds),
        onRideSeconds: String(settings.reportingIntervals.onRideSeconds),
        offDutySeconds: String(settings.reportingIntervals.offDutySeconds),
        silentTabletThresholdSeconds: String(settings.silentTabletThresholdSeconds),
        maxBatchSize: String(settings.maxBatchSize),
        offDutyMovementThresholdMeters: String(settings.offDutyMovementThresholdMeters),
      },
      { emitEvent: false },
    );
    this.settled();
  }

  private clearForm(): void {
    this.slots.clear({ emitEvent: false });
    this.slots.push(this.newSlot(), { emitEvent: false });
    this.form.patchValue(
      {
        idleSeconds: '',
        onRideSeconds: '',
        offDutySeconds: '',
        silentTabletThresholdSeconds: '',
        maxBatchSize: '',
        offDutyMovementThresholdMeters: '',
      },
      { emitEvent: false },
    );
    this.settled();
    this.notice.set(null);
  }

  private settled(): void {
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.form.updateValueAndValidity();
    this.refusedFields.set(new Set());
    this.saveError.set(null);
  }

  private focusSlot(index: number): void {
    this.host.nativeElement.querySelector<HTMLElement>(`#tracking-slot-${index}-day-0`)?.focus();
  }

  private focusFirstInvalid(): void {
    const names: readonly NumberFieldName[] = [...CADENCE_FIELDS, ...THRESHOLD_FIELDS].map(
      (field) => field.name,
    );
    const invalidNumber = names.find((name) => this.form.controls[name].invalid);
    const invalidSlot = this.slots.controls.findIndex((slot) => slot.invalid);
    // Dans l'ordre de l'écran : cadences, créneaux, puis seuils.
    const order = [...CADENCE_FIELDS, ...THRESHOLD_FIELDS].findIndex(
      (field) => field.name === invalidNumber,
    );
    const slotFirst = invalidSlot >= 0 && (order < 0 || order >= CADENCE_FIELDS.length);
    if (invalidNumber !== undefined && !slotFirst) {
      this.host.nativeElement.querySelector<HTMLElement>(`#tracking-${invalidNumber}`)?.focus();
      return;
    }
    if (invalidSlot >= 0) {
      const slot = this.slots.controls[invalidSlot];
      const target = slot.controls.days.invalid
        ? `#tracking-slot-${invalidSlot}-day-0`
        : slot.controls.opensAt.invalid
          ? `#tracking-slot-${invalidSlot}-opens`
          : `#tracking-slot-${invalidSlot}-closes`;
      this.host.nativeElement.querySelector<HTMLElement>(target)?.focus();
    }
  }
}
