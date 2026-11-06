import { Position } from '../../../api/zone.models';
import { MAP_VIEW } from './map-view';
import { DraftIssue, draftIssues, roundPosition } from './polygon-draft';

/*
 * Import d'un contour GeoJSON dans le volet « Nouvelle zone » ou « Modifier » (L1-TRK-04,
 * partie 3). Fonctions pures : le fichier est lu dans le navigateur par le volet, jamais envoyé
 * au serveur ni conservé ; seul le polygone enregistré passe ensuite par `createZone` ou
 * `updateZone` (`GeoJsonPolygon`, contrat inchangé).
 */

/**
 * Au-delà de ce nombre de sommets (anneau extérieur, sans répéter le premier), le volet propose
 * une simplification au lieu d'importer le contour tel quel. Décision du product owner titulaire
 * du 2 novembre 2026 (`docs/backlog/lot-1.md`, L1-TRK-04).
 */
export const IMPORT_SIMPLIFY_ABOVE_VERTICES = 300;

/**
 * Écart maximal, en mètres, entre le contour simplifié et le contour d'origine : de l'ordre de la
 * précision du GPS d'une tablette. Décision du product owner titulaire du 2 novembre 2026.
 */
export const IMPORT_SIMPLIFY_TOLERANCE_M = 25;

/**
 * Taille maximale du fichier lu, en octets (5 Mio). Garde technique, pas une règle métier : le
 * contour OpenStreetMap du département (1 850 points) pèse moins de 100 Ko ; au-delà, la lecture
 * et les contrôles figeraient l'onglet pour un fichier qui n'est pas un contour de zone.
 */
export const IMPORT_MAX_FILE_BYTES = 5 * 1024 * 1024;

/** Rayon moyen de la Terre (IUGG), en mètres. */
const EARTH_RADIUS_M = 6_371_008.8;

/** Refus du fichier lui-même, avant toute lecture du GeoJSON. */
export type FileRefusal = 'unreadable' | 'tooLarge';

/** Refus du contenu GeoJSON. */
export type GeoJsonRefusal =
  | 'notGeoJson'
  | 'noPolygon'
  | 'multiPolygon'
  | 'severalPolygons'
  | 'holes'
  | 'badCoordinates'
  | 'outOfBounds';

/**
 * Motif d'un refus : clé sous `zones.editor.import.refused` de `fr.json`. Les défauts de
 * l'anneau sont ceux du tracé à la main (`draftIssues`), sur le contour d'origine (`ring.*`,
 * contrôlé d'abord, qu'il soit simplifié ou non) puis sur le contour simplifié (`simplified.*`).
 */
export type ImportRefusal =
  FileRefusal | GeoJsonRefusal | `ring.${DraftIssue}` | `simplified.${DraftIssue}`;

/** Résultat de la lecture d'un contour. */
export type ContourImport =
  /** Contour importable tel quel (300 sommets ou moins). */
  | { readonly kind: 'ready'; readonly vertices: readonly Position[] }
  /** Contour trop détaillé : simplification proposée, à accepter ou refuser. */
  | {
      readonly kind: 'simplify';
      readonly originalCount: number;
      readonly vertices: readonly Position[];
      /** Écart maximal réel entre le contour d'origine et le contour simplifié, en mètres. */
      readonly maxDeviationM: number;
    }
  | { readonly kind: 'refused'; readonly reason: ImportRefusal };

type Json = unknown;

function isObject(value: Json): value is Record<string, Json> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

const GEOMETRY_TYPES = new Set([
  'Point',
  'MultiPoint',
  'LineString',
  'MultiLineString',
  'Polygon',
  'MultiPolygon',
  'GeometryCollection',
]);

/** Géométries surfaciques trouvées dans un objet GeoJSON, ou `null` s'il n'en est pas un. */
interface Found {
  readonly polygons: Json[];
  readonly multiPolygons: number;
}

function collect(node: Json, found: { polygons: Json[]; multiPolygons: number }): boolean {
  if (!isObject(node) || typeof node['type'] !== 'string') {
    return false;
  }
  const type = node['type'];
  if (type === 'FeatureCollection') {
    const features = node['features'];
    return Array.isArray(features) && features.every((feature) => collect(feature, found));
  }
  if (type === 'Feature') {
    // Une `Feature` sans géométrie (`null`) est permise par la RFC 7946 : elle ne compte pas.
    return node['geometry'] === null || collect(node['geometry'], found);
  }
  if (type === 'GeometryCollection') {
    const geometries = node['geometries'];
    return Array.isArray(geometries) && geometries.every((geometry) => collect(geometry, found));
  }
  if (!GEOMETRY_TYPES.has(type)) {
    return false;
  }
  if (type === 'Polygon') {
    found.polygons.push(node['coordinates']);
  } else if (type === 'MultiPolygon') {
    found.multiPolygons++;
  }
  return true;
}

