// FIDJU : produit le style de carte des apps mobiles (ADR 0068, décision 3).
//
// Même source que le back-office : couches `@protomaps/basemaps` 5.x (schéma Protomaps v4),
// fond aux couleurs de la charte (`--carte` #EEF0E6, docs/design/charte.md section 7), noms en
// français. Le fichier produit, `mobile/shared/assets/map/fidju-carte.json`, est versionné ; il
// ne contient aucune adresse en dur : `{{map-base}}` est remplacé au démarrage par l'adresse de
// la carte (`FidjuMapStyle`), sans sprite, sans service tiers.
//
// Trois couches sont retirées du style du back-office parce qu'elles n'existent qu'avec des
// icônes (pas de sprite sur les apps) : `roads_oneway` (flèches), `roads_shields` (écussons) et
// `pois` (points d'intérêt à icône). Les repères viennent de la liste validée de FIDJU.
//
// Usage, depuis le dossier du back-office après `npm ci` (la version de @protomaps/basemaps est
// alors celle du back-office) :
//
//   cd backoffice && node ../mobile/scripts/generer-style-carte.mjs
import { createRequire } from 'node:module';
import { writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(join(process.cwd(), 'package.json'));
const { layers, namedFlavor } = require('@protomaps/basemaps');

const SANS_ICONE = new Set(['roads_oneway', 'roads_shields', 'pois']);
const SOURCE = 'protomaps';

const flavor = { ...namedFlavor('light'), background: '#eef0e6', earth: '#eef0e6' };
const style = {
  version: 8,
  name: 'FIDJU',
  glyphs: '{{map-base}}/polices/{fontstack}/{range}.pbf',
  sources: { [SOURCE]: { type: 'vector', url: 'pmtiles://{{map-base}}/ziguinchor.pmtiles' } },
  layers: layers(SOURCE, flavor, { lang: 'fr' }).filter((couche) => !SANS_ICONE.has(couche.id)),
};

const sortie = join(dirname(fileURLToPath(import.meta.url)), '../shared/assets/map/fidju-carte.json');
writeFileSync(sortie, `${JSON.stringify(style)}\n`);
console.log(`Style écrit : ${sortie} (${style.layers.length} couches)`);
