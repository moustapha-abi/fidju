import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import { ClientApi, type ParametresSuivi } from '../outils/api';
import { lireConfig } from '../outils/config';
import { PARAMETRES_DE_SUIVI_D_ESSAI } from '../outils/positions';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';
import {
  alerteDeLaTrame,
  attenteDUnePasseMs,
  attenteMaxDeDetectionMs,
  DELAI_D_ESSAI_SECONDES,
  fixerDelaiDeTabletteSilencieuse,
  tramesDeLAlerte,
} from '../outils/tablette-silencieuse';

/**
 * Contrôle des utilitaires des scénarios de la tablette silencieuse (G2-6), sans pile : un faux cœur local. Ces tests
 * ne prouvent rien du produit ; ils évitent qu'une erreur d'outil passe pour une anomalie.
 */

function trame(type: string, alerte: Record<string, unknown> | undefined): MessageTempsReel {
  return {
    destination: '/topic/alerts',
    recuA: '2026-12-10T10:00:00Z',
    type,
    messageId: 'm',
    sentAt: '2026-12-10T10:00:00Z',
    data: alerte ? { alert: alerte } : {},
  };
}

test.describe('durées et trames', () => {
  test('la pause de détection vaut 30 s par défaut et se règle par l’environnement', () => {
    expect(lireConfig({}).silentTabletCheckSeconds).toBe(30);
    expect(lireConfig({ FIDJU_E2E_SILENT_CHECK_SECONDS: '5' }).silentTabletCheckSeconds).toBe(5);
    // Une valeur illisible ou nulle revient au défaut : jamais une attente de 0 s qui conclurait trop tôt.
    expect(lireConfig({ FIDJU_E2E_SILENT_CHECK_SECONDS: '0' }).silentTabletCheckSeconds).toBe(30);
    expect(lireConfig({ FIDJU_E2E_SILENT_CHECK_SECONDS: 'abc' }).silentTabletCheckSeconds).toBe(30);
  });

  test('l’attente couvre le délai saisi, une pause de détection entière et une marge', () => {
    const config = { silentTabletCheckSeconds: 30 };
    expect(attenteMaxDeDetectionMs(5, config)).toBe(50_000);
    expect(attenteMaxDeDetectionMs(5, { silentTabletCheckSeconds: 2 })).toBe(22_000);
    expect(attenteDUnePasseMs(config)).toBe(40_000);
    expect(DELAI_D_ESSAI_SECONDES).toBeGreaterThanOrEqual(1);
  });

  test('alerte lue dans la trame ; seules ALERT_RAISED et ALERT_UPDATED en portent une', () => {
    expect(alerteDeLaTrame(trame('ALERT_RAISED', { id: 'a1' }))?.id).toBe('a1');
    expect(alerteDeLaTrame(trame('ALERT_UPDATED', { id: 'a1' }))?.id).toBe('a1');
    expect(alerteDeLaTrame(trame('VEHICLE_POSITION', { id: 'a1' }))).toBeUndefined();
    expect(alerteDeLaTrame(trame('ALERT_RAISED', undefined))).toBeUndefined();
  });

  test('trames d’une alerte, filtrées par type de trame', () => {
    const session = {
      messages: [
        trame('ALERT_RAISED', { id: 'a1' }),
        trame('ALERT_RAISED', { id: 'a2' }),
        trame('ALERT_UPDATED', { id: 'a1', status: 'RESOLVED' }),
      ],
    } as unknown as SessionStomp;
    expect(tramesDeLAlerte(session, 'a1')).toHaveLength(2);
    expect(tramesDeLAlerte(session, 'a1', 'ALERT_RAISED')).toHaveLength(1);
    expect(tramesDeLAlerte(session, 'a1', 'ALERT_UPDATED')).toHaveLength(1);
    expect(tramesDeLAlerte(session, 'a3')).toHaveLength(0);
  });
});

