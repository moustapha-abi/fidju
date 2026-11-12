import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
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
import { Observable } from 'rxjs';

import { AccountApi } from '../../../api/account-api.service';
import {
  ACCOUNT_LIMITS,
  Language,
  LANGUAGES,
  STAFF_ROLES,
  StaffRole,
  User,
  UserCreate,
  UserUpdate,
} from '../../../api/account.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { noEdgeSpaces, trimmed } from '../../../shared/form-helpers';
import { phoneDigits, phoneValidator, SENEGAL_PREFIX, toE164 } from '../../../shared/phone';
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

/** Message général propre à un code de `createUser` ou `updateUser`, à la place du défaut. */
const MESSAGE_OVERRIDES: Record<string, string> = {
  USER_ALREADY_EXISTS: 'accounts.create.errors.userAlreadyExists',
  INVALID_PHONE_NUMBER: 'accounts.create.errors.invalidPhoneNumber',
  DRIVER_PROFILE_REQUIRED: 'accounts.create.errors.driverProfileRequired',
  IDEMPOTENCY_KEY_REUSED: 'accounts.create.errors.keyReused',
};

/** Rôles du contrat (`x-roles`) de `updateUser` : l'administrateur seul. */
export const ACCOUNT_UPDATE_ROLES: readonly BackofficeRole[] = ['ADMIN'];

/** Saisie du formulaire utile au corps de `updateUser`. */
export interface AccountUpdateInput {
  readonly firstName: string;
  readonly lastName: string;
  readonly phoneNumber: string;
  readonly email: string;
  readonly roles: readonly StaffRole[];
  readonly employeeNumber: string;
  readonly licenseNumber: string;
}

/**
 * Corps `UserUpdate` des seuls champs changés par rapport au compte affiché : textes sans espaces
 * autour (sauf le matricule, envoyé tel que saisi), courriel vidé envoyé à `null`, rôles comparés
 * sans tenir compte de l'ordre, profil chauffeur envoyé entier s'il change, et seulement avec le
 * rôle Chauffeur coché. Objet vide : rien à enregistrer.
 */
export function accountUpdateBody(user: User, value: AccountUpdateInput): UserUpdate {
  const body: UserUpdate = {};
  const firstName = value.firstName.trim();
  if (firstName !== user.firstName) {
    body.firstName = firstName;
  }
  const lastName = value.lastName.trim();
  if (lastName !== user.lastName) {
    body.lastName = lastName;
  }
  const phoneNumber = toE164(value.phoneNumber);
  if (phoneNumber !== user.phoneNumber) {
    body.phoneNumber = phoneNumber;
  }
  const email = value.email.trim();
  if (email !== (user.email ?? '')) {
    body.email = email === '' ? null : email;
  }
  const currentRoles = STAFF_ROLES.filter((role) => user.roles.includes(role));
  const roles = STAFF_ROLES.filter((role) => value.roles.includes(role));
  if (roles.join() !== currentRoles.join()) {
    body.roles = roles;
  }
  if (roles.includes('DRIVER')) {
    const driverProfile = {
      employeeNumber: value.employeeNumber,
      licenseNumber: value.licenseNumber.trim(),
    };
    const current = user.driverProfile;
    if (
      !current ||
      current.employeeNumber !== driverProfile.employeeNumber ||
      current.licenseNumber !== driverProfile.licenseNumber
    ) {
      body.driverProfile = driverProfile;
    }
  }
  return body;
}

