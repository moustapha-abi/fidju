import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  Injector,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { AccountApi } from '../../../api/account-api.service';
import {
  ACCOUNT_LIMITS,
  Language,
  LANGUAGES,
  StaffRole,
  User,
  UserCreate,
} from '../../../api/account.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { noEdgeSpaces, trimmed } from '../../../shared/form-helpers';
import { phoneValidator, SENEGAL_PREFIX, toE164 } from '../../../shared/phone';
import { accountRoleKey } from '../account-format';

/**
 * Rôles proposés à la création. `ADMIN` n'y figure pas, bien que le contrat (`StaffRole`) et le
 * cœur l'acceptent : la création d'un compte administrateur par l'API reste une question ouverte
 * (issue #83, constat C22, #52). Les comptes administrateurs se créent dans Keycloak.
 */
export type CreatableRole = Exclude<StaffRole, 'ADMIN'>;

export const CREATABLE_ROLES: readonly CreatableRole[] = [
  'DRIVER',
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
];

/** Champs du formulaire qu'un refus du serveur peut désigner. */
type RefusableField =
  | 'firstName'
  | 'lastName'
  | 'phoneNumber'
  | 'email'
  | 'language'
  | 'roles'
  | 'employeeNumber'
  | 'licenseNumber';

/** Champ désigné par le chemin d'une erreur de champ du serveur (`FieldError.field`). */
function refusedField(path: string): RefusableField | null {
  if (path === 'driverProfile.employeeNumber') return 'employeeNumber';
  if (path === 'driverProfile.licenseNumber') return 'licenseNumber';
  if (path === 'roles' || path.startsWith('roles[') || path === 'driverProfile') return 'roles';
  const direct: readonly string[] = ['firstName', 'lastName', 'phoneNumber', 'email', 'language'];
  return direct.includes(path) ? (path as RefusableField) : null;
}

/** Forme du courriel contrôlée par le cœur (`StaffUserRules`), sur la saisie sans espaces autour. */
function emailValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (typeof value !== 'string' || value.trim() === '') {
    return null;
  }
  return ACCOUNT_LIMITS.emailPattern.test(value.trim()) ? null : { email: true };
}

/** Au moins un rôle coché (`minItems: 1`). */
function atLeastOneRole(group: AbstractControl): ValidationErrors | null {
  const value = group.value as Record<string, boolean>;
  return Object.values(value).some(Boolean) ? null : { required: true };
}

/** Échec après lequel le serveur a pu créer le compte (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/** Message général propre à un code de `createUser`, à la place du message par défaut. */
const MESSAGE_OVERRIDES: Record<string, string> = {
  USER_ALREADY_EXISTS: 'accounts.create.errors.userAlreadyExists',
  INVALID_PHONE_NUMBER: 'accounts.create.errors.invalidPhoneNumber',
  DRIVER_PROFILE_REQUIRED: 'accounts.create.errors.driverProfileRequired',
  IDEMPOTENCY_KEY_REUSED: 'accounts.create.errors.keyReused',
};

/**
 * « Créer un compte » (L1-ACC-02, partie 2c) : compte chauffeur ou back-office envoyé par
 * `createUser`. Le profil chauffeur (matricule et numéro de permis) n'est demandé, et envoyé,
 * qu'avec le rôle Chauffeur coché ; le matricule devient l'identifiant de connexion à la tablette
 * (ADR 0010).
 *
 * Contrôles côté client : ceux du contrat et du cœur (`StaffUserRules`) seulement — champs
 * obligatoires non vides, longueurs, forme du numéro (+221 et 9 chiffres) et du courriel,
 * matricule sans espace au début ni à la fin, au moins un rôle. Le serveur reste juge.
 *
 * Aucun mot de passe n'est saisi : le mot de passe initial est défini dans Keycloak, sans
 * transiter par le cœur. Les messages du serveur ne sont jamais recopiés à l'écran (ils
 * pourraient reprendre un numéro ou un courriel) : seul le champ refusé est signalé.
 *
 * L'envoi porte une `Idempotency-Key` : la même tant que le même corps est renvoyé après une
 * coupure, une nouvelle dès que la saisie change ou après un refus mémorisé.
 */
