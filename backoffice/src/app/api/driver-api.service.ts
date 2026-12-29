import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

import {
  CashHandover,
  CashHandoverPage,
  CashHandoverPayment,
  CashHandoverPaymentPage,
  CashHandoverStatus,
  CashPaymentLine,
  CashHandoverValidation,
  Driver,
  DriverAvailability,
  DriverPage,
  DriverSettings,
  DriverSettingsSaved,
  PlannedShift,
  PlannedShiftCreate,
  PlannedShiftPage,
  PlannedShiftStatus,
  PlannedShiftUpdate,
  RatedDriver,
  RatedDriverPage,
  ShiftManagerClose,
  ShiftPage,
  ShiftStatus,
  ShiftSummary,
} from './driver.models';
import { collectPages, MAX_PAGE_SIZE } from './fleet-api.service';
import { DateTimeUtc, Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';

/** Paramètres de `listPlannedShifts` ; les valeurs absentes ne sont pas envoyées. */
export interface PlannedShiftListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  driverId?: Uuid;
  vehicleId?: Uuid;
  status?: PlannedShiftStatus;
  /** Borne basse incluse (UTC). */
  from?: DateTimeUtc;
  /** Borne haute exclue (UTC). */
  to?: DateTimeUtc;
}

/** Paramètres de `listShifts` ; les valeurs absentes ne sont pas envoyées. */
export interface ShiftListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  status?: ShiftStatus;
  driverId?: Uuid;
  vehicleId?: Uuid;
  /** Borne basse incluse (UTC). */
  from?: DateTimeUtc;
  /** Borne haute exclue (UTC). */
  to?: DateTimeUtc;
}

/** Paramètres de `listCashHandovers` ; les valeurs absentes ne sont pas envoyées. */
export interface CashHandoverListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  status?: CashHandoverStatus;
  driverId?: Uuid;
}

/** Paramètres de `listCashHandoverPayments` ; les valeurs absentes ne sont pas envoyées. */
export interface CashHandoverPaymentListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/** Paramètres de `listDrivers` ; les valeurs absentes ne sont pas envoyées. */
export interface DriverListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  availability?: DriverAvailability;
}

/**
 * Chauffeur gardé par le back-office : les seuls champs du type `Driver` du client. Tout autre
 * champ reçu, `averageRating` compris (ADR 0033), est écarté ici, avant tout affichage. Le numéro
 * de téléphone du chauffeur n'est pas repris non plus : aucun écran ne s'en sert (minimisation).
 */
function keptFields(item: Driver): Driver {
  const driver: Driver = {
    id: item.id,
    firstName: item.firstName,
    lastName: item.lastName,
    employeeNumber: item.employeeNumber,
    availability: item.availability,
    enabled: item.enabled,
  };
  if (item.currentShiftId !== undefined) {
    driver.currentShiftId = item.currentShiftId;
  }
  if (item.currentVehicle !== undefined) {
    driver.currentVehicle = item.currentVehicle;
  }
  return driver;
}

/** Tolérance de la comparaison au dixième (erreur de représentation des nombres flottants). */
const TENTH_TOLERANCE = 1e-9;

/**
 * Note du contrat : nombre de 1 à 5, déjà arrondi au dixième par le serveur. Le client ne
 * l'arrondit jamais : une valeur qui n'est pas un multiple de 0,1 est hors contrat.
 */
function isContractRating(value: unknown): value is number {
  if (typeof value !== 'number' || !Number.isFinite(value) || value < 1 || value > 5) {
    return false;
  }
  const tenths = value * 10;
  return Math.abs(Math.round(tenths) - tenths) < TENTH_TOLERANCE;
}

/**
 * Chauffeur gardé pour le gestionnaire de flotte et l'administrateur : les champs de `keptFields`
 * et la note moyenne reçue, telle quelle. Une note absente ou hors contrat (pas un nombre, hors de
 * l'intervalle 1 à 5, ou pas un multiple de 0,1) est rendue `null` : elle n'est jamais arrondie
 * ni recalculée ici.
 */
function keptFieldsWithRating(item: Driver & { averageRating?: unknown }): RatedDriver {
  const rating = item.averageRating;
  return { ...keptFields(item), averageRating: isContractRating(rating) ? rating : null };
}

