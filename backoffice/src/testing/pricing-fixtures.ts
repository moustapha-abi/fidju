import { Fare, FareRecord, PriceEstimate } from '../app/api/pricing.models';

/** Estimation fictive conforme au schéma `PriceEstimate` (sans code promotionnel). */
export function priceEstimate(overrides: Partial<PriceEstimate> = {}): PriceEstimate {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e5',
    priceXof: 500,
    currency: 'XOF',
    fareId: '0193f0c2-0000-7000-8000-0000000000f1',
    promoCode: null,
    discountXof: 0,
    amountDueXof: 500,
    pickup: { lat: 12.5681, lng: -16.2719 },
    dropoff: { lat: 12.5797, lng: -16.2654 },
    expiresAt: '2026-10-31T10:27:00Z',
    ...overrides,
  };
}

/** Tarif fictif conforme au schéma `Fare` du contrat (valeur initiale de l'ADR 0007). */
export function fare(overrides: Partial<Fare> = {}): Fare {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000f1',
    priceXof: 500,
    currency: 'XOF',
    effectiveFrom: '2026-10-23T10:42:00Z',
    ...overrides,
  };
}

/** Version fictive du tarif conforme au schéma `FareRecord` (auteur fictif). */
export function fareRecord(overrides: Partial<FareRecord> = {}): FareRecord {
  return {
    ...fare(),
    effectiveUntil: null,
    createdBy: {
      userId: '0193f0c2-0000-7000-8000-0000000000ad',
      role: 'ADMIN',
      displayName: 'Admin Démo',
    },
    ...overrides,
  };
}
