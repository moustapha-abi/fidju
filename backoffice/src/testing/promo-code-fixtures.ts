import { PromoCode } from '../app/api/promo-code.models';

/** Code promotionnel fictif : ses valeurs sont des exemples de test, pas des règles. */
export function promoCode(overrides: Partial<PromoCode> = {}): PromoCode {
  return {
    id: 'p1',
    code: 'DEMO-UN',
    description: 'Exemple : lancement',
    discountType: 'FIXED_AMOUNT',
    discountAmountXof: 100,
    discountPercent: null,
    validFrom: '2026-10-01T00:00:00Z',
    validUntil: '2026-12-31T00:00:00Z',
    maxTotalUses: 50,
    maxUsesPerPassenger: 1,
    usageCount: 4,
    active: true,
    createdBy: { userId: 'u-admin', role: 'ADMIN', displayName: 'Admin Démo' },
    createdAt: '2026-09-28T16:12:00Z',
    ...overrides,
  };
}
