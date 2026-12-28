import { expect, test } from '@playwright/test';
import { CHAUFFEUR_DE_TEST, SECOND_CHAUFFEUR_DE_TEST } from '../outils/chauffeur';
import { cheminsDeLaCle, contientLeTexte } from '../outils/confidentialite';
import { lireConfig } from '../outils/config';
import { preparerSecondPassager } from '../outils/second-passager';
import { MOTIF_NUMERO } from '../donnees/numeros-fictifs';

test.describe('recherches d\'absence chez le passager (G2-2.15)', () => {
  test('une clé est trouvée à toute profondeur, et ignorée quand elle est absente ou nulle', () => {
    const messages = [
      { data: { ride: { driver: { id: 'd', lastName: 'Nom' } } } },
      { data: { ride: { driver: { id: 'd', lastName: null }, cancellation: null } } },
    ];
    expect(cheminsDeLaCle(messages, 'lastName')).toEqual(['[0].data.ride.driver.lastName']);
    expect(cheminsDeLaCle({ cancellation: { reason: 'x' } }, 'reason')).toEqual(['cancellation.reason']);
    expect(cheminsDeLaCle({ cancellation: { cancelledBy: { role: 'OPERATOR' } } }, 'reason')).toEqual([]);
    expect(cheminsDeLaCle(null, 'reason')).toEqual([]);
  });

  test('un texte est trouvé dans une valeur imbriquée, guillemets compris ; un texte vide est refusé', () => {
    expect(contientLeTexte({ a: [{ b: 'motif "rare" 42' }] }, 'motif "rare" 42')).toBe(true);
    expect(contientLeTexte({ a: 'autre' }, 'motif')).toBe(false);
    expect(contientLeTexte(undefined, 'motif')).toBe(false);
    expect(() => contientLeTexte({}, '')).toThrow(/vide/);
  });
});

test.describe('second chauffeur et second passager (G2-2.14)', () => {
  test('la fiche du second chauffeur ne partage aucune clé de recherche avec la première', () => {
    for (const cle of ['imei', 'sim', 'plaque', 'matricule', 'permis', 'nom', 'courriel', 'telephone'] as const) {
      expect(SECOND_CHAUFFEUR_DE_TEST[cle], cle).not.toBe(CHAUFFEUR_DE_TEST[cle]);
    }
    expect(SECOND_CHAUFFEUR_DE_TEST.imei).toMatch(/^[0-9]{15}$/);
    expect(SECOND_CHAUFFEUR_DE_TEST.telephone).toMatch(MOTIF_NUMERO);
    expect(SECOND_CHAUFFEUR_DE_TEST.plaque.length).toBeLessThanOrEqual(20);
    expect(SECOND_CHAUFFEUR_DE_TEST.sim.length).toBeLessThanOrEqual(20);
  });

  test('le second passager n\'est jamais créé hors de la pile de développement', async () => {
    const env = { FIDJU_KC_TEST_USERS_PASSWORD: 'mot-de-passe-unitaire' };
    await expect(
      preparerSecondPassager(lireConfig({ ...env, FIDJU_E2E_API_URL: 'https://recette.fidju.sn' })),
    ).rejects.toThrow(/cœur/);
    await expect(
      preparerSecondPassager(lireConfig({ ...env, FIDJU_E2E_KEYCLOAK_URL: 'http://localhost:8180/auth' })),
    ).rejects.toThrow(/chemin/);
    await expect(preparerSecondPassager(lireConfig({}))).rejects.toThrow(/FIDJU_KC_TEST_USERS_PASSWORD/);
  });
});
