import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { API_BASE, toParams } from './http-options';
import { PaymentPage, UnpaidRidePage } from './payment.models';
import { Uuid } from './fleet.models';
import { PaymentMethod } from './ride.models';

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
   * `listUnpaidRides` : une page de courses `TERMINEE` sans paiement réussi, triée par le serveur
   * par heure de fin de course croissante (les plus anciennes d'abord).
   */
  listUnpaidRides(query: UnpaidRideQuery = {}): Observable<UnpaidRidePage> {
    return this.http.get<UnpaidRidePage>(`${API_BASE}/payments/unpaid-rides`, {
      params: toParams(query),
    });
  }
}
