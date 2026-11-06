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
  selectVertex,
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