function findPolygons(value: Json): Found | null {
  const found = { polygons: [] as Json[], multiPolygons: 0 };
  return collect(value, found) ? found : null;
}

function toPosition(value: Json): Position | null {
  if (!Array.isArray(value) || value.length < 2) {
    return null;
  }
  const [lng, lat] = value as unknown[];
  if (typeof lng !== 'number' || typeof lat !== 'number') {
    return null;
  }
  if (!Number.isFinite(lng) || !Number.isFinite(lat) || Math.abs(lng) > 180 || Math.abs(lat) > 90) {
    return null;
  }
  return roundPosition([lng, lat]);
}

/**
 * Anneau extérieur d'un `Polygon` : positions arrondies comme celles du tracé à la main, sans la
 * position de fermeture (un anneau non fermé est repris tel quel). `null` si une position est
 * illisible.
 */
function outerRing(ring: Json): Position[] | null {
  if (!Array.isArray(ring) || ring.length === 0) {
    return null;
  }
  const positions: Position[] = [];
  for (const item of ring) {
    const position = toPosition(item);
    if (!position) {
      return null;
    }
    positions.push(position);
  }
  const first = positions[0];
  const last = positions[positions.length - 1];
  if (positions.length > 1 && first[0] === last[0] && first[1] === last[1]) {
    positions.pop();
  }
  return positions;
}

/** Le sommet est dans l'emprise de la carte (`MAP_VIEW.maxBounds`, fond de carte). */
export function insideMapBounds([lng, lat]: Position): boolean {
  const [[west, south], [east, north]] = MAP_VIEW.maxBounds;
  return lng >= west && lng <= east && lat >= south && lat <= north;
}

/**
 * Projection locale en mètres (équirectangulaire, centrée sur la latitude `lat0`). Sur l'emprise
 * de la carte (0,33° de latitude autour de 12,5 N), l'écart avec la distance géodésique reste
 * sous 0,3 % : moins de 0,1 m pour 25 m.
 */
function projector(lat0: number): (position: Position) => readonly [number, number] {
  const metersPerDegree = (Math.PI / 180) * EARTH_RADIUS_M;
  const cosLat = Math.cos((lat0 * Math.PI) / 180);
  return ([lng, lat]) => [lng * metersPerDegree * cosLat, lat * metersPerDegree];
}

type Point = readonly [number, number];

/** Distance du point `p` au segment `[a, b]`, dans le plan projeté (mètres). */
function segmentDistance(p: Point, a: Point, b: Point): number {
  const dx = b[0] - a[0];
  const dy = b[1] - a[1];
  const length2 = dx * dx + dy * dy;
  let t = length2 === 0 ? 0 : ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / length2;
  t = Math.max(0, Math.min(1, t));
  return Math.hypot(p[0] - (a[0] + t * dx), p[1] - (a[1] + t * dy));
}

/** Distance en mètres entre deux positions proches (même projection que la simplification). */
export function distanceMeters(a: Position, b: Position): number {
  const project = projector((a[1] + b[1]) / 2);
  const [pa, pb] = [project(a), project(b)];
  return Math.hypot(pa[0] - pb[0], pa[1] - pb[1]);
}

/** Résultat d'une simplification. */
export interface Simplification {
  readonly vertices: readonly Position[];
  /** Écart maximal réel, en mètres : plus grande distance d'un sommet retiré au contour simplifié. */
  readonly maxDeviationM: number;
}

/**
 * Simplification d'un anneau fermé (sans répéter le premier sommet) par l'algorithme de
 * Douglas-Peucker, distances en mètres. L'anneau est coupé en deux chemins, du premier sommet au
 * sommet le plus éloigné de lui puis retour, simplifiés chacun : un sommet n'est retiré que s'il
 * est à `toleranceM` au plus du côté du contour simplifié qui le remplace. L'écart réel est
 * ensuite mesuré sur chaque sommet retiré.
 */
