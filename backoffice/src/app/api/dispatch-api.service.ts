import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import { Ride, RidePage } from './ride.models';

/** Paramètres de `listUnassignedRides` ; les valeurs absentes ne sont pas envoyées. */
export interface UnassignedRideQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/** `components.schemas.ManualAssignment`. */
export interface ManualAssignment {
  driverId: Uuid;
}

/**
 * Client du dispatch (tag `dispatch` de `docs/api/openapi.yaml`). Rôles (`x-roles`) :
 * `listUnassignedRides` et `assignRideManually` sont réservés à OPERATOR.
 */
@Injectable({ providedIn: 'root' })
export class DispatchApi {
  private readonly http = inject(HttpClient);

  /**
   * `listUnassignedRides` : courses au statut `DISPATCH_OPERATEUR`, des plus anciennes aux plus
   * récentes (ordre du serveur, gardé tel quel).
   */
  listUnassignedRides(query: UnassignedRideQuery = {}): Observable<RidePage> {
    return this.http.get<RidePage>(`${API_BASE}/dispatch/unassigned-rides`, {
      params: toParams(query),
    });
  }

  /**
   * `assignRideManually` : `DISPATCH_OPERATEUR` → `ACCEPTEE` avec le chauffeur choisi et son
   * véhicule. Refus métier : `409 RIDE_NOT_AWAITING_OPERATOR`, `409 DRIVER_NOT_AVAILABLE`.
   * `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran : la même clé à
   * chaque renvoi du même choix après une coupure, pour que la course ne soit attribuée qu'une fois.
   */
  assignRideManually(
    rideId: Uuid,
    body: ManualAssignment,
    idempotencyKey: string,
  ): Observable<Ride> {
    return this.http.put<Ride>(
      `${API_BASE}/dispatch/rides/${encodeURIComponent(rideId)}/assignment`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }
}
