'use strict';
/**
 * Contrôle de fuite de l'étape finale du workflow `.github/workflows/e2e.yml` (critère 5 de #671).
 *
 * Cherche la forme d'un jeton (JWT : jeton ou ticket) et les numéros fictifs de la connexion du passager dans des
 * fichiers, y compris ce qu'un simple `grep` ne voit pas :
 * - les fichiers qui contiennent un octet nul (lus en binaire, comme `grep -a`) ;
 * - les contenus encodés en base64 ou base64url (pièces jointes de `rapport.json`, données de l'index HTML de
 *   Playwright), décodés ;
 * - les archives zip et gzip trouvées après décodage (l'index HTML de Playwright embarque un zip en base64), dont
 *   chaque entrée est décompressée puis cherchée de la même façon, sur quelques niveaux.
 *
 * Le contenu trouvé n'est JAMAIS rendu : seuls le chemin du fichier, la catégorie et un nombre le sont.
 *
 * Usage : `node controle-fuites.cjs [--supprimer] <dossier ou fichier>...` ; code de sortie 1 s'il y a une fuite OU si
 * un fichier n'a pu être contrôlé en entier (« incomplet » : budget de décodage dépassé, plus de cinq niveaux,
 * archive gzip ou zip illisible). Un contrôle incomplet n'est jamais présenté comme « aucune fuite ».
 * Limites connues : les codes à 6 chiffres et les valeurs exactes des jetons ne sont pas connus d'ici ; le scénario les
 * cherche lui-même (dernier test, voir README section 6.16). Un base64 coupé en lignes est recollé ; un base64 collé à
 * d'autres caractères est essayé aux quatre décalages ; un encodage autre (chiffré, hexadécimal) n'est pas vu.
 */
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');

const MOTIFS = {
  jwt: /eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]*/g,
  numeros: /\+?2210000030[0-9]{2}/g,
};
/** Suite de caractères base64 (ou base64url) assez longue pour valoir un décodage. */
const SUITE_BASE64 = /[A-Za-z0-9+/_-]{16,}={0,2}/g;
const PROFONDEUR_MAX = 5;
const OCTETS_DECODES_MAX = 512 * 1024 * 1024;

function compter(texte, motif) {
  const trouves = texte.match(new RegExp(motif.source, 'g'));
  return trouves === null ? 0 : trouves.length;
}

/** Entrées d'un zip (par le répertoire central, donc aussi avec descripteurs de données) ; `[]` si ce n'en est pas un. */
function entreesZip(buf, incomplet = () => {}) {
  let fin = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      fin = i;
      break;
    }
  }
  if (fin < 0) {
    return [];
  }
  const nombre = buf.readUInt16LE(fin + 10);
  let p = buf.readUInt32LE(fin + 16);
  const sorties = [];
  for (let n = 0; n < nombre && p + 46 <= buf.length && buf.readUInt32LE(p) === 0x02014b50; n++) {
    const methode = buf.readUInt16LE(p + 10);
    const tailleCompressee = buf.readUInt32LE(p + 20);
    const longNom = buf.readUInt16LE(p + 28);
    const longExtra = buf.readUInt16LE(p + 30);
    const longCommentaire = buf.readUInt16LE(p + 32);
    const debutLocal = buf.readUInt32LE(p + 42);
    p += 46 + longNom + longExtra + longCommentaire;
    if (debutLocal + 30 > buf.length || buf.readUInt32LE(debutLocal) !== 0x04034b50) {
      continue;
    }
    const debutDonnees = debutLocal + 30 + buf.readUInt16LE(debutLocal + 26) + buf.readUInt16LE(debutLocal + 28);
    const donnees = buf.subarray(debutDonnees, debutDonnees + tailleCompressee);
    try {
      if (methode !== 0 && methode !== 8) {
        throw new Error('méthode de compression non gérée');
      }
      sorties.push(methode === 0 ? donnees : zlib.inflateRawSync(donnees));
    } catch {
      incomplet('entrée de zip illisible');
    }
  }
  return sorties;
}

/**
 * Cherche dans un contenu (Buffer) puis dans tout ce qu'on peut en décoder. Rend `{ jwt, numeros }` : nombres de
 * trouvailles, tous niveaux confondus.
 */
