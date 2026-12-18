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
 *
 * Secrets exacts (option `--secrets <fichier>`) : le scénario de la connexion du passager écrit chaque code SMS et chaque
 * jeton connu, dès qu'il l'a, dans un fichier temporaire hors des dossiers déposés (voir `lireSecrets`). Le contrôle
 * cherche ces valeurs exactes dans les contenus bruts et décodés, sans jamais les afficher. Un code est cherché seul
 * (ni chiffre ni lettre autour, même règle que `chercherFuites` des tests), partout, sans autre filtre : voir
 * `chercherCodes`. Avec `--exiger-secrets`, un
 * fichier absent ou illisible fait échouer le contrôle (le scénario a commencé : il n'est pas un succès silencieux) ;
 * sans cette option, un fichier absent est toléré (le scénario n'a pas commencé : les journaux restent disponibles).
 * Le fichier des secrets est supprimé après lecture.
 *
 * Limites connues : un base64 coupé en lignes est recollé ; un base64 collé à d'autres caractères est essayé aux quatre
 * décalages ; un encodage autre (chiffré, hexadécimal) n'est pas vu ; un code collé à une lettre ou à un chiffre n'est
 * pas vu (même règle que le scénario).
 */
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');

const MOTIFS = {
  jwt: /eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]*/g,
  numeros: /\+?2210000030[0-9]{2}/g,
  cle: /BEGIN [A-Z ]*PRIVATE KEY/g,
  sms: /Votre code FIDJU : [0-9]{4,8}/g,
};
/** Longueur minimale d'une suite de caractères base64 (ou base64url) pour valoir un décodage. */
const SUITE_BASE64_MIN = 16;
const PROFONDEUR_MAX = 5;
const OCTETS_DECODES_MAX = 512 * 1024 * 1024;

/**
 * Suites de caractères base64 ou base64url (`A-Za-z0-9+/_-`, puis jusqu'à deux `=`) d'au moins `SUITE_BASE64_MIN`
 * caractères. Parcours à la main : une expression régulière `{16,}` sur une suite de 20 Mo épuise la pile de V8.
 */
function suitesBase64(texte) {
  const suites = [];
  const n = texte.length;
  let i = 0;
  while (i < n) {
    if (!estBase64(texte.charCodeAt(i))) {
      i++;
      continue;
    }
    const debut = i;
    while (i < n && estBase64(texte.charCodeAt(i))) {
      i++;
    }
    let fin = i;
    while (fin < n && fin - i < 2 && texte.charCodeAt(fin) === 0x3d) {
      fin++;
    }
    if (i - debut >= SUITE_BASE64_MIN) {
      suites.push(texte.slice(debut, fin));
    }
    i = fin;
  }
  return suites;
}

function estBase64(c) {
  return (c >= 0x30 && c <= 0x39) || (c >= 0x41 && c <= 0x5a) || (c >= 0x61 && c <= 0x7a) || c === 0x2b || c === 0x2f || c === 0x5f || c === 0x2d;
}

function compter(texte, motif) {
  const trouves = texte.match(new RegExp(motif.source, 'g'));
  return trouves === null ? 0 : trouves.length;
}

/**
 * Nombre d'occurrences des codes connus dans un texte : le code seul (ni chiffre ni lettre autour), sans autre filtre.
 * Un code en clair est toujours compté, où qu'il soit : phrase, JSON, ligne de journal, chemin d'URL, ligne à
 * plusieurs symboles, ou nombre isolé dans un décodage. Un nombre de six chiffres peut apparaître par hasard dans un
 * décodage binaire (probabilité très faible par position, sur des dizaines de mégaoctets), mais un filtre qui ignore
 * une partie des contenus laisserait passer de vrais codes : on préfère un faux positif rare à une fuite manquée.
 */
function chercherCodes(texte, motifCodes) {
  if (motifCodes === undefined) {
    return 0;
  }
  let total = 0;
  for (const _ of texte.matchAll(motifCodes)) {
    total++;
  }
  return total;
}

/** Motif des codes connus : une alternance, entre deux caractères qui ne sont ni chiffre ni lettre. */
function motifDesCodes(codes) {
  const uniques = [...new Set(codes)].filter((c) => c.length > 0);
  if (uniques.length === 0) {
    return undefined;
  }
  return new RegExp(`(?<![0-9A-Za-z])(?:${uniques.map((c) => c.replace(/[^0-9A-Za-z]/g, '')).join('|')})(?![0-9A-Za-z])`, 'g');
}

/** Nombre d'occurrences exactes des jetons connus (assez longs pour ne pas être un hasard) dans un texte. */
function chercherJetons(texte, jetons) {
  let total = 0;
  for (const jeton of jetons) {
    total += texte.split(jeton).length - 1;
  }
  return total;
}

/**
 * Lit le fichier des secrets du scénario : une ligne par secret, `code <valeur>` ou `jeton <valeur>`, et une ligne
 * `debut` écrite en premier par le scénario. Rend `{ present, debut, codes, jetons, erreur }` ; jamais une valeur dans
 * un message. `present` faux : fichier absent ; `erreur` : fichier illisible ou ligne mal formée (le contrôle échoue).
 */
function lireSecrets(chemin) {
  const vide = { present: false, debut: false, codes: [], jetons: [], erreur: undefined };
  let contenu;
  try {
    contenu = fs.readFileSync(chemin, 'utf8');
  } catch (e) {
    return e && e.code === 'ENOENT' ? vide : { ...vide, present: true, erreur: 'fichier des secrets illisible' };
  }
  const resultat = { present: true, debut: false, codes: [], jetons: [], erreur: undefined };
  let numero = 0;
  for (const ligne of contenu.split('\n')) {
    numero++;
    if (ligne === '') {
      continue;
    }
    const [categorie, valeur, ...reste] = ligne.split(' ');
    if (categorie === 'debut' && valeur === undefined) {
      resultat.debut = true;
    } else if (categorie === 'code' && reste.length === 0 && /^[0-9]{4,10}$/.test(valeur ?? '')) {
      resultat.codes.push(valeur);
    } else if (categorie === 'jeton' && reste.length === 0 && /^[A-Za-z0-9._~+/=-]{20,}$/.test(valeur ?? '')) {
      resultat.jetons.push(valeur);
    } else {
      resultat.erreur = `fichier des secrets : ligne ${numero} mal formée`;
    }
  }
  return resultat;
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
 * Cherche dans un contenu (Buffer) puis dans tout ce qu'on peut en décoder. Rend `{ jwt, numeros, cle, sms, codes, jetons }` :
 * nombres de trouvailles, tous niveaux confondus. `budget.secrets` (`{ codes, jetons }`) donne les valeurs exactes.
 */
function chercherDansContenu(contenu, profondeur, budget) {
  budget.raisons = budget.raisons ?? new Set();
  const incomplet = (raison) => budget.raisons.add(raison);
  const total = { jwt: 0, numeros: 0, cle: 0, sms: 0, codes: 0, jetons: 0 };
  const ajouter = (autre) => {
    for (const nom of Object.keys(total)) {
      total[nom] += autre[nom];
    }
  };
  const secrets = budget.secrets ?? { codes: [], jetons: [] };
  budget.motifCodes = budget.motifCodes ?? motifDesCodes(secrets.codes);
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
  total.codes += chercherCodes(texte, budget.motifCodes);
  total.jetons += chercherJetons(texte, secrets.jetons);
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
    for (const suite of suitesBase64(version)) {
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
 * Contrôle des cibles. Rend `{ fuites, incomplets }` : `fuites` = `[{ fichier, jwt, numeros, cle, sms, codes, jetons }]`, `incomplets` =
 * `[{ fichier, raisons }]` pour les fichiers qui n'ont pas pu être contrôlés en entier (jamais un contenu).
 * `options.budget` (octets décodés au plus, par fichier) sert aux tests ; `options.secrets` (`{ codes, jetons }`) donne les
 * valeurs exactes à chercher.
 */
function controlerComplet(cibles, options = {}) {
  const fuites = [];
  const incomplets = [];
  for (const fichier of fichiersDe(cibles)) {
    const budget = { octets: 0, max: options.budget, secrets: options.secrets };
    const trouve = chercherDansContenu(fs.readFileSync(fichier), 0, budget);
    const raisons = [...(budget.raisons ?? [])];
    const fautif = Object.values(trouve).some((n) => n > 0);
    if (fautif) {
      fuites.push({ fichier, ...trouve });
    }
    if (raisons.length > 0) {
      incomplets.push({ fichier, raisons });
    }
    if ((fautif || raisons.length > 0) && options.supprimer) {
      fs.rmSync(fichier, { force: true });
    }
  }
  return { fuites, incomplets };
}

/** Comme `controlerComplet`, mais ne rend que les fuites. */
function controler(cibles, options = {}) {
  return controlerComplet(cibles, options).fuites;
}

module.exports = { controler, controlerComplet, chercherDansContenu, entreesZip, lireSecrets };

if (require.main === module) {
  const args = process.argv.slice(2);
  const supprimer = args.includes('--supprimer');
  const exiger = args.includes('--exiger-secrets');
  let fichierSecrets;
  const cibles = [];
  for (let i = 0; i < args.length; i++) {
    if (args[i] === '--secrets') {
      fichierSecrets = args[++i];
    } else if (args[i] !== '--supprimer' && args[i] !== '--exiger-secrets') {
      cibles.push(args[i]);
    }
  }
  let echec = false;
  let secrets;
  if (fichierSecrets !== undefined) {
    const lu = lireSecrets(fichierSecrets);
    if (lu.erreur !== undefined) {
      console.log(`CONTRÔLE INCOMPLET : ${lu.erreur}. Aucun artefact ne peut être déposé.`);
      echec = true;
    } else if (!lu.present) {
      if (exiger) {
        console.log(
          'CONTRÔLE INCOMPLET : fichier des secrets du scénario absent alors que les scénarios ont été joués. ' +
            'Les codes et les jetons ne peuvent pas être cherchés.',
        );
        echec = true;
      } else {
        console.log('Fichier des secrets absent : les scénarios n\'ont pas été joués, aucun code ni jeton exact à chercher.');
      }
    } else if (!lu.debut) {
      console.log('Fichier des secrets sans marque de début : le scénario de connexion n\'a pas commencé, aucun code ni jeton exact à chercher.');
    }
    if (lu.erreur === undefined) {
      secrets = { codes: lu.codes, jetons: lu.jetons };
    }
    if (lu.present) {
      fs.rmSync(fichierSecrets, { force: true });
    }
  } else if (exiger) {
    console.log('CONTRÔLE INCOMPLET : --exiger-secrets sans --secrets.');
    echec = true;
  }
  const { fuites, incomplets } = controlerComplet(cibles, { supprimer, secrets });
  for (const f of fuites) {
    console.log(
      `FUITE : ${f.fichier} (forme de jeton : ${f.jwt}, numéros de test : ${f.numeros}, clé privée : ${f.cle}, SMS : ${f.sms}, codes de test : ${f.codes}, ` +
        `jetons exacts : ${f.jetons}). Contenu non affiché${supprimer ? ' ; fichier supprimé' : ''}.`,
    );
  }
  for (const i of incomplets) {
    console.log(
      `CONTRÔLE INCOMPLET : ${i.fichier} (${i.raisons.join(' ; ')}). Le fichier ne peut pas être déclaré sans fuite` +
        `${supprimer ? ' ; fichier supprimé' : ''}.`,
    );
  }
  process.exit(echec || fuites.length > 0 || incomplets.length > 0 ? 1 : 0);
}
