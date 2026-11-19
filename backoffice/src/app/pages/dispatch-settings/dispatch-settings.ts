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

import { DispatchApi, DispatchSettings } from '../../api/dispatch-api.service';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { focusErrorAlertIn } from '../../shared/error-focus';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import { dispatchSettingValidator, parseDispatchSetting } from './dispatch-settings-format';
import { BackHome } from '../../shared/back-home';

/** Rôle du contrat (`x-roles`) de `updateDispatchSettings` : lecture ouverte à OPERATOR et ADMIN. */
export const DISPATCH_SETTINGS_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];

type SettingName = keyof DispatchSettings;

/** Champs du formulaire, dans l'ordre du contrat. */
interface FieldSpec {
  readonly name: SettingName;
  readonly id: string;
  readonly labelKey: string;
  readonly helpKey: string;
  readonly currentKey: string;
  readonly valueKey: string;
}

const FIELDS: readonly FieldSpec[] = [
  {
    name: 'searchRadiusMeters',
    id: 'dispatch-search-radius',
    labelKey: 'dispatchSettings.form.searchRadius',
    helpKey: 'dispatchSettings.form.searchRadiusHelp',
    currentKey: 'dispatchSettings.current.searchRadius',
    valueKey: 'dispatchSettings.current.meters',
  },
  {
    name: 'offerTimeoutSeconds',
    id: 'dispatch-offer-timeout',
    labelKey: 'dispatchSettings.form.offerTimeout',
    helpKey: 'dispatchSettings.form.offerTimeoutHelp',
    currentKey: 'dispatchSettings.current.offerTimeout',
    valueKey: 'dispatchSettings.current.seconds',
  },
  {
    name: 'maxAttempts',
    id: 'dispatch-max-attempts',
    labelKey: 'dispatchSettings.form.maxAttempts',
    helpKey: 'dispatchSettings.form.maxAttemptsHelp',
    currentKey: 'dispatchSettings.current.maxAttempts',
    valueKey: 'dispatchSettings.current.attempts',
  },
];

type SettingsState =
  | { readonly kind: 'loading' }
  /** `404 DISPATCH_SETTINGS_NOT_SET` : aucune saisie n'a jamais réussi. */
  | { readonly kind: 'notSet' }
  | { readonly kind: 'loaded'; readonly settings: DispatchSettings }
  | { readonly kind: 'error'; readonly error: ApiError };

type Notice = 'saved' | 'replayed';

/**
 * « Réglages d'attribution » (L1-DSP-01, partie 3) : rayon de recherche, délai de réponse et
 * nombre de tentatives de l'attribution automatique. Lecture pour OPERATOR et ADMIN
 * (`getDispatchSettings`) ; saisie et modification pour ADMIN seul (`updateDispatchSettings`).
 * Le contrat ne fixe aucune valeur par défaut : tant que rien n'a été saisi, les champs sont vides.
 * Une clé `Idempotency-Key` par saisie : la même pour chaque renvoi du même envoi (coupure,
 * erreur serveur), une nouvelle dès que les valeurs changent ou après un refus.
 */
@Component({
  selector: 'fj-dispatch-settings',
  imports: [
    BackHome,
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
  ],
  templateUrl: './dispatch-settings.html',
  styleUrl: './dispatch-settings.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DispatchSettingsPage implements OnInit {
  private readonly api = inject(DispatchApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly fields = FIELDS;
  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(DISPATCH_SETTINGS_ADMIN_ROLES));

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
    searchRadiusMeters: ['', [dispatchSettingValidator]],
    offerTimeoutSeconds: ['', [dispatchSettingValidator]],
    maxAttempts: ['', [dispatchSettingValidator]],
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
  /** Les trois valeurs saisies, quand le formulaire est valide ; sinon `null`. */
  private readonly entered = computed(() => {
    this.formValues();
    if (this.form.invalid) {
      return null;
    }
    const raw = this.form.getRawValue();
    const searchRadiusMeters = parseDispatchSetting(raw.searchRadiusMeters);
    const offerTimeoutSeconds = parseDispatchSetting(raw.offerTimeoutSeconds);
    const maxAttempts = parseDispatchSetting(raw.maxAttempts);
    return searchRadiusMeters === null || offerTimeoutSeconds === null || maxAttempts === null
      ? null
      : ({ searchRadiusMeters, offerTimeoutSeconds, maxAttempts } satisfies DispatchSettings);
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
    this.load();
  }

  protected load(): void {
    if (this.state().kind !== 'loaded') {
      this.state.set({ kind: 'loading' });
      this.refreshing.set(false);
    } else {
      // Le formulaire reste affiché pendant la relecture : l'envoi est bloqué jusqu'à sa fin.
      this.refreshing.set(true);
    }
    this.request?.unsubscribe();
    this.request = this.api.getDispatchSettings().subscribe({
      next: (settings) => {
        this.refreshing.set(false);
        this.state.set({ kind: 'loaded', settings });
        this.fill(settings);
      },
      error: (failure: unknown) => {
        this.refreshing.set(false);
        const error = toApiError(failure);
        if (error.status === 404 && error.code === 'DISPATCH_SETTINGS_NOT_SET') {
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

  /** Envoi des trois valeurs ensemble ; un renvoi après un échec reprend la même clé. */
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
    this.api.updateDispatchSettings(body, this.key.for(body)).subscribe({
      next: ({ settings, replayed }) => {
        this.key.reset();
        this.saving.set(false);
        if (replayed) {
          // La réponse rejouée rend les valeurs de la requête d'origine, pas celles en vigueur :
          // elles ne sont jamais affichées, les réglages sont relus.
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
    // Les messages reçus ne sont jamais affichés tels quels : seuls les champs concernés sont signalés.
    this.refusedFields.set(new Set(error.fieldErrors.map((fieldError) => fieldError.field)));
    this.saveError.set({ ...error, fieldErrors: [] });
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /** Message de l'échec d'enregistrement : `422 IDEMPOTENCY_KEY_REUSED` a son propre texte. */
  protected saveErrorOverride(error: ApiError): string | null {
    return error.code === 'IDEMPOTENCY_KEY_REUSED' ? 'dispatchSettings.errors.keyReused' : null;
  }

  protected isRefused(name: SettingName): boolean {
    return this.refusedFields().has(name);
  }

  private fill(settings: DispatchSettings): void {
    this.form.setValue({
      searchRadiusMeters: String(settings.searchRadiusMeters),
      offerTimeoutSeconds: String(settings.offerTimeoutSeconds),
      maxAttempts: String(settings.maxAttempts),
    });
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
