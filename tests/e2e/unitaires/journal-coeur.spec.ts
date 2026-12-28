import { mkdtempSync, rmSync, writeFileSync, appendFileSync } from 'node:fs';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, test } from '@playwright/test';
import {
  adresseSourceTemoin,
  chercherDansJournal,
  envoiDepuis,
  lireJournalDepuis,
  pointTemoin,
  prefixeCoordonnee,
  tailleJournal,
} from '../outils/journal-coeur';

const POINT = { lat: 12.574323, lng: -16.271223 };
const ADRESSE = '127.7.8.9';

test.describe('journal du cœur : recherche des points et de l\'adresse', () => {
  test('reconnaît une coordonnée à 4, 5, 6 décimales ou plus, avec point ou virgule, et l\'adresse', () => {
    for (const ligne of [
      'pickup lat=12.5743',
      'POINT(-16.27122 1.0)',
      '{"lat":12.574323}',
      'lat 12,574323',
      'x=12.574323000000001',
      'appel de /127.7.8.9:54321',
      'remote=::ffff:127.7.8.9.',
    ]) {
      expect(chercherDansJournal(ligne, [POINT], [ADRESSE]), ligne).not.toEqual([]);
    }
    expect(chercherDansJournal(`a\nb ${POINT.lng}`, [POINT], [])).toEqual([
      { ligne: 2, nature: 'lng du point témoin 1' },
    ]);
  });

  test('ne prend pas un horodatage, une durée ou une autre adresse pour un constat', () => {
    const texte = [
      '2026-12-28T16:00:12.574Z INFO démarré en 16.271 seconds',
      'valeur 112.574323 et -116.271223',
      'http://127.0.0.1:18090/ 127.7.8.90 1127.7.8.9',
    ].join('\n');
    expect(chercherDansJournal(texte, [POINT], [ADRESSE])).toEqual([]);
  });

  test('point témoin : six décimales, début propre, hors des points exclus', () => {
    const base = { lat: 12.5743, lng: -16.2712 };
    for (let essai = 0; essai < 50; essai += 1) {
      const temoin = pointTemoin(base, () => true, [base]);
      for (const axe of ['lat', 'lng'] as const) {
        expect(prefixeCoordonnee(temoin[axe])).not.toBe(prefixeCoordonnee(base[axe]));
        expect(Math.abs(temoin[axe]).toFixed(6)).toMatch(/23$/);
        expect(Math.abs(temoin[axe]).toFixed(4)).toBe(prefixeCoordonnee(temoin[axe]));
      }
    }
    expect(() => pointTemoin(base, () => false)).toThrow('Aucun point témoin');
  });

  test('lecture depuis un repère ; un journal absent est une erreur', () => {
    const dossier = mkdtempSync(join(tmpdir(), 'e2e-journal-'));
    const chemin = join(dossier, 'coeur.log');
    try {
      expect(() => tailleJournal(chemin)).toThrow();
      writeFileSync(chemin, 'avant é\n');
      const repere = tailleJournal(chemin);
      appendFileSync(chemin, 'après\n');
      expect(lireJournalDepuis(chemin, repere)).toBe('après\n');
      writeFileSync(chemin, '');
      expect(() => lireJournalDepuis(chemin, repere)).toThrow('tronqué');
    } finally {
      rmSync(dossier, { recursive: true, force: true });
    }
  });

  test('envoiDepuis : le serveur voit l\'adresse source témoin (Linux)', async () => {
    test.skip(process.platform !== 'linux', 'Adresses 127.x.y.z disponibles sous Linux seulement.');
    const vues: Array<string | undefined> = [];
    const serveur = createServer((requete, reponse) => {
      vues.push(requete.socket.remoteAddress);
      reponse.writeHead(429, { 'Retry-After': '5', 'Content-Type': 'application/json' });
      reponse.end('{"code":"RATE_LIMITED"}');
    });
    await new Promise<void>((pret) => serveur.listen(0, '127.0.0.1', pret));
    try {
      const adresse = adresseSourceTemoin();
      const { port } = serveur.address() as AddressInfo;
      const reponse = await envoiDepuis(adresse)(`http://localhost:${port}/x`, { method: 'POST', body: '{}' });
      expect(reponse.status).toBe(429);
      expect(reponse.headers.get('retry-after')).toBe('5');
      expect(await reponse.json()).toEqual({ code: 'RATE_LIMITED' });
      expect(vues).toEqual([adresse]);
    } finally {
      serveur.close();
    }
  });
});
