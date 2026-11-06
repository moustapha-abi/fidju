import { computed, signal } from '@angular/core';

import { GeoJsonPolygon, Position } from '../../../api/zone.models';

/**
 * Tracé d'un polygone de zone, point par point (L1-TRK-03, partie 2b). Le tracé ne garde que
 * les sommets de l'anneau extérieur, sans répéter le premier : l'anneau n'est fermé qu'à l'envoi
 * (`toPolygon`). Les trous d'une zone existante (créés hors du back-office) sont gardés tels
 * quels ; le serveur vérifie qu'ils restent dans l'enveloppe (`422 ZONE_GEOMETRY_INVALID`).
 *
 * Aucune valeur métier ici : pas de polygone par défaut, pas de nombre maximal de sommets (le
 * contrat n'en fixe pas).
 */
export interface PolygonDraft {
  /** Sommets de l'anneau extérieur, `[lng, lat]`, dans l'ordre du tracé. */
  readonly vertices: readonly Position[];
  /** Sommet sélectionné : les nouveaux sommets s'insèrent après lui. */
  readonly selected: number | null;
  /** Trous d'une zone existante, fermés, inchangés. */
  readonly holes: readonly (readonly Position[])[];
}

/** Défaut du tracé qui empêche l'enregistrement. */
export type DraftIssue = 'tooFewVertices' | 'duplicateVertex' | 'flat' | 'selfIntersection';

/** Nombre minimal de sommets distincts d'un anneau (4 positions une fois fermé, contrat). */
export const MIN_VERTICES = 3;

/**
 * Décimales gardées pour une coordonnée : 6 décimales de degré, soit environ 0,1 m, bien en deçà
 * de la précision d'un clic sur la carte. La valeur envoyée est celle affichée.
 */
const DECIMALS = 6;

export const EMPTY_DRAFT: PolygonDraft = { vertices: [], selected: null, holes: [] };

export function roundPosition([lng, lat]: Position): Position {
  const factor = 10 ** DECIMALS;
  return [Math.round(lng * factor) / factor, Math.round(lat * factor) / factor];
}

function samePosition(a: Position, b: Position): boolean {
  return a[0] === b[0] && a[1] === b[1];
}

/**
 * Tracé d'une zone existante : anneau extérieur sans sa position de fermeture, trous gardés.
 * Un anneau non fermé (le serveur ne devrait pas en renvoyer) est repris tel quel.
 */
export function draftFromPolygon(geometry: GeoJsonPolygon): PolygonDraft {
  const [outer = [], ...holes] = geometry.coordinates;
  const closed = outer.length > 1 && samePosition(outer[0], outer[outer.length - 1]);
  const vertices = (closed ? outer.slice(0, -1) : outer).map(
    ([lng, lat]) => [lng, lat] as Position,
  );
  return { vertices, selected: null, holes };
}

/** Nouveau sommet après le sommet sélectionné (à la fin sans sélection), puis sélectionné. */
export function addVertex(draft: PolygonDraft, position: Position): PolygonDraft {
  const point = roundPosition(position);
  const index = draft.selected === null ? draft.vertices.length : draft.selected + 1;
  const vertices = [...draft.vertices.slice(0, index), point, ...draft.vertices.slice(index)];
  return { ...draft, vertices, selected: index };
}

export function moveVertex(draft: PolygonDraft, index: number, position: Position): PolygonDraft {
  if (!isIndex(draft, index)) {
    return draft;
  }
  const vertices = draft.vertices.map((vertex, i) =>
    i === index ? roundPosition(position) : vertex,
  );
  return { ...draft, vertices, selected: index };
}

/** Retrait d'un sommet ; la sélection passe au sommet précédent (au suivant pour le premier). */
export function removeVertex(draft: PolygonDraft, index: number): PolygonDraft {
  if (!isIndex(draft, index)) {
    return draft;
  }
  const vertices = draft.vertices.filter((_, i) => i !== index);
  let selected: number | null = draft.selected;
  if (vertices.length === 0) {
    selected = null;
  } else if (selected !== null && selected >= index) {
    selected = Math.max(0, selected - 1);
  }
  return { ...draft, vertices, selected };
}

export function selectVertex(draft: PolygonDraft, index: number | null): PolygonDraft {
  return index === null || isIndex(draft, index) ? { ...draft, selected: index } : draft;
}

