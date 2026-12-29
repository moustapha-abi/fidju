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
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, Subscription } from 'rxjs';

import { DriverApi } from '../../api/driver-api.service';
import { DRIVER_SETTINGS_LIMITS, DriverSettings } from '../../api/driver.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { focusErrorAlertIn } from '../../shared/error-focus';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import { BackHome } from '../../shared/back-home';
import { driverSettingValidator, parseDriverSetting } from './driver-settings-format';

/**
 * Rôles du contrat (`x-roles`) : `getDriverSettings` pour FLEET_MANAGER et ADMIN,
 * `updateDriverSettings` pour ADMIN seul.
 */
export const DRIVER_SETTINGS_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];
export const DRIVER_SETTINGS_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

type SettingName = keyof DriverSettings;

/** Champs du formulaire, dans l'ordre du contrat. */
interface FieldSpec {
  readonly name: SettingName;
  readonly id: string;
  readonly min: number;
  readonly labelKey: string;
  readonly helpKey: string;
  readonly currentKey: string;
  readonly valueKey: string;
}

const FIELDS: readonly FieldSpec[] = [
  {
    name: 'licenseExpiryNoticeDays',
    id: 'driver-license-notice',
    min: DRIVER_SETTINGS_LIMITS.licenseExpiryNoticeDaysMin,
    labelKey: 'driverSettings.form.licenseNotice',
    helpKey: 'driverSettings.form.licenseNoticeHelp',
    currentKey: 'driverSettings.current.licenseNotice',
    valueKey: 'driverSettings.current.days',
  },
  {
    name: 'plannedShiftToleranceMinutes',
    id: 'driver-shift-tolerance',
    min: DRIVER_SETTINGS_LIMITS.plannedShiftToleranceMinutesMin,
    labelKey: 'driverSettings.form.shiftTolerance',
    helpKey: 'driverSettings.form.shiftToleranceHelp',
    currentKey: 'driverSettings.current.shiftTolerance',
    valueKey: 'driverSettings.current.minutes',
  },
];

type SettingsState =
  | { readonly kind: 'loading' }
  /** `404 DRIVER_SETTINGS_NOT_SET` : aucune saisie n'a jamais réussi. */
  | { readonly kind: 'notSet' }
  | { readonly kind: 'loaded'; readonly settings: DriverSettings }
  | { readonly kind: 'error'; readonly error: ApiError };

type Notice = 'saved' | 'replayed';

/**
 * « Paramètres des chauffeurs » (L1-DRV-03, L1-DRV-04) : préavis d'expiration du permis et tolérance
 * de prise de service. Lecture pour FLEET_MANAGER et ADMIN (`getDriverSettings`) ; saisie et
 * modification pour ADMIN seul (`updateDriverSettings`). Le contrat ne fixe aucune valeur par défaut :
 * tant que rien n'a été saisi, les champs sont vides. L'effet de l'absence n'est pas décidé
 * (questions 120 et 121 du contrat) : l'écran n'en annonce aucun.
 * Une clé `Idempotency-Key` par saisie : la même pour chaque renvoi du même envoi (coupure,
 * erreur serveur), une nouvelle dès que les valeurs changent ou après un refus.
 */
