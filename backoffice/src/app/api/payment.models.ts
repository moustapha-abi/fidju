/**
 * Types des paiements (tag `payment` de `docs/api/openapi.yaml`), réduits aux champs que lit le
 * back-office et recopiés tels quels : mêmes noms, mêmes champs obligatoires, `null` là où le
 * contrat déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis
 * ici.
 *
 * Volontairement absents de `Payment` : `discrepancyReason` (motif d'écart d'un encaissement,
 * absent pour l'opérateur et le support ; la liste « Courses non payées » ne le montre à aucun
 * rôle, par minimisation), `checkoutUrl`, `providerReference` et `failureReason`, inutiles au
 * suivi des courses non payées.
 */
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import { PaymentMethod, Ride } from './ride.models';

/** `components.schemas.PaymentStatus`. */
export type PaymentStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'EXPIRED';

export const PAYMENT_STATUSES: readonly PaymentStatus[] = [
  'PENDING',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'EXPIRED',
];

/** `components.schemas.Payment`, sans `discrepancyReason` (voir l'en-tête du fichier). */
export interface Payment {
  id: Uuid;
  rideId: Uuid;
  method: PaymentMethod;
  status: PaymentStatus;
  revision: number;
  /** Montant payé ou demandé, en francs CFA entiers (`int64`). */
  amountXof: number;
  refundedAmountXof: number;
  createdAt: DateTimeUtc;
  completedAt?: DateTimeUtc | null;
}

/** `components.schemas.UnpaidRide` : course `TERMINEE` sans paiement réussi. */
export interface UnpaidRide {
  ride: Ride;
  /** Dernière tentative de paiement, `null` (ou absente) s'il n'y en a aucune. */
  lastPayment?: Payment | null;
  /**
   * Délai d'attente du paiement dépassé (`ride.mobilePaymentDeadlineAt` passée), ou course en
   * espèces non encaissée à la fermeture du service. Calculé par le serveur seul.
   */
  overdue: boolean;
}

/** `components.schemas.UnpaidRidePage`. */
export interface UnpaidRidePage extends PageInfo {
  items: UnpaidRide[];
}
