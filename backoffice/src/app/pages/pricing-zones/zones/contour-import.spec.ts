import { Position } from '../../../api/zone.models';
import {
  distanceMeters,
  IMPORT_MAX_FILE_BYTES,
  IMPORT_SIMPLIFY_ABOVE_VERTICES,
  IMPORT_SIMPLIFY_TOLERANCE_M,
  insideMapBounds,
  readContour,
  readContourFile,
  simplifyRing,
} from './contour-import';
import { roundPosition } from './polygon-draft';

/*
 * Contours de test générés autour d'un point quelconque de Ziguinchor : aucun n'est une limite
 * réelle (ni la commune, ni le département).
 */

const CENTER: Position = [-16.27, 12.57];
/** Mètres par degré de latitude (sphère de rayon moyen 6 371 008,8 m). */
const M_PER_DEG = (Math.PI / 180) * 6_371_008.8;

/** Position à `east` mètres à l'est et `north` mètres au nord de `origin`. */
function offset(origin: Position, east: number, north: number): Position {
  const lat = origin[1] + north / M_PER_DEG;
  const lng = origin[0] + east / (M_PER_DEG * Math.cos((origin[1] * Math.PI) / 180));
  return [lng, lat];
}

/** Cercle de `count` sommets et de `radius` mètres. */
function circle(count: number, radius: number, origin: Position = CENTER): Position[] {
  return Array.from({ length: count }, (_, i) => {
    const angle = (2 * Math.PI * i) / count;
    return offset(origin, radius * Math.cos(angle), radius * Math.sin(angle));
  });
}

/**
 * Carré de `side` mètres, sens trigonométrique depuis le coin sud-ouest, avec `count` sommets
 * régulièrement répartis sur son pourtour. `bump` écarte vers l'est le milieu du côté est.
 */
function square(count: number, side = 1000, bump = 0): Position[] {
  const ring: Position[] = [];
  for (let i = 0; i < count; i++) {
    const t = (4 * i) / count;
    const edge = Math.floor(t);
    const f = t - edge;
    const [east, north] =
      edge === 0
        ? [f * side, 0]
        : edge === 1
          ? [side, f * side]
          : edge === 2
            ? [side * (1 - f), side]
            : [0, side * (1 - f)];
    ring.push(offset(CENTER, east, north));
  }
  if (bump !== 0) {
    // Le milieu du côté est : t = 1,5, soit l'indice 3/8 du pourtour.
    const middle = (3 * count) / 8;
    if (!Number.isInteger(middle)) {
      throw new Error('Le milieu du côté est doit être un sommet');
    }
    ring[middle] = offset(CENTER, 1000 + bump, 500);
  }
  return ring;
}

function closed(ring: readonly Position[]): Position[] {
  return [...ring, ring[0]];
}

function polygon(ring: readonly Position[], holes: Position[][] = []) {
  return { type: 'Polygon', coordinates: [closed(ring), ...holes.map(closed)] };
}

function feature(geometry: unknown) {
  return { type: 'Feature', properties: { name: 'Contour de test' }, geometry };
}

function text(value: unknown): string {
  return JSON.stringify(value);
}

const TRIANGLE: Position[] = [
  [-16.28, 12.56],
  [-16.27, 12.56],
  [-16.27, 12.57],
];

/** Distance géodésique (haversine), pour vérifier la projection sans la réutiliser. */
function haversine(a: Position, b: Position): number {
  const rad = Math.PI / 180;
  const dLat = (b[1] - a[1]) * rad;
  const dLng = (b[0] - a[0]) * rad;
  const h =
    Math.sin(dLat / 2) ** 2 + Math.cos(a[1] * rad) * Math.cos(b[1] * rad) * Math.sin(dLng / 2) ** 2;
  return 2 * 6_371_008.8 * Math.asin(Math.sqrt(h));
}

/** Distance d'un point à un segment, par échantillonnage fin du segment et haversine. */
function sampledDistance(p: Position, a: Position, b: Position, samples = 2000): number {
  let min = Infinity;
  for (let i = 0; i <= samples; i++) {
    const t = i / samples;
    min = Math.min(min, haversine(p, [a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])]));
  }
  return min;
}

