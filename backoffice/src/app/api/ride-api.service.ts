import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { DateTimeUtc, Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import {
  OperatorRideCreate,
  Ride,
  RideCancellation,
  RideEventPage,
  RideOrigin,
  RidePage,
  RideStatus,
} from './ride.models';

/** Paramètres de `listRideEvents` ; les valeurs absentes ou vides ne sont pas envoyées. */
export interface RideEventQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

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
 * back-office : `listRides` est lu par OPERATOR, FLEET_MANAGER et SUPPORT, pas par ADMIN ;
 * `createOperatorRide` est réservé à OPERATOR, comme `cancelRide` (dont les autres rôles,
 * PASSENGER et DRIVER, relèvent des apps) ; `getRide` est lu par OPERATOR, FLEET_MANAGER et
 * SUPPORT.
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

  /**
   * `getRide` : une course par son identifiant, quels que soient les filtres et la page de la
   * liste. La note du chauffeur (`driver.averageRating`) n'est servie qu'au passager et n'est
   * jamais affichée par le back-office.
   */
  getRide(rideId: Uuid): Observable<Ride> {
    return this.http.get<Ride>(`${API_BASE}/rides/${encodeURIComponent(rideId)}`);
  }

  /**
   * `listRideEvents` : une page des transitions de la course, par ordre chronologique croissant
   * (`sequence`). Rôles au back-office : OPERATOR, FLEET_MANAGER et SUPPORT, comme `getRide` ;
   * course inconnue ou hors de portée : 404.
   */
  listRideEvents(rideId: Uuid, query: RideEventQuery = {}): Observable<RideEventPage> {
    return this.http.get<RideEventPage>(`${API_BASE}/rides/${encodeURIComponent(rideId)}/events`, {
      params: toParams(query),
    });
  }

  /**
   * `createOperatorRide` : course d'origine `OPERATEUR` pour le client qui appelle.
   * `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran (constat 10 de la
   * revue de conformité de #137) : la même clé à chaque renvoi du même corps.
   */
  createOperatorRide(body: OperatorRideCreate, idempotencyKey: string): Observable<Ride> {
    return this.http.post<Ride>(`${API_BASE}/operator/rides`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `cancelRide` : la course passe à `ANNULEE` avec le motif donné, depuis `DEMANDEE`,
   * `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE` ou `SUR_PLACE` (sinon
   * `409 RIDE_NOT_CANCELLABLE`). `Idempotency-Key` obligatoire : la même clé à chaque renvoi du
   * même motif après une coupure, pour que la course ne soit annulée qu'une fois.
   */
  cancelRide(rideId: Uuid, body: RideCancellation, idempotencyKey: string): Observable<Ride> {
    return this.http.post<Ride>(`${API_BASE}/rides/${encodeURIComponent(rideId)}/cancel`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}
