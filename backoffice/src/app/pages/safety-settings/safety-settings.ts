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
import { FormControl, NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, Subscription } from 'rxjs';

import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../api/problem';
import { SAFETY_PHONE_LIMITS, SafetyApi, SafetySettings } from '../../api/safety-api.service';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { BackHome } from '../../shared/back-home';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { focusErrorAlertIn } from '../../shared/error-focus';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import { formatPhoneNumber, phoneDigits, SENEGAL_PREFIX } from '../../shared/phone';
import {
  duplicateIndexes,
  escalationPhoneValidator,
  parseEscalationPhone,
  parseTimeout,
  timeoutValidator,
} from './safety-settings-format';

/**
 * Rôles de cet écran : `updateSafetySettings` est réservé à ADMIN (`x-roles`), qui seul voit le
 * formulaire. `getSafetySettings` est aussi ouvert à OPERATOR par le contrat : l'opérateur lit les
 * paramètres et les numéros d'astreinte en clair, en lecture seule (décision du product owner
 * titulaire, issue #291, 27 novembre 2026).
 */
export const SAFETY_SETTINGS_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];
export const SAFETY_SETTINGS_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'ADMIN'];

type SettingsState =
  | { readonly kind: 'loading' }
  /** `404 SAFETY_SETTINGS_NOT_SET` : aucune saisie n'a jamais réussi. */
  | { readonly kind: 'notSet' }
  | { readonly kind: 'loaded'; readonly settings: SafetySettings }
  | { readonly kind: 'error'; readonly error: ApiError };

type Notice = 'saved' | 'replayed';

/**
 * « Paramètres d'escalade des alertes » (L1-SAF-01, partie 3b) : délai sans accusé de réception
 * et numéros destinataires du SMS d'escalade. Consultation pour OPERATOR et ADMIN
 * (`getSafetySettings`), saisie réservée à ADMIN (`updateSafetySettings`). Le contrat ne fixe aucune valeur par défaut :
 * tant que rien n'a été saisi, les champs sont vides et aucun SMS d'escalade n'est envoyé.
 * Les numéros ne sont jamais écrits dans la console ni dans un message d'erreur.
 * Une clé `Idempotency-Key` par saisie : la même pour chaque renvoi du même envoi, une nouvelle
 * dès que les valeurs changent ou après un refus.
 */