export function simplifyRing(ring: readonly Position[], toleranceM: number): Simplification {
  const n = ring.length;
  if (n <= 3) {
    return { vertices: [...ring], maxDeviationM: 0 };
  }
  let south = ring[0][1];
  let north = ring[0][1];
  for (const [, lat] of ring) {
    south = Math.min(south, lat);
    north = Math.max(north, lat);
  }
  const project = projector((south + north) / 2);
  // Chemin fermé : la dernière position répète la première.
  const path = [...ring, ring[0]].map(project);
  let far = 1;
  let farDistance = -1;
  for (let i = 1; i < n; i++) {
    const distance = Math.hypot(path[i][0] - path[0][0], path[i][1] - path[0][1]);
    if (distance > farDistance) {
      far = i;
      farDistance = distance;
    }
  }
  const keep = new Array<boolean>(n + 1).fill(false);
  keep[0] = keep[far] = keep[n] = true;
  // Pile plutôt que récursion : pas de dépassement sur un contour de plusieurs milliers de points.
  const stack: [number, number][] = [
    [0, far],
    [far, n],
  ];
  while (stack.length > 0) {
    const [start, end] = stack.pop()!;
    let index = -1;
    let max = -1;
    for (let i = start + 1; i < end; i++) {
      const distance = segmentDistance(path[i], path[start], path[end]);
      if (distance > max) {
        index = i;
        max = distance;
      }
    }
    if (index !== -1 && max > toleranceM) {
      keep[index] = true;
      stack.push([start, index], [index, end]);
    }
  }
  const kept: number[] = [];
  for (let i = 0; i <= n; i++) {
    if (keep[i]) kept.push(i);
  }
  let maxDeviationM = 0;
  for (let k = 0; k < kept.length - 1; k++) {
    const [start, end] = [kept[k], kept[k + 1]];
    for (let i = start + 1; i < end; i++) {
      maxDeviationM = Math.max(maxDeviationM, segmentDistance(path[i], path[start], path[end]));
    }
  }
  return { vertices: kept.slice(0, -1).map((i) => ring[i]), maxDeviationM };
}

function ringRefusal(vertices: readonly Position[]): DraftIssue | null {
  return draftIssues({ vertices, selected: null, holes: [] })[0] ?? null;
}

/**
 * Lecture d'un contour GeoJSON : un `Polygon`, ou une `Feature` ou une `FeatureCollection` qui
 * contient exactement un `Polygon`, sans trou. Les contrôles de l'anneau sont ceux du tracé à la
 * main (`draftIssues`) ; aucun sommet ne doit sortir de l'emprise de la carte.
 */
export function readContour(text: string): ContourImport {
  let value: Json;
  try {
    value = JSON.parse(text) as Json;
  } catch {
    return { kind: 'refused', reason: 'notGeoJson' };
  }
  const found = findPolygons(value);
  if (!found) {
    return { kind: 'refused', reason: 'notGeoJson' };
  }
  if (found.multiPolygons > 0) {
    return { kind: 'refused', reason: 'multiPolygon' };
  }
  if (found.polygons.length === 0) {
    return { kind: 'refused', reason: 'noPolygon' };
  }
  if (found.polygons.length > 1) {
    return { kind: 'refused', reason: 'severalPolygons' };
  }
  const rings = found.polygons[0];
  if (!Array.isArray(rings) || rings.length === 0) {
    return { kind: 'refused', reason: 'badCoordinates' };
  }
  if (rings.length > 1) {
    return { kind: 'refused', reason: 'holes' };
  }
  const vertices = outerRing(rings[0]);
  if (!vertices) {
    return { kind: 'refused', reason: 'badCoordinates' };
  }
  if (!vertices.every(insideMapBounds)) {
    return { kind: 'refused', reason: 'outOfBounds' };
  }
  // L'anneau d'origine passe les contrôles du tracé à la main avant toute simplification : un
  // défaut qu'elle ferait disparaître (sommet répété, côtés qui se touchent) refuse le fichier.
  const ringIssue = ringRefusal(vertices);
  if (ringIssue) {
    return { kind: 'refused', reason: `ring.${ringIssue}` };
  }
  if (vertices.length <= IMPORT_SIMPLIFY_ABOVE_VERTICES) {
    return { kind: 'ready', vertices };
  }
  const simplified = simplifyRing(vertices, IMPORT_SIMPLIFY_TOLERANCE_M);
  const issue = ringRefusal(simplified.vertices);
  if (issue) {
    return { kind: 'refused', reason: `simplified.${issue}` };
  }
  return {
    kind: 'simplify',
    originalCount: vertices.length,
    vertices: simplified.vertices,
    maxDeviationM: simplified.maxDeviationM,
  };
}

/**
 * Lecture d'un fichier choisi par le gestionnaire, dans le navigateur (`Blob.text`) : rien
 * n'est envoyé ni conservé.
 */
export async function readContourFile(file: Blob): Promise<ContourImport> {
  if (file.size > IMPORT_MAX_FILE_BYTES) {
    return { kind: 'refused', reason: 'tooLarge' };
  }
  let text: string;
  try {
    text = await file.text();
  } catch {
    return { kind: 'refused', reason: 'unreadable' };
  }
  return readContour(text);
}
