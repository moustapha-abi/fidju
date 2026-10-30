import { HttpHeaders, HttpParams } from '@angular/common/http';

/** Préfixe des routes du cœur, sur la même origine que le back-office. */
export const API_BASE = '/api/v1';

/** En-tête `Idempotency-Key` du contrat, seulement quand une clé est fournie. */
export function idempotencyHeaders(key?: string): HttpHeaders {
  return key ? new HttpHeaders({ 'Idempotency-Key': key }) : new HttpHeaders();
}

/** Paramètres de requête : les valeurs absentes ou vides ne sont pas envoyées. */
export function toParams(query: object): HttpParams {
  let params = new HttpParams();
  for (const [name, value] of Object.entries(query) as [string, unknown][]) {
    if (value !== undefined && value !== null && value !== '') {
      params = params.set(name, String(value));
    }
  }
  return params;
}
