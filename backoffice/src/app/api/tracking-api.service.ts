import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { EMPTY, expand, map, Observable, reduce } from 'rxjs';

import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import { TrackingSettings, TrackingSettingsSaved } from './tracking-settings.models';
import { VehicleLiveStatus, VehicleLiveStatusPage } from './tracking.models';

export interface VehicleLiveStatusQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/** Taille de page demandée pour lire tous les véhicules (maximum du contrat). */
export const VEHICLE_LIVE_STATUS_PAGE_SIZE = 100;

/**
 * Client de l'état en direct des véhicules (tag `tracking` de `docs/api/openapi.yaml`,
 * L1-TRK-01). Rôles (`x-roles`) de `listLatestVehiclePositions` : OPERATOR, FLEET_MANAGER,
 * SUPPORT, ADMIN ; de `getTrackingSettings` : FLEET_MANAGER et ADMIN ; de
 * `updateTrackingSettings` : ADMIN seul.
 */
@Injectable({ providedIn: 'root' })
export class TrackingApi {
  private readonly http = inject(HttpClient);

  /** `listLatestVehiclePositions` : une page, triée par immatriculation par le serveur. */
  listLatestVehiclePositions(
    query: VehicleLiveStatusQuery = {},
  ): Observable<VehicleLiveStatusPage> {
    return this.http.get<VehicleLiveStatusPage>(`${API_BASE}/tracking/vehicles/positions/latest`, {
      params: toParams(query),
    });
  }

  /**
   * Tous les véhicules, page après page (curseur `nextCursor`), dans l'ordre du serveur. Un
   * curseur déjà reçu arrête la lecture : un serveur qui renverrait toujours le même ne boucle pas.
   */
  listAllLatestVehiclePositions(): Observable<VehicleLiveStatus[]> {
    const seen = new Set<string>();
    return this.listLatestVehiclePositions({ limit: VEHICLE_LIVE_STATUS_PAGE_SIZE }).pipe(
      expand((page) => {
        const cursor = page.nextCursor;
        if (!cursor || seen.has(cursor)) {
          return EMPTY;
        }
        seen.add(cursor);
        return this.listLatestVehiclePositions({
          cursor,
          limit: VEHICLE_LIVE_STATUS_PAGE_SIZE,
        });
      }),
      reduce((items, page) => [...items, ...page.items], [] as VehicleLiveStatus[]),
    );
  }

  /**
   * `getTrackingSettings` : paramètres en vigueur. Jamais saisis : `404 TRACKING_SETTINGS_NOT_SET`
   * (le contrat ne fixe aucune valeur par défaut).
   */
  getTrackingSettings(): Observable<TrackingSettings> {
    return this.http.get<TrackingSettings>(`${API_BASE}/admin/tracking/settings`);
  }

  /**
   * `updateTrackingSettings` : les cinq valeurs ensemble, qui remplacent l'ensemble des
   * paramètres. `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran.
   * Refus : `400 VALIDATION_ERROR`, `422 IDEMPOTENCY_KEY_REUSED`,
   * `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
   */
  updateTrackingSettings(
    body: TrackingSettings,
    idempotencyKey?: string,
  ): Observable<TrackingSettingsSaved> {
    return this.http
      .put<TrackingSettings>(`${API_BASE}/admin/tracking/settings`, body, {
        headers: idempotencyHeaders(idempotencyKey),
        observe: 'response',
      })
      .pipe(
        map((response) => ({
          settings: response.body as TrackingSettings,
          replayed: response.headers.get('Idempotent-Replayed') === 'true',
        })),
      );
  }
}
