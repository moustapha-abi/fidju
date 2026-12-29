import { Alert } from '../app/api/alert.models';
import { VehicleLiveStatus } from '../app/api/tracking.models';
import { Position, Zone } from '../app/api/zone.models';
import {
  AlertMapMarker,
  FleetMapFactory,
  FleetMapMarker,
  FleetMapOptions,
  FleetMapView,
} from '../app/pages/live-fleet/fleet-map-adapter';

/**
 * État fictif d'un véhicule conforme au schéma `VehicleLiveStatus` du contrat : tricycle de
 * démonstration en course, position de test dans Ziguinchor (pas une position réelle).
 */
export function liveStatus(overrides: Partial<VehicleLiveStatus> = {}): VehicleLiveStatus {
  return {
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c1', firstName: 'Aliou', lastName: 'Démo' },
    shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
    availability: 'ON_RIDE',
    currentRideId: '0193f0c2-0000-7000-8000-0000000000f1',
    lastPosition: { recordedAt: '2026-11-05T10:41:57Z', point: { lat: 12.5681, lng: -16.2733 } },
    receivedAt: '2026-11-05T10:41:58Z',
    silent: false,
    ...overrides,
  };
}

/**
 * Alerte « tablette silencieuse » fictive conforme au schéma `Alert` du contrat : tricycle et
 * chauffeur de démonstration, dernière position de test dans Ziguinchor (pas une position réelle).
 */
export function silentAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000a1',
    type: 'TABLET_SILENT',
    status: 'OPEN',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000002',
      plateNumber: 'DEMO-ZG-02',
      fleetNumber: '02',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c2', firstName: 'Fatou', lastName: 'DÉMO' },
    rideId: null,
    shiftId: '0193f0c2-0000-7000-8000-0000000000b2',
    position: { lat: 12.5598, lng: -16.2801 },
    positionRecordedAt: '2026-11-05T10:36:40Z',
    createdAt: '2026-11-05T10:38:12Z',
    acknowledgedAt: null,
    resolvedAt: null,
    escalatedBySmsAt: null,
    ...overrides,
  };
}

/**
 * Sortie de zone (`OUT_OF_ZONE`) fictive conforme au schéma `Alert` : premier point hors zone d'un
 * service, position de test à l'est de Ziguinchor, aucun passager ni course.
 */
export function outOfZoneAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000a9',
    type: 'OUT_OF_ZONE',
    status: 'OPEN',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000002',
      plateNumber: 'DEMO-ZG-02',
      fleetNumber: '02',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c2', firstName: 'Fatou', lastName: 'DÉMO' },
    rideId: null,
    shiftId: '0193f0c2-0000-7000-8000-0000000000b2',
    position: { lat: 12.5712, lng: -16.2005 },
    positionRecordedAt: '2026-11-05T10:37:30Z',
    createdAt: '2026-11-05T10:37:32Z',
    acknowledgedAt: null,
    resolvedAt: null,
    escalatedBySmsAt: null,
    ...overrides,
  };
}

/**
 * Alerte de sécurité (`SAFETY`) fictive conforme au schéma `Alert` : déclenchée par un passager
 * « Démo » pendant une course, position de test dans Ziguinchor. Le passager ne porte aucun
 * numéro de téléphone, comme le cœur le rend (#292).
 */
export function safetyAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e1',
    type: 'SAFETY',
    status: 'OPEN',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000002',
      plateNumber: 'DEMO-ZG-02',
      fleetNumber: '02',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c2', firstName: 'Fatou', lastName: 'DÉMO' },
    rideId: '0193f0c2-0000-7000-8000-0000000000f2',
    shiftId: null,
    position: { lat: 12.5598, lng: -16.2801 },
    positionRecordedAt: '2026-11-05T10:41:50Z',
    raisedBy: { role: 'PASSENGER', displayName: 'Aminata' },
    passenger: { id: '0193f0c2-0000-7000-8000-0000000000e2', displayName: 'Aminata' },
    createdAt: '2026-11-05T10:42:00Z',
    acknowledgedAt: null,
    resolvedAt: null,
    escalatedBySmsAt: null,
    ...overrides,
  };
}

/** Alerte « entretien dû » (`MAINTENANCE_DUE`) ouverte, échéance par kilométrage et par date. */
export function maintenanceDueAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000d1',
    type: 'MAINTENANCE_DUE',
    status: 'OPEN',
    vehicle: { id: 'v1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
    driver: null,
    rideId: null,
    shiftId: null,
    position: null,
    positionRecordedAt: null,
    createdAt: '2026-11-06T09:15:00Z',
    acknowledgedAt: null,
    resolvedAt: null,
    escalatedBySmsAt: null,
    maintenancePlanId: 'p1',
    maintenancePlanLabel: 'Vidange (démo)',
    driverDocumentId: null,
    dueOdometerKm: 12500,
    dueDate: '2026-11-20',
    ...overrides,
  };
}

