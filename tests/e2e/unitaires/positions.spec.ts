import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import { ClientApi } from '../outils/api';
import { lireConfig } from '../outils/config';
import {
  construirePoints,
  ecartMs,
  garantirParametresDeSuivi,
  instantsEspaces,
  memeInstant,
  PARAMETRES_DE_SUIVI_D_ESSAI,
} from '../outils/positions';

/**
 * Contrôle des utilitaires des scénarios de positions (G2-5), sans pile : un faux cœur local. Ces tests ne prouvent
 * rien du produit ; ils évitent qu'une erreur d'outil passe pour une anomalie.
 */

test.describe('points et instants', () => {
  test('les points sont distincts, ordonnés, dans les bornes du contrat', () => {
    const points = construirePoints({ lat: 12.58, lng: -16.27 }, [1_000, 2_000, 3_000]);
    expect(points.map((p) => p.recordedAt)).toEqual([
      '1970-01-01T00:00:01.000Z',
      '1970-01-01T00:00:02.000Z',
      '1970-01-01T00:00:03.000Z',
    ]);
    expect(new Set(points.map((p) => `${p.point.lat}|${p.point.lng}`)).size).toBe(3);
    for (const p of points) {
      expect(p.headingDegrees).toBeGreaterThanOrEqual(0);
      expect(p.headingDegrees).toBeLessThan(360);
      expect(p.speedMetersPerSecond).toBeGreaterThanOrEqual(0);
      expect(p.accuracyMeters).toBeGreaterThanOrEqual(0);
    }
  });

  test('instants espacés : le dernier à la fin, strictement croissants, plancher respecté', () => {
    expect(instantsEspaces(10_000, 4, 200, 0)).toEqual([9_400, 9_600, 9_800, 10_000]);
    expect(() => instantsEspaces(10_000, 4, 200, 9_500)).toThrow(/plancher/);
    expect(instantsEspaces(10_000, 1, 200, 10_000)).toEqual([10_000]);
  });

  test('écart et égalité d’instants, quel que soit le format de sérialisation', () => {
    expect(ecartMs('2026-12-10T10:00:00Z', '2026-12-10T10:00:02.500Z')).toBe(2_500);
    expect(memeInstant('2026-12-10T10:00:00Z', '2026-12-10T10:00:00.000Z')).toBe(true);
    expect(memeInstant('2026-12-10T10:00:00Z', '2026-12-10T10:00:00.001Z')).toBe(false);
  });

  test('les paramètres d’essai respectent les contrôles du schéma TrackingSettings', () => {
    const p = PARAMETRES_DE_SUIVI_D_ESSAI;
    for (const valeur of [
      p.reportingIntervals.idleSeconds,
      p.reportingIntervals.onRideSeconds,
      p.reportingIntervals.offDutySeconds,
      p.offDutyMovementThresholdMeters,
      p.silentTabletThresholdSeconds,
      p.maxBatchSize,
    ]) {
      expect(Number.isInteger(valeur) && valeur >= 1).toBe(true);
    }
    expect(p.operatingHours.timeZone).toBe('Africa/Dakar');
    for (const creneau of p.operatingHours.slots) {
      expect(new Set(creneau.daysOfWeek).size).toBe(creneau.daysOfWeek.length);
      expect(creneau.opensAt).toMatch(/^([01][0-9]|2[0-3]):[0-5][0-9]$/);
      expect(creneau.closesAt).toMatch(/^([01][0-9]|2[0-3]):[0-5][0-9]$/);
    }
  });
});

test.describe('garantirParametresDeSuivi', () => {
  let serveur: Server;
  let requetes: string[];
  let reponse: { statut: number; corps: unknown };

  test.beforeEach(async () => {
    requetes = [];
    reponse = { statut: 404, corps: { code: 'TRACKING_SETTINGS_NOT_SET' } };
    serveur = createServer((req, res) => {
      requetes.push(`${req.method} ${req.url}`);
      let corps = '';
      req.on('data', (morceau: Buffer) => (corps += morceau.toString()));
      req.on('end', () => {
        if (req.url?.startsWith('/realms/')) {
          res.setHeader('content-type', 'application/json');
          res.end(JSON.stringify({ access_token: 'jeton-fictif', expires_in: 300 }));
          return;
        }
        if (req.method === 'PUT') {
          res.statusCode = 200;
          res.setHeader('content-type', 'application/json');
          res.end(corps);
          return;
        }
        res.statusCode = reponse.statut;
        res.setHeader('content-type', reponse.statut === 200 ? 'application/json' : 'application/problem+json');
        res.end(JSON.stringify(reponse.corps));
      });
    });
    await new Promise<void>((resolve) => serveur.listen(0, '127.0.0.1', resolve));
  });

  test.afterEach(async () => {
    await new Promise<void>((resolve) => serveur.close(() => resolve()));
  });

  function clientAdmin(): ClientApi {
    const port = (serveur.address() as AddressInfo).port;
    const config = lireConfig({
      FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
      FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
      FIDJU_KC_TEST_USERS_PASSWORD: 'mot-de-passe-de-test-unitaire',
    });
    return new ClientApi('admin-test', config, () => Promise.resolve('jeton-fictif'));
  }

  test('paramètres jamais saisis : les valeurs d’essai sont saisies une fois', async () => {
    const resultat = await garantirParametresDeSuivi(clientAdmin());
    expect(resultat.saisisParLeTest).toBe(true);
    expect(resultat.parametres).toEqual(PARAMETRES_DE_SUIVI_D_ESSAI);
    expect(requetes.filter((r) => r.startsWith('PUT'))).toHaveLength(1);
  });

  test('paramètres déjà saisis : rien n’est écrit', async () => {
    reponse = { statut: 200, corps: { ...PARAMETRES_DE_SUIVI_D_ESSAI, maxBatchSize: 7 } };
    const resultat = await garantirParametresDeSuivi(clientAdmin());
    expect(resultat.saisisParLeTest).toBe(false);
    expect(resultat.parametres.maxBatchSize).toBe(7);
    expect(requetes.filter((r) => r.startsWith('PUT'))).toHaveLength(0);
  });

  test('une lecture inattendue arrête le scénario sans rien écrire', async () => {
    reponse = { statut: 500, corps: { code: 'INTERNAL_ERROR' } };
    await expect(garantirParametresDeSuivi(clientAdmin())).rejects.toThrow(/getTrackingSettings : HTTP 500/);
    expect(requetes.filter((r) => r.startsWith('PUT'))).toHaveLength(0);
  });

  test('adresse non locale : refusée avant tout PUT', async () => {
    reponse = { statut: 404, corps: { code: 'TRACKING_SETTINGS_NOT_SET' } };
    const port = (serveur.address() as AddressInfo).port;
    const distante = { apiUrl: 'https://recette.fidju.sn', keycloakUrl: `http://127.0.0.1:${port}` };
    await expect(garantirParametresDeSuivi(clientAdmin(), distante)).rejects.toThrow();
    const keycloakDistant = { apiUrl: `http://127.0.0.1:${port}`, keycloakUrl: 'https://auth.fidju.sn' };
    await expect(garantirParametresDeSuivi(clientAdmin(), keycloakDistant)).rejects.toThrow();
    expect(requetes.filter((r) => r.startsWith('PUT'))).toHaveLength(0);
  });
});
