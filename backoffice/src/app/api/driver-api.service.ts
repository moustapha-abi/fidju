import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { ShiftPage, ShiftStatus } from './driver.models';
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

/**
 * Client des services des chauffeurs (tag `driver` de `docs/api/openapi.yaml`). Rôles
 * (`x-roles`) : `listShifts` est lu par OPERATOR, FLEET_MANAGER et ADMIN.
 */
@Injectable({ providedIn: 'root' })
export class DriverApi {
  private readonly http = inject(HttpClient);

  /** `listShifts` : une page, triée par heure d'ouverture décroissante par le serveur. */
  listShifts(query: ShiftListQuery = {}): Observable<ShiftPage> {
    return this.http.get<ShiftPage>(`${API_BASE}/shifts`, { params: toParams(query) });
  }
}
