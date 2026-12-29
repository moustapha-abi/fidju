import { Actor, Uuid } from './fleet.models';

/** `components.schemas.AccountDeletionChannel` ; une valeur inconnue est tolérée. */
export type AccountDeletionChannel = 'APP' | 'EMAIL';

/** `components.schemas.AccountDeletionStatus`. */
export type AccountDeletionStatus = 'RECEIVED' | 'ACCOUNT_DISABLED' | 'DATA_ERASED' | 'FAILED';

/** `components.schemas.AccountDeletionFailure` : dernier échec, repris automatiquement. */
export interface AccountDeletionFailure {
  step: 'DEACTIVATION' | 'ERASURE';
  failedAt: string;
  attempts: number;
}

/** `components.schemas.AccountDeletionRequest` : le numéro complet n'est jamais rendu. */
export interface AccountDeletionRequest {
  id: Uuid;
  userId: Uuid;
  channel: AccountDeletionChannel;
  status: AccountDeletionStatus;
  requestReference: string | null;
  requestedBy: Actor;
  requestedAt: string;
  receivedAt: string | null;
  deactivatedAt: string | null;
  erasureDueAt: string | null;
  erasedAt: string | null;
  responseDueAt: string | null;
  overdue: boolean;
  failure: AccountDeletionFailure | null;
  phoneNumberMasked: string | null;
}

/** `components.schemas.AccountDeletionRequestPage`. */
export interface AccountDeletionRequestPage {
  items: AccountDeletionRequest[];
  nextCursor: string | null;
}

/** `components.schemas.AccountDeletionRequestCreate` : seul le canal `EMAIL` est ouvert. */
export interface AccountDeletionRequestCreate {
  userId: Uuid;
  channel: 'EMAIL';
  requestReference: string;
  receivedAt: string;
}

/** `components.schemas.PassengerAccountLookupResult` : ni numéro, ni nom. */
export interface PassengerAccountLookupResult {
  userId: Uuid;
  createdAt: string;
  enabled: boolean;
  deletionBlocker: 'RIDE_IN_PROGRESS' | 'RIDE_UNPAID' | null;
  activeDeletionRequestId: Uuid | null;
}
