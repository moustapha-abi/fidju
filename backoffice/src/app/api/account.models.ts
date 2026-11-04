import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/**
 * Types du tag `account` de `docs/api/openapi.yaml` utilisés par l'annuaire des comptes
 * (L1-ACC-02, partie 2b), recopiés champ pour champ : mêmes noms, mêmes champs obligatoires,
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

export const LANGUAGES: readonly Language[] = ['fr', 'wo'];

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
