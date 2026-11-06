import { Position } from '../../../api/zone.models';
import {
  addVertex,
  boundsOf,
  draftFromPolygon,
  draftIssues,
  EMPTY_DRAFT,
  moveVertex,
  PolygonDraft,
  PolygonEditor,
  removeVertex,
  roundPosition,
  segmentsIntersect,
  selectVertex,
  selfIntersects,
  toPolygon,
} from './polygon-draft';

// Positions de test (carré de 0,01° autour d'un point quelconque) : aucune zone réelle.
const A: Position = [-16.28, 12.56];
const B: Position = [-16.27, 12.56];
const C: Position = [-16.27, 12.57];
const D: Position = [-16.28, 12.57];

function draftOf(...vertices: Position[]): PolygonDraft {
  return { vertices, selected: null, holes: [] };
}

/**
 * Ancien contrôle, gardé comme référence : comparaison de toutes les paires de côtés non
 * voisins. `selfIntersects` doit donner exactement le même résultat.
 */
function selfIntersectsAllPairs(ring: readonly Position[]): boolean {
  const n = ring.length;
  for (let i = 0; i < n; i++) {
    for (let j = i + 1; j < n; j++) {
      const neighbours = j === i + 1 || (i === 0 && j === n - 1);
      if (neighbours) continue;
      if (segmentsIntersect(ring[i], ring[(i + 1) % n], ring[j], ring[(j + 1) % n])) {
        return true;
      }
    }
  }
  return false;
}

/** Générateur pseudo-aléatoire reproductible (congruence linéaire). */
function seeded(seed: number): () => number {
  let state = seed;
  return () => {
    state = (state * 1103515245 + 12345) % 2147483648;
    return state / 2147483648;
  };
}

/**
 * Anneau aléatoire de `count` sommets. Sur une petite grille entière, les contacts, côtés
 * colinéaires et sommets répétés sont fréquents ; `star` donne un anneau simple (sommets triés
 * par angle autour d'un centre), `decimals` des coordonnées à 6 décimales près de Ziguinchor.
 */
function randomRing(
  random: () => number,
  count: number,
  kind: 'grid' | 'star' | 'decimals',
): Position[] {
  if (kind === 'grid') {
    const size = 2 + Math.floor(random() * 6);
    return Array.from({ length: count }, () => [
      Math.floor(random() * size),
      Math.floor(random() * size),
    ]);
  }
  if (kind === 'star') {
    const angles = Array.from({ length: count }, () => random() * 2 * Math.PI).sort(
      (a, b) => a - b,
    );
    return angles.map((angle) => {
      const radius = 1 + Math.floor(random() * 4);
      return [Math.round(radius * Math.cos(angle) * 4), Math.round(radius * Math.sin(angle) * 4)];
    });
  }
  return Array.from({ length: count }, () =>
    roundPosition([-16.28 + random() * 0.002, 12.56 + random() * 0.002]),
  );
}