function chercherDansContenu(contenu, profondeur, budget) {
  budget.raisons = budget.raisons ?? new Set();
  const incomplet = (raison) => budget.raisons.add(raison);
  const total = { jwt: 0, numeros: 0 };
  const ajouter = (autre) => {
    total.jwt += autre.jwt;
    total.numeros += autre.numeros;
  };
  if (profondeur > PROFONDEUR_MAX) {
    incomplet('plus de cinq niveaux de décodage');
    return total;
  }
  if (budget.octets > (budget.max ?? OCTETS_DECODES_MAX)) {
    incomplet('budget de décodage dépassé');
    return total;
  }
  budget.octets += contenu.length;
  // latin1 : un octet, un caractère ; équivaut à `grep -a`, sans effet d'un octet nul.
  const texte = contenu.toString('latin1');
  for (const [nom, motif] of Object.entries(MOTIFS)) {
    total[nom] += compter(texte, motif);
  }
  // Archives : gzip, zip.
  if (contenu.length > 2 && contenu[0] === 0x1f && contenu[1] === 0x8b) {
    try {
      ajouter(chercherDansContenu(zlib.gunzipSync(contenu), profondeur + 1, budget));
    } catch {
      incomplet('gzip illisible');
    }
  }
  for (const entree of entreesZip(contenu, incomplet)) {
    ajouter(chercherDansContenu(entree, profondeur + 1, budget));
  }
  // Contenus base64 / base64url : tels quels, et recollés si le base64 est coupé en lignes ; chaque suite est essayée
  // aux quatre décalages (un base64 collé à d'autres caractères ne commence pas sur une frontière de quatre).
  const versions = /[\r\n]/.test(texte) ? [texte, texte.replace(/\r?\n/g, '')] : [texte];
  for (const version of versions) {
    for (const suite of version.match(SUITE_BASE64) ?? []) {
      const normale = suite.replace(/-/g, '+').replace(/_/g, '/');
      for (let decalage = 0; decalage < 4 && normale.length - decalage >= 16; decalage++) {
        const decode = Buffer.from(normale.slice(decalage), 'base64');
        if (decode.length >= 8) {
          ajouter(chercherDansContenu(decode, profondeur + 1, budget));
        }
      }
    }
  }
  return total;
}

/** Tous les fichiers sous les cibles (une cible absente est ignorée). */
function fichiersDe(cibles) {
  const fichiers = [];
  const parcourir = (chemin) => {
    let stat;
    try {
      stat = fs.lstatSync(chemin);
    } catch {
      return;
    }
    if (stat.isSymbolicLink()) {
      return;
    }
    if (stat.isDirectory()) {
      for (const nom of fs.readdirSync(chemin).sort()) {
        parcourir(path.join(chemin, nom));
      }
    } else if (stat.isFile()) {
      fichiers.push(chemin);
    }
  };
  cibles.forEach(parcourir);
  return fichiers;
}

/**
 * Contrôle des cibles. Rend `{ fuites, incomplets }` : `fuites` = `[{ fichier, jwt, numeros }]`, `incomplets` =
 * `[{ fichier, raisons }]` pour les fichiers qui n'ont pas pu être contrôlés en entier (jamais un contenu).
 * `options.budget` (octets décodés au plus, par fichier) sert aux tests.
 */
function controlerComplet(cibles, options = {}) {
  const fuites = [];
  const incomplets = [];
  for (const fichier of fichiersDe(cibles)) {
    const budget = { octets: 0, max: options.budget };
    const trouve = chercherDansContenu(fs.readFileSync(fichier), 0, budget);
    const raisons = [...(budget.raisons ?? [])];
    if (trouve.jwt > 0 || trouve.numeros > 0) {
      fuites.push({ fichier, jwt: trouve.jwt, numeros: trouve.numeros });
    }
    if (raisons.length > 0) {
      incomplets.push({ fichier, raisons });
    }
    if ((trouve.jwt > 0 || trouve.numeros > 0 || raisons.length > 0) && options.supprimer) {
      fs.rmSync(fichier, { force: true });
    }
  }
  return { fuites, incomplets };
}

/** Comme `controlerComplet`, mais ne rend que les fuites. */
function controler(cibles, options = {}) {
  return controlerComplet(cibles, options).fuites;
}

module.exports = { controler, controlerComplet, chercherDansContenu, entreesZip };

if (require.main === module) {
  const args = process.argv.slice(2);
  const supprimer = args.includes('--supprimer');
  const cibles = args.filter((a) => a !== '--supprimer');
  const { fuites, incomplets } = controlerComplet(cibles, { supprimer });
  for (const f of fuites) {
    console.log(
      `FUITE : ${f.fichier} (forme de jeton : ${f.jwt}, numéros de test : ${f.numeros}). Contenu non affiché` +
        `${supprimer ? ' ; fichier supprimé' : ''}.`,
    );
  }
  for (const i of incomplets) {
    console.log(
      `CONTRÔLE INCOMPLET : ${i.fichier} (${i.raisons.join(' ; ')}). Le fichier ne peut pas être déclaré sans fuite` +
        `${supprimer ? ' ; fichier supprimé' : ''}.`,
    );
  }
  process.exit(fuites.length > 0 || incomplets.length > 0 ? 1 : 0);
}