function isIndex(draft: PolygonDraft, index: number): boolean {
  return Number.isInteger(index) && index >= 0 && index < draft.vertices.length;
}

/** Aire signée de l'anneau (formule du lacet, en degrés) : positive dans le sens trigonométrique. */
function signedArea(ring: readonly Position[]): number {
  let sum = 0;
  for (let i = 0; i < ring.length; i++) {
    const [x1, y1] = ring[i];
    const [x2, y2] = ring[(i + 1) % ring.length];
    sum += x1 * y2 - x2 * y1;
  }
  return sum / 2;
}

function orientation(a: Position, b: Position, c: Position): number {
  const value = (b[1] - a[1]) * (c[0] - b[0]) - (b[0] - a[0]) * (c[1] - b[1]);
  return value === 0 ? 0 : value > 0 ? 1 : 2;
}

function onSegment(a: Position, b: Position, c: Position): boolean {
  return (
    b[0] <= Math.max(a[0], c[0]) &&
    b[0] >= Math.min(a[0], c[0]) &&
    b[1] <= Math.max(a[1], c[1]) &&
    b[1] >= Math.min(a[1], c[1])
  );
}

/** Les segments [p1, q1] et [p2, q2] se touchent ou se croisent. */
export function segmentsIntersect(p1: Position, q1: Position, p2: Position, q2: Position): boolean {
  const o1 = orientation(p1, q1, p2);
  const o2 = orientation(p1, q1, q2);
  const o3 = orientation(p2, q2, p1);
  const o4 = orientation(p2, q2, q1);
  if (o1 !== o2 && o3 !== o4) return true;
  if (o1 === 0 && onSegment(p1, p2, q1)) return true;
  if (o2 === 0 && onSegment(p1, q2, q1)) return true;
  if (o3 === 0 && onSegment(p2, p1, q2)) return true;
  if (o4 === 0 && onSegment(p2, q1, q2)) return true;
  return false;
}

/**
 * Deux côtés non voisins de l'anneau se touchent ou se croisent (côté `i` : du sommet `i` au
 * sommet `i + 1`, le dernier revenant au premier ; voisins : `i` et `i + 1`, le premier et le
 * dernier).
 *
 * Balayage trié sur la longitude : les côtés sont triés par leur bord ouest, et chaque côté n'est
 * comparé qu'aux suivants dont le bord ouest ne dépasse pas son bord est, puis seulement si leurs
 * latitudes se chevauchent aussi. Deux côtés qui se touchent ont un point commun, donc des
 * boîtes englobantes (fermées) qui se chevauchent : le résultat est celui de la comparaison de
 * toutes les paires, avec le même test (`segmentsIntersect`), sans son coût quadratique pour un
 * contour importé de plusieurs dizaines de milliers de sommets (L1-TRK-04).
 */
export function selfIntersects(ring: readonly Position[]): boolean {
  const n = ring.length;
  const west = new Float64Array(n);
  const east = new Float64Array(n);
  const south = new Float64Array(n);
  const north = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const [x1, y1] = ring[i];
    const [x2, y2] = ring[(i + 1) % n];
    west[i] = Math.min(x1, x2);
    east[i] = Math.max(x1, x2);
    south[i] = Math.min(y1, y2);
    north[i] = Math.max(y1, y2);
  }
  const order = Array.from({ length: n }, (_, i) => i).sort((a, b) => west[a] - west[b]);
  for (let k = 0; k < n; k++) {
    const i = order[k];
    for (let m = k + 1; m < n && west[order[m]] <= east[i]; m++) {
      const j = order[m];
      if (south[j] > north[i] || south[i] > north[j]) continue;
      const [a, b] = i < j ? [i, j] : [j, i];
      const neighbours = b === a + 1 || (a === 0 && b === n - 1);
      if (neighbours) continue;
      if (segmentsIntersect(ring[a], ring[(a + 1) % n], ring[b], ring[(b + 1) % n])) {
        return true;
      }
    }
  }
  return false;
}

/**
 * Défauts du tracé, dans l'ordre où les signaler. Le serveur reste juge (`ST_IsValid`) : ce
 * contrôle évite seulement un aller-retour pour les erreurs visibles à l'œil.
 */
