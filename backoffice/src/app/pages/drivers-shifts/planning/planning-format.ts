import { InjectionToken } from '@angular/core';

import { Driver, PLANNED_SHIFT_STATUSES, PlannedShift } from '../../../api/driver.models';
import { BackofficeRole } from '../../../auth/roles';

/**
 * Rôles du contrat (`x-roles`) des opérations du planning (`listPlannedShifts`,
 * `getPlannedShift`, `createPlannedShift`, `updatePlannedShift`, `cancelPlannedShift`) :
 * gestionnaire de flotte et administrateur.
 */
export const PLANNED_SHIFT_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/**
 * Heure du poste, en millisecondes : jour proposé par défaut au filtre et créneaux encore à venir.
 * Remplacée dans les tests. Le cœur reste seul juge de l'heure (ADR 0038, point 1).
 */
export const PLANNING_CLOCK = new InjectionToken<() => number>('PLANNING_CLOCK', {
  providedIn: 'root',
  factory: () => () => Date.now(),
});

export function plannedShiftStatusKey(status: string): string {
  return (PLANNED_SHIFT_STATUSES as readonly string[]).includes(status)
    ? `plannedShifts.status.${status}`
    : 'plannedShifts.status.unknown';
}

/**
 * Nom d'un chauffeur pour un écran : celui déjà reçu avec la ligne (`knownName`, s'il y en a un),
 * sinon celui de la liste des chauffeurs, sinon `null` (l'écran montre alors l'identifiant).
 * Format commun au planning et à la liste des services : « prénom nom ».
 */
export function driverDisplayName(
  driverId: string,
  knownName: string | null | undefined,
  drivers: readonly Driver[],
): string | null {
  const name = knownName?.trim();
  if (name) {
    return name;
  }
  const found = drivers.find((driver) => driver.id === driverId);
  return found ? `${found.firstName} ${found.lastName}`.trim() || null : null;
}

/**
 * Nom du chauffeur d'un créneau : celui renvoyé avec le créneau (`driverName`), sinon celui de la
 * liste des chauffeurs, sinon `null` (l'écran montre alors l'identifiant).
 */
export function plannedShiftDriverName(
  item: PlannedShift,
  drivers: readonly Driver[],
): string | null {
  return driverDisplayName(item.driverId, item.driverName, drivers);
}

/**
 * Créneau que le back-office propose de modifier ou d'annuler : `PLANNED` et début pas encore
 * atteint à l'heure du poste. Le serveur tranche à l'heure du cœur (`409 PLANNED_SHIFT_NOT_EDITABLE`).
 */
export function isUpcoming(item: PlannedShift, now: number): boolean {
  const start = Date.parse(item.startsAt);
  return item.status === 'PLANNED' && !Number.isNaN(start) && start > now;
}