/**
 * Contour fictif dense et irrégulier, à l'échelle du département (environ 65 km d'ouest en est
 * et 28 km du sud au nord, dans l'emprise de la carte) : `count` sommets, autant que le contour
 * OpenStreetMap du département (1 850 points). Côtes festonnées à plusieurs échelles et sommets
 * très inégalement espacés : par endroits moins de 3 m entre deux voisins, comme le long d'un
 * cours d'eau, ailleurs plus de 200 m. Aucune limite réelle : forme générée.
 */
function denseContour(count = 1850): Position[] {
  const origin: Position = [-16.215, 12.5];
  let seed = 20261106;
  const random = () => {
    seed = (seed * 1103515245 + 12345) % 2147483648;
    return seed / 2147483648;
  };
  // Pas angulaire inégal : un sommet sur six dans une grappe serrée.
  const steps = Array.from({ length: count }, (_, i) =>
    i % 6 === 0 ? 0.004 + 0.004 * random() : 0.2 + random(),
  );
  const total = steps.reduce((sum, step) => sum + step, 0);
  let angle = 0;
  return steps.map((step) => {
    angle += (2 * Math.PI * step) / total;
    const wave =
      1 +
      0.08 * Math.sin(3 * angle + 1) +
      0.05 * Math.sin(7 * angle + 2) +
      0.03 * Math.sin(19 * angle) +
      0.01 * Math.sin(53 * angle + 0.5);
    const jitter = (random() - 0.5) * 30;
    return offset(
      origin,
      (30_000 * wave + jitter) * Math.cos(angle),
      (13_000 * wave + jitter) * Math.sin(angle),
    );
  });
}

