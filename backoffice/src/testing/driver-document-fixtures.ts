import { DriverDocument } from '../app/api/driver-document.models';

/** Pièce fictive conforme au schéma `DriverDocument` du contrat : permis en vigueur. */
export function driverDocument(overrides: Partial<DriverDocument> = {}): DriverDocument {
  return {
    id: 'doc-permis',
    driverId: 'd-1',
    type: 'DRIVING_LICENSE',
    status: 'CURRENT',
    documentNumber: 'DEMO-PERMIS-0042',
    issuedOn: '2022-01-10',
    expiresOn: '2032-01-09',
    contentType: 'image/jpeg',
    sizeBytes: 418_000,
    uploadedBy: { role: 'FLEET_MANAGER', displayName: 'Gestionnaire démo' },
    uploadedAt: '2026-12-01T09:12:00Z',
    ...overrides,
  };
}
