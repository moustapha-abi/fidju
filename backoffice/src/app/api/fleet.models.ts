/**
 * Types du tag `fleet` de `docs/api/openapi.yaml` (version 2.1.0), recopiés champ pour champ :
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
  createdAt: DateTimeUtc;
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
} as const;