describe('Import d’un contour GeoJSON', () => {
  describe('constantes de la décision du 2 novembre 2026', () => {
    it('propose une simplification au-delà de 300 sommets', () => {
      expect(IMPORT_SIMPLIFY_ABOVE_VERTICES).toBe(300);

      const atThreshold = readContour(text(polygon(square(300))));
      expect(atThreshold.kind).toBe('ready');
      expect(atThreshold.kind === 'ready' && atThreshold.vertices.length).toBe(300);

      const above = readContour(text(polygon(square(304))));
      expect(above.kind).toBe('simplify');
      expect(above.kind === 'simplify' && above.originalCount).toBe(304);
    });

    it('simplifie avec un écart de 25 m au plus', () => {
      expect(IMPORT_SIMPLIFY_TOLERANCE_M).toBe(25);

      // Une bosse de 24 m disparaît, à 24 m près ; une bosse de 26 m reste.
      const small = readContour(text(polygon(square(320, 1000, 24))));
      expect(small.kind).toBe('simplify');
      if (small.kind === 'simplify') {
        expect(small.vertices.length).toBe(4);
        expect(Math.abs(small.maxDeviationM - 24)).toBeLessThan(0.15);
      }
      const large = readContour(text(polygon(square(320, 1000, 26))));
      expect(large.kind).toBe('simplify');
      if (large.kind === 'simplify') {
        expect(large.vertices).toContainEqual(roundPosition(square(320, 1000, 26)[120]));
        expect(large.maxDeviationM).toBeLessThanOrEqual(25);
      }
    });
  });

  describe('formats acceptés', () => {
    it('lit un Polygon : sommets sans la position de fermeture, arrondis à 6 décimales', () => {
      const result = readContour(
        text({
          type: 'Polygon',
          coordinates: [
            [
              [-16.2800004, 12.5600004, 12],
              [-16.27, 12.56],
              [-16.27, 12.57],
              [-16.2800004, 12.5600004, 12],
            ],
          ],
        }),
      );

      expect(result).toEqual({ kind: 'ready', vertices: TRIANGLE });
    });

    it('lit une Feature et une FeatureCollection avec exactement un Polygon', () => {
      expect(readContour(text(feature(polygon(TRIANGLE))))).toEqual({
        kind: 'ready',
        vertices: TRIANGLE,
      });
      const collection = {
        type: 'FeatureCollection',
        features: [feature({ type: 'Point', coordinates: CENTER }), feature(polygon(TRIANGLE))],
      };
      expect(readContour(text(collection))).toEqual({ kind: 'ready', vertices: TRIANGLE });
    });

    it('reprend un anneau non fermé tel quel', () => {
      const result = readContour(text({ type: 'Polygon', coordinates: [TRIANGLE] }));

      expect(result).toEqual({ kind: 'ready', vertices: TRIANGLE });
    });
  });

  describe('refus', () => {
    it.each([
      ['du texte qui n’est pas du JSON', 'ceci n’est pas un contour'],
      ['du JSON sans type GeoJSON', '{"nom": "zone"}'],
      ['un tableau JSON', '[[-16.27, 12.57]]'],
      ['un type inconnu', '{"type": "Zone", "coordinates": []}'],
      ['une Feature mal formée', '{"type": "Feature", "geometry": 3}'],
      ['une FeatureCollection sans liste', '{"type": "FeatureCollection", "features": {}}'],
    ])('refuse %s (notGeoJson)', (_, content) => {
      expect(readContour(content)).toEqual({ kind: 'refused', reason: 'notGeoJson' });
    });

    it('refuse un fichier sans polygone', () => {
      expect(readContour(text({ type: 'FeatureCollection', features: [] }))).toEqual({
        kind: 'refused',
        reason: 'noPolygon',
      });
      expect(readContour(text(feature({ type: 'LineString', coordinates: TRIANGLE })))).toEqual({
        kind: 'refused',
        reason: 'noPolygon',
      });
    });

    it('refuse un MultiPolygon, même d’une seule partie', () => {
      const multi = { type: 'MultiPolygon', coordinates: [[closed(TRIANGLE)]] };

      expect(readContour(text(multi))).toEqual({ kind: 'refused', reason: 'multiPolygon' });
      expect(readContour(text(feature(multi)))).toEqual({
        kind: 'refused',
        reason: 'multiPolygon',
      });
    });

    it('refuse plusieurs polygones', () => {
      const collection = {
        type: 'FeatureCollection',
        features: [feature(polygon(TRIANGLE)), feature(polygon(square(4)))],
      };

      expect(readContour(text(collection))).toEqual({
        kind: 'refused',
        reason: 'severalPolygons',
      });
    });

    it('refuse un polygone avec des enclaves (trous)', () => {
      const hole = circle(8, 100, offset(CENTER, 500, 500));

      expect(readContour(text(polygon(square(4), [hole])))).toEqual({
        kind: 'refused',
        reason: 'holes',
      });
    });

    it.each([
      [
        'des coordonnées en texte',
        [
          ['-16.28', '12.56'],
          [-16.27, 12.56],
          [-16.27, 12.57],
        ],
      ],
      ['une position incomplète', [[-16.28], [-16.27, 12.56], [-16.27, 12.57]]],
      [
        'une latitude impossible',
        [
          [-16.28, 95],
          [-16.27, 12.56],
          [-16.27, 12.57],
        ],
      ],
    ])('refuse %s (badCoordinates)', (_, ring) => {
      expect(readContour(text({ type: 'Polygon', coordinates: [ring] }))).toEqual({
        kind: 'refused',
        reason: 'badCoordinates',
      });
    });

    it('refuse un anneau vide', () => {
      expect(readContour(text({ type: 'Polygon', coordinates: [] }))).toEqual({
        kind: 'refused',
        reason: 'badCoordinates',
      });
    });

    it('refuse un sommet hors de l’emprise de la carte', () => {
      // −16,57 E : à l'ouest de l'emprise du fond de carte (−16,56 E).
      const outside: Position[] = [...TRIANGLE, [-16.57, 12.56]];

      expect(insideMapBounds([-16.56, 12.34])).toBe(true);
      expect(insideMapBounds([-15.87, 12.67])).toBe(true);
      expect(insideMapBounds([-16.57, 12.56])).toBe(false);
      expect(insideMapBounds([-16.27, 12.68])).toBe(false);
      expect(readContour(text(polygon(outside)))).toEqual({
        kind: 'refused',
        reason: 'outOfBounds',
      });
      // Coordonnées inversées (lat, lng) : hors de la carte aussi.
      const swapped = TRIANGLE.map(([lng, lat]) => [lat, lng] as Position);
      expect(readContour(text(polygon(swapped)))).toEqual({
        kind: 'refused',
        reason: 'outOfBounds',
      });
    });

    it.each([
      ['moins de 3 sommets distincts', [TRIANGLE[0], TRIANGLE[1]], 'ring.tooFewVertices'],
      ['deux sommets au même endroit', [...TRIANGLE, TRIANGLE[1]], 'ring.duplicateVertex'],
      [
        'des sommets alignés',
        [
          [-16.28, 12.56],
          [-16.27, 12.56],
          [-16.26, 12.56],
        ],
        'ring.flat',
      ],
      [
        'un contour qui se croise',
        [
          [-16.28, 12.56],
          [-16.27, 12.57],
          [-16.27, 12.56],
          [-16.28, 12.57],
        ],
        'ring.selfIntersection',
      ],
    ])('applique les contrôles du tracé à la main : %s', (_, ring, reason) => {
      expect(readContour(text({ type: 'Polygon', coordinates: [ring] }))).toEqual({
        kind: 'refused',
        reason,
      });
    });

    it('applique les mêmes contrôles au contour simplifié', () => {
      // Cercle de 20 m : sommets distincts une fois arrondis (31 cm entre deux voisins), mais
      // tous à 25 m au plus d'une seule corde.
      expect(readContour(text(polygon(circle(400, 20))))).toEqual({
        kind: 'refused',
        reason: 'simplified.tooFewVertices',
      });
    });

    it.each([
      [
        'un sommet répété',
        () => {
          const ring = square(320);
          return [...ring.slice(0, 50), ring[10], ...ring.slice(50)];
        },
        'ring.duplicateVertex',
      ],
      [
        'deux côtés qui se croisent',
        () => {
          // Deux sommets voisins échangés sur le côté sud : un aller-retour de 12,5 m, effacé à 25 m.
          const ring = square(320);
          [ring[20], ring[21]] = [ring[21], ring[20]];
          return ring;
        },
        'ring.selfIntersection',
      ],
    ])('contrôle l’anneau d’origine avant de le simplifier : %s', (_, ring, reason) => {
      // Sans le contrôle de l'anneau d'origine, la simplification effacerait le défaut.
      const vertices = ring().map(roundPosition);
      expect(vertices.length).toBeGreaterThan(IMPORT_SIMPLIFY_ABOVE_VERTICES);
      expect(simplifyRing(vertices, IMPORT_SIMPLIFY_TOLERANCE_M).vertices.length).toBe(4);

      expect(readContour(text(polygon(ring())))).toEqual({ kind: 'refused', reason });
    });

    it('accepte un contour dense et irrégulier de 1 850 points, à l’échelle du département', () => {
      const ring = denseContour();
      const rounded = ring.map(roundPosition);
      const gaps = rounded.map((vertex, i) =>
        distanceMeters(vertex, rounded[(i + 1) % rounded.length]),
      );
      // Repères du contour généré : dans la carte, pas réguliers, très serrés par endroits.
      expect(rounded.every(insideMapBounds)).toBe(true);
      expect(Math.min(...gaps)).toBeLessThan(3);
      expect(Math.max(...gaps)).toBeGreaterThan(200);

      const result = readContour(text(feature(polygon(ring))));

      expect(result.kind).toBe('simplify');
      if (result.kind === 'simplify') {
        expect(result.originalCount).toBe(1850);
        expect(result.vertices.length).toBeGreaterThan(IMPORT_SIMPLIFY_ABOVE_VERTICES / 2);
        expect(result.vertices.length).toBeLessThan(1850);
        expect(result.maxDeviationM).toBeLessThanOrEqual(IMPORT_SIMPLIFY_TOLERANCE_M);
      }
    });

    it('lit un cercle valide de 40 000 sommets sans figer le back-office', () => {
      // 10 km de rayon autour du centre : dans l'emprise de la carte, 1,6 m entre deux sommets.
      const ring = circle(40_000, 10_000);
      const content = text(polygon(ring));
      expect(content.length).toBeLessThan(IMPORT_MAX_FILE_BYTES);
      expect(ring.map(roundPosition).every(insideMapBounds)).toBe(true);

      const start = performance.now();
      const result = readContour(content);
      const elapsedMs = performance.now() - start;

      expect(result.kind).toBe('simplify');
      if (result.kind === 'simplify') {
        expect(result.originalCount).toBe(40_000);
      }
      // Seuil large pour la CI : la comparaison de toutes les paires prenait une vingtaine de
      // secondes.
      expect(elapsedMs).toBeLessThan(2000);
    });
  });

  describe('lecture du fichier dans le navigateur', () => {
    it('lit le texte du fichier', async () => {
      const file = new Blob([text(feature(polygon(TRIANGLE)))], { type: 'application/geo+json' });

      expect(await readContourFile(file)).toEqual({ kind: 'ready', vertices: TRIANGLE });
    });

    it('refuse un fichier illisible', async () => {
      const file = {
        size: 10,
        text: () => Promise.reject(new DOMException('NotReadableError')),
      } as unknown as Blob;

      expect(await readContourFile(file)).toEqual({ kind: 'refused', reason: 'unreadable' });
    });

    it('refuse un fichier trop volumineux sans le lire', async () => {
      const read = vi.fn();
      const file = { size: IMPORT_MAX_FILE_BYTES + 1, text: read } as unknown as Blob;

      expect(await readContourFile(file)).toEqual({ kind: 'refused', reason: 'tooLarge' });
      expect(read).not.toHaveBeenCalled();
    });
  });

  describe('simplification (Douglas-Peucker, distances en mètres)', () => {
    it('mesure les distances en mètres à la latitude de Ziguinchor', () => {
      // 0,001° de longitude à 12,57 N : 108,55 m ; 0,001° de latitude : 111,20 m.
      const east = distanceMeters(CENTER, [CENTER[0] + 0.001, CENTER[1]]);
      const north = distanceMeters(CENTER, [CENTER[0], CENTER[1] + 0.001]);

      expect(east).toBeCloseTo(haversine(CENTER, [CENTER[0] + 0.001, CENTER[1]]), 2);
      expect(east).toBeCloseTo(108.55, 1);
      expect(north).toBeCloseTo(111.2, 1);
    });

    it('mesure un écart vers l’est en mètres, pas en degrés', () => {
      const result = simplifyRing(square(320, 1000, 20).map(roundPosition), 25);

      expect(result.vertices.length).toBe(4);
      // Sans la correction de latitude (cos 12,57°), l'écart lu serait de 20,49 m.
      expect(Math.abs(result.maxDeviationM - 20)).toBeLessThan(0.15);
    });

    it('garde les sommets dans l’ordre et l’écart réel sous la tolérance', () => {
      const ring = circle(1000, 3000).map(roundPosition);
      const result = simplifyRing(ring, IMPORT_SIMPLIFY_TOLERANCE_M);

      expect(result.vertices.length).toBeGreaterThan(3);
      expect(result.vertices.length).toBeLessThan(IMPORT_SIMPLIFY_ABOVE_VERTICES);
      expect(result.maxDeviationM).toBeLessThanOrEqual(IMPORT_SIMPLIFY_TOLERANCE_M);
      expect(result.maxDeviationM).toBeGreaterThan(IMPORT_SIMPLIFY_TOLERANCE_M / 2);

      // Vérification indépendante : chaque sommet d'origine, mesuré par haversine au côté du
      // contour simplifié qui le remplace, est à l'écart annoncé au plus.
      const kept = result.vertices.map((vertex) => ring.indexOf(vertex));
      expect(kept).toEqual([...kept].sort((a, b) => a - b));
      expect(kept[0]).toBe(0);
      let measured = 0;
      for (let k = 0; k < kept.length; k++) {
        const start = kept[k];
        const end = k + 1 < kept.length ? kept[k + 1] : ring.length;
        const b = ring[end % ring.length];
        for (let i = start + 1; i < end; i++) {
          measured = Math.max(measured, sampledDistance(ring[i], ring[start], b));
        }
      }
      expect(Math.abs(measured - result.maxDeviationM)).toBeLessThan(0.2);
    });

    it('laisse tel quel un anneau de 3 sommets', () => {
      expect(simplifyRing(TRIANGLE, 25)).toEqual({ vertices: TRIANGLE, maxDeviationM: 0 });
    });
  });
});
