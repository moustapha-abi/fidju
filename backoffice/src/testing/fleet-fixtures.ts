import {
  MaintenancePlan,
  MaintenanceRecord,
  OdometerReading,
  Tablet,
  Vehicle,
} from '../app/api/fleet.models';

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
    revokedAt: null,
    createdAt: '2026-10-21T09:12:00Z',
    ...overrides,
  };
}

/**
 * Plan d'entretien fictif conforme au schéma `MaintenancePlan` du contrat. La nature et les
 * seuils sont des valeurs de démonstration, pas des valeurs métier.
 */
export function maintenancePlan(overrides: Partial<MaintenancePlan> = {}): MaintenancePlan {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000d1',
    vehicleId: '0193f0c2-0000-7000-8000-000000000001',
    label: 'Entretien de démonstration',
    dueOdometerKm: 15000,
    dueDate: null,
    intervalKm: null,
    intervalDays: null,
    noticeKm: null,
    noticeDays: null,
    remainingKm: 2550,
    dueStatus: 'UPCOMING',
    active: true,
    lastMaintenanceRecordId: null,
    createdAt: '2026-10-28T09:00:00Z',
    ...overrides,
  };
}

/**
 * Entretien réalisé fictif conforme au schéma `MaintenanceRecord` du contrat. Description et
 * auteur sont des valeurs de démonstration.
 */
export function maintenanceRecord(overrides: Partial<MaintenanceRecord> = {}): MaintenanceRecord {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e1',
    vehicleId: '0193f0c2-0000-7000-8000-000000000001',
    maintenancePlanId: null,
    performedAt: '2026-10-30T09:45:00Z',
    odometerKm: 12450,
    description: 'Entretien de démonstration',
    recordedBy: {
      userId: '0193f0c2-0000-7000-8000-0000000000f1',
      role: 'FLEET_MANAGER',
      displayName: 'Gestionnaire Démo',
    },
    createdAt: '2026-10-30T10:02:00Z',
    ...overrides,
  };
}

/** Relevé de kilométrage fictif conforme au schéma `OdometerReading` du contrat, valide. */
export function odometerReading(overrides: Partial<OdometerReading> = {}): OdometerReading {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000c1',
    vehicleId: '0193f0c2-0000-7000-8000-000000000001',
    odometerKm: 12450,
    source: 'SHIFT_START',
    status: 'VALID',
    shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
    maintenanceRecordId: null,
    correctsReadingId: null,
    invalidation: null,
    note: null,
    recordedBy: { userId: null, role: 'DRIVER', displayName: null },
    recordedAt: '2026-11-05T07:30:00Z',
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
