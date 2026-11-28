import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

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
 * `components.schemas.DispatchSettings` : trois entiers `int32`, minimum 1, tous obligatoires.
 * Le contrat ne fixe aucune valeur par défaut ni aucun maximum métier.
 */
export interface DispatchSettings {
  /** Rayon de recherche des chauffeurs autour du départ, en mètres. */
  searchRadiusMeters: number;
  /** Délai de réponse d'un chauffeur à une proposition, en secondes. */
  offerTimeoutSeconds: number;
  /** Nombre maximal de propositions avant bascule en dispatch opérateur. */
  maxAttempts: number;
}

/** Bornes du contrat : `minimum: 1` et `format: int32` (aucun plafond métier). */
export const DISPATCH_SETTINGS_LIMITS = { min: 1, max: 2_147_483_647 } as const;

/** Réponse de `updateDispatchSettings` et indication d'un rejeu de la réponse mémorisée. */
export interface DispatchSettingsSaved {
  readonly settings: DispatchSettings;
  /**
   * En-tête `Idempotent-Replayed: true` : réponse mémorisée de la requête d'origine. Elle rend les
   * valeurs de cette requête, pas forcément celles en vigueur : l'écran les relit par `GET`.
   */
  readonly replayed: boolean;
}

/**
 * Client du dispatch (tag `dispatch` de `docs/api/openapi.yaml`). Rôles (`x-roles`) :
 * `listUnassignedRides` et `assignRideManually` sont réservés à OPERATOR ;
 * `getDispatchSettings` : OPERATOR et ADMIN ; `updateDispatchSettings` : ADMIN seul.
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

  /**
   * `getDispatchSettings` : paramètres d'attribution en vigueur. Jamais saisis :
   * `404 DISPATCH_SETTINGS_NOT_SET` (le contrat ne fixe aucune valeur par défaut).
   */
  getDispatchSettings(): Observable<DispatchSettings> {
    return this.http.get<DispatchSettings>(`${API_BASE}/admin/dispatch/settings`);
  }

  /**
   * `updateDispatchSettings` : les trois valeurs ensemble, qui remplacent l'ensemble des paramètres
   * en vigueur. `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran.
   * Refus : `400` (validation), `422 IDEMPOTENCY_KEY_REUSED`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
   */
  updateDispatchSettings(
    body: DispatchSettings,
    idempotencyKey?: string,
  ): Observable<DispatchSettingsSaved> {
    return this.http
      .put<DispatchSettings>(`${API_BASE}/admin/dispatch/settings`, body, {
        headers: idempotencyHeaders(idempotencyKey),
        observe: 'response',
      })
      .pipe(
        map((response) => ({
          settings: response.body as DispatchSettings,
          replayed: response.headers.get('Idempotent-Replayed') === 'true',
        })),
      );
  }
}
