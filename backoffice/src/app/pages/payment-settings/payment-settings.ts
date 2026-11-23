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
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, Subscription } from 'rxjs';

import { IdempotencyKey } from '../../api/idempotency';
import { PaymentApi } from '../../api/payment-api.service';
import {
  PAYMENT_SETTINGS_LIMITS,
  PaymentSettings,
  PaymentSettingsUpdate,
} from '../../api/payment.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { BackHome } from '../../shared/back-home';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { focusErrorAlertIn } from '../../shared/error-focus';
import { FieldMessage } from '../../shared/field-message';
import { IntegerPipe } from '../../shared/format.pipes';
import {
  listingDaysValidator,
  parseBounded,
  PUBLISHED_UNPAID_LISTING_DAYS,
  timeoutValidator,
} from './payment-settings-format';

/** Rôle du contrat (`x-roles`) de `updatePaymentSettings` : lecture ouverte aux quatre rôles. */
export const PAYMENT_SETTINGS_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];

type SettingsState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly settings: PaymentSettings }
  | { readonly kind: 'error'; readonly error: ApiError };

type Notice = 'saved' | 'replayed';
type Step = 'edit' | 'confirm';

/**
 * « Paramètres de paiement » (L1-PAY-02) : délai d'attente du paiement mobile (ADR 0009) et durée
 * de séjour d'une course impayée dans « Courses non payées » (ADR 0061, décision 9). Lecture pour
 * OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN (`getPaymentSettings`) ; modification pour ADMIN seul
 * (`updatePaymentSettings`).
 *
 * Le délai à `null` veut dire « non saisi » : aucune valeur n'est proposée ni préremplie. Le délai
 * est obligatoire à chaque envoi. Toute durée de séjour différente de celle de la politique de
 * confidentialité publiée demande une confirmation explicite avant l'envoi. Une clé
 * `Idempotency-Key` par saisie : la même pour chaque renvoi du même envoi, une nouvelle dès que
 * les valeurs changent ou après un refus.
 */