/** Carte simulée : garde ce que l'écran lui demande d'afficher, sans WebGL. */
export class FakeFleetMap implements FleetMapView {
  options!: FleetMapOptions;
  zones: readonly Zone[] = [];
  markers: readonly FleetMapMarker[] = [];
  selectedId: string | null = null;
  alerts: readonly AlertMapMarker[] = [];
  selectedAlertId: string | null = null;
  readonly centered: Position[] = [];
  destroyed = false;
  resizes = 0;

  resize(): void {
    this.resizes += 1;
  }

  showZones(zones: readonly Zone[]): void {
    this.zones = zones;
  }

  showVehicles(markers: readonly FleetMapMarker[], selectedId: string | null): void {
    this.markers = markers;
    this.selectedId = selectedId;
  }

  showAlerts(markers: readonly AlertMapMarker[], selectedId: string | null): void {
    this.alerts = markers;
    this.selectedAlertId = selectedId;
  }

  readonly fitted: (readonly [Position, Position])[] = [];

  fitBounds(bounds: readonly [Position, Position]): void {
    this.fitted.push(bounds);
  }

  centerOn(position: Position): void {
    this.centered.push(position);
  }

  /** Réponse de `contains` : le repère demandé est-il dans la vue ? */
  inView = true;
  /** Recentrages sans changement de zoom, avec le nombre de redimensionnements déjà faits. */
  readonly panned: { readonly position: Position; readonly resizes: number }[] = [];

  contains(): boolean {
    return this.inView;
  }

  panTo(position: Position): void {
    this.panned.push({ position, resizes: this.resizes });
  }

  destroy(): void {
    this.destroyed = true;
  }

  factory(): FleetMapFactory {
    return async (options) => {
      this.options = options;
      return this;
    };
  }
}

/**
 * Alerte « actions gardées sur un téléphone » fictive conforme au schéma `Alert` du contrat :
 * chauffeur et tricycle de démonstration, nombres par type seulement. `shiftId` et `tabletId` sont
 * là pour vérifier que l'écran ne les garde pas.
 */
export function heldAlert(overrides: Partial<Alert> = {}): Alert {
  // `tabletId` est au contrat mais pas au modèle du back-office, qui ne le lit jamais.
  const received: Alert & { tabletId: string } = {
    id: '0193f0c2-0000-7000-8000-0000000000d1',
    type: 'HELD_DRIVER_ACTIONS',
    status: 'OPEN',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000002',
      plateNumber: 'DEMO-ZG-02',
      fleetNumber: '02',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c2', firstName: 'Modou', lastName: 'Démo' },
    heldActions: [
      { type: 'CASH_PAYMENT', count: 2 },
      { type: 'RIDE_STATUS', count: 3 },
    ],
    heldSince: '2026-12-26T17:40:00Z',
    heldExpiresAt: '2026-12-29T17:40:00Z',
    expiredActions: [],
    shiftId: '0193f0c2-0000-7000-8000-0000000000b2',
    tabletId: '0193f0c2-0000-7000-8000-0000000000e2',
    createdAt: '2026-12-27T09:00:00Z',
  };
  return { ...received, ...overrides };
}

/**
 * Alerte de sécurité gardée sur le téléphone (`HELD_SAFETY_ALERT`) ouverte, en cours ; `tabletId`
 * est au contrat mais n'est jamais lu.
 */
export function heldSafetyAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000a9',
    type: 'HELD_SAFETY_ALERT',
    status: 'OPEN',
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000002',
      plateNumber: 'DEMO-ZG-02',
      fleetNumber: '02',
    },
    driver: { id: '0193f0c2-0000-7000-8000-0000000000c2', firstName: 'Modou', lastName: 'DÉMO' },
    heldActions: [{ type: 'SAFETY_ALERT', count: 1 }],
    heldSince: '2026-12-27T09:12:00Z',
    heldExpiresAt: '2026-12-30T09:12:00Z',
    heldSafetyOutcome: null,
    position: null,
    rideId: null,
    createdAt: '2026-12-27T09:20:00Z',
    ...overrides,
  };
}

/** Alerte de permis bientôt expiré (`DRIVER_LICENSE_EXPIRING`), données fictives. */
export function licenseAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000a1',
    type: 'DRIVER_LICENSE_EXPIRING',
    status: 'OPEN',
    vehicle: null,
    driver: { id: 'chauffeur-demo-1', firstName: 'Moussa', lastName: 'DÉMO' },
    driverDocumentId: 'piece-demo-1',
    dueDate: '2027-01-15',
    createdAt: '2026-12-28T08:00:00Z',
    acknowledgedAt: null,
    ...overrides,
  };
}

/** Alerte de prise de service hors planning (`OFF_SCHEDULE_SHIFT`), données fictives. */
export function offScheduleAlert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000b1',
    type: 'OFF_SCHEDULE_SHIFT',
    status: 'OPEN',
    vehicle: { id: 'v2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
    driver: { id: 'chauffeur-demo-2', firstName: 'Fatou', lastName: 'DÉMO' },
    shiftId: 'service-demo-2',
    createdAt: '2026-12-29T06:12:00Z',
    acknowledgedAt: null,
    ...overrides,
  };
}
