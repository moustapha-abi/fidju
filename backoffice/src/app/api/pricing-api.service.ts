import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import {
  Fare,
  FareRecord,
  FareRecordPage,
  FareUpdate,
  PriceEstimate,
  PriceEstimateRequest,
} from './pricing.models';

export interface FareHistoryQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/**
 * Client du tarif unique (tag `pricing` de `docs/api/openapi.yaml`, ADR 0007). Rôles
 * (`x-roles`) :
 * - `getCurrentFare` : PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN ;
 * - `updateFare` et `listFareHistory` : ADMIN seul ;
 * - `createPriceEstimate` : PASSENGER, OPERATOR, DRIVER (au back-office, l'opérateur seul).
 */
@Injectable({ providedIn: 'root' })
export class PricingApi {
  private readonly http = inject(HttpClient);

  /** `getCurrentFare` : tarif unique en vigueur. */
  getCurrentFare(): Observable<Fare> {
    return this.http.get<Fare>(`${API_BASE}/pricing/fare`);
  }

  /**
   * `updateFare` : nouveau montant, en vigueur dès son enregistrement et pour les seules courses
   * créées ensuite. `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran.
   */
  updateFare(body: FareUpdate, idempotencyKey?: string): Observable<FareRecord> {
    return this.http.put<FareRecord>(`${API_BASE}/admin/pricing/fare`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `listFareHistory` : une page, du plus récent au plus ancien. */
  listFareHistory(query: FareHistoryQuery = {}): Observable<FareRecordPage> {
    return this.http.get<FareRecordPage>(`${API_BASE}/admin/pricing/fares`, {
      params: toParams(query),
    });
  }

  /**
   * `createPriceEstimate` : tarif unique en vigueur pour un départ et une arrivée dans la zone de
   * service (`422 OUTSIDE_SERVICE_AREA` sinon). `Idempotency-Key` obligatoire dans le contrat.
   */
  createPriceEstimate(
    body: PriceEstimateRequest,
    idempotencyKey: string,
  ): Observable<PriceEstimate> {
    return this.http.post<PriceEstimate>(`${API_BASE}/pricing/estimates`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}
