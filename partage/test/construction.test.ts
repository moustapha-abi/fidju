import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { beforeAll, describe, expect, it } from 'vitest';

const racine = resolve(import.meta.dirname, '..');
const dist = join(racine, 'dist');

const fichiers = (dossier: string): string[] =>
  readdirSync(dossier).flatMap((nom) => {
    const chemin = join(dossier, nom);
    return statSync(chemin).isDirectory() ? fichiers(chemin) : [chemin];
  });

describe('page construite', () => {
  beforeAll(() => {
    execFileSync(process.execPath, ['scripts/construire.mjs'], { cwd: racine });
  }, 60_000);

  it('ne livre ni le bouchon ni ses données', () => {
    const livres = fichiers(dist).filter((f) => /\.(html|js|css)$/.test(f));
    for (const fichier of livres) {
      expect(readFileSync(fichier, 'utf8'), fichier).not.toMatch(/bouchon-|DEMO-ZG|Modou/i);
    }
  });

  it('n’appelle aucune ressource d’un tiers, hors le lien de confidentialité', () => {
    const adresses = fichiers(dist)
      /* Les bibliothèques copiées citent des adresses en commentaire : `npm run captures`
         contrôle qu'aucune adresse tierce n'est appelée. */
      .filter((f) => /\.(html|js|css)$/.test(f) && !f.startsWith(join(dist, 'vendor')))
      .flatMap((f) => readFileSync(f, 'utf8').match(/https?:\/\/[^\s'")]+/g) ?? [])
      /* Espace de noms SVG : un identifiant, jamais demandé au réseau. */
      .filter((adresse) => adresse !== 'http://www.w3.org/2000/svg');
    /* Deux liens de navigation, rien n'en est chargé. */
    expect([...adresses].sort()).toEqual([
      'https://fidju.sn/confidentialite.html',
      'https://www.openstreetmap.org/copyright',
    ]);
  });

  it('écrit les textes dans la page et ferme la politique de contenu', () => {
    const page = readFileSync(join(dist, 'index.html'), 'utf8');
    expect(page).not.toContain('{{');
    expect(page).toContain('<title>Trajet partagé · FIDJU</title>');
    expect(page).toContain("connect-src 'self'");
    expect(page).toContain('name="referrer" content="no-referrer"');
  });

  it('sert les bibliothèques de carte avec la page et n’ouvre que le fil de calcul', () => {
    for (const fichier of [
      'maplibre-gl.mjs',
      'maplibre-gl-worker.mjs',
      'maplibre-gl.css',
      'pmtiles.js',
      'basemaps.mjs',
      'LICENCE-maplibre-gl.txt',
    ]) {
      expect(statSync(join(dist, 'vendor', fichier)).size, fichier).toBeGreaterThan(0);
    }
    const page = readFileSync(join(dist, 'index.html'), 'utf8');
    expect(page).toContain(
      "content=\"default-src 'none'; script-src 'self'; worker-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'\"",
    );
  });

  it('sert le logo et l’icône du client, identiques à ceux du site', () => {
    for (const [livre, source] of [
      ['images/logo-fidju-entete.webp', 'images/logo-fidju-entete.webp'],
      ['images/logo-fidju-entete-2x.webp', 'images/logo-fidju-entete-2x.webp'],
      ['favicon.svg', 'favicon.svg'],
      ['apple-touch-icon.png', 'apple-touch-icon.png'],
    ] as const) {
      expect(readFileSync(join(dist, livre))).toEqual(
        readFileSync(join(racine, '..', 'site', source)),
      );
    }
  });
});
