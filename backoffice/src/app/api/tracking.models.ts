/**
 * Types de l'état en direct des véhicules (tag `tracking` de `docs/api/openapi.yaml`, version
 * 3.3.0, `listLatestVehiclePositions`), recopiés champ pour champ : mêmes noms, mêmes champs
 * obligatoires, `null` là où le contrat déclare `[type, 'null']`. Le contrat fait foi : toute
 * évolution s'y fait d'abord, puis ici.
 *
 * Volontairement absents : `DriverSummary.averageRating` (note du chauffeur, jamais montrée par
 * l'écran « Flotte en direct », ADR 0018 et 0033) et `DriverSummary.contactPhoneNumber` (bouton
 * « Appeler » de L1-TRK-02, hors de cet écran).
 */
import { VehicleSummary } from './driver.models';
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import { DriverSummary, Point } from './ride.models';

/**
 * `components.schemas.DriverAvailability` : `OFF_DUTY` hors service, `AVAILABLE` en service sans
 * course, `ON_RIDE` en service avec une course attribuée ou en cours.
 */
export type DriverAvailability = 'OFF_DUTY' | 'AVAILABLE' | 'ON_RIDE';

export const DRIVER_AVAILABILITIES: readonly DriverAvailability[] = [
  'OFF_DUTY',
  'AVAILABLE',
  'ON_RIDE',
];

/** `components.schemas.PositionPoint`, sans `source` (déprécié) ni les mesures non affichées. */
export interface PositionPoint {
  /** Heure de la mesure GPS (UTC). */
  recordedAt: DateTimeUtc;
  point: Point;
}

/**
 * `components.schemas.VehicleLiveStatus`. La dernière position est la dernière position en
 * service : les positions hors service n'y figurent jamais (ADR 0011).
 */
export interface VehicleLiveStatus {
  vehicle: VehicleSummary;
  driver?: DriverSummary | null;
  shiftId?: Uuid | null;
  availability: DriverAvailability;
  currentRideId?: Uuid | null;
  lastPosition?: PositionPoint | null;
  /** Heure de réception de la dernière position par le serveur. */
  receivedAt?: DateTimeUtc | null;
  /** Vrai si une alerte « tablette silencieuse » est ouverte pour ce véhicule. */
  silent: boolean;
}

/** `components.schemas.VehicleLiveStatusPage`. */
export interface VehicleLiveStatusPage extends PageInfo {
  items: VehicleLiveStatus[];
}
