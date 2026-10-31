import { Zone } from '../app/api/zone.models';
import { PolygonDraft } from '../app/pages/pricing-zones/zones/polygon-draft';
import {
  ZoneMapFactory,
  ZoneMapOptions,
  ZoneMapView,
} from '../app/pages/pricing-zones/zones/zone-map-adapter';
import { Position } from '../app/api/zone.models';

/**
 * Zone fictive conforme au schéma `Zone` du contrat. Le polygone est un carré de test, pas la
 * zone de service de Ziguinchor (que le client tracera au back-office).
 */
export function zone(overrides: Partial<Zone> = {}): Zone {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000e1',
    name: 'Zone de démonstration',
    type: 'SERVICE',
    geometry: {
      type: 'Polygon',
      coordinates: [
        [
          [-16.28, 12.56],
          [-16.27, 12.56],
          [-16.27, 12.57],
          [-16.28, 12.57],
          [-16.28, 12.56],
        ],
      ],
    },
    updatedAt: '2026-10-30T09:15:00Z',
    ...overrides,
  };
}

/** Carte simulée : garde ce que l'écran lui demande d'afficher, sans WebGL. */
export class FakeZoneMap implements ZoneMapView {
  options!: ZoneMapOptions;
  zones: readonly Zone[] = [];
  selectedId: string | null = null;
  draft: PolygonDraft | null = null;
  mapCenter: Position = [-16.27, 12.57];
  readonly fitted: (readonly [Position, Position])[] = [];
  readonly centered: Position[] = [];
  destroyed = false;

  showZones(zones: readonly Zone[], selectedId: string | null): void {
    this.zones = zones;
    this.selectedId = selectedId;
  }

  showDraft(draft: PolygonDraft | null): void {
    this.draft = draft;
  }

  fitBounds(bounds: readonly [Position, Position]): void {
    this.fitted.push(bounds);
  }

  centerOn(position: Position): void {
    this.centered.push(position);
  }

  center(): Position {
    return this.mapCenter;
  }

  destroy(): void {
    this.destroyed = true;
  }

  factory(): ZoneMapFactory {
    return async (options) => {
      this.options = options;
      return this;
    };
  }
}