@Component({
  selector: 'fj-safety-settings',
  imports: [
    BackHome,
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
  ],
  templateUrl: './safety-settings.html',
  styleUrl: './safety-settings.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SafetySettingsPage implements OnInit {
  private readonly api = inject(SafetyApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly prefix = SENEGAL_PREFIX;
  /** `+221 77 000 00 01` avec des espaces insécables : le numéro ne se coupe pas en fin de ligne. */
  protected readonly phone = (value: string): string =>
    formatPhoneNumber(value).replaceAll(' ', '\u00a0');
  protected readonly maxPhones = SAFETY_PHONE_LIMITS.max;
  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(SAFETY_SETTINGS_ADMIN_ROLES));
  protected readonly canRead = computed(() => this.auth.hasAnyRole(SAFETY_SETTINGS_READ_ROLES));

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
    acknowledgementTimeoutSeconds: ['', [timeoutValidator]],
    escalationPhoneNumbers: this.fb.array([this.newPhone()]),
  });
  protected readonly timeout = this.form.controls.acknowledgementTimeoutSeconds;
  protected readonly phones = this.form.controls.escalationPhoneNumbers;

  private readonly formValues = toSignal(this.form.valueChanges.pipe(startWith(null)));

  protected readonly current = computed(() => {
    const state = this.state();
    return state.kind === 'loaded' ? state.settings : null;
  });
  protected readonly loadError = computed(() => {
    const state = this.state();
    return state.kind === 'error' ? state.error : null;
  });

  /** Lignes dont le numéro figure déjà plus haut : refusé par le contrat (`uniqueItems`). */
  protected readonly duplicates = computed(() => {
    this.formValues();
    return duplicateIndexes(this.phones.getRawValue());
  });

  /** Délai et numéros saisis, quand tout est valide et sans doublon ; sinon `null`. */
  private readonly entered = computed((): SafetySettings | null => {
    this.formValues();
    if (this.form.invalid || this.duplicates().size > 0) {
      return null;
    }
    const acknowledgementTimeoutSeconds = parseTimeout(this.timeout.value);
    const escalationPhoneNumbers = this.phones.getRawValue().map(parseEscalationPhone);
    if (acknowledgementTimeoutSeconds === null || escalationPhoneNumbers.some((p) => p === null)) {
      return null;
    }
    return {
      acknowledgementTimeoutSeconds,
      escalationPhoneNumbers: escalationPhoneNumbers as string[],
    };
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
      entered.acknowledgementTimeoutSeconds !== current.acknowledgementTimeoutSeconds ||
      entered.escalationPhoneNumbers.length !== current.escalationPhoneNumbers.length ||
      entered.escalationPhoneNumbers.some(
        (phone, index) => phone !== current.escalationPhoneNumbers[index],
      )
    );
  });
  protected readonly unchanged = computed(
    () => this.current() !== null && this.entered() !== null && !this.changed(),
  );
  protected readonly incomplete = computed(() => this.entered() === null);
  protected readonly canAddPhone = computed(() => {
    this.formValues();
    return this.phones.length < this.maxPhones;
  });
  protected readonly canRemovePhone = computed(() => {
    this.formValues();
    return this.phones.length > SAFETY_PHONE_LIMITS.min;
  });
  protected readonly phoneRefused = computed(() =>
    [...this.refusedFields()].some((field) => field.startsWith('escalationPhoneNumbers')),
  );

  protected readonly errorKey = errorMessageKey;

  constructor() {
    this.form.valueChanges.subscribe(() => {
      this.refusedFields.set(new Set());
      this.saveError.set(null);
    });
  }

  ngOnInit(): void {
    // Lecture pour OPERATOR et ADMIN : sans l'un de ces rôles (la route le refuse déjà), aucun appel.
    if (this.canRead()) {
      this.load();
    }
  }

  protected load(): void {
    if (this.state().kind !== 'loaded') {
      this.state.set({ kind: 'loading' });
      this.refreshing.set(false);
    } else {
      this.refreshing.set(true);
    }
    this.request?.unsubscribe();
    this.request = this.api.getSafetySettings().subscribe({
      next: (settings) => {
        this.refreshing.set(false);
        this.state.set({ kind: 'loaded', settings });
        // Minimisation : le formulaire (numéros préremplis) n'existe que pour l'administrateur.
        if (this.isAdmin()) {
          this.fill(settings);
        }
      },
      error: (failure: unknown) => {
        this.refreshing.set(false);
        const error = toApiError(failure);
        if (isAccessDenied(error)) {
          // Session close ou rôle retiré : plus aucun numéro ne reste affiché ni saisi.
          this.clearForm();
        }
        if (error.status === 404 && error.code === 'SAFETY_SETTINGS_NOT_SET') {
          this.state.set({ kind: 'notSet' });
        } else {
          this.state.set({ kind: 'error', error });
        }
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

  protected addPhone(): void {
    if (!this.canAddPhone()) {
      return;
    }
    this.phones.push(this.newPhone());
    afterNextRender(() => this.focusPhone(this.phones.length - 1), { injector: this.injector });
  }

  protected removePhone(index: number): void {
    if (!this.canRemovePhone()) {
      return;
    }
    this.phones.removeAt(index);
    afterNextRender(() => this.focusPhone(Math.min(index, this.phones.length - 1)), {
      injector: this.injector,
    });
  }

  /** Envoi du délai et des numéros ensemble ; un renvoi après un échec reprend la même clé. */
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
    this.saveError.set(null);
    this.notice.set(null);
    this.refusedFields.set(new Set());
    this.api.updateSafetySettings(body, this.key.for(body)).subscribe({
      next: ({ settings, replayed }) => {
        this.key.reset();
        this.saving.set(false);
        if (replayed) {
          // La réponse rejouée rend les valeurs de la requête d'origine, pas celles en vigueur :
          // elles ne sont jamais affichées, les paramètres sont relus.
          this.notice.set('replayed');
          this.load();
          return;
        }
        this.state.set({ kind: 'loaded', settings });
        this.fill(settings);
        this.notice.set('saved');
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    if (isAccessDenied(error)) {
      // Session close ou rôle retiré : plus aucun numéro ne reste affiché ni saisi.
      this.clearForm();
      this.state.set({ kind: 'error', error });
      return;
    }
    // Les messages reçus ne sont jamais affichés tels quels : un numéro pourrait s'y trouver.
    // Seuls les champs concernés sont signalés.
    this.refusedFields.set(new Set(error.fieldErrors.map((fieldError) => fieldError.field)));
    this.saveError.set({ ...error, fieldErrors: [] });
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /** `422 IDEMPOTENCY_KEY_REUSED` a son propre texte. */
  protected saveErrorOverride(error: ApiError): string | null {
    return error.code === 'IDEMPOTENCY_KEY_REUSED' ? 'safetySettings.errors.keyReused' : null;
  }

  protected isTimeoutRefused(): boolean {
    return this.refusedFields().has('acknowledgementTimeoutSeconds');
  }

  protected isDuplicate(index: number): boolean {
    return this.duplicates().has(index);
  }

  private newPhone(value = ''): FormControl<string> {
    return this.fb.control(value, [escalationPhoneValidator]);
  }

  private fill(settings: SafetySettings): void {
    this.phones.clear({ emitEvent: false });
    for (const phone of settings.escalationPhoneNumbers) {
      this.phones.push(this.newPhone(phoneDigits(phone)), { emitEvent: false });
    }
    this.form.patchValue(
      { acknowledgementTimeoutSeconds: String(settings.acknowledgementTimeoutSeconds) },
      { emitEvent: false },
    );
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.form.updateValueAndValidity();
    this.refusedFields.set(new Set());
    this.saveError.set(null);
  }

  private clearForm(): void {
    this.phones.clear({ emitEvent: false });
    this.phones.push(this.newPhone(), { emitEvent: false });
    this.form.patchValue({ acknowledgementTimeoutSeconds: '' }, { emitEvent: false });
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.form.updateValueAndValidity();
    this.refusedFields.set(new Set());
    this.saveError.set(null);
    this.notice.set(null);
  }

  private focusPhone(index: number): void {
    this.host.nativeElement.querySelector<HTMLElement>(`#safety-phone-${index}`)?.focus();
  }

  private focusFirstInvalid(): void {
    if (this.timeout.invalid) {
      this.host.nativeElement.querySelector<HTMLElement>('#safety-timeout')?.focus();
      return;
    }
    const index = this.phones.controls.findIndex(
      (control, i) => control.invalid || this.duplicates().has(i),
    );
    if (index >= 0) {
      this.focusPhone(index);
    }
  }
}
