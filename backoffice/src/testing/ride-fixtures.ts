import { Landmark, Ride } from '../app/api/ride.models';
import { Position } from '../app/api/zone.models';
import {
  PlacedPoints,
  PlaceMapFactory,
  PlaceMapOptions,
  PlaceMapView,
} from '../app/pages/rides/new-ride/place-map-adapter';

/**
 * Course fictive conforme au schéma `Ride` du contrat (identifiants, noms, numéros et
 * immatriculation fictifs). Les coordonnées sont celles que sert le cœur, pour vérifier qu'elles
 * ne sont jamais affichées.
 */
export function ride(overrides: Partial<Ride> = {}): Ride {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000d1',
    origin: 'APP',
    status: 'EN_COURSE',
    version: 3,
    revision: 4,
    passenger: null,
    driver: null,
    vehicle: {
      id: '0193f0c2-0000-7000-8000-000000000001',
      plateNumber: 'DEMO-ZG-01',
      fleetNumber: '01',
    },
    shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
    pickup: {
      point: { lat: 12.5681, lng: -16.2719 },
      label: 'Gare routière (démo)',
      landmarkId: null,
    },
    dropoff: {
      point: { lat: 12.5797, lng: -16.2654 },
      label: 'Hôpital régional (démo)',
      landmarkId: null,
    },
    announcedPriceXof: 500,
    discountXof: 0,
    amountDueXof: 500,
    paymentMethod: 'CASH',
    createdAt: '2026-10-31T10:12:00Z',
    ...overrides,
  };
}

/**
 * Course anonymisée (ADR 0063, contrat 3.12.0) : `anonymizedAt` renseigné, `pickup` absent (clé non
 * écrite), `dropoff`, nom, numéro et langue du client à `null`, motif d'annulation absent. Les
 * identifiants du compte passager, du chauffeur et de l'auteur de l'annulation sont gardés.
 */
export function anonymizedRide(overrides: Partial<Ride> = {}): Ride {
  const anonymized = ride({
    passenger: { id: '0193f0c2-0000-7000-8000-0000000000a1', displayName: null, phoneNumber: null },
    dropoff: null,
    customerLanguage: null,
    anonymizedAt: '2027-11-02T03:00:00Z',
    ...overrides,
  });
  // Clé non écrite, comme la sert le cœur (et non `pickup: null`).
  delete anonymized.pickup;
  return anonymized;
}

/**
 * Repère conforme au schéma `Landmark` du contrat. Les noms, quartiers et points des repères de
 * test sont ceux, publics, de `docs/cartographie/reperes-initiaux.csv` (© les contributeurs
 * d'OpenStreetMap, ODbL) ; les identifiants sont fictifs.
 */
export function landmark(overrides: Partial<Landmark> = {}): Landmark {
  return {
    id: '0193f0c2-0000-7000-8000-0000000001a1',
    name: 'Marché Saint-Maur',
    neighborhood: 'Boucotte Est',
    point: { lat: 12.574136, lng: -16.275688 },
    ...overrides,
  };
}

/** Quatre repères, dans l'ordre alphabétique français que sert le cœur. */
export const LANDMARKS: readonly Landmark[] = [
  landmark({
    id: '0193f0c2-0000-7000-8000-0000000001a2',
    name: 'Aéroport de Ziguinchor',
    neighborhood: 'Kansahoudi',
    point: { lat: 12.556528, lng: -16.283219 },
  }),
  landmark({
    id: '0193f0c2-0000-7000-8000-0000000001a3',
    name: 'Gare routière de Ziguinchor',
    neighborhood: 'Goumel',
    point: { lat: 12.583667, lng: -16.26192 },
  }),
  landmark(),
  landmark({
    id: '0193f0c2-0000-7000-8000-0000000001a4',
    name: 'Rond-point Aline Sitoé Diatta',
    // Quartier retiré pour le cas d'un repère sans quartier (Santhiaba dans le CSV).
    neighborhood: null,
    point: { lat: 12.581655, lng: -16.264089 },
  }),
];

/** Carte des lieux simulée : garde les repères affichés, sans WebGL. */
export class FakePlaceMap implements PlaceMapView {
  options!: PlaceMapOptions;
  points: PlacedPoints = { pickup: null, dropoff: null };
  mapCenter: Position = [-16.27, 12.57];
  destroyed = false;

  showPoints(points: PlacedPoints): void {
    this.points = points;
  }

  center(): Position {
    return this.mapCenter;
  }

  /** Lieux cadrés à chaque appel de `reveal`. */
  revealed: PlacedPoints[] = [];

  reveal(points: PlacedPoints): void {
    this.revealed.push(points);
  }

  destroy(): void {
    this.destroyed = true;
  }

  /** Clic simulé sur la carte. */
  click(position: Position): void {
    this.options.events.mapClicked(position);
  }

  factory(): PlaceMapFactory {
    return async (options) => {
      this.options = options;
      return this;
    };
  }
}
