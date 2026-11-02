import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

import { Driver, DriverAvailability, DriverPage, ShiftPage, ShiftStatus } from './driver.models';
import { DateTimeUtc, Uuid } from './fleet.models';
import { API_BASE, toParams } from './http-options';

/** Paramètres de `listShifts` ; les valeurs absentes ne sont pas envoyées. */
export interface ShiftListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  status?: ShiftStatus;
  driverId?: Uuid;
  vehicleId?: Uuid;
  /** Borne basse incluse (UTC). */
  from?: DateTimeUtc;
  /** Borne haute exclue (UTC). */
  to?: DateTimeUtc;
}

/** Paramètres de `listDrivers` ; les valeurs absentes ne sont pas envoyées. */
export interface DriverListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  availability?: DriverAvailability;
}

/**
 * Chauffeur gardé par le back-office : les seuls champs du type `Driver` du client. Tout autre
 * champ reçu, `averageRating` compris (ADR 0033), est écarté ici, avant tout affichage. Le numéro
 * de téléphone du chauffeur n'est pas repris non plus : aucun écran ne s'en sert (minimisation).
 */
function keptFields(item: Driver): Driver {
  const driver: Driver = {
    id: item.id,
    firstName: item.firstName,
    lastName: item.lastName,
    employeeNumber: item.employeeNumber,
    availability: item.availability,
    enabled: item.enabled,
  };
  if (item.currentShiftId !== undefined) {
    driver.currentShiftId = item.currentShiftId;
  }
  if (item.currentVehicle !== undefined) {
    driver.currentVehicle = item.currentVehicle;
  }
  return driver;
}

/**
 * Client des chauffeurs et de leurs services (tag `driver` de `docs/api/openapi.yaml`). Rôles
 * (`x-roles`) : `listShifts` est lu par OPERATOR, FLEET_MANAGER et ADMIN ; `listDrivers` par
 * OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN.
 */
@Injectable({ providedIn: 'root' })
export class DriverApi {
  private readonly http = inject(HttpClient);

  /** `listShifts` : une page, triée par heure d'ouverture décroissante par le serveur. */
  listShifts(query: ShiftListQuery = {}): Observable<ShiftPage> {
    return this.http.get<ShiftPage>(`${API_BASE}/shifts`, { params: toParams(query) });
  }

  /**
   * `listDrivers` : une page de chauffeurs, triée par nom par le serveur, filtrée au besoin sur la
   * disponibilité. La note moyenne (`averageRating`) est retirée de chaque élément, quel que soit
   * le rôle : l'écran d'attribution ne la montre jamais et ne trie jamais sur elle (ADR 0033).
   */
  listDrivers(query: DriverListQuery = {}): Observable<DriverPage> {
    return this.http.get<DriverPage>(`${API_BASE}/drivers`, { params: toParams(query) }).pipe(
      map((page) => ({
        nextCursor: page.nextCursor ?? null,
        items: (page.items ?? []).map(keptFields),
      })),
    );
  }
}
