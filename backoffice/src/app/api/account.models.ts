import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/**
 * Types du tag `account` de `docs/api/openapi.yaml` utilisés par l'annuaire des comptes
 * (L1-ACC-02, parties 2b et 2c), recopiés champ pour champ : mêmes noms, mêmes champs obligatoires,
 * `null` là où le contrat déclare `[type, 'null']`. Le contrat fait foi.
 */

/**
 * `components.schemas.StaffRole` : rôles attribuables par l'administrateur (le rôle `PASSENGER`
 * naît de la connexion par SMS et n'est pas listé ici).
 */
export type StaffRole = 'DRIVER' | 'OPERATOR' | 'FLEET_MANAGER' | 'SUPPORT' | 'ADMIN';

export const STAFF_ROLES: readonly StaffRole[] = [
  'DRIVER',
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/** `components.schemas.Language` : langue de l'interface, des notifications et des SMS. */
export type Language = 'fr' | 'wo';

/**
 * Seule langue proposée et envoyée (ADR 0057, français seul). `wo` reste dans le contrat, réservée :
 * aucun écran ne la propose, mais un compte reçu en `wo` doit s'afficher sans erreur.
 */
export const DEFAULT_LANGUAGE: Language = 'fr';

/** `components.schemas.DriverProfile`. */
export interface DriverProfile {
  /** Matricule du salarié, aussi identifiant de connexion à la tablette (ADR 0010). */
  employeeNumber: string;
  /** Numéro de permis. */
  licenseNumber: string;
}

/** `components.schemas.User` : compte chauffeur ou back-office. */
export interface User {
  id: Uuid;
  /** Numéro E.164 (`PhoneNumber`). */
  phoneNumber: string;
  email?: string | null;
  firstName: string;
  lastName: string;
  language?: Language;
  roles: StaffRole[];
  enabled: boolean;
  driverProfile?: DriverProfile | null;
  createdAt: DateTimeUtc;
}

/** `components.schemas.UserPage`. */
export interface UserPage extends PageInfo {
  items: User[];
}

/** `components.schemas.UserCreate` : corps de `createUser`. */
export interface UserCreate {
  /** Numéro E.164 (`PhoneNumber`, `^\+221[0-9]{9}$`). */
  phoneNumber: string;
  email?: string;
  firstName: string;
  lastName: string;
  language?: Language;
  /** Au moins un rôle, sans doublon. */
  roles: StaffRole[];
  /** Obligatoire avec le rôle `DRIVER`, refusé sans lui (`StaffUserRules` du cœur). */
  driverProfile?: DriverProfile;
}

/**
 * `components.schemas.UserUpdate` : corps de `updateUser`, au moins un champ (`minProperties: 1`).
 * Seuls les champs présents sont modifiés ; `email: null` efface le courriel ; `roles` remplace
 * les rôles du personnel ; `driverProfile` se donne entier, exigé avec le rôle `DRIVER` quand le
 * compte n'en a pas (`422 DRIVER_PROFILE_REQUIRED`). La langue ne se modifie pas par cette route.
 */
export interface UserUpdate {
  /** Numéro E.164 (`PhoneNumber`). */
  phoneNumber?: string;
  email?: string | null;
  firstName?: string;
  lastName?: string;
  /** Au moins un rôle, sans doublon. */
  roles?: StaffRole[];
  driverProfile?: DriverProfile;
}

/**
 * Limites de `UserCreate` et `DriverProfile` (`maxLength` du contrat), et longueur maximale du
 * courriel contrôlée par le cœur (`StaffUserRules.EMAIL_MAX_LENGTH`, RFC 5321).
 */
export const ACCOUNT_LIMITS = {
  nameMax: 100,
  driverFieldMax: 50,
  emailMax: 254,
  /** Contrôle de forme du courriel du cœur (`format: email`) : une arobase, sans espace. */
  emailPattern: /^[^\s@]+@[^\s@]+$/,
} as const;