@Component({
  selector: 'fj-payment-settings',
  imports: [
    BackHome,
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
  ],
  templateUrl: './payment-settings.html',
  styleUrl: './payment-settings.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PaymentSettingsPage implements OnInit {
  private readonly api = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;
  private readonly confirmHeading = viewChild<ElementRef<HTMLElement>>('confirmHeading');

  protected readonly limits = PAYMENT_SETTINGS_LIMITS;
  protected readonly publishedDays = PUBLISHED_UNPAID_LISTING_DAYS;
  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(PAYMENT_SETTINGS_ADMIN_ROLES));

  protected readonly state = signal<SettingsState>({ kind: 'loading' });
  protected readonly step = signal<Step>('edit');
  protected readonly saving = signal(false);
  /** Relecture alors que la page affiche déjà les valeurs (après un rejeu) : pas d'envoi pendant ce temps. */
  protected readonly refreshing = signal(false);
  protected readonly busy = computed(() => this.saving() || this.refreshing());
  protected readonly saveError = signal<ApiError | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Champs sur lesquels le serveur a refusé la valeur (`400`, `errors[].field`). */
  protected readonly refusedFields = signal<ReadonlySet<string>>(new Set());

  protected readonly form = inject(NonNullableFormBuilder).group({
    mobilePaymentTimeoutSeconds: ['', [timeoutValidator]],
    unpaidRideListingDays: ['', [listingDaysValidator]],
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
  protected readonly entered = computed<Required<PaymentSettingsUpdate> | null>(() => {
    this.formValues();
    if (this.form.invalid) {
      return null;
    }
    const raw = this.form.getRawValue();
    const mobilePaymentTimeoutSeconds = parseBounded(
      raw.mobilePaymentTimeoutSeconds,
      PAYMENT_SETTINGS_LIMITS.timeout,
    );
    const unpaidRideListingDays = parseBounded(
      raw.unpaidRideListingDays,
      PAYMENT_SETTINGS_LIMITS.listingDays,
    );
    return mobilePaymentTimeoutSeconds === null || unpaidRideListingDays === null
      ? null
      : { mobilePaymentTimeoutSeconds, unpaidRideListingDays };
  });
  /** Valeurs valides et différentes de celles en vigueur (ou délai jamais saisi). */
  protected readonly changed = computed(() => {
    const entered = this.entered();
    const current = this.current();
    return (
      entered !== null &&
      current !== null &&
      (entered.mobilePaymentTimeoutSeconds !== current.mobilePaymentTimeoutSeconds ||
        entered.unpaidRideListingDays !== current.unpaidRideListingDays)
    );
  });
  protected readonly unchanged = computed(
    () => this.entered() !== null && this.current() !== null && !this.changed(),
  );
  protected readonly incomplete = computed(() => this.entered() === null);
  /** Durée de séjour saisie, différente de celle déjà enregistrée : seule celle-là est envoyée. */
  private readonly listingDaysChanged = computed(() => {
    const entered = this.entered();
    const current = this.current();
    return (
      entered !== null &&
      current !== null &&
      entered.unpaidRideListingDays !== current.unpaidRideListingDays
    );
  });
  /**
   * Confirmation requise seulement quand la saisie change la durée vers une valeur différente de
   * celle de la politique publiée : une durée déjà enregistrée et laissée telle quelle n'en demande pas.
   */
  protected readonly needsConfirmation = computed(
    () =>
      this.listingDaysChanged() &&
      this.entered()?.unpaidRideListingDays !== PUBLISHED_UNPAID_LISTING_DAYS,
  );
  /** Durée enregistrée différente de celle de la politique publiée : rappel permanent. */
  protected readonly differsFromPublished = computed(() => {
    const current = this.current();
    return current !== null && current.unpaidRideListingDays !== PUBLISHED_UNPAID_LISTING_DAYS;
  });
  /** Durée à confirmer, pour les textes de la confirmation. */
  protected readonly confirmDays = computed(() => this.entered()?.unpaidRideListingDays ?? 0);
  /** Clé de traduction de la confirmation, au singulier pour 1 jour. */
  protected confirmKey(name: 'title' | 'policy' | 'longer' | 'shorter'): string {
    return `paymentSettings.confirm.${name}${this.confirmDays() === 1 ? 'One' : ''}`;
  }
  /** Durée en vigueur, avant la saisie : celle que la confirmation remplace. */
  protected readonly confirmCurrentDays = computed(
    () => this.current()?.unpaidRideListingDays ?? PUBLISHED_UNPAID_LISTING_DAYS,
  );
  /**
   * Sens de l'écart avec la durée en vigueur (et non avec la politique publiée) : le serveur applique
   * la nouvelle durée tout de suite à toutes les courses, l'effet dépend donc de la durée actuelle.
   */
  protected readonly confirmDirection = computed<'longer' | 'shorter'>(() =>
    this.confirmDays() > this.confirmCurrentDays() ? 'longer' : 'shorter',
  );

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
      this.refreshing.set(true);
    }
    this.request?.unsubscribe();
    this.request = this.api.getPaymentSettings().subscribe({
      next: (settings) => {
        this.refreshing.set(false);
        this.state.set({ kind: 'loaded', settings });
        this.fill(settings);
      },
      error: (failure: unknown) => {
        this.refreshing.set(false);
        this.state.set({ kind: 'error', error: toApiError(failure) });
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

  /** Première étape : saisie valide et modifiée ; confirmation d'abord si la durée diffère de celle publiée. */
  protected submit(): void {
    if (this.busy() || !this.isAdmin() || this.step() !== 'edit') {
      return;
    }
    if (this.entered() === null) {
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    if (!this.changed()) {
      return;
    }
    if (this.needsConfirmation()) {
      this.notice.set(null);
      this.step.set('confirm');
      afterNextRender(() => this.confirmHeading()?.nativeElement.focus(), {
        injector: this.injector,
      });
      return;
    }
    this.send();
  }

  protected backToEdit(): void {
    if (this.saving()) {
      return;
    }
    this.step.set('edit');
    afterNextRender(() => this.focusFirstInvalidOrFirst(), { injector: this.injector });
  }

  /** Confirmation explicite : envoi des deux valeurs ; un renvoi après un échec reprend la même clé. */
  protected confirm(): void {
    if (this.step() === 'confirm') {
      this.send();
    }
  }

  private send(): void {
    const entered = this.entered();
    if (this.busy() || !this.isAdmin() || entered === null || !this.changed()) {
      return;
    }
    // La durée de séjour est facultative (contrat 3.14.0) : inchangée, elle n'est pas envoyée.
    const body: PaymentSettingsUpdate = this.listingDaysChanged()
      ? entered
      : { mobilePaymentTimeoutSeconds: entered.mobilePaymentTimeoutSeconds };
    this.saving.set(true);
    this.saveError.set(null);
    this.notice.set(null);
    this.refusedFields.set(new Set());
    this.api.updatePaymentSettings(body, this.key.for(body)).subscribe({
      next: ({ settings, replayed }) => {
        this.key.reset();
        this.saving.set(false);
        this.step.set('edit');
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
    this.step.set('edit');
    // Les messages reçus ne sont jamais affichés tels quels : seuls les champs concernés sont signalés.
    this.refusedFields.set(new Set(error.fieldErrors.map((fieldError) => fieldError.field)));
    this.saveError.set({ ...error, fieldErrors: [] });
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  /** Message de l'échec d'enregistrement : `422 IDEMPOTENCY_KEY_REUSED` a son propre texte. */
  protected saveErrorOverride(error: ApiError): string | null {
    return error.code === 'IDEMPOTENCY_KEY_REUSED' ? 'paymentSettings.errors.keyReused' : null;
  }

  protected isRefused(name: string): boolean {
    return this.refusedFields().has(name);
  }

  private fill(settings: PaymentSettings): void {
    this.form.setValue({
      // `null` : délai jamais saisi, le champ reste vide (aucune valeur proposée).
      mobilePaymentTimeoutSeconds:
        settings.mobilePaymentTimeoutSeconds === null
          ? ''
          : String(settings.mobilePaymentTimeoutSeconds),
      unpaidRideListingDays: String(settings.unpaidRideListingDays),
    });
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.refusedFields.set(new Set());
    this.saveError.set(null);
  }

  private focusFirstInvalid(): void {
    const first = (['mobilePaymentTimeoutSeconds', 'unpaidRideListingDays'] as const).find(
      (name) => this.form.controls[name].invalid,
    );
    if (first) {
      this.host.nativeElement.querySelector<HTMLElement>(`[formControlName="${first}"]`)?.focus();
    }
  }

  private focusFirstInvalidOrFirst(): void {
    this.host.nativeElement
      .querySelector<HTMLElement>('[formControlName="mobilePaymentTimeoutSeconds"]')
      ?.focus();
  }
}
