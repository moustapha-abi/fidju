/**
 * Types du tag `fleet` de `docs/api/openapi.yaml` (version 3.3.0), recopiés champ pour champ :
 * mêmes noms, mêmes champs obligatoires, `null` là où le contrat déclare `[type, 'null']`.
 * Le contrat fait foi : toute évolution s'y fait d'abord, puis ici.
 */

/** Identifiant de ressource (`format: uuid`), opaque pour le client (ADR 0015). */
export type Uuid = string;

/** Instant RFC 3339 en UTC (`format: date-time`), affiché en `Africa/Dakar`. */
export type DateTimeUtc = string;

/** `components.schemas.VehicleStatus`. */
export type VehicleStatus = 'ACTIVE' | 'MAINTENANCE' | 'RETIRED';

export const VEHICLE_STATUSES: readonly VehicleStatus[] = ['ACTIVE', 'MAINTENANCE', 'RETIRED'];

/** `components.schemas.PageInfo`. */
export interface PageInfo {
  /** Curseur de la page suivante, `null` sur la dernière page. */
  nextCursor: string | null;
}

/** `components.schemas.Vehicle`. */
export interface Vehicle {
  id: Uuid;
  /** Immatriculation. */
  plateNumber: string;
  /** Numéro du tricycle affiché aux passagers et sur la carte (10 caractères au plus). */
  fleetNumber?: string | null;
  model: string;
  /** Capacité en places passagers (au moins 1). */
  seatCapacity: number;
  /** Dernier kilométrage connu. */
  odometerKm: number;
  status: VehicleStatus;
  /** Tablette associée. */
  tabletId?: Uuid | null;
  createdAt: DateTimeUtc;
}

/** `components.schemas.VehicleCreate`. */
export interface VehicleCreate {
  /** 1 à 20 caractères. */
  plateNumber: string;
  /** 10 caractères au plus. */
  fleetNumber?: string;
  /** 1 à 100 caractères. */
  model: string;
  /** Au moins 1. */
  seatCapacity: number;
  /** Au moins 0. */
  odometerKm: number;
  status?: VehicleStatus;
}

/** `components.schemas.VehicleUpdate` : au moins un champ ; seuls les champs présents changent. */
export interface VehicleUpdate {
  plateNumber?: string;
  fleetNumber?: string | null;
  model?: string;
  seatCapacity?: number;
  status?: VehicleStatus;
}

/** `components.schemas.VehiclePage`. */
export interface VehiclePage extends PageInfo {
  items: Vehicle[];
}

/** `components.schemas.Tablet`. */
export interface Tablet {
  id: Uuid;
  /** 15 chiffres. */
  imei: string;
  model: string;
  /** Numéro de la carte SIM de la tablette. */
  simNumber: string;
  /** Version de l'app chauffeur installée. */
  appVersion?: string | null;
  /** Véhicule associé, au plus un. */
  vehicleId?: Uuid | null;
  associatedAt?: DateTimeUtc | null;
  /**
   * Heure de la révocation (`revokeTablet`, ADR 0040 point 9, ADR 0041). `null` ou absent :
   * tablette non révoquée. Une fois renseigné, le champ ne change plus : aucune levée.
   */
  revokedAt?: DateTimeUtc | null;
  createdAt: DateTimeUtc;
}

/** Tablette révoquée : `revokedAt` renseigné (contrat 3.3.0). */
export function isRevoked(tablet: Pick<Tablet, 'revokedAt'>): boolean {
  return !!tablet.revokedAt;
}

/**
 * Préfixe de l'identifiant du client Keycloak d'une tablette, repris de
 * `TabletDirectory.CLIENT_PREFIX` (backend, ADR 0040 point 1). Seul endroit du back-office où il
 * est écrit.
 */
export const TABLET_CLIENT_PREFIX = 'fidju-tablette-';

/** Identifiant du client Keycloak de la tablette, à coller dans l'écran de mise en service (ADR 0087). */
export function tabletClientId(tablet: Pick<Tablet, 'id'>): string {
  return `${TABLET_CLIENT_PREFIX}${tablet.id}`;
}

/** `components.schemas.TabletCreate`. */
export interface TabletCreate {
  /** 15 chiffres. */
  imei: string;
  /** 1 à 100 caractères. */
  model: string;
  /** 1 à 20 caractères. */
  simNumber: string;
  /** 30 caractères au plus. */
  appVersion?: string;
}

/** `components.schemas.TabletUpdate` : au moins un champ. L'IMEI ne se modifie pas. */
export interface TabletUpdate {
  model?: string;
  simNumber?: string;
  appVersion?: string;
}

/** `components.schemas.TabletPage`. */
export interface TabletPage extends PageInfo {
  items: Tablet[];
}

/** `components.schemas.TabletVehicleAssignment`. */
export interface TabletVehicleAssignment {
  vehicleId: Uuid;
}

