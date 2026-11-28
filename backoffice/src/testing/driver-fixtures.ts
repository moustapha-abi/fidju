import {
  CashHandover,
  CashHandoverPayment,
  Driver,
  PlannedShift,
  Shift,
  ShiftSummary,
} from '../app/api/driver.models';

/**
 * Remise de caisse fictive conforme au schéma `CashHandover` du contrat (identifiants fictifs), à
 * valider par défaut : 4 courses payées en espèces, 1 900 FCFA attendus, autant de déclarés.
 */
export function cashHandover(overrides: Partial<CashHandover> = {}): CashHandover {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000f1',
    shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
    driverId: '0193f0c2-0000-7000-8000-0000000000c1',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    status: 'PENDING_VALIDATION',
    cashRideCount: 4,
    expectedAmountXof: 1900,
    declaredAmountXof: 1900,
    receivedAmountXof: null,
    discrepancyXof: null,
    comment: null,
    validatedBy: null,
    validatedAt: null,
    createdAt: '2026-10-29T15:05:30Z',
    ...overrides,
  };
}

/**
 * Encaissement en espèces fictif conforme au schéma `CashHandoverPayment` du contrat (identifiants
 * fictifs), sans écart : 500 FCFA dus, 500 FCFA déclarés.
 */
export function cashHandoverPayment(
  overrides: Partial<CashHandoverPayment> = {},
): CashHandoverPayment {
  return {
    paymentId: '0193f0c2-0000-7000-8000-0000000000d1',
    rideId: '0193f0c2-0000-7000-8000-0000000000a1',
    collectedAt: '2026-10-29T08:15:00Z',
    amountDueXof: 500,
    amountXof: 500,
    discrepancyXof: 0,
    discrepancyReason: null,
    ...overrides,
  };
}

/** Récapitulatif fictif conforme au schéma `ShiftSummary` du contrat, service fermé. */
export function shiftSummary(overrides: Partial<ShiftSummary> = {}): ShiftSummary {
  return {
    shift: shift(),
    rideCount: 7,
    ridesByOrigin: { APP: 3, OPERATEUR: 2, HELEE: 2 },
    cancelledRideCount: 1,
    cashCollectedXof: 1900,
    mobileMoneyCollectedXof: 1200,
    unpaidRideCount: 1,
    cashHandoverId: '0193f0c2-0000-7000-8000-0000000000f1',
    ...overrides,
  };
}

/**
 * Créneau planifié fictif conforme au schéma `PlannedShift` du contrat (identifiants, nom et
 * immatriculation fictifs), à venir par défaut.
 */
export function plannedShift(overrides: Partial<PlannedShift> = {}): PlannedShift {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e1',
    driverId: '0193f0c2-0000-7000-8000-0000000000c1',
    driverName: 'Modou Démo',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    startsAt: '2026-11-03T07:00:00Z',
    endsAt: '2026-11-03T15:00:00Z',
    status: 'PLANNED',
    shiftId: null,
    note: null,
    createdBy: { userId: null, role: 'FLEET_MANAGER', displayName: 'Gestionnaire démo' },
    createdAt: '2026-11-02T09:00:00Z',
    ...overrides,
  };
}

/**
 * Chauffeur fictif conforme au schéma `Driver` du contrat (identifiant, nom, matricule et
 * immatriculation fictifs), disponible par défaut.
 */
export function driver(overrides: Partial<Driver> = {}): Driver {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000c1',
    firstName: 'Modou',
    lastName: 'Démo',
    employeeNumber: 'CH-DEMO-01',
    availability: 'AVAILABLE',
    currentShiftId: '0193f0c2-0000-7000-8000-0000000000b1',
    currentVehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    enabled: true,
    ...overrides,
  };
}

/** Service fictif conforme au schéma `Shift` du contrat (identifiants et immatriculation fictifs). */
export function shift(overrides: Partial<Shift> = {}): Shift {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000b1',
    driverId: '0193f0c2-0000-7000-8000-0000000000c1',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    status: 'CLOSED',
    startedAt: '2026-10-29T07:00:00Z',
    endedAt: '2026-10-29T15:05:00Z',
    startOdometerKm: 12450,
    endOdometerKm: 12538,
    plannedShiftId: null,
    offSchedule: false,
    ...overrides,
  };
}
