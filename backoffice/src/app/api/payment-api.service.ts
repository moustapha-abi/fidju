import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

import { API_BASE, idempotencyHeaders, toParams } from './http-options';
import {
  PaymentPage,
  PaymentSettings,
  PaymentSettingsUpdate,
  UnpaidRidePage,
} from './payment.models';
import { Uuid } from './fleet.models';
import { PaymentMethod } from './ride.models';
import {
  Refund,
  RefundCreate,
  RefundOutcomeRecord,
  RefundPage,
  RefundStatus,
} from './refund.models';

/**
 * Paramètres de `listUnpaidRides` utilisés par le back-office ; les valeurs absentes ne sont pas
 * envoyées. Les filtres `driverId`, `shiftId`, `from` et `to` du contrat ne sont pas repris : aucun
 * écran ne les propose au lot 1.
 */
export interface UnpaidRideQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  /** `true` : délai d'attente dépassé seulement ; `false` : encore dans le délai seulement. */
  overdue?: boolean;
  /** Mode de paiement prévu à la commande. */
  paymentMethod?: PaymentMethod;
}

/** Paramètres de `listRidePayments` ; les valeurs absentes ne sont pas envoyées. */
export interface RidePaymentQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/** Paramètres de `listRefunds` utilisés par le back-office. */
export interface RefundQuery {
  rideId?: Uuid;
  status?: RefundStatus;
  cursor?: string;
  limit?: number;
}

/** Réponse de `updatePaymentSettings` et indication d'un rejeu de la réponse mémorisée. */
export interface PaymentSettingsSaved {
  readonly settings: PaymentSettings;
  /**
   * En-tête `Idempotent-Replayed: true` : réponse mémorisée de la requête d'origine. Elle rend les
   * valeurs de cette requête, pas forcément celles en vigueur : l'écran les relit par `GET`.
   */
  readonly replayed: boolean;
}

/**
 * Client des paiements (tag `payment` de `docs/api/openapi.yaml`). `listUnpaidRides` est lu par
 * OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN (`x-roles`) ; le motif d'écart du dernier paiement
 * n'est servi qu'au gestionnaire de flotte et à l'administrateur, et le back-office ne l'affiche
 * pas dans cette liste.
 */
@Injectable({ providedIn: 'root' })
export class PaymentApi {
  private readonly http = inject(HttpClient);

  /**
   * `listRidePayments` : une page des tentatives de paiement d'une course, par date de création
   * croissante. Lu par OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN (`x-roles`) ; `discrepancyReason`
   * n'est servi qu'au gestionnaire de flotte et à l'administrateur. Course inconnue ou hors de
   * portée : 404.
   */
  listRidePayments(rideId: Uuid, query: RidePaymentQuery = {}): Observable<PaymentPage> {
    return this.http.get<PaymentPage>(`${API_BASE}/rides/${encodeURIComponent(rideId)}/payments`, {
      params: toParams(query),
    });
  }

  /**
   * `listRefunds` : une page des remboursements, par date de création décroissante. Réservé à
   * SUPPORT et ADMIN (`x-roles`).
   */
  listRefunds(query: RefundQuery = {}): Observable<RefundPage> {
    return this.http.get<RefundPage>(`${API_BASE}/refunds`, { params: toParams(query) });
  }

  /**
   * `createRefund` : rembourse un paiement, en totalité. SUPPORT et ADMIN (`x-roles`). La clé
   * d'idempotence, facultative au contrat, est toujours envoyée : un renvoi avec la même clé rend
   * le remboursement déjà créé, sans second remboursement.
   */
  createRefund(paymentId: Uuid, body: RefundCreate, idempotencyKey: string): Observable<Refund> {
    return this.http.post<Refund>(
      `${API_BASE}/payments/${encodeURIComponent(paymentId)}/refunds`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }

  /**
   * `recordRefundOutcome` : note l'issue d'un remboursement resté « à vérifier » après le dernier
   * renvoi à Wave. SUPPORT seul (`x-roles`). La clé d'idempotence, facultative au contrat, est
   * toujours envoyée : un renvoi avec la même clé n'enregistre jamais deux fois. Refus : `400`,
   * `404`, `409 REFUND_OUTCOME_NOT_ALLOWED`, `422 REFUND_PROVIDER_REFERENCE_REQUIRED`.
   */
  recordRefundOutcome(
    refundId: Uuid,
    body: RefundOutcomeRecord,
    idempotencyKey: string,
  ): Observable<Refund> {
    return this.http.post<Refund>(
      `${API_BASE}/refunds/${encodeURIComponent(refundId)}/outcome`,
      body,
      { headers: idempotencyHeaders(idempotencyKey) },
    );
  }

  /**
   * `listUnpaidRides` : une page de courses `TERMINEE` sans paiement réussi, triée par le serveur
   * par heure de fin de course croissante (les plus anciennes d'abord).
   */
  listUnpaidRides(query: UnpaidRideQuery = {}): Observable<UnpaidRidePage> {
    return this.http.get<UnpaidRidePage>(`${API_BASE}/payments/unpaid-rides`, {
      params: toParams(query),
    });
  }

  /**
   * `getPaymentSettings` : paramètres de paiement en vigueur, toujours `200` (pas de `404`).
   * Lu par OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN (`x-roles`). `mobilePaymentTimeoutSeconds`
   * vaut `null` tant qu'aucune saisie n'a réussi.
   */
  getPaymentSettings(): Observable<PaymentSettings> {
    return this.http.get<PaymentSettings>(`${API_BASE}/admin/payment/settings`);
  }

  /**
   * `updatePaymentSettings` : réservé à ADMIN (`x-roles`). Le délai d'attente est obligatoire à
   * chaque requête. `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran.
   * Refus : `400 VALIDATION_ERROR`, `401`, `403`, `422 IDEMPOTENCY_KEY_REUSED`,
   * `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
   */
  updatePaymentSettings(
    body: PaymentSettingsUpdate,
    idempotencyKey?: string,
  ): Observable<PaymentSettingsSaved> {
    return this.http
      .put<PaymentSettings>(`${API_BASE}/admin/payment/settings`, body, {
        headers: idempotencyHeaders(idempotencyKey),
        observe: 'response',
      })
      .pipe(
        map((response) => ({
          settings: response.body as PaymentSettings,
          replayed: response.headers.get('Idempotent-Replayed') === 'true',
        })),
      );
  }
}
