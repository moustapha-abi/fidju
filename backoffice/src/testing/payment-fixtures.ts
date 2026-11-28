import { Payment, UnpaidRide } from '../app/api/payment.models';
import { ride } from './ride-fixtures';

/**
 * Paiement fictif conforme au schéma `Payment` du contrat. Le motif d'écart (`discrepancyReason`),
 * hors du type du client, est ajouté par les tests qui vérifient qu'il n'est jamais affiché.
 */
export function payment(overrides: Partial<Payment> = {}): Payment {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e1',
    rideId: '0193f0c2-0000-7000-8000-0000000000d1',
    method: 'WAVE',
    status: 'PENDING',
    revision: 1,
    amountXof: 500,
    refundedAmountXof: 0,
    createdAt: '2026-11-08T09:05:00Z',
    completedAt: null,
    ...overrides,
  };
}

/** Course non payée fictive (schéma `UnpaidRide`) : course `TERMINEE`, sans paiement. */
export function unpaidRide(overrides: Partial<UnpaidRide> = {}): UnpaidRide {
  return {
    ride: ride({
      status: 'TERMINEE',
      completedAt: '2026-11-08T09:00:00Z',
      createdAt: '2026-11-08T08:40:00Z',
    }),
    lastPayment: null,
    overdue: false,
    ...overrides,
  };
}
