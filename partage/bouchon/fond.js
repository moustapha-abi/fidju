// Bouchon du fond de carte, pour le développement et les captures : une archive PMTiles d'une
// seule tuile schématique (rues et îlots inventés, répétés partout), au schéma Protomaps v4. Ce
// n'est pas Ziguinchor. Rien n'est lu sur Internet. Ce dossier n'entre jamais dans dist/.
import { Buffer } from 'node:buffer';

function varint(n) {
  const octets = [];
  while (n > 127) {
    octets.push((n % 128) | 128);
    n = Math.floor(n / 128);
  }
  octets.push(n);
  return Buffer.from(octets);
}
const entier = (champ, valeur) => Buffer.concat([varint(champ * 8), varint(valeur)]);
const bloc = (champ, contenu) =>
  Buffer.concat([varint(champ * 8 + 2), varint(contenu.length), contenu]);
const zigzag = (n) => (n < 0 ? -2 * n - 1 : 2 * n);

/** Commandes d'une géométrie MVT : ligne, ou polygone fermé. */
function geometrie(points, ferme) {
  let [x, y] = [0, 0];
  const deltas = points.map(([px, py]) => {
    const d = [zigzag(px - x), zigzag(py - y)];
    [x, y] = [px, py];
    return d;
  });
  const commandes = [9, ...deltas[0], (deltas.length - 1) * 8 + 2, ...deltas.slice(1).flat()];
  if (ferme) commandes.push(15);
  return Buffer.concat(commandes.map(varint));
}

/** Couche dont chaque entité porte la seule propriété `kind`. */
function couche(nom, type, entites) {
  const natures = [...new Set(entites.map(([nature]) => nature))];
  return bloc(
    3,
    Buffer.concat([
      entier(15, 2),
      bloc(1, Buffer.from(nom)),
      ...entites.map(([nature, points]) =>
        bloc(
          2,
          Buffer.concat([
            bloc(2, Buffer.from([0, natures.indexOf(nature)])),
            entier(3, type),
            bloc(4, geometrie(points, type === 3)),
          ]),
        ),
      ),
      bloc(3, Buffer.from('kind')),
      ...natures.map((nature) => bloc(4, bloc(1, Buffer.from(nature)))),
      entier(5, 4096),
    ]),
  );
}

const rectangle = (x, y, l, h) => [
  [x, y],
  [x + l, y],
  [x + l, y + h],
  [x, y + h],
];

function tuile() {
  return Buffer.concat([
    couche('earth', 3, [['earth', rectangle(0, 0, 4096, 4096)]]),
    couche('buildings', 3, [
      ['building', rectangle(250, 300, 500, 380)],
      ['building', rectangle(1500, 450, 700, 420)],
      ['building', rectangle(2900, 1200, 520, 640)],
      ['building', rectangle(350, 2500, 600, 430)],
      ['building', rectangle(1700, 2500, 620, 520)],
    ]),
    couche('roads', 2, [
      ['major_road', [[-64, 2200], [1300, 1950], [2700, 1850], [4160, 2200]]],
      ['major_road', [[1150, -64], [1300, 1950], [1150, 4160]]],
      ['minor_road', [[-64, 950], [2000, 1050], [4160, 950]]],
      ['minor_road', [[-64, 3400], [1450, 3250], [4160, 3400]]],
      ['minor_road', [[2600, -64], [2700, 1850], [2600, 4160]]],
      ['minor_road', [[3600, -64], [3750, 2100], [3600, 4160]]],
    ]),
  ]);
}

/** Archive PMTiles v3, sans compression : la même tuile pour tous les zooms de 0 à 15. */
export function archive() {
  const donnees = tuile();
  const tuiles = (4 ** 16 - 1) / 3;
  /* Répertoire : une entrée, identifiant 0, répétée `tuiles` fois, à la position 0. */
  const repertoire = Buffer.concat([1, 0, tuiles, donnees.length, 1].map(varint));
  const meta = Buffer.from('{}');
  const entete = Buffer.alloc(127);
  entete.write('PMTiles');
  entete.writeUInt8(3, 7);
  const debut = 127 + repertoire.length + meta.length;
  [127, repertoire.length, 127 + repertoire.length, meta.length, debut, 0, debut, donnees.length]
    .concat([tuiles, 1, 1])
    .forEach((valeur, i) => entete.writeBigUInt64LE(BigInt(valeur), 8 + i * 8));
  /* Groupée, sans compression interne ni des tuiles, type MVT, zooms 0 à 15. */
  [1, 1, 1, 1, 0, 15].forEach((valeur, i) => entete.writeUInt8(valeur, 96 + i));
  [-16.56, 12.34, -15.87, 12.67].forEach((d, i) => entete.writeInt32LE(d * 1e7, 102 + i * 4));
  entete.writeUInt8(13, 118);
  [-16.27, 12.57].forEach((d, i) => entete.writeInt32LE(d * 1e7, 119 + i * 4));
  return Buffer.concat([entete, repertoire, meta, donnees]);
}
