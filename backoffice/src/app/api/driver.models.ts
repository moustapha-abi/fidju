/**
 * Types des services (tag `driver` de `docs/api/openapi.yaml`, version 2.1.0), recopiés champ
 * pour champ : mêmes noms, mêmes champs obligatoires, `null` là où le contrat déclare
 * `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis ici.
 */
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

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
