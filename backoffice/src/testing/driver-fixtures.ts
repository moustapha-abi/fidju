import { Driver, Shift } from '../app/api/driver.models';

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