/** `components.schemas.MaintenanceDueStatus` : état de l'échéance, calculé par le serveur. */
export type MaintenanceDueStatus = 'UPCOMING' | 'DUE_SOON' | 'OVERDUE' | 'COMPLETED' | 'INACTIVE';

export const MAINTENANCE_DUE_STATUSES: readonly MaintenanceDueStatus[] = [
  'UPCOMING',
  'DUE_SOON',
  'OVERDUE',
  'COMPLETED',
  'INACTIVE',
];

/** Jour civil `AAAA-MM-JJ` (`format: date`), jour du fuseau `Africa/Dakar`. */
export type CalendarDay = string;

/** `components.schemas.MaintenancePlan`. */
export interface MaintenancePlan {
  id: Uuid;
  vehicleId: Uuid;
  /** Nature de l'entretien, texte libre du gestionnaire. */
  label: string;
  /** Prochaine échéance par kilométrage. */
  dueOdometerKm?: number | null;
  /** Prochaine échéance par date. */
  dueDate?: CalendarDay | null;
  /** Périodicité en kilomètres ; absente pour un entretien ponctuel. */
  intervalKm?: number | null;
  /** Périodicité en jours ; absente pour un entretien ponctuel. */
  intervalDays?: number | null;
  /** Préavis en kilomètres avant `dueOdometerKm`. */
  noticeKm?: number | null;
  /** Préavis en jours avant `dueDate`. */
  noticeDays?: number | null;
  /** Kilomètres restants avant l'échéance (négatif si dépassée), d'après le dernier relevé. */
  remainingKm?: number | null;
  dueStatus: MaintenanceDueStatus;
  active: boolean;
  lastMaintenanceRecordId?: Uuid | null;
  createdAt: DateTimeUtc;
}

/** `components.schemas.MaintenancePlanCreate` : au moins `dueOdometerKm` ou `dueDate`. */
export interface MaintenancePlanCreate {
  vehicleId: Uuid;
  /** 1 à 100 caractères. */
  label: string;
  /** Au moins 0. */
  dueOdometerKm?: number;
  dueDate?: CalendarDay;
  /** Au moins 1. */
  intervalKm?: number;
  /** Au moins 1. */
  intervalDays?: number;
  /** Au moins 0. */
  noticeKm?: number;
  /** Au moins 0. */
  noticeDays?: number;
}

/**
 * `components.schemas.MaintenancePlanUpdate` : au moins un champ ; seuls les champs présents
 * changent, un champ à `null` est effacé. Le véhicule d'un plan ne change pas.
 */
export interface MaintenancePlanUpdate {
  label?: string;
  dueOdometerKm?: number | null;
  dueDate?: CalendarDay | null;
  intervalKm?: number | null;
  intervalDays?: number | null;
  noticeKm?: number | null;
  noticeDays?: number | null;
  active?: boolean;
}

/** `components.schemas.MaintenancePlanPage`. */
export interface MaintenancePlanPage extends PageInfo {
  items: MaintenancePlan[];
}

/** `components.schemas.Actor` : auteur d'une action. */
export interface Actor {
  /** Absent pour une action du système. */
  userId?: Uuid | null;
  role: 'PASSENGER' | 'DRIVER' | 'OPERATOR' | 'FLEET_MANAGER' | 'SUPPORT' | 'ADMIN' | 'SYSTEM';
  displayName?: string | null;
}

/** `components.schemas.MaintenanceRecord` : entretien réalisé. */
export interface MaintenanceRecord {
  id: Uuid;
  vehicleId: Uuid;
  /** Plan d'entretien concerné ; absent pour un entretien non planifié (réparation). */
  maintenancePlanId?: Uuid | null;
  performedAt: DateTimeUtc;
  odometerKm: number;
  description: string;
  recordedBy: Actor;
  createdAt: DateTimeUtc;
}

/**
 * `components.schemas.MaintenanceRecordCreate`. Le kilométrage devient un relevé du véhicule :
 * jamais inférieur au dernier relevé valide (`422 ODOMETER_INVALID`). Le statut du véhicule ne
 * change pas.
 */
export interface MaintenanceRecordCreate {
  vehicleId: Uuid;
  maintenancePlanId?: Uuid;
  performedAt: DateTimeUtc;
  /** Au moins 0. */
  odometerKm: number;
  /** 1 à 2 000 caractères. */
  description: string;
}

/** `components.schemas.MaintenanceRecordPage`. */
export interface MaintenanceRecordPage extends PageInfo {
  items: MaintenanceRecord[];
}

/**
 * `components.schemas.OdometerReadingSource` : `SHIFT_START` et `SHIFT_END`, relevés de prise et
 * de fin de service ; `MAINTENANCE`, relevé d'un entretien réalisé ; `MANUAL`, saisie du
 * gestionnaire ; `CORRECTION`, relevé de remplacement créé par `correctOdometerReading`.
 */