test.describe('fixerDelaiDeTabletteSilencieuse', () => {
  let serveur: Server;
  let ecritures: ParametresSuivi[];
  let enBase: ParametresSuivi | undefined;
  let echecsDePut: number;

  test.beforeEach(async () => {
    ecritures = [];
    echecsDePut = 0;
    enBase = { ...PARAMETRES_DE_SUIVI_D_ESSAI, maxBatchSize: 7, silentTabletThresholdSeconds: 900 };
    serveur = createServer((req, res) => {
      let corps = '';
      req.on('data', (morceau: Buffer) => (corps += morceau.toString()));
      req.on('end', () => {
        res.setHeader('content-type', 'application/json');
        if (req.method === 'PUT' && echecsDePut > 0) {
          echecsDePut -= 1;
          res.statusCode = 500;
          res.end('{}');
          return;
        }
        if (req.method === 'PUT') {
          enBase = JSON.parse(corps) as ParametresSuivi;
          ecritures.push(enBase);
          res.end(corps);
          return;
        }
        res.statusCode = enBase ? 200 : 404;
        res.end(JSON.stringify(enBase ?? { code: 'TRACKING_SETTINGS_NOT_SET' }));
      });
    });
    await new Promise<void>((resolve) => serveur.listen(0, '127.0.0.1', resolve));
  });

  test.afterEach(async () => {
    await new Promise<void>((resolve) => serveur.close(() => resolve()));
  });

  function contexte() {
    const port = (serveur.address() as AddressInfo).port;
    const config = lireConfig({
      FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
      FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
      FIDJU_KC_TEST_USERS_PASSWORD: 'mot-de-passe-de-test-unitaire',
    });
    return { config, admin: new ClientApi('admin-test', config, () => Promise.resolve('jeton-fictif')) };
  }

  test('seul le délai change, et il est remis une seule fois', async () => {
    const { config, admin } = contexte();
    const reglage = await fixerDelaiDeTabletteSilencieuse(admin, 5, config);
    expect(reglage.avant.silentTabletThresholdSeconds).toBe(900);
    expect(ecritures).toHaveLength(1);
    expect(ecritures[0]).toEqual({ ...reglage.avant, silentTabletThresholdSeconds: 5 });

    await reglage.restaurer();
    await reglage.restaurer();
    expect(ecritures).toHaveLength(2);
    expect(ecritures[1]).toEqual(reglage.avant);
    expect(enBase?.maxBatchSize).toBe(7);
  });

  test('une remise en échec n’est pas tenue pour faite : elle est retentée à l’appel suivant', async () => {
    const { config, admin } = contexte();
    const reglage = await fixerDelaiDeTabletteSilencieuse(admin, 5, config);
    echecsDePut = 1;
    await reglage.restaurer();
    expect((enBase as ParametresSuivi).silentTabletThresholdSeconds).toBe(5);
    await reglage.restaurer();
    expect((enBase as ParametresSuivi).silentTabletThresholdSeconds).toBe(900);
    await reglage.restaurer();
    expect(ecritures).toHaveLength(2);
  });

  test('paramètres jamais saisis : les valeurs d’essai sont saisies d’abord, puis le délai d’essai', async () => {
    enBase = undefined;
    const { config, admin } = contexte();
    const reglage = await fixerDelaiDeTabletteSilencieuse(admin, 5, config);
    expect(ecritures).toHaveLength(2);
    expect(ecritures[0]).toEqual(PARAMETRES_DE_SUIVI_D_ESSAI);
    expect((enBase as ParametresSuivi | undefined)?.silentTabletThresholdSeconds).toBe(5);
    await reglage.restaurer();
    expect(enBase).toEqual(PARAMETRES_DE_SUIVI_D_ESSAI);
  });

  test('adresse non locale : refusée avant toute écriture', async () => {
    const { admin } = contexte();
    const port = (serveur.address() as AddressInfo).port;
    await expect(
      fixerDelaiDeTabletteSilencieuse(admin, 5, {
        ...lireConfig({}),
        apiUrl: 'https://recette.fidju.sn',
        keycloakUrl: `http://127.0.0.1:${port}`,
      }),
    ).rejects.toThrow();
    expect(ecritures).toHaveLength(0);
  });
});
