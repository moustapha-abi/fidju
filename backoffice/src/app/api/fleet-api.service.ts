import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { EMPTY, expand, map, Observable, reduce } from 'rxjs';

import {
  MaintenancePlan,
  MaintenancePlanCreate,
  MaintenancePlanPage,
  MaintenancePlanUpdate,
  MaintenanceRecord,
  MaintenanceRecordCreate,
  MaintenanceRecordPage,
  OdometerReading,
  OdometerReadingCorrection,
  OdometerReadingCorrectionCreate,
  OdometerReadingCreate,
  OdometerReadingPage,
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
import { API_BASE, idempotencyHeaders, toParams } from './http-options';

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

export interface MaintenancePlanListQuery {
  cursor?: string;
  limit?: number;
  vehicleId?: Uuid;
  active?: boolean;
}

export interface MaintenanceRecordListQuery {
  cursor?: string;
  limit?: number;
  vehicleId?: Uuid;
  maintenancePlanId?: Uuid;
}

export interface OdometerReadingListQuery {
  cursor?: string;
  limit?: number;
  /** Borne basse incluse (`date-time`, UTC). */
  from?: string;
  /** Borne haute exclue (`date-time`, UTC). */
  to?: string;
}

/**
 * Client du tag `fleet` de `docs/api/openapi.yaml`. Rôles (`x-roles`) :
 * - lecture des véhicules : OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN ;
 * - lecture des tablettes : FLEET_MANAGER, SUPPORT, ADMIN ;
 * - écriture (création, modification, association, dissociation, révocation) : FLEET_MANAGER, ADMIN ;
 * - plans d'entretien et entretiens réalisés, lecture et écriture : FLEET_MANAGER, ADMIN ;
 * - relevés de kilométrage, lecture et saisie : FLEET_MANAGER, ADMIN ; correction : FLEET_MANAGER.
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
   * `assignTabletToVehicle`. Une tablette révoquée est refusée
   * (`409 TABLET_REVOKED_NOT_ASSIGNABLE`, avant tout autre contrôle) ; une tablette déjà associée
   * à un autre véhicule aussi (`409 TABLET_ALREADY_ASSOCIATED`) ; pendant un service ouvert,
   * `409 VEHICLE_IN_SHIFT`.
   */
  assignTablet(tabletId: Uuid, vehicleId: Uuid, idempotencyKey?: string): Observable<Tablet> {
    const body: TabletVehicleAssignment = { vehicleId };
    return this.http.put<Tablet>(`${tabletUrl(tabletId)}/vehicle`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `unassignTabletFromVehicle`. Refusé pendant un service ouvert (`409 VEHICLE_IN_SHIFT`).
   * Admis pour une tablette révoquée, pour poser la tablette de rechange (ADR 0041, point 4).
   */
  unassignTablet(tabletId: Uuid, idempotencyKey?: string): Observable<Tablet> {
    return this.http.delete<Tablet>(`${tabletUrl(tabletId)}/vehicle`, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `revokeTablet` (contrat 3.3.0, ADR 0040 point 9, ADR 0041 points 1 et 2) : blocage définitif
   * d'une tablette volée, sans corps. Idempotente : une tablette déjà révoquée est renvoyée telle
   * quelle, avec la date de la première révocation. Aucune route ne lève une révocation.
   */
  revokeTablet(tabletId: Uuid, idempotencyKey?: string): Observable<Tablet> {
    return this.http.post<Tablet>(`${tabletUrl(tabletId)}/revoke`, null, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** Toutes les pages de `listMaintenancePlans`, en suivant `nextCursor`. */
  listAllMaintenancePlans(
    query: Omit<MaintenancePlanListQuery, 'cursor' | 'limit'> = {},
  ): Observable<MaintenancePlan[]> {
    return collectPages((cursor) =>
      this.listMaintenancePlans({ ...query, cursor, limit: MAX_PAGE_SIZE }),
    );
  }

  /** `listMaintenancePlans` : une page, échéance la plus proche d'abord. */
  listMaintenancePlans(query: MaintenancePlanListQuery = {}): Observable<MaintenancePlanPage> {
    return this.http.get<MaintenancePlanPage>(`${API_BASE}/maintenance-plans`, {
      params: toParams(query),
    });
  }

  /** `createMaintenancePlan` : le plan est créé actif. Véhicule `RETIRED` : `409 VEHICLE_NOT_AVAILABLE`. */
  createMaintenancePlan(
    body: MaintenancePlanCreate,
    idempotencyKey?: string,
  ): Observable<MaintenancePlan> {
    return this.http.post<MaintenancePlan>(`${API_BASE}/maintenance-plans`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `updateMaintenancePlan` : seuls les champs présents changent ; `active: false` désactive. */
  updateMaintenancePlan(
    maintenancePlanId: Uuid,
    body: MaintenancePlanUpdate,
    idempotencyKey?: string,
  ): Observable<MaintenancePlan> {
    return this.http.patch<MaintenancePlan>(
      `${API_BASE}/maintenance-plans/${encodeURIComponent(maintenancePlanId)}`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }

  /** `listMaintenanceRecords` : une page, date de réalisation la plus récente d'abord. */
  listMaintenanceRecords(
    query: MaintenanceRecordListQuery = {},
  ): Observable<MaintenanceRecordPage> {
    return this.http.get<MaintenanceRecordPage>(`${API_BASE}/maintenance-records`, {
      params: toParams(query),
    });
  }

  /**
   * `recordMaintenance`. Kilométrage inférieur au dernier relevé valide : `422 ODOMETER_INVALID` ;
   * plan inactif, terminé ou d'un autre véhicule : `409 MAINTENANCE_PLAN_NOT_APPLICABLE`. Le statut
   * du véhicule ne change pas : il se repasse `ACTIVE` par `updateVehicle`.
   */
  recordMaintenance(
    body: MaintenanceRecordCreate,
    idempotencyKey?: string,
  ): Observable<MaintenanceRecord> {
    return this.http.post<MaintenanceRecord>(`${API_BASE}/maintenance-records`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `listOdometerReadings` : une page des relevés d'un véhicule, date de relevé décroissante. */
  listOdometerReadings(
    vehicleId: Uuid,
    query: OdometerReadingListQuery = {},
  ): Observable<OdometerReadingPage> {
    return this.http.get<OdometerReadingPage>(odometerUrl(vehicleId), { params: toParams(query) });
  }

  /**
   * `recordOdometerReading` : relevé manuel. Kilométrage inférieur au dernier relevé valide :
   * `422 ODOMETER_INVALID` ; un relevé erroné se corrige par `correctOdometerReading`.
   */
  recordOdometerReading(
    vehicleId: Uuid,
    body: OdometerReadingCreate,
    idempotencyKey?: string,
  ): Observable<OdometerReading> {
    return this.http.post<OdometerReading>(odometerUrl(vehicleId), body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `correctOdometerReading` (gestionnaire de flotte seul) : le relevé visé passe `INVALIDATED`
   * et un relevé de remplacement (`CORRECTION`) est créé. Relevé déjà invalidé :
   * `409 ODOMETER_READING_ALREADY_INVALIDATED` ; valeur hors de l'intervalle des relevés valides
   * voisins : `422 ODOMETER_INVALID`.
   */
  correctOdometerReading(
    vehicleId: Uuid,
    odometerReadingId: Uuid,
    body: OdometerReadingCorrectionCreate,
    idempotencyKey?: string,
  ): Observable<OdometerReadingCorrection> {
    return this.http.post<OdometerReadingCorrection>(
      `${odometerUrl(vehicleId)}/${encodeURIComponent(odometerReadingId)}/correction`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }
}

function odometerUrl(vehicleId: Uuid): string {
  return `${API_BASE}/vehicles/${encodeURIComponent(vehicleId)}/odometer-readings`;
}

function tabletUrl(tabletId: Uuid): string {
  return `${API_BASE}/tablets/${encodeURIComponent(tabletId)}`;
}

/** Toutes les pages d'une liste paginée par curseur (`nextCursor`), dans la limite `MAX_PAGES`. */
export function collectPages<T>(
  fetchPage: (cursor?: string) => Observable<{ items: T[]; nextCursor: string | null }>,
): Observable<T[]> {
  let pages = 0;
  return fetchPage().pipe(
    expand((page) => (page.nextCursor && ++pages < MAX_PAGES ? fetchPage(page.nextCursor) : EMPTY)),
    map((page) => page.items),
    reduce((all, items) => all.concat(items), [] as T[]),
  );
}