@Component({
  selector: 'fj-driver-settings',
  imports: [
    BackHome,
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
  ],
  templateUrl: './driver-settings.html',
  // Même gabarit que les « Réglages d'attribution » : sa feuille de style est reprise telle quelle.
  styleUrl: '../dispatch-settings/dispatch-settings.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DriverSettingsPage implements OnInit {
  private readonly api = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly fields = FIELDS;
  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(DRIVER_SETTINGS_ADMIN_ROLES));
  protected readonly canRead = computed(() => this.auth.hasAnyRole(DRIVER_SETTINGS_READ_ROLES));

  protected readonly state = signal<SettingsState>({ kind: 'loading' });
  protected readonly saving = signal(false);
  /** Relecture des réglages alors que la page en affiche déjà (après un rejeu) : pas d'envoi tant qu'elle dure. */
  protected readonly refreshing = signal(false);
  /** Enregistrement impossible : envoi en cours, ou relecture en cours après un rejeu. */
  protected readonly busy = computed(() => this.saving() || this.refreshing());
  protected readonly saveError = signal<ApiError | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Champs sur lesquels le serveur a refusé la valeur (`400`, `errors[].field`). */
  protected readonly refusedFields = signal<ReadonlySet<string>>(new Set());

  protected readonly form = inject(NonNullableFormBuilder).group({
    licenseExpiryNoticeDays: [
      '',
      [driverSettingValidator(DRIVER_SETTINGS_LIMITS.licenseExpiryNoticeDaysMin)],
    ],
    plannedShiftToleranceMinutes: [
      '',
      [driverSettingValidator(DRIVER_SETTINGS_LIMITS.plannedShiftToleranceMinutesMin)],
    ],
  });

  private readonly formValues = toSignal(this.form.valueChanges.pipe(startWith(null)));

  protected readonly current = computed(() => {
    const state = this.state();
    return state.kind === 'loaded' ? state.settings : null;
  });
  protected readonly loadError = computed(() => {
    const state = this.state();
    return state.kind === 'error' ? state.error : null;
  });
  /** Les deux valeurs saisies, quand le formulaire est valide ; sinon `null`. */
  private readonly entered = computed((): DriverSettings | null => {
    this.formValues();
    // Pas `invalid` : pendant l'envoi, le formulaire est désactivé.
    const raw = this.form.getRawValue();
    const [licenseExpiryNoticeDays, plannedShiftToleranceMinutes] = FIELDS.map((field) =>
      parseDriverSetting(raw[field.name], field.min),
    );
    return licenseExpiryNoticeDays === null || plannedShiftToleranceMinutes === null
      ? null
      : { licenseExpiryNoticeDays, plannedShiftToleranceMinutes };
  });
  /** Valeurs valides et différentes de celles en vigueur (ou rien n'a jamais été saisi). */
  protected readonly changed = computed(() => {
    const entered = this.entered();
    if (entered === null) {
      return false;
    }
    const current = this.current();
    return current === null || FIELDS.some((field) => entered[field.name] !== current[field.name]);
  });
  /** Saisie valide mais identique aux réglages en vigueur : on le dit près du bouton. */
  protected readonly unchanged = computed(
    () => this.current() !== null && this.entered() !== null && !this.changed(),
  );

  /** Formulaire incomplet ou invalide : on dit près du bouton pourquoi il est grisé. */
  protected readonly incomplete = computed(() => this.entered() === null);

  protected readonly errorKey = errorMessageKey;

  constructor() {
    this.form.valueChanges.subscribe(() => {
      this.refusedFields.set(new Set());
      this.saveError.set(null);
    });
  }

  ngOnInit(): void {
    // Sans rôle de lecture (la route le refuse déjà), aucun appel.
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
      // Le formulaire reste affiché pendant la relecture : l'envoi est bloqué jusqu'à sa fin.
      this.refreshing.set(true);
    }
    this.request?.unsubscribe();
    this.request = this.api.getDriverSettings().subscribe({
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
        if (error.status === 404 && error.code === 'DRIVER_SETTINGS_NOT_SET') {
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

  /** Envoi des deux valeurs ensemble ; un renvoi après un échec reprend la même clé. */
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
    // Saisie verrouillée pendant l'envoi : une frappe faite entre-temps serait écrasée par la
    // réponse. `emitEvent: false` : ni relecture des valeurs ni effacement d'erreur.
    this.form.disable({ emitEvent: false });
    this.saveError.set(null);
    this.notice.set(null);
    this.refusedFields.set(new Set());
    this.api.updateDriverSettings(body, this.key.for(body)).subscribe({
      next: ({ settings, replayed }) => {
        this.key.reset();
        if (replayed) {
          // La réponse rejouée rend les valeurs de la requête d'origine, pas celles en vigueur :
          // elles ne sont jamais affichées, les réglages sont relus.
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
    // Les messages reçus ne sont jamais affichés tels quels : seuls les champs concernés sont signalés.
    this.refusedFields.set(new Set(error.fieldErrors.map((fieldError) => fieldError.field)));
    this.saveError.set({ ...error, fieldErrors: [] });
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /** Message de l'échec d'enregistrement : `422 IDEMPOTENCY_KEY_REUSED` a son propre texte. */
  protected saveErrorOverride(error: ApiError): string | null {
    return error.code === 'IDEMPOTENCY_KEY_REUSED' ? 'driverSettings.errors.keyReused' : null;
  }

  protected isRefused(name: SettingName): boolean {
    return this.refusedFields().has(name);
  }

  /** Fin de l'envoi (succès ou erreur) : le formulaire redevient modifiable. */
  private unlock(): void {
    this.form.enable({ emitEvent: false });
    this.saving.set(false);
  }

  private fill(settings: DriverSettings): void {
    this.form.setValue({
      licenseExpiryNoticeDays: String(settings.licenseExpiryNoticeDays),
      plannedShiftToleranceMinutes: String(settings.plannedShiftToleranceMinutes),
    });
    this.settled();
  }

  private clearForm(): void {
    this.form.reset();
    this.settled();
    this.notice.set(null);
  }

  private settled(): void {
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.refusedFields.set(new Set());
    this.saveError.set(null);
  }

  private focusFirstInvalid(): void {
    const first = FIELDS.find((field) => this.form.controls[field.name].invalid);
    if (first) {
      this.host.nativeElement.querySelector<HTMLElement>(`#${first.id}`)?.focus();
    }
  }
}