/**
 * Client des chauffeurs et de leurs services (tag `driver` de `docs/api/openapi.yaml`). Rôles
 * (`x-roles`) : `listShifts` est lu par OPERATOR, FLEET_MANAGER et ADMIN ; `listDrivers` par
 * OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN ; les créneaux planifiés (`*PlannedShift*`) par
 * FLEET_MANAGER et ADMIN seulement ; `getShiftSummary`, `listCashHandovers` et `getCashHandover`
 * par FLEET_MANAGER et ADMIN au back-office (le chauffeur lit les siens depuis la tablette) ;
 * `listCashHandoverPayments` par FLEET_MANAGER et ADMIN seulement ; `validateCashHandover` par
 * FLEET_MANAGER seul.
 */
@Injectable({ providedIn: 'root' })
export class DriverApi {
  private readonly http = inject(HttpClient);

  /** `listShifts` : une page, triée par heure d'ouverture décroissante par le serveur. */
  listShifts(query: ShiftListQuery = {}): Observable<ShiftPage> {
    return this.http.get<ShiftPage>(`${API_BASE}/shifts`, { params: toParams(query) });
  }

  /** `getShiftSummary` : récapitulatif d'un service, ouvert ou fermé. */
  getShiftSummary(shiftId: Uuid): Observable<ShiftSummary> {
    return this.http.get<ShiftSummary>(`${API_BASE}/shifts/${encodeURIComponent(shiftId)}/summary`);
  }