@Component({
  selector: 'fj-account-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton],
  templateUrl: './account-form.html',
  styleUrl: './account-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccountForm {
  readonly saved = output<User>();
  readonly cancelled = output<void>();
  /** Création en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : le compte a pu être créé ; le parent relit la liste. */
  readonly uncertain = output<void>();

  private readonly api = inject(AccountApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly roles = CREATABLE_ROLES;
  protected readonly languages = LANGUAGES;
  protected readonly limits = ACCOUNT_LIMITS;
  protected readonly prefix = SENEGAL_PREFIX;
  protected readonly roleKey = accountRoleKey;

  private readonly fb = inject(NonNullableFormBuilder);

  protected readonly form = this.fb.group({
    firstName: ['', [Validators.required, trimmed, Validators.maxLength(ACCOUNT_LIMITS.nameMax)]],
    lastName: ['', [Validators.required, trimmed, Validators.maxLength(ACCOUNT_LIMITS.nameMax)]],
    phoneNumber: ['', [Validators.required, phoneValidator]],
    email: ['', [emailValidator, Validators.maxLength(ACCOUNT_LIMITS.emailMax)]],
    language: ['' as Language | ''],
    roles: this.fb.group(
      {
        DRIVER: false,
        OPERATOR: false,
        FLEET_MANAGER: false,
        SUPPORT: false,
      } as Record<CreatableRole, boolean>,
      { validators: atLeastOneRole },
    ),
    // Profil chauffeur : actif seulement avec le rôle Chauffeur coché.
    employeeNumber: [
      { value: '', disabled: true },
      [
        Validators.required,
        trimmed,
        noEdgeSpaces,
        Validators.maxLength(ACCOUNT_LIMITS.driverFieldMax),
      ],
    ],
    licenseNumber: [
      { value: '', disabled: true },
      [Validators.required, trimmed, Validators.maxLength(ACCOUNT_LIMITS.driverFieldMax)],
    ],
  });

  /** Le rôle Chauffeur est coché : le profil chauffeur est demandé. */
  protected readonly driver = signal(false);
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Champs désignés par le dernier refus du serveur ; une nouvelle saisie efface la marque. */
  protected readonly refused = signal<ReadonlySet<RefusableField>>(new Set());

  private readonly firstNameInput = viewChild.required<ElementRef<HTMLInputElement>>('firstName');
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  constructor() {
    const controls = this.form.controls;
    controls.roles.controls.DRIVER.valueChanges.subscribe((checked) => this.toggleDriver(checked));
    const watched: readonly (readonly [RefusableField, AbstractControl])[] = [
      ['firstName', controls.firstName],
      ['lastName', controls.lastName],
      ['phoneNumber', controls.phoneNumber],
      ['email', controls.email],
      ['language', controls.language],
      ['roles', controls.roles],
      ['employeeNumber', controls.employeeNumber],
      ['licenseNumber', controls.licenseNumber],
    ];
    for (const [name, control] of watched) {
      control.valueChanges.subscribe(() => this.clearRefusal(name));
    }
    afterNextRender(() => this.firstNameInput().nativeElement.focus());
  }

  protected isRefused(field: RefusableField): boolean {
    return this.refused().has(field);
  }

  /** Champ en faute : refusé par le serveur, ou invalide après la saisie. */
  protected invalid(field: Exclude<RefusableField, 'roles'>): boolean {
    const control = this.form.controls[field];
    return this.isRefused(field) || (control.invalid && control.touched);
  }

  protected rolesInvalid(): boolean {
    const group = this.form.controls.roles;
    return this.isRefused('roles') || (group.invalid && group.touched);
  }

  /** Message sous un champ refusé par le serveur (jamais le texte reçu). */
  protected refusalKey(field: RefusableField): string | null {
    if (!this.isRefused(field)) {
      return null;
    }
    const code = this.error()?.code;
    if (field === 'employeeNumber' && code === 'EMPLOYEE_NUMBER_ALREADY_EXISTS') {
      return 'accounts.create.employeeNumberTaken';
    }
    if ((field === 'phoneNumber' || field === 'email') && code === 'USER_ALREADY_EXISTS') {
      return 'accounts.create.alreadyUsed';
    }
    if (field === 'phoneNumber' && code === 'INVALID_PHONE_NUMBER') {
      return 'accounts.create.phoneRefused';
    }
    return 'accounts.create.fieldRefused';
  }

  /**
   * Message général du refus. Un matricule déjà pris n'en a pas : le message sous le champ suffit,
   * et le volet y place le focus (une seule annonce).
   */
  protected showAlert(error: ApiError): boolean {
    return error.code !== 'EMPLOYEE_NUMBER_ALREADY_EXISTS';
  }

  protected messageOverride(error: ApiError): string | null {
    return (error.code && MESSAGE_OVERRIDES[error.code]) || null;
  }

  protected submit(): void {
    if (this.saving()) {
      return;
    }
    if (this.form.invalid) {
      this.error.set(null);
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    const body = this.createBody();
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.refused.set(new Set());
    this.api.createUser(body, this.key.for(body)).subscribe({
      next: (user) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(user);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        if (isOutcomeUnknown(error)) {
          this.uncertain.emit();
        }
        this.showError(error);
        // Après le rendu du refus : le volet place le focus sur le message ou le champ refusé.
        this.busy.emit(false);
      },
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private createBody(): UserCreate {
    const value = this.form.getRawValue();
    const email = value.email.trim();
    const roles: StaffRole[] = CREATABLE_ROLES.filter((role) => value.roles[role]);
    return {
      phoneNumber: toE164(value.phoneNumber),
      ...(email ? { email } : {}),
      firstName: value.firstName.trim(),
      lastName: value.lastName.trim(),
      ...(value.language ? { language: value.language } : {}),
      roles,
      ...(roles.includes('DRIVER')
        ? {
            driverProfile: {
              // Identifiant de connexion : envoyé tel que saisi (sans espace autour, contrôlé).
              employeeNumber: value.employeeNumber,
              licenseNumber: value.licenseNumber.trim(),
            },
          }
        : {}),
    };
  }

  /**
   * Champs désignés par le refus : erreurs de champ du serveur (chemin seulement) et codes du
   * contrat qui portent sur un champ. Les messages de champ reçus ne sont pas affichés.
   */
  private showError(error: ApiError): void {
    const fields = new Set<RefusableField>();
    if (error.status === 400 || error.status === 422) {
      for (const fieldError of error.fieldErrors) {
        const field = refusedField(fieldError.field);
        if (field) {
          fields.add(field);
        }
      }
    }
    switch (error.code) {
      case 'EMPLOYEE_NUMBER_ALREADY_EXISTS':
        fields.add('employeeNumber');
        break;
      case 'USER_ALREADY_EXISTS':
        fields.add('phoneNumber');
        if (this.form.controls.email.value.trim()) {
          fields.add('email');
        }
        break;
      case 'INVALID_PHONE_NUMBER':
        fields.add('phoneNumber');
        break;
      case 'DRIVER_PROFILE_REQUIRED':
        fields.add(this.driver() ? 'employeeNumber' : 'roles');
        break;
    }
    this.refused.set(fields);
    this.error.set({ ...error, fieldErrors: [] });
  }

  private clearRefusal(field: RefusableField): void {
    if (this.refused().has(field)) {
      const next = new Set(this.refused());
      next.delete(field);
      this.refused.set(next);
    }
  }

  private toggleDriver(checked: boolean): void {
    this.driver.set(checked);
    const { employeeNumber, licenseNumber } = this.form.controls;
    for (const control of [employeeNumber, licenseNumber]) {
      if (checked) {
        control.enable({ emitEvent: false });
      } else {
        control.disable({ emitEvent: false });
      }
    }
  }

  /** Focus sur le premier champ en faute, dans l'ordre du formulaire. */
  private focusFirstInvalid(): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelector<HTMLElement>('[aria-invalid="true"]:not([disabled])')
          ?.focus(),
      { injector: this.injector },
    );
  }
}
