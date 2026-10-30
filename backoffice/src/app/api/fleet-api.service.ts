import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { EMPTY, expand, map, Observable, reduce } from 'rxjs';

import {
  Tablet,
  TabletCreate,
  TabletPage,
  TabletUpdate,
  TabletVehicleAssignment,
  Uuid,
  Vehicle,
  VehicleCreate,
  VehiclePage,
  VehicleStatus,
  VehicleUpdate,
} from './fleet.models';

/** Préfixe des routes du cœur, sur la même origine que le back-office. */
export const API_BASE = '/api/v1';

/** Taille de page maximale du contrat (`components.parameters.Limit`). */
export const MAX_PAGE_SIZE = 100;

/** Garde-fou contre un curseur qui ne finirait jamais (100 pages de 100 éléments). */
const MAX_PAGES = 100;

export interface VehicleListQuery {
  cursor?: string;
  limit?: number;
  status?: VehicleStatus;
}

export interface TabletListQuery {
  cursor?: string;
  limit?: number;
  associated?: boolean;
}

/**
 * Client du tag `fleet` de `docs/api/openapi.yaml`. Rôles (`x-roles`) :
 * - lecture des véhicules : OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN ;
 * - lecture des tablettes : FLEET_MANAGER, SUPPORT, ADMIN ;
 * - écriture (création, modification, association, dissociation) : FLEET_MANAGER, ADMIN.
 */
@Injectable({ providedIn: 'root' })
export class FleetApi {
  private readonly http = inject(HttpClient);

  /** `listVehicles` : une page, tri par immatriculation. */
  listVehicles(query: VehicleListQuery = {}): Observable<VehiclePage> {
    return this.http.get<VehiclePage>(`${API_BASE}/vehicles`, { params: toParams(query) });
  }

  /** Toutes les pages de `listVehicles`, en suivant `nextCursor`. */
  listAllVehicles(status?: VehicleStatus): Observable<Vehicle[]> {
    return collectPages((cursor) =>
      this.listVehicles({ cursor, limit: MAX_PAGE_SIZE, ...(status ? { status } : {}) }),
    );
  }

  /** `getVehicle`. */
  getVehicle(vehicleId: Uuid): Observable<Vehicle> {
    return this.http.get<Vehicle>(`${API_BASE}/vehicles/${encodeURIComponent(vehicleId)}`);
  }

  /** `createVehicle`. */
  createVehicle(body: VehicleCreate, idempotencyKey?: string): Observable<Vehicle> {
    return this.http.post<Vehicle>(`${API_BASE}/vehicles`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `updateVehicle` : seuls les champs présents sont modifiés. */
  updateVehicle(
    vehicleId: Uuid,
    body: VehicleUpdate,
    idempotencyKey?: string,
  ): Observable<Vehicle> {
    return this.http.patch<Vehicle>(`${API_BASE}/vehicles/${encodeURIComponent(vehicleId)}`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `listTablets` : une page, tri par date d'enregistrement décroissante. */
  listTablets(query: TabletListQuery = {}): Observable<TabletPage> {
    return this.http.get<TabletPage>(`${API_BASE}/tablets`, { params: toParams(query) });
  }

  /** Toutes les pages de `listTablets`, en suivant `nextCursor`. */
  listAllTablets(associated?: boolean): Observable<Tablet[]> {
    return collectPages((cursor) =>
      this.listTablets({
        cursor,
        limit: MAX_PAGE_SIZE,
        ...(associated === undefined ? {} : { associated }),
      }),
    );
  }

  /** `getTablet`. */
  getTablet(tabletId: Uuid): Observable<Tablet> {
    return this.http.get<Tablet>(`${API_BASE}/tablets/${encodeURIComponent(tabletId)}`);
  }

  /** `createTablet` : la tablette est créée sans véhicule. */
  createTablet(body: TabletCreate, idempotencyKey?: string): Observable<Tablet> {
    return this.http.post<Tablet>(`${API_BASE}/tablets`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `updateTablet` : modèle, SIM, version de l'application. */
  updateTablet(tabletId: Uuid, body: TabletUpdate, idempotencyKey?: string): Observable<Tablet> {
    return this.http.patch<Tablet>(`${API_BASE}/tablets/${encodeURIComponent(tabletId)}`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `assignTabletToVehicle`. Une tablette déjà associée à un autre véhicule est refusée
   * (`409 TABLET_ALREADY_ASSOCIATED`) ; pendant un service ouvert, `409 VEHICLE_IN_SHIFT`.
   */
  assignTablet(tabletId: Uuid, vehicleId: Uuid, idempotencyKey?: string): Observable<Tablet> {
    const body: TabletVehicleAssignment = { vehicleId };
    return this.http.put<Tablet>(`${tabletUrl(tabletId)}/vehicle`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `unassignTabletFromVehicle`. Refusé pendant un service ouvert (`409 VEHICLE_IN_SHIFT`). */
  unassignTablet(tabletId: Uuid, idempotencyKey?: string): Observable<Tablet> {
    return this.http.delete<Tablet>(`${tabletUrl(tabletId)}/vehicle`, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}

function tabletUrl(tabletId: Uuid): string {
  return `${API_BASE}/tablets/${encodeURIComponent(tabletId)}`;
}

function idempotencyHeaders(key?: string): HttpHeaders {
  return key ? new HttpHeaders({ 'Idempotency-Key': key }) : new HttpHeaders();
}

function toParams(query: VehicleListQuery | TabletListQuery): HttpParams {
  let params = new HttpParams();
  for (const [name, value] of Object.entries(query) as [string, unknown][]) {
    if (value !== undefined && value !== '') {
      params = params.set(name, String(value));
    }
  }
  return params;
}

function collectPages<T>(
  fetchPage: (cursor?: string) => Observable<{ items: T[]; nextCursor: string | null }>,
): Observable<T[]> {
  let pages = 0;
  return fetchPage().pipe(
    expand((page) => (page.nextCursor && ++pages < MAX_PAGES ? fetchPage(page.nextCursor) : EMPTY)),
    map((page) => page.items),
    reduce((all, items) => all.concat(items), [] as T[]),
  );
}
