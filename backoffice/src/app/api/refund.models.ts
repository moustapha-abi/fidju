/**
 * Types des remboursements (`createRefund`, `listRefunds`, `recordRefundOutcome`,
 * contrat 3.38.0 de `docs/api/openapi.yaml`), recopiés tels quels. Le motif, le détail et le commentaire de l'issue sont des
 * textes libres lus par le support et l'administrateur seulement : jamais journalisés ni gardés par le navigateur.
 */
import { Actor, DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import { PaymentMethod } from './ride.models';

/** `components.schemas.RefundMode`. */
export type RefundMode = 'PROVIDER' | 'MANUAL';

export const REFUND_MODES: readonly RefundMode[] = ['PROVIDER', 'MANUAL'];

/** `components.schemas.RefundStatus` ; `UNCONFIRMED` : « à vérifier », réservation gardée. */
export type RefundStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'UNCONFIRMED';

export const REFUND_STATUSES: readonly RefundStatus[] = [
  'PENDING',
  'SUCCEEDED',
  'FAILED',
  'UNCONFIRMED',
];

/** `components.schemas.RefundUnconfirmedReason`. */
export type RefundUnconfirmedReason =
  | 'PROVIDER_TIMEOUT'
  | 'CONNECTION_LOST'
  | 'PROVIDER_SERVER_ERROR'
  | 'UNREADABLE_RESPONSE'
  | 'CALL_INTERRUPTED';

export const REFUND_UNCONFIRMED_REASONS: readonly RefundUnconfirmedReason[] = [
  'PROVIDER_TIMEOUT',
  'CONNECTION_LOST',
  'PROVIDER_SERVER_ERROR',
  'UNREADABLE_RESPONSE',
  'CALL_INTERRUPTED',
];

/** `components.schemas.RefundFailureReason` (3.45.0) : cause normalisée d'un remboursement `FAILED`. */
export type RefundFailureReason = 'PROVIDER_DECLINED' | 'NOT_SENT' | 'SUPPORT_REPORTED';

export const REFUND_FAILURE_REASONS: readonly RefundFailureReason[] = [
  'PROVIDER_DECLINED',
  'NOT_SENT',
  'SUPPORT_REPORTED',
];

/** `components.schemas.Refund`. */
export interface Refund {
  id: Uuid;
  paymentId: Uuid;
  rideId: Uuid;
  method: PaymentMethod;
  mode: RefundMode;
  status: RefundStatus;
  amountXof: number;
  reason: string;
  manualDetails?: string | null;
  providerReference?: string | null;
  /** Cause d'un `FAILED` seulement. */
  failureReason?: RefundFailureReason | null;
  /** Cause d'un `UNCONFIRMED` seulement. */
  unconfirmedReason?: RefundUnconfirmedReason | null;
  /**
   * Heure à laquelle le dernier renvoi par le cœur est resté sans réponse : l'issue peut alors
   * être notée par le support. `null` tant que des renvois restent à faire.
   */
  supportCheckRequiredAt?: DateTimeUtc | null;
  /** Agent du support qui a noté l'issue ; `null` sinon. */
  outcomeRecordedBy?: Actor | null;
  /** Commentaire saisi avec l'issue ; `null` avec `outcomeRecordedBy`. */
  outcomeComment?: string | null;
  requestedBy: Actor;
  createdAt: DateTimeUtc;
  completedAt?: DateTimeUtc | null;
}

/** `components.schemas.RefundCreate`. */
export interface RefundCreate {
  /** Toujours le montant payé : remboursement total seulement. */
  amountXof: number;
  reason: string;
  mode: RefundMode;
  /** Obligatoire pour `MANUAL`. */
  manualDetails?: string;
}

/** `components.schemas.RefundRecordedOutcome` : ce que le support a constaté auprès de Wave. */
export type RefundRecordedOutcome = 'SUCCEEDED' | 'FAILED';

/** `components.schemas.RefundOutcomeRecord`. */
export interface RefundOutcomeRecord {
  outcome: RefundRecordedOutcome;
  comment: string;
  /** Obligatoire avec `SUCCEEDED`, absente avec `FAILED`. */
  providerReference?: string;
}

/** `components.schemas.RefundPage`. */
export interface RefundPage extends PageInfo {
  items: Refund[];
}

/** Bornes du contrat (`RefundCreate.reason` et `manualDetails`). */
export const REFUND_LIMITS = { reasonMax: 1000, detailsMax: 1000 } as const;

/** Bornes du contrat (`RefundOutcomeRecord.comment` et `providerReference`). */
export const REFUND_OUTCOME_LIMITS = { commentMax: 1000, referenceMax: 100 } as const;
