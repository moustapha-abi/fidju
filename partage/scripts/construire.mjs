// Construit la page dans dist/ : script compilé, page avec ses textes, feuille de style, logo et
// police servis par la page (aucune ressource d'un tiers). Le bouchon n'y entre jamais.
import { execFileSync } from 'node:child_process';
import { cpSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const racine = join(dirname(fileURLToPath(import.meta.url)), '..');
const dist = join(racine, 'dist');
const require = createRequire(import.meta.url);

rmSync(dist, { recursive: true, force: true });
execFileSync(process.execPath, [require.resolve('typescript/bin/tsc'), '-p', 'tsconfig.json'], {
  cwd: racine,
  stdio: 'inherit',
});
// Les fichiers compilés sont des modules : Node les lit comme tels (« type » du package.json).
const { textes } = await import(pathToFileURL(join(dist, 'js', 'textes.fr.js')).href);

const page = readFileSync(join(racine, 'index.html'), 'utf8').replace(
  /\{\{([\w.]+)\}\}/g,
  (_, cle) => {
    if (!(cle in textes)) throw new Error(`Texte inconnu dans index.html : ${cle}`);
    return textes[cle].replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;');
  },
);
writeFileSync(join(dist, 'index.html'), page);
cpSync(join(racine, 'style.css'), join(dist, 'style.css'));
cpSync(join(racine, 'public'), dist, { recursive: true });

const police = dirname(require.resolve('@fontsource-variable/outfit/package.json'));
mkdirSync(join(dist, 'fonts'), { recursive: true });
for (const jeu of ['latin', 'latin-ext']) {
  cpSync(
    join(police, 'files', `outfit-${jeu}-wght-normal.woff2`),
    join(dist, 'fonts', `outfit-${jeu}.woff2`),
  );
}
cpSync(join(police, 'LICENSE'), join(dist, 'fonts', 'LICENCE-OFL.txt'));

// Bibliothèques de carte, copiées telles quelles des paquets npm (versions figées), servies par la
// page : aucun CDN. PMTiles (script classique) embarque fflate.
const paquet = (nom) => join(racine, 'node_modules', nom);
const vendor = join(dist, 'vendor');
mkdirSync(vendor, { recursive: true });
for (const [source, cible] of [
  ['maplibre-gl/dist/maplibre-gl.mjs', 'maplibre-gl.mjs'],
  ['maplibre-gl/dist/maplibre-gl-worker.mjs', 'maplibre-gl-worker.mjs'],
  ['maplibre-gl/dist/maplibre-gl.css', 'maplibre-gl.css'],
  ['pmtiles/dist/pmtiles.js', 'pmtiles.js'],
  ['@protomaps/basemaps/dist/esm/index.js', 'basemaps.mjs'],
  ['maplibre-gl/LICENSE.txt', 'LICENCE-maplibre-gl.txt'],
  ['fflate/LICENSE', 'LICENCE-fflate.txt'],
]) {
  cpSync(paquet(source), join(vendor, cible));
}
// PMTiles et les styles Protomaps n'ont pas de fichier de licence dans leur paquet.
writeFileSync(
  join(vendor, 'LICENCES.txt'),
  ['pmtiles', '@protomaps/basemaps']
    .map((nom) => {
      const p = JSON.parse(readFileSync(paquet(`${nom}/package.json`), 'utf8'));
      return `${p.name} ${p.version}, licence ${p.license}, ${p.repository?.url ?? `https://www.npmjs.com/package/${p.name}`}\n`;
    })
    .join(''),
);
