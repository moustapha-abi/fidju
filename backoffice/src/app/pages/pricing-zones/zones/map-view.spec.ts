import extraire from '../../../../../../infra/recette/carte/extraire.py' with { loader: 'text' };

import { Position } from '../../../api/zone.models';
import {
  BASEMAP_EXTENT,
  constrainView,
  fitZoom,
  MAP_VIEW,
  MapSize,
  mercatorX,
  mercatorY,
  TILE_SIZE,
} from './map-view';

/** Département de Ziguinchor, relation OSM 5568936 (issue #164), arrondi au centième. */
const DEPARTMENT = { west: -16.54, south: 12.36, east: -15.89, north: 12.65 };
/** Rectangle exact de la relation (`docs/cartographie/donnees/osm-ziguinchor.json`). */
const DEPARTMENT_EXACT = { west: -16.53614, south: 12.36253, east: -15.88908, north: 12.64853 };

/**
 * Cartes du back-office dans une fenêtre de 1280 × 800 (menu de 264 px, contenu de 936 px) :
 * « Tarifs et zones » (volet de 380 px, carte de 560 px de haut), « Flotte en direct » (liste de
 * 336 px, carte de 100vh − 320 px), « Nouvelle course » (volet de 460 px, carte de 280 px), avec
 * et sans barre de défilement verticale de 15 px.
 */
const SCREENS: Record<string, MapSize> = {
  'Tarifs et zones': { width: 496, height: 560 },
  'Tarifs et zones, page qui défile': { width: 481, height: 560 },
  'Flotte en direct': { width: 580, height: 480 },
  'Flotte en direct, page qui défile': { width: 565, height: 480 },
  'Nouvelle course': { width: 416, height: 280 },
  'Nouvelle course, volet qui défile': { width: 401, height: 280 },
};

function lngFromX(x: number): number {
  return x * 360 - 180;
}

function latFromY(y: number): number {
  return (360 / Math.PI) * Math.atan(Math.exp(((180 - y * 360) * Math.PI) / 180)) - 90;
}

/** Rectangle visible d'une carte de cette taille, à ce centre et à ce zoom. */
function visible(center: Position, zoom: number, size: MapSize) {
  const world = TILE_SIZE * 2 ** zoom;
  const x = mercatorX(center[0]);
  const y = mercatorY(center[1]);
  return {
    west: lngFromX(x - size.width / 2 / world),
    east: lngFromX(x + size.width / 2 / world),
    north: latFromY(y - size.height / 2 / world),
    south: latFromY(y + size.height / 2 / world),
  };
}

interface Box {
  west: number;
  south: number;
  east: number;
  north: number;
}

function contains(outer: Box, inner: Box, tolerance = 0): boolean {
  return (
    outer.west <= inner.west + tolerance &&
    outer.south <= inner.south + tolerance &&
    outer.east >= inner.east - tolerance &&
    outer.north >= inner.north - tolerance
  );
}

const [[WEST, SOUTH], [EAST, NORTH]] = MAP_VIEW.maxBounds;
const EXTENT: Box = { west: WEST, south: SOUTH, east: EAST, north: NORTH };

describe('Vue des cartes du back-office', () => {
  it('reprend l’emprise du fond de carte de la recette (EMPRISE de extraire.py)', () => {
    const match = /^EMPRISE = \(([^)]*)\)$/m.exec(extraire);

    expect(match).not.toBeNull();
    expect(match![1].split(',').map(Number)).toEqual([...BASEMAP_EXTENT]);
    expect(EXTENT).toEqual({
      west: BASEMAP_EXTENT[0],
      south: BASEMAP_EXTENT[1],
      east: BASEMAP_EXTENT[2],
      north: BASEMAP_EXTENT[3],
    });
  });

  it('couvre le département de Ziguinchor (relation OSM 5568936)', () => {
    expect(contains(EXTENT, DEPARTMENT)).toBe(true);
    expect(contains(EXTENT, DEPARTMENT_EXACT)).toBe(true);
  });

  it('ouvre sur Ziguinchor ville au zoom 13, centre et zoom gardés par la contrainte', () => {
    expect(MAP_VIEW.center).toEqual([-16.27, 12.57]);
    expect(MAP_VIEW.zoom).toBe(13);
    for (const size of Object.values(SCREENS)) {
      const view = constrainView(MAP_VIEW.center, MAP_VIEW.zoom, size);

      expect(view.zoom).toBe(13);
      expect(view.center[0]).toBeCloseTo(-16.27, 9);
      expect(view.center[1]).toBeCloseTo(12.57, 9);
    }
  });

  describe.each(Object.entries(SCREENS))('%s à 1280 px de large', (_name, size) => {
    it('montre le département entier une fois dézoomée au maximum', () => {
      const view = constrainView(MAP_VIEW.center, 0, size);

      expect(view.zoom).toBe(fitZoom(size));
      expect(view.zoom).toBeGreaterThanOrEqual(MAP_VIEW.minZoom);
      expect(contains(visible(view.center, view.zoom, size), DEPARTMENT)).toBe(true);
      expect(contains(visible(view.center, view.zoom, size), EXTENT, 1e-9)).toBe(true);
    });

    it('ne montre rien au-delà de l’emprise sur l’un des deux axes, même dézoomée', () => {
      const view = constrainView([-17.5, 11], 0, size);
      const shown = visible(view.center, view.zoom, size);
      const fitsWidth = Math.abs(shown.west - WEST) < 1e-9 && Math.abs(shown.east - EAST) < 1e-9;
      const fitsHeight =
        Math.abs(shown.south - SOUTH) < 1e-9 && Math.abs(shown.north - NORTH) < 1e-9;

      expect(fitsWidth || fitsHeight).toBe(true);
    });

    it('se déplace jusqu’à chaque coin de l’emprise, sans en sortir', () => {
      for (const corner of [
        [WEST, SOUTH],
        [WEST, NORTH],
        [EAST, SOUTH],
        [EAST, NORTH],
      ] as Position[]) {
        const view = constrainView(corner, 12, size);
        const shown = visible(view.center, view.zoom, size);

        expect(contains(EXTENT, shown, 1e-9)).toBe(true);
        expect(
          Math.min(Math.abs(shown.west - corner[0]), Math.abs(shown.east - corner[0])),
        ).toBeLessThan(1e-9);
        expect(
          Math.min(Math.abs(shown.south - corner[1]), Math.abs(shown.north - corner[1])),
        ).toBeLessThan(1e-9);
      }
    });
  });

  it('calcule le zoom minimal de chaque écran au-dessus du plancher', () => {
    expect(fitZoom(SCREENS['Tarifs et zones'])).toBeCloseTo(8.98, 2);
    expect(fitZoom(SCREENS['Flotte en direct'])).toBeCloseTo(9.21, 2);
    expect(fitZoom(SCREENS['Nouvelle course'])).toBeCloseTo(8.73, 2);
    expect(fitZoom(SCREENS['Nouvelle course, volet qui défile'])).toBeCloseTo(8.67, 2);
    expect(fitZoom({ width: 0, height: 0 })).toBe(MAP_VIEW.minZoom);
  });

  it('borne le zoom entre le zoom minimal de la carte et le zoom 18', () => {
    const size = SCREENS['Tarifs et zones'];

    expect(constrainView(MAP_VIEW.center, 25, size).zoom).toBe(MAP_VIEW.maxZoom);
    expect(constrainView(MAP_VIEW.center, 3, size).zoom).toBe(fitZoom(size));
  });
});
