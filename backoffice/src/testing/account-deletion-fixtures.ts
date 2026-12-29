import {
  AccountDeletionRequest,
  PassengerAccountLookupResult,
} from '../app/api/account-deletion.models';

/** Demande fictive conforme au schéma `AccountDeletionRequest` : numéro masqué, référence DEMO. */
export function deletionRequest(
  overrides: Partial<AccountDeletionRequest> = {},
): AccountDeletionRequest {
  return {
    id: 'del-2',
    userId: 'u-2',
    channel: 'EMAIL',
    status: 'ACCOUNT_DISABLED',
    requestReference: 'DEMO-SUP-0002',
    requestedBy: { role: 'SUPPORT', displayName: 'Support démo' },
    requestedAt: '2026-10-19T11:05:00Z',
    receivedAt: '2026-10-19T09:00:00Z',
    deactivatedAt: '2026-10-19T11:05:00Z',
    erasureDueAt: null,
    erasedAt: null,
    responseDueAt: null,
    overdue: false,
    failure: null,
    phoneNumberMasked: '+221 77 *** ** 08',
    ...overrides,
  };
}

/** Compte passager fictif retrouvé par `lookUpPassengerAccount`. */
export function lookupResult(
  overrides: Partial<PassengerAccountLookupResult> = {},
): PassengerAccountLookupResult {
  return {
    userId: 'u-12',
    createdAt: '2026-10-03T08:00:00Z',
    enabled: true,
    deletionBlocker: null,
    activeDeletionRequestId: null,
    ...overrides,
  };
}
