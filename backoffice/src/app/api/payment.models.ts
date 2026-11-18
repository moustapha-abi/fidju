/**
 * Types des paiements (tag `payment` de `docs/api/openapi.yaml`), réduits aux champs que lit le
 * back-office et recopiés tels quels : mêmes noms, mêmes champs obligatoires, `null` là où le
 * contrat déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis
 * ici.
 *
 * `discrepancyReason` (motif d'écart d'un encaissement en espèces, texte libre saisi par le
 * chauffeur) n'est servi qu'au gestionnaire de flotte et à l'administrateur ; il est absent pour
 * l'opérateur et le support, et traité comme `null` quand il manque. Seul le détail d'une course
 * l'affiche ; la liste « Courses non payées » ne le montre à aucun rôle, par minimisation.
 *
 * Volontairement absents de `Payment` : `checkoutUrl`, `providerReference`, `failureReason`,
 * `recordedBy` (acteur, avec son identifiant de compte), `expiresAt` et `pendingRefundAmountXof`,
 * inutiles au suivi des paiements d'une course.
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

/** `components.schemas.Payment`, réduit aux champs lus par le back-office (voir l'en-tête). */
export interface Payment {
  id: Uuid;
  rideId: Uuid;
  method: PaymentMethod;
  status: PaymentStatus;
  revision: number;
  /** Montant payé ou demandé, en francs CFA entiers (`int64`). */
  amountXof: number;
  /** Montant dû de la course (prix annoncé moins la réduction), pour comparaison. */
  amountDueXof?: number | null;
  refundedAmountXof: number;
  /** Motif d'écart saisi par le chauffeur ; absent pour l'opérateur et le support. */
  discrepancyReason?: string | null;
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

/** `components.schemas.PaymentPage`. */
export interface PaymentPage extends PageInfo {
  items: Payment[];
}

/** `components.schemas.UnpaidRidePage`. */
export interface UnpaidRidePage extends PageInfo {
  items: UnpaidRide[];
}
