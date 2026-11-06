/**
 * Types des services (tag `driver` de `docs/api/openapi.yaml`, version 2.1.0 ; créneaux planifiés :
 * version 3.1.0), recopiés champ pour champ : mêmes noms, mêmes champs obligatoires, `null` là où
 * le contrat déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord,
 * puis ici.
 */
import { Actor, DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/** `components.schemas.ShiftStatus`. */
export type ShiftStatus = 'OPEN' | 'CLOSED';

export const SHIFT_STATUSES: readonly ShiftStatus[] = ['OPEN', 'CLOSED'];

/** `components.schemas.VehicleSummary`. */
export interface VehicleSummary {
  id: Uuid;
  /** Immatriculation. */
  plateNumber: string;
  fleetNumber?: string | null;
}

/** `components.schemas.Shift`. */
export interface Shift {
  id: Uuid;
  driverId: Uuid;
  vehicle: VehicleSummary;
  status: ShiftStatus;
  startedAt: DateTimeUtc;
  endedAt?: DateTimeUtc | null;
  /** Kilométrage de prise de service (valeur corrigée le cas échéant). */
  startOdometerKm: number;
  /** Kilométrage de fin de service (valeur corrigée le cas échéant). */
  endOdometerKm?: number | null;
  /** Créneau planifié auquel le service est rattaché (L1-DRV-04). */
  plannedShiftId?: Uuid | null;
  /** Vrai si le service a été ouvert hors planning. */
  offSchedule?: boolean;
}

/** `components.schemas.ShiftPage`. */
export interface ShiftPage extends PageInfo {
  items: Shift[];
}

/**
 * `components.schemas.DriverAvailability` : `OFF_DUTY` hors service ; `AVAILABLE` en service, sans
 * course ; `ON_RIDE` en service, course attribuée ou en cours.
 */
export type DriverAvailability = 'OFF_DUTY' | 'AVAILABLE' | 'ON_RIDE';

/**
 * `components.schemas.Driver` (`listDrivers`), sans `averageRating` : la note du chauffeur n'est
 * jamais montrée à l'opérateur ni au support et n'entre pas dans l'attribution (ADR 0033,
 * L1-DSP-02). Le client la retire de chaque élément reçu (`DriverApi.listDrivers`), même si le
 * serveur l'envoyait.
 */
export interface Driver {
  id: Uuid;
  firstName: string;
  lastName: string;
  /** Matricule. */
  employeeNumber: string;
  availability: DriverAvailability;
  currentShiftId?: Uuid | null;
  currentVehicle?: VehicleSummary | null;
  enabled: boolean;
}

/** `components.schemas.DriverPage`. */
export interface DriverPage extends PageInfo {
  items: Driver[];
}

/**
 * Chauffeur de la liste « Chauffeurs et services » lue par le gestionnaire de flotte ou
 * l'administrateur : `Driver` et la note moyenne reçue (`Driver.averageRating`, ADR 0033), `null`
 * sous 5 notes sur la période ou si la valeur reçue sort du contrat (nombre de 1 à 5, multiple de
 * 0,1). La note est
 * affichée telle quelle : jamais recalculée, jamais utilisée pour trier ni pour attribuer.
 */
export interface RatedDriver extends Driver {
  averageRating: number | null;
}

/** Page de `listDrivers` avec la note moyenne (gestionnaire de flotte et administrateur). */
export interface RatedDriverPage extends PageInfo {
  items: RatedDriver[];
}

/**
 * `components.schemas.PlannedShiftStatus` : `PLANNED` à venir, ou en cours sans service ouvert ;
 * `STARTED` un service y est rattaché ; `CANCELLED` annulé ; `MISSED` passé sans service rattaché.
 * Seul un créneau `PLANNED` dont le début n'est pas atteint se modifie ou s'annule (ADR 0038).
 */
export type PlannedShiftStatus = 'PLANNED' | 'STARTED' | 'CANCELLED' | 'MISSED';

export const PLANNED_SHIFT_STATUSES: readonly PlannedShiftStatus[] = [
  'PLANNED',
  'STARTED',
  'CANCELLED',
  'MISSED',
];

/** Limites du contrat pour un créneau planifié (`PlannedShiftCreate`, `PlannedShiftUpdate`). */
export const PLANNED_SHIFT_LIMITS = {
  /** `note.maxLength`. */
  noteMax: 500,
} as const;

/** `components.schemas.PlannedShift` : créneau du planning des services (L1-DRV-04). */
export interface PlannedShift {
  id: Uuid;
  driverId: Uuid;
  /** Prénom et nom, pour l'affichage du planning. */
  driverName?: string | null;
  vehicle: VehicleSummary;
  startsAt: DateTimeUtc;
  endsAt: DateTimeUtc;
  status: PlannedShiftStatus;
  /** Service ouvert sur ce créneau. */
  shiftId?: Uuid | null;
  note?: string | null;
  createdBy?: Actor | null;
  createdAt: DateTimeUtc;
}

/** `components.schemas.PlannedShiftCreate`. */
export interface PlannedShiftCreate {
  driverId: Uuid;
  vehicleId: Uuid;
  /** Postérieur à l'heure du cœur au moment du traitement (`422 PLANNED_SHIFT_START_IN_PAST`). */
  startsAt: DateTimeUtc;
  /** Postérieure à `startsAt`. */
  endsAt: DateTimeUtc;
  note?: string;
}

/**
 * `components.schemas.PlannedShiftUpdate` : seuls les champs présents sont modifiés (au moins un).
 * `note: null` efface la note.
 */
export interface PlannedShiftUpdate {
  driverId?: Uuid;
  vehicleId?: Uuid;
  /** Postérieur à l'heure du cœur au moment du traitement (`422 PLANNED_SHIFT_START_IN_PAST`). */
  startsAt?: DateTimeUtc;
  endsAt?: DateTimeUtc;
  note?: string | null;
}

/** `components.schemas.PlannedShiftPage`. */
export interface PlannedShiftPage extends PageInfo {
  items: PlannedShift[];
}