export function draftIssues(draft: PolygonDraft): DraftIssue[] {
  const ring = draft.vertices;
  if (ring.length < MIN_VERTICES) {
    return ['tooFewVertices'];
  }
  const keys = new Set(ring.map(([lng, lat]) => `${lng},${lat}`));
  if (keys.size !== ring.length) {
    return keys.size < MIN_VERTICES ? ['tooFewVertices'] : ['duplicateVertex'];
  }
  if (selfIntersects(ring)) {
    return ['selfIntersection'];
  }
  return signedArea(ring) === 0 ? ['flat'] : [];
}

/**
 * Polygone GeoJSON à envoyer : anneau extérieur dans le sens trigonométrique (RFC 7946,
 * § 3.1.6), fermé par la répétition de son premier sommet, coordonnées `[lng, lat]` ; trous
 * inchangés. `null` tant que le tracé a un défaut.
 */
export function toPolygon(draft: PolygonDraft): GeoJsonPolygon | null {
  if (draftIssues(draft).length > 0) {
    return null;
  }
  const ring = signedArea(draft.vertices) < 0 ? [...draft.vertices].reverse() : [...draft.vertices];
  const outer: Position[] = [...ring, ring[0]].map(([lng, lat]) => [lng, lat]);
  return { type: 'Polygon', coordinates: [outer, ...draft.holes] };
}

/** Emprise `[[ouest, sud], [est, nord]]` d'un ensemble de positions, `null` s'il est vide. */
export function boundsOf(positions: readonly Position[]): [Position, Position] | null {
  if (positions.length === 0) {
    return null;
  }
  let [west, south] = positions[0];
  let [east, north] = positions[0];
  for (const [lng, lat] of positions) {
    west = Math.min(west, lng);
    east = Math.max(east, lng);
    south = Math.min(south, lat);
    north = Math.max(north, lat);
  }
  return [
    [west, south],
    [east, north],
  ];
}

/** Forme du tracé (sommets et trous), sans la sélection. */
function shapeKey(draft: PolygonDraft): string {
  return JSON.stringify([draft.vertices, draft.holes]);
}

/**
 * Tracé en cours, avec l'historique des modifications pour « Annuler la dernière action ». La
 * sélection d'un sommet n'entre pas dans l'historique.
 */
export class PolygonEditor {
  private readonly state = signal<PolygonDraft>(EMPTY_DRAFT);
  private readonly history = signal<readonly PolygonDraft[]>([]);
  private initial: PolygonDraft = EMPTY_DRAFT;

  readonly draft = this.state.asReadonly();
  readonly canUndo = computed(() => this.history().length > 0);
  readonly issues = computed(() => draftIssues(this.state()));
  /** Le tracé diffère de celui de départ (zone existante, ou tracé vide). */
  readonly changed = computed(() => shapeKey(this.state()) !== shapeKey(this.initial));

  /** Repart d'un tracé : vide (nouvelle zone) ou celui d'une zone existante. */
  reset(draft: PolygonDraft = EMPTY_DRAFT): void {
    this.initial = draft;
    this.state.set(draft);
    this.history.set([]);
  }

  add(position: Position): void {
    this.apply(addVertex(this.state(), position));
  }

  move(index: number, position: Position): void {
    this.apply(moveVertex(this.state(), index, position));
  }

  remove(index: number): void {
    this.apply(removeVertex(this.state(), index));
  }

  /**
   * Remplace tout le tracé par un contour importé (L1-TRK-04) : anneau extérieur seul, sans
   * sommet choisi. « Annuler la dernière action » rétablit le tracé précédent, trous compris.
   */
  replace(vertices: readonly Position[]): void {
    this.apply({ vertices: vertices.map(roundPosition), selected: null, holes: [] });
  }

  select(index: number | null): void {
    this.state.set(selectVertex(this.state(), index));
  }

  undo(): void {
    const past = this.history();
    if (past.length === 0) {
      return;
    }
    this.state.set(past[past.length - 1]);
    this.history.set(past.slice(0, -1));
  }

  polygon(): GeoJsonPolygon | null {
    return toPolygon(this.state());
  }

  private apply(next: PolygonDraft): void {
    const current = this.state();
    if (next === current || shapeKey(next) === shapeKey(current)) {
      this.state.set(next);
      return;
    }
    this.history.update((past) => [...past, current]);
    this.state.set(next);
  }
}