describe('Tracé d’un polygone de zone', () => {
  describe('ajout, déplacement, retrait de sommets', () => {
    it('ajoute les sommets à la fin et sélectionne le dernier ajouté', () => {
      let draft = addVertex(EMPTY_DRAFT, A);
      draft = addVertex(draft, B);

      expect(draft.vertices).toEqual([A, B]);
      expect(draft.selected).toBe(1);
    });

    it('insère un sommet après le sommet sélectionné', () => {
      const draft = addVertex(selectVertex(draftOf(A, B, C), 0), D);

      expect(draft.vertices).toEqual([A, D, B, C]);
      expect(draft.selected).toBe(1);
    });

    it('arrondit les coordonnées à 6 décimales, ordre [lng, lat] gardé', () => {
      const draft = addVertex(EMPTY_DRAFT, [-16.2712345678, 12.5698765432]);

      expect(draft.vertices[0]).toEqual([-16.271235, 12.569877]);
      expect(roundPosition([1.0000004, -2.0000006])).toEqual([1, -2.000001]);
    });

    it('déplace un sommet et le sélectionne', () => {
      const draft = moveVertex(draftOf(A, B, C), 2, D);

      expect(draft.vertices).toEqual([A, B, D]);
      expect(draft.selected).toBe(2);
    });

    it('ignore un déplacement ou un retrait hors de la liste', () => {
      const draft = draftOf(A, B, C);

      expect(moveVertex(draft, 3, D)).toBe(draft);
      expect(moveVertex(draft, -1, D)).toBe(draft);
      expect(removeVertex(draft, 5)).toBe(draft);
      expect(selectVertex(draft, 9)).toBe(draft);
    });

    it('retire un sommet et reporte la sélection sur le précédent', () => {
      const draft = removeVertex(selectVertex(draftOf(A, B, C), 2), 2);

      expect(draft.vertices).toEqual([A, B]);
      expect(draft.selected).toBe(1);
    });

    it('garde la sélection sur le premier sommet quand on le retire', () => {
      const draft = removeVertex(selectVertex(draftOf(A, B, C), 0), 0);

      expect(draft.vertices).toEqual([B, C]);
      expect(draft.selected).toBe(0);
    });

    it('vide la sélection quand le dernier sommet est retiré', () => {
      const draft = removeVertex(selectVertex(draftOf(A), 0), 0);

      expect(draft).toEqual(EMPTY_DRAFT);
    });
  });

  describe('contrôles avant l’envoi', () => {
    it('exige au moins 3 sommets', () => {
      expect(draftIssues(EMPTY_DRAFT)).toEqual(['tooFewVertices']);
      expect(draftIssues(draftOf(A, B))).toEqual(['tooFewVertices']);
      expect(draftIssues(draftOf(A, B, C))).toEqual([]);
    });

    it('compte les sommets distincts', () => {
      expect(draftIssues(draftOf(A, B, A))).toEqual(['tooFewVertices']);
      expect(draftIssues(draftOf(A, B, C, B))).toEqual(['duplicateVertex']);
    });

    it('refuse des sommets alignés (aire nulle)', () => {
      expect(draftIssues(draftOf([0, 0], [1, 1], [2, 2]))).toEqual(['flat']);
    });

    it('refuse un anneau qui se croise (nœud papillon)', () => {
      expect(draftIssues(draftOf(A, C, B, D))).toEqual(['selfIntersection']);
    });

    it('refuse un côté qui touche un autre côté non voisin', () => {
      // Le sommet [1, 0] touche le côté [[0, 0], [2, 0]] : anneau dégénéré pour PostGIS.
      expect(draftIssues(draftOf([0, 0], [2, 0], [2, 2], [1, 0], [0, 2]))).toEqual([
        'selfIntersection',
      ]);
    });

    it('accepte un polygone concave', () => {
      expect(draftIssues(draftOf([0, 0], [4, 0], [4, 4], [2, 1], [0, 4]))).toEqual([]);
    });

    it('détecte les auto-intersections comme la comparaison de toutes les paires de côtés', () => {
      const random = seeded(20261106);
      const counts = { grid: [0, 0], star: [0, 0], decimals: [0, 0] };
      for (const kind of ['grid', 'star', 'decimals'] as const) {
        for (let trial = 0; trial < 3000; trial++) {
          const ring = randomRing(random, Math.floor(random() * 14), kind);
          const expected = selfIntersectsAllPairs(ring);
          expect(selfIntersects(ring), JSON.stringify(ring)).toBe(expected);
          counts[kind][expected ? 1 : 0]++;
        }
      }
      // Les deux issues sont bien représentées dans chaque famille d'anneaux.
      for (const [without, withIntersection] of Object.values(counts)) {
        expect(without).toBeGreaterThan(100);
        expect(withIntersection).toBeGreaterThan(100);
      }
    });

    it('traite comme avant les contacts, côtés colinéaires, sommets répétés et côtés voisins', () => {
      const rings: Position[][] = [
        // Côtés voisins seulement : triangle, aller-retour, anneau d'un seul sommet.
        [
          [0, 0],
          [2, 0],
          [1, 1],
        ],
        [
          [0, 0],
          [1, 0],
        ],
        [[0, 0]],
        [],
        // Sommet qui touche un côté non voisin.
        [
          [0, 0],
          [2, 0],
          [2, 2],
          [1, 0],
          [0, 2],
        ],
        // Côtés colinéaires qui se recouvrent, puis qui se suivent sans se toucher.
        [
          [0, 0],
          [3, 0],
          [3, 1],
          [2, 0],
          [1, 0],
          [0, 1],
        ],
        [
          [0, 0],
          [1, 0],
          [2, 0],
          [3, 0],
          [3, 1],
        ],
        // Sommet répété (non voisin) et retour sur le sommet précédent.
        [
          [0, 0],
          [2, 0],
          [1, 1],
          [2, 0],
          [2, 2],
        ],
        [
          [0, 0],
          [1, 0],
          [1, 0],
          [1, 1],
        ],
        // Côtés verticaux à la même longitude, puis nœud papillon.
        [
          [0, 0],
          [0, 2],
          [1, 2],
          [1, 1],
          [0, 1],
          [-1, 3],
        ],
        [A, C, B, D],
      ];
      for (const ring of rings) {
        expect(selfIntersects(ring), JSON.stringify(ring)).toBe(selfIntersectsAllPairs(ring));
      }
    });
  });

  describe('polygone GeoJSON envoyé', () => {
    it('ferme l’anneau en répétant le premier sommet', () => {
      const polygon = toPolygon(draftOf(A, B, C, D));

      expect(polygon).toEqual({ type: 'Polygon', coordinates: [[A, B, C, D, A]] });
      expect(polygon?.coordinates[0].length).toBe(5);
    });

    it('oriente l’anneau extérieur dans le sens trigonométrique (RFC 7946)', () => {
      // Tracé dans le sens des aiguilles d'une montre : A, D, C, B.
      const polygon = toPolygon(draftOf(A, D, C, B));

      expect(polygon?.coordinates[0]).toEqual([B, C, D, A, B]);
    });

    it('garde l’ordre [lng, lat] du contrat', () => {
      const polygon = toPolygon(draftOf(A, B, C));

      const [lng, lat] = polygon!.coordinates[0][0];
      expect(lng).toBe(-16.28);
      expect(lat).toBe(12.56);
    });

    it('ne produit rien tant que le tracé a un défaut', () => {
      expect(toPolygon(draftOf(A, B))).toBeNull();
      expect(toPolygon(draftOf(A, C, B, D))).toBeNull();
    });

    it('garde les trous d’une zone existante tels quels', () => {
      const hole: Position[] = [
        [-16.276, 12.564],
        [-16.274, 12.566],
        [-16.276, 12.566],
        [-16.276, 12.564],
      ];
      const draft = draftFromPolygon({ type: 'Polygon', coordinates: [[A, B, C, D, A], hole] });

      expect(draft.vertices).toEqual([A, B, C, D]);
      expect(toPolygon(draft)?.coordinates).toEqual([[A, B, C, D, A], hole]);
    });

    it('reprend une zone existante sans sa position de fermeture', () => {
      const draft = draftFromPolygon({ type: 'Polygon', coordinates: [[A, B, C, A]] });

      expect(draft).toEqual({ vertices: [A, B, C], selected: null, holes: [] });
    });

    it('reprend tel quel un anneau reçu non fermé', () => {
      expect(draftFromPolygon({ type: 'Polygon', coordinates: [[A, B, C]] }).vertices).toEqual([
        A,
        B,
        C,
      ]);
    });
  });

  it('calcule l’emprise d’un ensemble de positions', () => {
    expect(boundsOf([A, C, B])).toEqual([
      [-16.28, 12.56],
      [-16.27, 12.57],
    ]);
    expect(boundsOf([])).toBeNull();
  });

  describe('éditeur avec annulation', () => {
    it('annule les actions une à une, sans compter la sélection', () => {
      const editor = new PolygonEditor();
      editor.add(A);
      editor.add(B);
      editor.select(0);
      editor.move(0, C);
      editor.remove(1);

      expect(editor.draft().vertices).toEqual([C]);
      editor.undo();
      expect(editor.draft().vertices).toEqual([C, B]);
      editor.undo();
      expect(editor.draft().vertices).toEqual([A, B]);
      editor.undo();
      expect(editor.draft().vertices).toEqual([A]);
      editor.undo();
      expect(editor.draft().vertices).toEqual([]);
      expect(editor.canUndo()).toBe(false);
      editor.undo();
      expect(editor.draft().vertices).toEqual([]);
    });

    it('signale un changement par rapport au tracé de départ', () => {
      const editor = new PolygonEditor();
      editor.reset(draftOf(A, B, C));
      expect(editor.changed()).toBe(false);

      editor.move(1, D);
      expect(editor.changed()).toBe(true);
      editor.undo();
      expect(editor.changed()).toBe(false);
    });

    it('n’ajoute rien à l’historique pour un déplacement sans effet', () => {
      const editor = new PolygonEditor();
      editor.reset(draftOf(A, B, C));
      editor.move(0, A);

      expect(editor.canUndo()).toBe(false);
    });

    it('remplace tout le tracé par un contour importé, annulable d’une action', () => {
      const editor = new PolygonEditor();
      const hole: Position[] = [
        [-16.276, 12.564],
        [-16.274, 12.564],
        [-16.274, 12.566],
        [-16.276, 12.564],
      ];
      editor.reset({ vertices: [A, B, C, D], selected: null, holes: [hole] });
      editor.select(2);

      editor.replace([D, C, [-16.2750004, 12.5649996]]);

      expect(editor.draft()).toEqual({
        vertices: [D, C, [-16.275, 12.565]],
        selected: null,
        holes: [],
      });
      expect(editor.changed()).toBe(true);
      editor.undo();
      expect(editor.draft().vertices).toEqual([A, B, C, D]);
      expect(editor.draft().holes).toEqual([hole]);
      expect(editor.changed()).toBe(false);
    });

    it('compte la perte des enclaves comme un changement', () => {
      const editor = new PolygonEditor();
      const hole: Position[] = [A, B, C, A];
      editor.reset({ vertices: [A, B, C, D], selected: null, holes: [hole] });

      editor.replace([A, B, C, D]);

      expect(editor.changed()).toBe(true);
      expect(editor.canUndo()).toBe(true);
    });

    it('expose les défauts et le polygone à envoyer', () => {
      const editor = new PolygonEditor();
      editor.add(A);
      editor.add(B);
      expect(editor.issues()).toEqual(['tooFewVertices']);
      expect(editor.polygon()).toBeNull();

      editor.add(C);
      expect(editor.issues()).toEqual([]);
      expect(editor.polygon()?.coordinates[0]).toEqual([A, B, C, A]);
    });
  });
});
