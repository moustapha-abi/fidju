import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { EMPTY, expand, Observable, reduce } from 'rxjs';

import { Alert, AlertAcknowledgement, AlertPage, AlertStatus, AlertType } from './alert.models';
import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders } from './http-options';

/** Filtres de `listAlerts`. */
export interface AlertQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  /** Un ou plusieurs statuts (paramètre répété, `explode: true`). */
  status?: readonly AlertStatus[];
  /** Un ou plusieurs types (paramètre répété, `explode: true`). */
  type?: readonly AlertType[];
  vehicleId?: string;
}

/** Taille de page demandée pour lire toutes les alertes (maximum du contrat). */
export const ALERT_PAGE_SIZE = 100;

/**
 * Paramètres de `listAlerts` : `status` et `type` répétés une fois par valeur
 * (`?status=OPEN&status=ACKNOWLEDGED`), les valeurs absentes ou vides ne sont pas envoyées.
 */
function alertParams(query: AlertQuery): HttpParams {
  let params = new HttpParams();
  if (query.cursor) {
    params = params.set('cursor', query.cursor);
  }
  if (query.limit !== undefined) {
    params = params.set('limit', String(query.limit));
  }
  for (const status of query.status ?? []) {
    params = params.append('status', status);
  }
  for (const type of query.type ?? []) {
    params = params.append('type', type);
  }
  if (query.vehicleId) {
    params = params.set('vehicleId', query.vehicleId);
  }
  return params;
}

/**
 * Client des alertes (tag `tracking` de `docs/api/openapi.yaml`). Rôles (`x-roles`) de
 * `listAlerts` et `getAlert` : OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN ; le serveur retire de la
 * réponse les types qu'un rôle ne peut pas voir. `getAlert` n'a pas encore d'usage à l'écran.
 * `acknowledgeAlert` : OPERATOR, FLEET_MANAGER, ADMIN (`ALERT_ACKNOWLEDGE_ROLES`).
 */
@Injectable({ providedIn: 'root' })
export class AlertApi {
  private readonly http = inject(HttpClient);

  /** `listAlerts` : une page, de la plus récente à la plus ancienne (tri du serveur). */
  listAlerts(query: AlertQuery = {}): Observable<AlertPage> {
    return this.http.get<AlertPage>(`${API_BASE}/alerts`, { params: alertParams(query) });
  }

  /**
   * Toutes les alertes qui répondent aux filtres, page après page (curseur `nextCursor`), dans
   * l'ordre du serveur. Un curseur déjà reçu arrête la lecture : un serveur qui renverrait
   * toujours le même ne boucle pas.
   */
  listAllAlerts(query: Omit<AlertQuery, 'cursor' | 'limit'> = {}): Observable<Alert[]> {
    const seen = new Set<string>();
    return this.listAlerts({ ...query, limit: ALERT_PAGE_SIZE }).pipe(
      expand((page) => {
        const cursor = page.nextCursor;
        if (!cursor || seen.has(cursor)) {
          return EMPTY;
        }
        seen.add(cursor);
        return this.listAlerts({ ...query, cursor, limit: ALERT_PAGE_SIZE });
      }),
      reduce((items, page) => [...items, ...page.items], [] as Alert[]),
    );
  }

  /**
   * `acknowledgeAlert` : passe l'alerte `OPEN` à `ACKNOWLEDGED` et rend l'alerte à jour. Sans
   * commentaire, le corps est vide (`{}`). La clé `Idempotency-Key` est gardée par l'appelant pour
   * un renvoi après une coupure.
   */
  acknowledgeAlert(
    alertId: Uuid,
    body: AlertAcknowledgement,
    idempotencyKey?: string,
  ): Observable<Alert> {
    return this.http.post<Alert>(
      `${API_BASE}/alerts/${encodeURIComponent(alertId)}/acknowledge`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }
}