/** Message propre à la modification, quand l'écran en sait plus que le statut seul. */
function updateMessageKey(error: ApiError): string | null {
  if (error.status === 403 && (error.code === null || error.code === 'FORBIDDEN')) {
    return 'accounts.edit.errors.forbidden';
  }
  if (error.status === 404) {
    return 'accounts.edit.errors.notFound';
  }
  if (error.status === 0) {
    return 'accounts.edit.errors.network';
  }
  if (error.status >= 500) {
    // Erreur du serveur : la modification a pu être enregistrée. Après un 429 ou une requête
    // encore en cours, le message du code (« patientez », « encore en cours ») convient mieux.
    return 'accounts.edit.errors.uncertain';
  }
  return null;
}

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
 *
 * Avec `user`, le même formulaire modifie ce compte (`updateUser`, issue #83) : champs préremplis,
 * seuls les champs changés envoyés (`PATCH`), courriel vidé envoyé à `null`, rien d'envoyé sans
 * changement (« Aucune modification à enregistrer. »). La langue n'est pas proposée : elle est
 * absente de `UserUpdate`. Le rôle Administrateur n'est ni proposé ni retiré : un compte qui l'a
 * le garde dans `roles`. Une clé d'idempotence par compte et par corps, gardée pour un renvoi
 * après une coupure ou une erreur du serveur ; un formulaire rouvert part d'une clé neuve. Après
 * un refus `403` ou `404`, il ne reste qu'à revenir au détail.
 */
@Component({
  selector: 'fj-account-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton],
  templateUrl: './account-form.html',
  styleUrl: './account-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccountForm implements OnInit {
  /** Compte à modifier ; absent pour une création. Lu une fois, à l'ouverture du formulaire. */
  readonly user = input<User | null>(null);

  readonly saved = output<User>();
  readonly cancelled = output<void>();
  /** Création en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : le compte a pu être créé ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** Modification : compte disparu (`404`) ; la liste sera relue. */
  readonly stale = output<void>();
  /** Modification : session expirée (`401`) ou droit refusé (`403`) ; la page efface la liste. */
  readonly accessLost = output<ApiError>();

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
  /** Modification : formulaire envoyé sans aucun champ changé. */
  protected readonly unchanged = signal(false);
  /** Modification refusée sans recours depuis ce formulaire (`403`, `404`). */
  protected readonly closedOut = signal(false);

  protected readonly editing = computed(() => this.user() !== null);
  /** Modification d'un compte administrateur : ce rôle est gardé, hors des cases proposées. */
  protected readonly keepsAdmin = computed(() => this.user()?.roles.includes('ADMIN') ?? false);
  /** Le compte a le rôle Chauffeur, actuellement ou dans la sélection : sa tablette est concernée. */
  protected readonly driverInvolved = computed(
    () => (this.user()?.roles.includes('DRIVER') ?? false) || this.checkedRoles().includes('DRIVER'),
  );
  /** Dernier corps de modification envoyé : désigne les champs d'un refus `USER_ALREADY_EXISTS`. */
  private lastUpdate: UserUpdate | null = null;
  /** Cases de rôles cochées, suivies pour savoir si la sélection diffère de celle du compte. */
  private readonly checkedRoles = signal<readonly StaffRole[]>([]);
  /**
   * Modification : la sélection diffère des rôles actuels du compte (ajout ou retrait). Le cœur
   * ferme alors les sessions du compte ; le rappel n'apparaît que dans ce cas.
   */
  protected readonly rolesChanged = computed(() => {
    const user = this.user();
    if (!user) {
      return false;
    }
    const current = CREATABLE_ROLES.filter((role) => user.roles.includes(role));
    const checked = CREATABLE_ROLES.filter((role) => this.checkedRoles().includes(role));
    return current.join() !== checked.join();
  });

  private readonly firstNameInput = viewChild.required<ElementRef<HTMLInputElement>>('firstName');
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  constructor() {
    const controls = this.form.controls;
    controls.roles.controls.DRIVER.valueChanges.subscribe((checked) => this.toggleDriver(checked));
    controls.roles.valueChanges.subscribe(() => this.syncCheckedRoles());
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

  /** Modification : formulaire prérempli avec le compte affiché. */
  ngOnInit(): void {
    const user = this.user();
    if (!user) {
      return;
    }
    const controls = this.form.controls;
    // Langue absente de `UserUpdate` : ni proposée, ni envoyée.
    controls.language.disable({ emitEvent: false });
    if (user.roles.includes('ADMIN')) {
      // Le rôle Administrateur, gardé, suffit au minimum d'un rôle.
      controls.roles.clearValidators();
    }
    const profile = user.driverProfile;
    controls.employeeNumber.setValue(profile?.employeeNumber ?? '', { emitEvent: false });
    controls.licenseNumber.setValue(profile?.licenseNumber ?? '', { emitEvent: false });
    this.form.patchValue({
      firstName: user.firstName,
      lastName: user.lastName,
      // Les 9 chiffres groupés comme l'exemple de l'aide (77 000 00 00) ; espaces ignorés à l'envoi.
      phoneNumber: phoneDigits(user.phoneNumber).replace(
        /^(\d{2})(\d{3})(\d{2})(\d{2})$/,
        '$1 $2 $3 $4',
      ),
      email: user.email ?? '',
      roles: {
        DRIVER: user.roles.includes('DRIVER'),
        OPERATOR: user.roles.includes('OPERATOR'),
        FLEET_MANAGER: user.roles.includes('FLEET_MANAGER'),
        SUPPORT: user.roles.includes('SUPPORT'),
      },
    });
    controls.roles.updateValueAndValidity();
    this.syncCheckedRoles();
  }

  private syncCheckedRoles(): void {
    const value = this.form.controls.roles.getRawValue();
    this.checkedRoles.set(CREATABLE_ROLES.filter((role) => value[role]));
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
    return (
      (this.editing() ? updateMessageKey(error) : null) ??
      ((error.code && MESSAGE_OVERRIDES[error.code]) || null)
    );
  }

  protected submit(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.unchanged.set(false);
    if (this.form.invalid) {
      this.error.set(null);
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    const user = this.user();
    if (!user) {
      const body = this.createBody();
      this.send(this.api.createUser(body, this.key.for(body)));
      return;
    }
    const body = this.updateBody(user);
    if (Object.keys(body).length === 0) {
      // Rien à envoyer : le message (`role="status"`) s'annonce seul, le focus reste en place.
      this.error.set(null);
      this.refused.set(new Set());
      this.unchanged.set(true);
      return;
    }
    this.lastUpdate = body;
    this.send(this.api.updateUser(user.id, body, this.key.for({ userId: user.id, body })));
  }

  private send(request: Observable<User>): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.refused.set(new Set());
    request.subscribe({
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
        const editing = this.editing();
        if (editing && error.status === 404) {
          this.stale.emit();
        }
        this.closedOut.set(editing && (error.status === 403 || error.status === 404));
        this.showError(error);
        if (editing && (error.status === 401 || error.status === 403)) {
          this.accessLost.emit({ ...error, fieldErrors: [] });
        }
        // Après le rendu du refus : le volet place le focus sur le message ou le champ refusé.
        this.busy.emit(false);
      },
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private updateBody(user: User): UserUpdate {
    const value = this.form.getRawValue();
    const roles: StaffRole[] = CREATABLE_ROLES.filter((role) => value.roles[role]);
    if (user.roles.includes('ADMIN')) {
      roles.push('ADMIN');
    }
    return accountUpdateBody(user, { ...value, roles });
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
        if (this.editing()) {
          // Le serveur ne vérifie que les valeurs changées : seuls leurs champs sont désignés.
          if (this.lastUpdate?.phoneNumber !== undefined) {
            fields.add('phoneNumber');
          }
          if (typeof this.lastUpdate?.email === 'string') {
            fields.add('email');
          }
          break;
        }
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
