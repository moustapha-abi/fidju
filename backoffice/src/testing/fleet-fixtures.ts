import { Tablet, Vehicle } from '../app/api/fleet.models';

/** Véhicule fictif conforme au schéma `Vehicle` du contrat. */
export function vehicle(overrides: Partial<Vehicle> = {}): Vehicle {
  return {
    id: '0193f0c2-0000-7000-8000-000000000001',
    plateNumber: 'DEMO-ZG-01',
    fleetNumber: '01',
    model: 'Tricycle de démonstration',
    seatCapacity: 3,
    odometerKm: 12450,
    status: 'ACTIVE',
    tabletId: null,
    createdAt: '2026-10-20T08:00:00Z',
    ...overrides,
  };
}

/** Tablette fictive conforme au schéma `Tablet` du contrat (IMEI et SIM fictifs). */
export function tablet(overrides: Partial<Tablet> = {}): Tablet {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000a1',
    imei: '000000000000011',
    model: 'Tablette de démonstration',
    simNumber: '+221 70 000 00 01',
    appVersion: '0.3.0',
    vehicleId: null,
    associatedAt: null,
    createdAt: '2026-10-21T09:12:00Z',
    ...overrides,
  };
}

/** Corps `application/problem+json` du contrat. */
export function problem(status: number, code: string, extra: Record<string, unknown> = {}) {
  return {
    type: `https://fidju.sn/problems/${code.toLowerCase().replace(/_/g, '-')}`,
    title: code,
    status,
    code,
    ...extra,
  };
}
