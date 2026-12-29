import { expect, test } from '@playwright/test';
import { FICHES_DE_LA_FLOTTE, planDesEnvois, TAILLE_DE_LA_FLOTTE } from '../outils/flotte';
import {
  MOTIF_NUMERO,
  NUMERO_HORS_LISTE_FICTIF,
  NUMEROS_CHAUFFEURS_FICTIFS,
  NUMEROS_CONNEXION_FICTIFS,
  NUMEROS_FICTIFS,
  NUMEROS_FLOTTE_FICTIFS,
} from '../donnees/numeros-fictifs';

test.describe('flotte d’essai (G2-5.2)', () => {
  test('huit fiches, sans doublon sur ce qui doit être unique, au format du contrat', () => {
    expect(FICHES_DE_LA_FLOTTE).toHaveLength(TAILLE_DE_LA_FLOTTE);
    for (const cle of ['imei', 'sim', 'plaque', 'matricule', 'permis', 'courriel', 'telephone'] as const) {
      expect(new Set(FICHES_DE_LA_FLOTTE.map((fiche) => fiche[cle])).size, cle).toBe(TAILLE_DE_LA_FLOTTE);
    }
    for (const fiche of FICHES_DE_LA_FLOTTE) {
      expect(fiche.imei).toMatch(/^[0-9]{15}$/);
      expect(fiche.telephone).toMatch(MOTIF_NUMERO);
    }
  });

  test('les numéros de la flotte ne recoupent aucune autre liste fictive', () => {
    const autres = new Set([
      ...NUMEROS_FICTIFS,
      ...NUMEROS_CHAUFFEURS_FICTIFS,
      ...NUMEROS_CONNEXION_FICTIFS,
      NUMERO_HORS_LISTE_FICTIF,
    ]);
    expect(NUMEROS_FLOTTE_FICTIFS.filter((numero) => autres.has(numero))).toEqual([]);
  });

  test('plan des envois : le tricycle en course à chaque pas, les autres à la cadence au repos', () => {
    const plan = planDesEnvois({ idleSeconds: 30, onRideSeconds: 10 }, 3, 1, 2);
    expect(plan.pasSecondes).toBe(10);
    expect(plan.pas).toEqual([[0, 1, 2], [1], [1], [0, 1, 2], [1], [1], [0, 1, 2]]);
  });

  test('plan des envois : des cadences inversées ou nulles sont refusées', () => {
    expect(() => planDesEnvois({ idleSeconds: 5, onRideSeconds: 10 }, 8, 0, 3)).toThrow(/Cadences inattendues/);
    expect(() => planDesEnvois({ idleSeconds: 30, onRideSeconds: 0 }, 8, 0, 3)).toThrow(/Cadences inattendues/);
  });
});
