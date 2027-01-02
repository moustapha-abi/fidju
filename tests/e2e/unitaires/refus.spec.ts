import { createVerify, generateKeyPairSync } from 'node:crypto';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import { lireConfig } from '../outils/config';
import { AdminKeycloak } from '../outils/keycloak-admin';
import { avecNettoyage, ecartsDuRefus, imeiJetable, jetonAltere, jetonSansSignature, jetonSigneParUneAutreCle } from '../outils/refus';

const partie = (jeton: string, rang: number): Record<string, unknown> =>
  JSON.parse(Buffer.from(jeton.split('.')[rang] as string, 'base64url').toString('utf8')) as Record<string, unknown>;

const b64 = (valeur: unknown): string => Buffer.from(JSON.stringify(valeur)).toString('base64url');
const MODELE = `${b64({ alg: 'RS256', kid: 'k' })}.${b64({ iss: 'http://exemple.invalid', sub: 's' })}.c2lnbmF0dXJl`;

test('les jetons fabriqués gardent les revendications voulues et ne portent pas la signature du modèle', () => {
  const signe = jetonSigneParUneAutreCle(MODELE, { iss: 'http://autre.invalid' });
  expect(partie(signe, 1)).toEqual({ iss: 'http://autre.invalid', sub: 's' });
  expect(signe.split('.')[2]).not.toBe('c2lnbmF0dXJl');
  const { publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const [enTete, corps, signature] = signe.split('.') as [string, string, string];
  expect(createVerify('RSA-SHA256').update(`${enTete}.${corps}`).verify(publicKey, signature, 'base64url')).toBe(false);

  const altere = jetonAltere(MODELE, { sub: 'autre' });
  expect([partie(altere, 1)['sub'], altere.split('.')[2]]).toEqual(['autre', 'c2lnbmF0dXJl']);

  const nu = jetonSansSignature(MODELE);
  expect([partie(nu, 0)['alg'], nu.split('.')[2]]).toEqual(['none', '']);
});

test('un corps de refus ne porte que le schéma Problem et aucune donnée à taire', () => {
  const refus = { type: 'about:blank', title: 'Refus', status: 403, code: 'ACCOUNT_DISABLED' };
  expect(ecartsDuRefus(refus, ['FDJ-E2E-02'])).toEqual([]);
  expect(ecartsDuRefus({ ...refus, items: [] })).toHaveLength(1);
  expect(ecartsDuRefus({ ...refus, detail: 'compte fdj-e2e-02' }, ['FDJ-E2E-02'])).toHaveLength(1);
  expect(ecartsDuRefus(undefined)).toHaveLength(1);
});

test('l\'IMEI jetable compte 15 chiffres et commence par 99', () => {
  expect(imeiJetable()).toMatch(/^99[0-9]{13}$/);
});

test('session administrateur : un jeton expiré (401) est renouvelé et la suppression du client aboutit', async () => {
  let emis = 0;
  let valable = '';
  const requetes: string[] = [];
  const serveur = createServer((requete, reponse) => {
    const rendre = (statut: number, corps?: unknown): void => {
      reponse.statusCode = statut;
      reponse.end(corps === undefined ? '' : JSON.stringify(corps));
    };
    if (requete.url === '/realms/master/protocol/openid-connect/token') {
      valable = `jeton-${++emis}`;
      return rendre(200, { access_token: valable });
    }
    if (requete.headers.authorization !== `Bearer ${valable}`) {
      return rendre(401, { error: 'HTTP 401 Unauthorized' });
    }
    requetes.push(`${requete.method} ${requete.url}`);
    return requete.method === 'DELETE' ? rendre(204) : rendre(200, [{ id: 'interne', clientId: 'jetable' }]);
  });
  await new Promise<void>((ok) => serveur.listen(0, '127.0.0.1', ok));
  try {
    const url = `http://127.0.0.1:${(serveur.address() as AddressInfo).port}`;
    const admin = await AdminKeycloak.ouvrir(lireConfig({ FIDJU_E2E_KEYCLOAK_URL: url }), () => undefined);
    valable = 'expiré';
    await admin.supprimerClient('jetable');
    expect(emis).toBe(2);
    expect(requetes).toEqual(['GET /admin/realms/fidju/clients?clientId=jetable', 'DELETE /admin/realms/fidju/clients/interne']);
  } finally {
    serveur.closeAllConnections();
    await new Promise((ok) => serveur.close(ok));
  }
});

test('avecNettoyage : l\'échec d\'origine n\'est pas caché par celui du nettoyage', async () => {
  const echouer = (message: string) => async (): Promise<void> => {
    throw new Error(message);
  };
  await expect(avecNettoyage(echouer('origine'), echouer('nettoyage'))).rejects.toThrow('origine');
  await expect(avecNettoyage(async () => {}, echouer('nettoyage'))).rejects.toThrow('nettoyage');
  let nettoye = false;
  await expect(
    avecNettoyage(echouer('origine'), async () => {
      nettoye = true;
    }),
  ).rejects.toThrow('origine');
  expect(nettoye).toBe(true);
});
