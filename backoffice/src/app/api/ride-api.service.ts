import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { DateTimeUtc, Uuid } from './fleet.models';
import { API_BASE, toParams } from './http-options';
import { RideOrigin, RidePage, RideStatus } from './ride.models';

/**
 * Paramètres de `listRides` utilisés par le back-office ; les valeurs absentes ou vides ne sont pas
 * envoyées. Le filtre `customerPhone` n'est pas repris : aucun numéro ne part dans une URL.
 */
export interface RideListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  /** Un ou plusieurs statuts (`style: form`, `explode: true` : un paramètre par statut). */
  status?: readonly RideStatus[];
  origin?: RideOrigin;
  driverId?: Uuid;
  vehicleId?: Uuid;
  shiftId?: Uuid;
  /** Borne basse incluse (UTC). */
  from?: DateTimeUtc;
  /** Borne haute exclue (UTC). */
  to?: DateTimeUtc;
}

/**
 * Client des courses (tag `ride` de `docs/api/openapi.yaml`). Rôles (`x-roles`) côté
 * back-office : `listRides` est lu par OPERATOR, FLEET_MANAGER et SUPPORT, pas par ADMIN.
 */
@Injectable({ providedIn: 'root' })
export class RideApi {
  private readonly http = inject(HttpClient);

  /** `listRides` : une page, triée par date de création décroissante par le serveur. */
  listRides(query: RideListQuery = {}): Observable<RidePage> {
    const { status, ...rest } = query;
    let params: HttpParams = toParams(rest);
    for (const value of status ?? []) {
      params = params.append('status', value);
    }
    return this.http.get<RidePage>(`${API_BASE}/rides`, { params });
  }
}
