/**
 * Types des remboursements (`createRefund`, `listRefunds`, contrat 3.37.0 de
 * `docs/api/openapi.yaml`), recopiés tels quels. Le motif et le détail sont des textes libres lus
 * par le support et l'administrateur seulement : jamais journalisés ni gardés par le navigateur.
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
  failureReason?: string | null;
  /** Cause d'un `UNCONFIRMED` seulement. */
  unconfirmedReason?: RefundUnconfirmedReason | null;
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

/** `components.schemas.RefundPage`. */
export interface RefundPage extends PageInfo {
  items: Refund[];
}

/** Bornes du contrat (`RefundCreate.reason` et `manualDetails`). */
export const REFUND_LIMITS = { reasonMax: 1000, detailsMax: 1000 } as const;
