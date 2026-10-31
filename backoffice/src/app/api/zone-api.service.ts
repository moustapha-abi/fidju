import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { EMPTY, expand, Observable, reduce } from 'rxjs';

import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import { Zone, ZoneCreate, ZonePage, ZoneType, ZoneUpdate } from './zone.models';

export interface ZoneQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  type?: ZoneType;
}

/** Taille de page demandée pour lire toutes les zones (maximum du contrat). */
export const ZONE_PAGE_SIZE = 100;

/**
 * Client des zones (tag `tracking` de `docs/api/openapi.yaml`, L1-TRK-03). Rôles (`x-roles`) :
 * - `listZones` : PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN ;
 * - `createZone` et `updateZone` : FLEET_MANAGER, ADMIN.
 * Le contrat ne prévoit pas de suppression de zone.
 */
@Injectable({ providedIn: 'root' })
export class ZoneApi {
  private readonly http = inject(HttpClient);

  /** `listZones` : une page, triée par nom. */
  listZones(query: ZoneQuery = {}): Observable<ZonePage> {
    return this.http.get<ZonePage>(`${API_BASE}/zones`, { params: toParams(query) });
  }

  /**
   * Toutes les zones, page après page (curseur `nextCursor`), dans l'ordre du serveur. Un curseur
   * déjà reçu arrête la lecture : un serveur qui renverrait toujours le même ne boucle pas.
   */
  listAllZones(): Observable<Zone[]> {
    const seen = new Set<string>();
    return this.listZones({ limit: ZONE_PAGE_SIZE }).pipe(
      expand((page) => {
        const cursor = page.nextCursor;
        if (!cursor || seen.has(cursor)) {
          return EMPTY;
        }
        seen.add(cursor);
        return this.listZones({ cursor, limit: ZONE_PAGE_SIZE });
      }),
      reduce((zones, page) => [...zones, ...page.items], [] as Zone[]),
    );
  }

  /**
   * `createZone` (action journalisée). `Idempotency-Key` facultatif dans le contrat, toujours
   * envoyé par l'écran. Polygone invalide : `422 ZONE_GEOMETRY_INVALID`.
   */
  createZone(body: ZoneCreate, idempotencyKey?: string): Observable<Zone> {
    return this.http.post<Zone>(`${API_BASE}/zones`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `updateZone` : remplace le nom et le polygone ; le type ne change pas (action journalisée). */
  updateZone(zoneId: string, body: ZoneUpdate, idempotencyKey?: string): Observable<Zone> {
    return this.http.put<Zone>(`${API_BASE}/zones/${encodeURIComponent(zoneId)}`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}
