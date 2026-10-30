import { Fare, FareRecord } from '../app/api/pricing.models';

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