  /**
   * `closeShiftByManager` (FLEET_MANAGER seul, ADR 0021) : ferme le service oublié d'un chauffeur.
   * Refus : `404`, `409 NO_OPEN_SHIFT`, `422 ODOMETER_INVALID`, `409 RIDE_IN_PROGRESS`,
   * `409 WAVE_PAYMENT_PENDING` (avec `pendingWaveRides`).
   */
  closeShiftByManager(
    shiftId: Uuid,
    body: ShiftManagerClose,
    idempotencyKey?: string,
  ): Observable<ShiftSummary> {
    return this.http.post<ShiftSummary>(
      `${API_BASE}/shifts/${encodeURIComponent(shiftId)}/close`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }

  /**
   * Numéro de téléphone d'un chauffeur, pour le seul volet de fermeture d'un service, ouvert au
   * seul `FLEET_MANAGER` (maquette, proposition 64). Le contrat n'a pas de lecture d'un chauffeur :
   * les pages de `listDrivers` sont suivies jusqu'à lui, et seul son numéro est rendu (`null` s'il
   * n'est pas renseigné). Chauffeur absent de la liste : erreur. Rien n'est gardé ici, et les
   * autres lectures continuent d'écarter le numéro.
   */
  getDriverPhoneNumber(driverId: Uuid): Observable<string | null> {
    return collectPages((cursor) =>
      this.http
        .get<{ nextCursor?: string | null; items?: (Driver & { phoneNumber?: string })[] }>(
          `${API_BASE}/drivers`,
          { params: toParams({ cursor, limit: MAX_PAGE_SIZE }) },
        )
        .pipe(map((page) => ({ nextCursor: page.nextCursor ?? null, items: page.items ?? [] }))),
    ).pipe(
      map((drivers) => {
        const found = drivers.find((item) => item.id === driverId);
        if (!found) {
          throw new Error('driver not found');
        }
        return found.phoneNumber || null;
      }),
    );
  }

  /**
   * `listCashHandovers` : une page de remises de caisse, triée par date de création décroissante
   * par le serveur, filtrée au besoin sur le statut et le chauffeur (ADR 0012).
   */
  listCashHandovers(query: CashHandoverListQuery = {}): Observable<CashHandoverPage> {
    return this.http
      .get<CashHandoverPage>(`${API_BASE}/cash-handovers`, { params: toParams(query) })
      .pipe(map((page) => ({ nextCursor: page.nextCursor ?? null, items: page.items ?? [] })));
  }

  /** `getCashHandover` : une remise de caisse, relue à jour à chaque ouverture. */
  getCashHandover(cashHandoverId: Uuid): Observable<CashHandover> {
    return this.http.get<CashHandover>(
      `${API_BASE}/cash-handovers/${encodeURIComponent(cashHandoverId)}`,
    );
  }

  /**
   * `listCashHandoverPayments` (FLEET_MANAGER, ADMIN) : une page des encaissements en espèces
   * comptés dans la remise, triée par heure d'encaissement croissante par le serveur. Le motif
   * d'écart (`discrepancyReason`) est une donnée saisie par le chauffeur : il n'est jamais
   * journalisé ici. Remise inconnue : `404 RESOURCE_NOT_FOUND` ; autre rôle : `403 FORBIDDEN`.
   */
  listCashHandoverPayments(
    cashHandoverId: Uuid,
    query: CashHandoverPaymentListQuery = {},
  ): Observable<CashHandoverPaymentPage> {
    return (
      this.http
        // Page reçue telle que le contrat la décrit, réduite ci-dessous aux champs affichés.
        .get<{ nextCursor?: string | null; items?: CashHandoverPayment[] }>(
          `${API_BASE}/cash-handovers/${encodeURIComponent(cashHandoverId)}/cash-payments`,
          { params: toParams(query) },
        )
        .pipe(
          map((page) => ({
            nextCursor: page.nextCursor ?? null,
            items: (page.items ?? []).map(keptPaymentFields),
          })),
        )
    );
  }

  /**
   * `validateCashHandover` (FLEET_MANAGER seul) : le gestionnaire saisit le montant remis ; le
   * serveur calcule l'écart. Écart non nul sans commentaire : `422 DISCREPANCY_COMMENT_REQUIRED` ;
   * remise déjà validée : `409 CASH_HANDOVER_ALREADY_VALIDATED`.
   */
  validateCashHandover(
    cashHandoverId: Uuid,
    body: CashHandoverValidation,
    idempotencyKey?: string,
  ): Observable<CashHandover> {
    return this.http.post<CashHandover>(
      `${API_BASE}/cash-handovers/${encodeURIComponent(cashHandoverId)}/validate`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }

  /**
   * `listDrivers` : une page de chauffeurs, triée par nom par le serveur, filtrée au besoin sur la
   * disponibilité. La note moyenne (`averageRating`) est retirée de chaque élément, quel que soit
   * le rôle : l'écran d'attribution ne la montre jamais et ne trie jamais sur elle (ADR 0033).
   */
  listDrivers(query: DriverListQuery = {}): Observable<DriverPage> {
    return this.http.get<DriverPage>(`${API_BASE}/drivers`, { params: toParams(query) }).pipe(
      map((page) => ({
        nextCursor: page.nextCursor ?? null,
        items: (page.items ?? []).map(keptFields),
      })),
    );
  }

  /**
   * `listDrivers` lu par le gestionnaire de flotte ou l'administrateur, seuls rôles à qui le
   * serveur renvoie la note moyenne (ADR 0033) : même page que `listDrivers`, note gardée. À
   * n'appeler que pour ces rôles ; l'écran ne montre la note qu'à eux. Le numéro de téléphone
   * n'est jamais repris.
   */
  listDriversWithRating(query: DriverListQuery = {}): Observable<RatedDriverPage> {
    return this.http.get<DriverPage>(`${API_BASE}/drivers`, { params: toParams(query) }).pipe(
      map((page) => ({
        nextCursor: page.nextCursor ?? null,
        items: (page.items ?? []).map(keptFieldsWithRating),
      })),
    );
  }

  /** Toutes les pages de `listDrivers`, en suivant `nextCursor` (note moyenne retirée). */
  listAllDrivers(): Observable<Driver[]> {
    return collectPages((cursor) => this.listDrivers({ cursor, limit: MAX_PAGE_SIZE }));
  }

  /**
   * `listPlannedShifts` (FLEET_MANAGER, ADMIN) : une page de créneaux, triée par début croissant
   * par le serveur.
   */
  listPlannedShifts(query: PlannedShiftListQuery = {}): Observable<PlannedShiftPage> {
    return this.http.get<PlannedShiftPage>(`${API_BASE}/planned-shifts`, {
      params: toParams(query),
    });
  }

  /** `getPlannedShift`. */
  getPlannedShift(plannedShiftId: Uuid): Observable<PlannedShift> {
    return this.http.get<PlannedShift>(plannedShiftUrl(plannedShiftId));
  }

  /**
   * `createPlannedShift`. Début qui n'est pas dans le futur : `422 PLANNED_SHIFT_START_IN_PAST` ;
   * chevauchement d'un créneau du chauffeur ou du véhicule : `409 PLANNED_SHIFT_CONFLICT` ;
   * chauffeur désactivé ou véhicule sorti de la flotte : `409 DRIVER_NOT_AVAILABLE` ou
   * `409 VEHICLE_NOT_AVAILABLE`.
   */
  createPlannedShift(body: PlannedShiftCreate, idempotencyKey?: string): Observable<PlannedShift> {
    return this.http.post<PlannedShift>(`${API_BASE}/planned-shifts`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `updatePlannedShift` : seuls les champs présents sont modifiés. Créneau qui n'est plus à venir
   * (commencé, rattaché à un service ou annulé) : `409 PLANNED_SHIFT_NOT_EDITABLE`, contrôlé avant
   * le corps ; nouveau début qui n'est pas dans le futur : `422 PLANNED_SHIFT_START_IN_PAST` ;
   * chevauchement : `409 PLANNED_SHIFT_CONFLICT` (ADR 0038, point 1).
   */
  updatePlannedShift(
    plannedShiftId: Uuid,
    body: PlannedShiftUpdate,
    idempotencyKey?: string,
  ): Observable<PlannedShift> {
    return this.http.patch<PlannedShift>(plannedShiftUrl(plannedShiftId), body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `cancelPlannedShift` : sans corps. Créneau qui n'est plus à venir (commencé, rattaché à un
   * service ou déjà annulé) : `409 PLANNED_SHIFT_NOT_EDITABLE` (ADR 0038, points 1 et 2).
   */
  cancelPlannedShift(plannedShiftId: Uuid, idempotencyKey?: string): Observable<PlannedShift> {
    return this.http.post<PlannedShift>(`${plannedShiftUrl(plannedShiftId)}/cancel`, null, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `getDriverSettings` (FLEET_MANAGER et ADMIN) : paramètres en vigueur. Jamais saisis :
   * `404 DRIVER_SETTINGS_NOT_SET` (le contrat ne fixe aucune valeur par défaut).
   */
  getDriverSettings(): Observable<DriverSettings> {
    return this.http.get<DriverSettings>(`${API_BASE}/admin/driver/settings`);
  }

  /**
   * `updateDriverSettings` (ADMIN seul) : les deux valeurs ensemble. `Idempotency-Key` facultatif
   * dans le contrat, toujours envoyé par l'écran. Refus : `400`, `422 IDEMPOTENCY_KEY_REUSED`,
   * `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
   */
  updateDriverSettings(
    body: DriverSettings,
    idempotencyKey?: string,
  ): Observable<DriverSettingsSaved> {
    return this.http
      .put<DriverSettings>(`${API_BASE}/admin/driver/settings`, body, {
        headers: idempotencyHeaders(idempotencyKey),
        observe: 'response',
      })
      .pipe(
        map((response) => ({
          settings: response.body as DriverSettings,
          replayed: response.headers.get('Idempotent-Replayed') === 'true',
        })),
      );
  }
}

/**
 * Encaissement gardé par le back-office : champs du contrat affichés par l'écran, recopiés un à un
 * (minimisation). Tout autre champ reçu est écarté ; un motif absent devient `null`.
 */
function keptPaymentFields(item: CashHandoverPayment): CashPaymentLine {
  return {
    paymentId: item.paymentId,
    collectedAt: item.collectedAt,
    amountDueXof: item.amountDueXof,
    amountXof: item.amountXof,
    discrepancyXof: item.discrepancyXof,
    discrepancyReason: item.discrepancyReason ?? null,
  };
}

function plannedShiftUrl(plannedShiftId: Uuid): string {
  return `${API_BASE}/planned-shifts/${encodeURIComponent(plannedShiftId)}`;
}
