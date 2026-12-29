import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import { PromoCode, PromoCodeCreate, PromoCodePage, PromoCodeUpdate } from './promo-code.models';

export interface PromoCodeListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  active?: boolean;
  /** Recherche exacte du code, insensible à la casse. */
  code?: string;
}

const URL = `${API_BASE}/admin/promo-codes`;

/**
 * Client des codes promotionnels (L1-PRC-02), contrat 3.35.0. Rôle (`x-roles`) des quatre
 * opérations : ADMIN seul.
 */
@Injectable({ providedIn: 'root' })
export class PromoCodeApi {
  private readonly http = inject(HttpClient);

  /** `listPromoCodes` : une page, du plus récemment créé au plus ancien. */
  listPromoCodes(query: PromoCodeListQuery = {}): Observable<PromoCodePage> {
    return this.http.get<PromoCodePage>(URL, { params: toParams(query) });
  }

  /** `getPromoCode`. */
  getPromoCode(promoCodeId: Uuid): Observable<PromoCode> {
    return this.http.get<PromoCode>(`${URL}/${encodeURIComponent(promoCodeId)}`);
  }

  /** `createPromoCode` : `409 PROMO_CODE_ALREADY_EXISTS` si le code est déjà pris. */
  createPromoCode(body: PromoCodeCreate, idempotencyKey?: string): Observable<PromoCode> {
    return this.http.post<PromoCode>(URL, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `updatePromoCode` : modification, activation ou désactivation
   * (`409 PROMO_CODE_NOT_EDITABLE` pour la réduction d'un code déjà utilisé).
   */
  updatePromoCode(
    promoCodeId: Uuid,
    body: PromoCodeUpdate,
    idempotencyKey?: string,
  ): Observable<PromoCode> {
    return this.http.patch<PromoCode>(`${URL}/${encodeURIComponent(promoCodeId)}`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}