export type OdometerReadingSource =
  'SHIFT_START' | 'SHIFT_END' | 'MAINTENANCE' | 'MANUAL' | 'CORRECTION';

export const ODOMETER_READING_SOURCES: readonly OdometerReadingSource[] = [
  'SHIFT_START',
  'SHIFT_END',
  'MAINTENANCE',
  'MANUAL',
  'CORRECTION',
];

/**
 * `components.schemas.OdometerReadingStatus` : `VALID`, relevé pris en compte ; `INVALIDATED`,
 * relevé erroné invalidé par une correction, gardé dans l'historique mais ignoré des contrôles.
 */
export type OdometerReadingStatus = 'VALID' | 'INVALIDATED';

/** `components.schemas.OdometerReadingInvalidation` : correction qui a invalidé le relevé. */
export interface OdometerReadingInvalidation {
  /** Motif saisi par le gestionnaire. */
  reason: string;
  invalidatedBy: Actor;
  invalidatedAt: DateTimeUtc;
  /** Relevé de remplacement, d'origine `CORRECTION`. */
  replacementReadingId: Uuid;
}

/** `components.schemas.OdometerReading` : relevé de kilométrage d'un véhicule. */
export interface OdometerReading {
  id: Uuid;
  vehicleId: Uuid;
  /** Au moins 0. */
  odometerKm: number;
  source: OdometerReadingSource;
  status: OdometerReadingStatus;
  /** Service d'origine, pour `SHIFT_START` et `SHIFT_END`, ou pour le remplacement d'un tel relevé. */
  shiftId?: Uuid | null;
  /** Entretien d'origine, pour `MAINTENANCE`, ou pour le remplacement d'un tel relevé. */
  maintenanceRecordId?: Uuid | null;
  /** Relevé invalidé que ce relevé remplace, pour `CORRECTION`. */
  correctsReadingId?: Uuid | null;
  /** Renseigné quand le relevé est `INVALIDATED`. */
  invalidation?: OdometerReadingInvalidation | null;
  note?: string | null;
  recordedBy?: Actor | null;
  recordedAt: DateTimeUtc;
}

/**
 * `components.schemas.OdometerReadingCreate` : relevé manuel. Jamais inférieur au dernier relevé
 * valide du véhicule (`422 ODOMETER_INVALID`).
 */
export interface OdometerReadingCreate {
  /** Au moins 0. */
  odometerKm: number;
  /** 500 caractères au plus. */
  note?: string;
  /** Heure du relevé ; par défaut, l'heure de réception. */
  recordedAt?: DateTimeUtc;
}

/**
 * `components.schemas.OdometerReadingCorrectionCreate` : kilométrage correct, compris entre le
 * relevé valide qui précède et celui qui suit le relevé corrigé (`422 ODOMETER_INVALID`), et motif.
 */
export interface OdometerReadingCorrectionCreate {
  /** Au moins 0. */
  odometerKm: number;
  /** 1 à 500 caractères. */
  reason: string;
}

/** `components.schemas.OdometerReadingCorrection` : résultat d'une correction. */
export interface OdometerReadingCorrection {
  invalidatedReading: OdometerReading;
  replacementReading: OdometerReading;
  /** Kilométrage du véhicule après la correction (dernier relevé valide). */
  vehicleOdometerKm: number;
}

/** `components.schemas.OdometerReadingPage`. */
export interface OdometerReadingPage extends PageInfo {
  items: OdometerReading[];
}

/** Contraintes des schémas, reprises par les formulaires. */
export const FLEET_LIMITS = {
  plateNumberMax: 20,
  fleetNumberMax: 10,
  modelMax: 100,
  seatCapacityMin: 1,
  odometerKmMin: 0,
  simNumberMax: 20,
  appVersionMax: 30,
  imeiPattern: /^[0-9]{15}$/,
  maintenanceLabelMax: 100,
  /** `dueOdometerKm` et `noticeKm` : au moins 0. */
  maintenanceKmMin: 0,
  /** `intervalKm` et `intervalDays` : au moins 1. */
  maintenanceIntervalMin: 1,
  /** `noticeDays` : au moins 0. */
  maintenanceNoticeDaysMin: 0,
  /** `MaintenanceRecordCreate.description` : 2 000 caractères au plus. */
  maintenanceDescriptionMax: 2000,
  /** `OdometerReadingCreate.note` : 500 caractères au plus. */
  odometerNoteMax: 500,
  /** `OdometerReadingCorrectionCreate.reason` : 1 à 500 caractères. */
  odometerReasonMax: 500,
  /** Plus grand entier `format: int32` (`intervalDays`, `noticeDays`). */
  int32Max: 2_147_483_647,
} as const;
