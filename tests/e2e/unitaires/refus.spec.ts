import { createVerify, generateKeyPairSync } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { ecartsDuRefus, imeiJetable, jetonAltere, jetonSansSignature, jetonSigneParUneAutreCle } from '../outils/refus';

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
