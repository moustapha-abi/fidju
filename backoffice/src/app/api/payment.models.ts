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
 * Volontairement absents de `Payment` : `checkoutUrl`, `providerReference`
 * et `expiresAt`, inutiles au suivi des paiements d'une course.
 * `recordedBy`, `vehicle` et `declaredAt` ne sont lus que pour une déclaration « payé par Wave »
 * par le QR fixe du marchand (`channel` à `MERCHANT_QR_DECLARATION`, L1-RID-03) ; `recordedBy` est
 * réduit au rôle et au nom affiché, jamais à l'identifiant de compte : le flux réduit `recordedBy` de
 * chaque paiement reçu, par message ou par REST, quel que soit le canal. Seule une déclaration l'affiche.
 */
import { VehicleSummary } from './driver.models';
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

/** `components.schemas.PaymentChannel` (depuis 3.21.0). */
export type PaymentChannel = 'CASH_COLLECTION' | 'ONLINE_CHECKOUT' | 'MERCHANT_QR_DECLARATION';

export const PAYMENT_CHANNELS: readonly PaymentChannel[] = [
  'CASH_COLLECTION',
  'ONLINE_CHECKOUT',
  'MERCHANT_QR_DECLARATION',
];

/**
 * Auteur d'un paiement, réduit au rôle et au nom affiché (jamais l'identifiant de compte, retiré
 * par `reducedRestPayment` et `paymentFromMessage`).
 */
export interface PaymentRecorder {
  role: string;
  displayName?: string | null;
}

/**
 * `components.schemas.PaymentFailureReason` (3.45.0) : cause normalisée d'un paiement `FAILED`. Une
 * valeur inconnue est lue `PROVIDER_ERROR` (contrat).
 */
export type PaymentFailureReason = 'PROVIDER_DECLINED' | 'PROVIDER_ERROR';

export function paymentFailureReasonOf(value: unknown): PaymentFailureReason {
  return value === 'PROVIDER_DECLINED' ? value : 'PROVIDER_ERROR';
}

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
  /** Total des remboursements `PENDING` ou `UNCONFIRMED` ; facultatif au contrat. */
  pendingRefundAmountXof?: number;
  /** Cause d'un paiement `FAILED` ; jamais le code brut du fournisseur. */
  failureReason?: PaymentFailureReason | null;
  /** Motif d'écart saisi par le chauffeur ; absent pour l'opérateur et le support. */
  discrepancyReason?: string | null;
  /**
   * Canal du paiement. Absent (serveur plus ancien) : lu selon `method` ; une valeur inconnue du
   * client est tolérée (règle 2 de `docs/api/README.md`), d'où `string`.
   */
  channel?: PaymentChannel | string | null;
  /** Déclaration par le QR fixe du marchand : le chauffeur auteur. */
  recordedBy?: PaymentRecorder | null;
  /** Déclaration par le QR fixe du marchand : véhicule de la course. */
  vehicle?: VehicleSummary | null;
  /** Déclaration par le QR fixe du marchand : heure sur le téléphone, information seulement. */
  declaredAt?: DateTimeUtc | null;
  /** Heure de création par le serveur (pour une déclaration, heure de réception : elle fait foi). */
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

/**
 * `components.schemas.PaymentSettings` : paramètres de paiement en vigueur (ADR 0009, ADR 0061).
 * `getPaymentSettings` répond toujours `200`.
 */
export interface PaymentSettings {
  /**
   * Délai d'attente du paiement mobile, en secondes (`int32`, minimum 1). `null` tant qu'aucun
   * `updatePaymentSettings` n'a réussi : le contrat ne fixe aucune valeur par défaut ; jamais
   * `null` ensuite.
   */
  mobilePaymentTimeoutSeconds: number | null;
  /** Durée de séjour dans « Courses non payées », en jours (de 1 à 364). Toujours présente. */
  unpaidRideListingDays: number;
}

/**
 * `components.schemas.PaymentSettingsUpdate` : le délai d'attente est obligatoire à chaque
 * requête, première saisie comprise ; la durée de séjour est facultative (absente, la valeur en
 * vigueur reste inchangée).
 */
export interface PaymentSettingsUpdate {
  mobilePaymentTimeoutSeconds: number;
  unpaidRideListingDays?: number;
}

/** Bornes du contrat, seules appliquées par le back-office (aucun plafond métier). */
export const PAYMENT_SETTINGS_LIMITS = {
  /** `PaymentSettingsUpdate.mobilePaymentTimeoutSeconds` : `minimum: 1`, `format: int32`. */
  timeout: { min: 1, max: 2_147_483_647 },
  /** `PaymentSettingsUpdate.unpaidRideListingDays` : de 1 à 364. */
  listingDays: { min: 1, max: 364 },
} as const;
