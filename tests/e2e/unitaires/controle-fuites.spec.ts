import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { deflateRawSync, gzipSync } from 'node:zlib';
import { expect, test } from '@playwright/test';
import { NUMEROS_CHAUFFEURS_FICTIFS, NUMEROS_CONNEXION_FICTIFS, NUMEROS_FICTIFS } from '../donnees/numeros-fictifs';
import { execFileSync } from 'node:child_process';
import { controler, controlerComplet, lireSecrets } from '../outils/controle-fuites.cjs';
import { FichierDesSecrets, VARIABLE_FICHIER_SECRETS } from '../outils/secrets-scenario';

/**
 * Contrôle de fuite de l'étape finale du workflow (`outils/controle-fuites.cjs`, critère 5 de #671). Données fictives :
 * un faux jeton à la forme d'un JWT et un numéro du scénario de connexion. Chaque cas est un contenu qu'un `grep -rIlE`
 * laisse passer (zip en base64 de l'index HTML de Playwright, pièce jointe en base64 de `rapport.json`, fichier à octet nul).
 */

const FAUX_JWT = 'eyJhbGciOiJub25lIn0.eyJzdWIiOiJmYXV4In0.c2lnbmF0dXJl';
const NUMERO = '+221000003042';

const TABLE_CRC = Array.from({ length: 256 }, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) {
    c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  }
  return c >>> 0;
});
function crc32(donnees: Buffer): number {
  let c = 0xffffffff;
  for (const octet of donnees) {
    c = (TABLE_CRC[(c ^ octet) & 0xff] as number) ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

/** Zip minimal (entrées compressées par deflate), comme celui que l'index HTML de Playwright embarque. */
function zip(entrees: Record<string, string>): Buffer {
  const locaux: Buffer[] = [];
  const centraux: Buffer[] = [];
  let decalage = 0;
  for (const [nom, contenu] of Object.entries(entrees)) {
    const brut = Buffer.from(contenu, 'utf8');
    const compresse = deflateRawSync(brut);
    const nomBuf = Buffer.from(nom);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(8, 8);
    local.writeUInt32LE(crc32(brut), 14);
    local.writeUInt32LE(compresse.length, 18);
    local.writeUInt32LE(brut.length, 22);
    local.writeUInt16LE(nomBuf.length, 26);
    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(8, 10);
    central.writeUInt32LE(crc32(brut), 16);
    central.writeUInt32LE(compresse.length, 20);
    central.writeUInt32LE(brut.length, 24);
    central.writeUInt16LE(nomBuf.length, 28);
    central.writeUInt32LE(decalage, 42);
    locaux.push(local, nomBuf, compresse);
    centraux.push(central, nomBuf);
    decalage += 30 + nomBuf.length + compresse.length;
  }
  const repertoire = Buffer.concat(centraux);
  const fin = Buffer.alloc(22);
  fin.writeUInt32LE(0x06054b50, 0);
  fin.writeUInt16LE(Object.keys(entrees).length, 8);
  fin.writeUInt16LE(Object.keys(entrees).length, 10);
  fin.writeUInt32LE(repertoire.length, 12);
  fin.writeUInt32LE(decalage, 16);
  return Buffer.concat([...locaux, repertoire, fin]);
}

const base64 = (b: Buffer | string): string => Buffer.from(b).toString('base64');

test.describe('contrôle de fuite du workflow', () => {
  let dossier: string;

  test.beforeEach(() => {
    dossier = mkdtempSync(join(tmpdir(), 'controle-fuites-'));
  });
  test.afterEach(() => {
    rmSync(dossier, { recursive: true, force: true });
  });

  function poser(nom: string, contenu: string | Buffer): string {
    const chemin = join(dossier, nom);
    mkdirSync(resolve(chemin, '..'), { recursive: true });
    writeFileSync(chemin, contenu);
    return chemin;
  }

  test('contenu propre : rien de trouvé, même avec du base64, un zip et un octet nul', () => {
    poser('propre.txt', 'rien ici, 2210000031 et eyJabc ne sont pas des fuites');
    poser('index.html', `<script>data:application/zip;base64,${base64(zip({ 'a.json': '{"ok":true}' }))}</script>`);
    poser('rapport.json', JSON.stringify({ attachments: [{ body: base64('{"numero":"+22100000****42"}') }] }));
    poser('nul.log', Buffer.from('ligne\u0000autre ligne propre'));
    expect(controler([dossier])).toEqual([]);
  });

  test('forme de jeton et numéro en clair, dans un fichier à octet nul (grep -I l\'ignorait)', () => {
    const f = poser('journal.log', Buffer.from(`début\u0000jeton=${FAUX_JWT}\nnuméro ${NUMERO}\n`));
    expect(controler([dossier])).toEqual([{ fichier: f, jwt: 1, numeros: 1, codes: 0, jetons: 0, cle: 0, sms: 0 }]);
  });

  test('zip en base64 dans un index HTML, deux niveaux (zip puis pièce jointe en base64)', () => {
    const piece = base64(JSON.stringify({ corps: `jeton ${FAUX_JWT}` }));
    const archive = zip({ 'report.json': JSON.stringify({ files: [{ numero: NUMERO }] }), 'trace.json': `{"b":"${piece}"}` });
    const f = poser('playwright-report/index.html', `<html><script id="playwrightReportBase64">data:application/zip;base64,${base64(archive)}</script></html>`);
    const [fuite] = controler([dossier]);
    expect(fuite).toMatchObject({ fichier: f });
    expect(fuite?.jwt).toBeGreaterThanOrEqual(1);
    expect(fuite?.numeros).toBeGreaterThanOrEqual(1);
  });

  test('pièce jointe en base64 de rapport.json, sans le « + » du numéro', () => {
    const f = poser(
      'test-results/rapport.json',
      JSON.stringify({ suites: [{ attachments: [{ name: 'JRN', contentType: 'application/json', body: base64(`{"to":"${NUMERO.slice(1)}"}`) }] }] }),
    );
    expect(controler([dossier])).toEqual([{ fichier: f, jwt: 0, numeros: 1, codes: 0, jetons: 0, cle: 0, sms: 0 }]);
  });

  test('base64url et gzip', () => {
    const f1 = poser('url.txt', `x ${Buffer.from(`a ${FAUX_JWT} b`).toString('base64url')} y`);
    const f2 = poser('journal.gz', gzipSync(`ligne ${NUMERO}`));
    expect(controler([dossier]).map((x) => x.fichier).sort()).toEqual([f1, f2].sort());
  });

  test('base64 coupé en lignes, ou collé à d\'autres caractères (quatre décalages)', () => {
    const encode = base64(`{"jeton":"${FAUX_JWT}","n":"${NUMERO}"}`);
    const coupe = encode.replace(/(.{20})/g, '$1\n');
    const f1 = poser('coupe.txt', `debut\n${coupe}\nfin`);
    expect(controler([dossier])).toEqual([{ fichier: f1, jwt: 1, numeros: 1, codes: 0, jetons: 0, cle: 0, sms: 0 }]);
    rmSync(f1);
    for (const prefixe of ['a', 'ab', 'abc', 'abcd']) {
      const f = poser(`colle-${prefixe}.txt`, `${prefixe}${encode}`);
      expect(controler([dossier]), prefixe).toEqual([{ fichier: f, jwt: 1, numeros: 1, codes: 0, jetons: 0, cle: 0, sms: 0 }]);
      rmSync(f);
    }
  });

  test('clé privée (en-tête PEM) et texte exact du SMS : trouvés, y compris dans du base64, sans afficher le contenu', () => {
    const pem = poser('cle.txt', '-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----');
    const ec = poser('ec.txt', '-----BEGIN EC PRIVATE KEY-----');
    const sms = poser('sms.log', 'envoi : Votre code FIDJU : 654321. Ne le donnez a personne.');
    const code = poser('encode.json', JSON.stringify({ corps: base64('Votre code FIDJU : 1234') }));
    poser('propre.log', 'BEGIN PUBLIC KEY et Votre code FIDJU : ABC ne sont pas des fuites');
    const trouves = controler([dossier]);
    expect(trouves.map((t) => t.fichier).sort()).toEqual([pem, ec, sms, code].sort());
    expect(trouves.find((t) => t.fichier === pem)).toMatchObject({ cle: 1, sms: 0 });
    expect(trouves.find((t) => t.fichier === sms)).toMatchObject({ cle: 0, sms: 1 });
  });

  test('contrôle incomplet : budget dépassé, archive illisible, trop de niveaux ; jamais « aucune fuite »', () => {
    const gros = poser('gros.txt', base64('x'.repeat(5000)));
    const resultat = controlerComplet([dossier], { budget: 1000 });
    expect(resultat.fuites).toEqual([]);
    expect(resultat.incomplets).toEqual([{ fichier: gros, raisons: ['budget de décodage dépassé'] }]);
    rmSync(gros);

    const gzipCasse = poser('casse.gz', Buffer.concat([Buffer.from([0x1f, 0x8b, 8, 0]), Buffer.from('pas du gzip')]));
    expect(controlerComplet([dossier]).incomplets).toEqual([{ fichier: gzipCasse, raisons: ['gzip illisible'] }]);
    rmSync(gzipCasse);

    let profond = `numéro ${NUMERO}`;
    for (let i = 0; i < 7; i++) {
      profond = base64(profond);
    }
    const f = poser('profond.txt', profond);
    const r = controlerComplet([dossier]);
    expect(r.fuites).toEqual([]);
    expect(r.incomplets).toEqual([{ fichier: f, raisons: ['plus de cinq niveaux de décodage'] }]);
  });

  test('en ligne de commande : code 1 et fichier supprimé quand le contrôle est incomplet', () => {
    const f = poser('casse.gz', Buffer.concat([Buffer.from([0x1f, 0x8b, 8, 0]), Buffer.from('pas du gzip')]));
    let code = 0;
    let sortie = '';
    try {
      execFileSync('node', [resolve(__dirname, '..', 'outils', 'controle-fuites.cjs'), '--supprimer', dossier], { encoding: 'utf8' });
    } catch (e) {
      code = (e as { status: number }).status;
      sortie = String((e as { stdout: string }).stdout);
    }
    expect(code).toBe(1);
    expect(sortie).toContain('CONTRÔLE INCOMPLET');
    expect(existsSync(f)).toBe(false);
  });

  test('--supprimer retire le fichier en cause, garde les autres, et une cible absente est ignorée', () => {
    const mauvais = poser('mauvais.log', `numéro ${NUMERO}`);
    const bon = poser('bon.log', 'propre');
    expect(controler([dossier, join(dossier, 'absent')], { supprimer: true })).toHaveLength(1);
    expect(existsSync(mauvais)).toBe(false);
    expect(readFileSync(bon, 'utf8')).toBe('propre');
  });

  test('le résultat ne contient jamais la valeur trouvée', () => {
    poser('a.log', `eyJ ${FAUX_JWT} ${NUMERO}`);
    const sortie = JSON.stringify(controler([dossier]));
    expect(sortie).not.toContain(FAUX_JWT);
    expect(sortie).not.toContain(NUMERO.slice(1));
  });
});

test.describe('étape de contrôle du workflow', () => {
  const workflow = readFileSync(resolve(__dirname, '..', '..', '..', '.github', 'workflows', 'e2e.yml'), 'utf8');

  test('le contrôle a un id, lit les rapports et les journaux, et les artefacts ne partent que s\'il a réussi', () => {
    expect(workflow).toContain('id: controle-fuites');
    expect(workflow).toContain('node tests/e2e/outils/controle-fuites.cjs "${options[@]}"');
    expect(workflow).toContain('options=(--supprimer --secrets "$fichier_secrets")');
    const conditions: Record<string, string> = {
      'Conserver les rapports Playwright': "${{ always() && steps.controle-fuites.outcome == 'success' }}",
      // Les journaux ne sont déposés qu'en cas d'échec.
      'Conserver les journaux': "${{ failure() && steps.controle-fuites.outcome == 'success' }}",
    };
    for (const [etape, attendue] of Object.entries(conditions)) {
      const condition = new RegExp(`- name: ${etape}\\n\\s+if: (.*)\\n`).exec(workflow)?.[1];
      expect(condition, etape).toBe(attendue);
    }
  });

  test('le masque du workflow, appliqué à de vrais numéros fictifs des trois familles, les masque', () => {
    const ligne = workflow.split('\n').find((l) => l.includes('masquer() {')) as string;
    const expression = /sed -E '([^']*)'/.exec(ligne)?.[1] as string;
    expect(expression).toContain('[numéro masqué]');
    const numeros = [...NUMEROS_FICTIFS, ...NUMEROS_CHAUFFEURS_FICTIFS, ...NUMEROS_CONNEXION_FICTIFS];
    expect(numeros).toHaveLength(8 + 3 + 100);
    const entree = numeros.map((n) => `tel ${n} et ${n.slice(1)} ${FAUX_JWT}`).join('\n');
    const sortie = execFileSync('sed', ['-E', expression], { input: entree, encoding: 'utf8' });
    expect(sortie).not.toMatch(/22100000[0-9]{4}/);
    expect(sortie).not.toContain(FAUX_JWT);
    expect(sortie).toContain('[numéro masqué]');
    // Un numéro réel (hors du préfixe fictif) n'est pas touché.
    expect(execFileSync('sed', ['-E', expression], { input: '+221771234567\n', encoding: 'utf8' })).toBe('+221771234567\n');
  });

  test('les journaux du cœur ne sont affichés qu\'après le contrôle, jetons et numéros masqués', () => {
    const affichage = workflow.indexOf('tail -n 100 "$JOURNAUX/coeur.log"');
    expect(affichage).toBeGreaterThan(workflow.indexOf('id: controle-fuites'));
    expect(workflow.slice(affichage, affichage + 80)).toContain('| masquer');
    const definition = workflow.slice(workflow.indexOf('masquer() {'), affichage);
    expect(definition).toContain('[jeton masqué]');
    expect(definition).toContain('22100000[0-9]{4}');
  });
});

// Codes SMS et jetons exacts, lus dans le fichier des secrets du scénario (critère 5 de #671, tranche du 18 décembre 2026).
const CODE = '734918';
const AUTRE_CODE = '205861';
const JETON_OPAQUE = 'jeton-opaque-de-renouvellement-0123456789abcdef';
const SCRIPT = resolve(__dirname, '..', 'outils', 'controle-fuites.cjs');

test.describe('contrôle des codes et des jetons exacts', () => {
  let dossier: string;
  let secretsFichier: string;

  test.beforeEach(() => {
    dossier = mkdtempSync(join(tmpdir(), 'controle-secrets-'));
    secretsFichier = join(dossier, 'hors-depot', 'secrets.txt');
    mkdirSync(resolve(secretsFichier, '..'), { recursive: true });
  });
  test.afterEach(() => {
    rmSync(dossier, { recursive: true, force: true });
  });

  function poser(nom: string, contenu: string | Buffer): string {
    const chemin = join(dossier, 'depose', nom);
    mkdirSync(resolve(chemin, '..'), { recursive: true });
    writeFileSync(chemin, contenu);
    return chemin;
  }
  const SECRETS = { codes: [CODE, AUTRE_CODE], jetons: [JETON_OPAQUE] };
  const cible = (): string => join(dossier, 'depose');

  /** Lance le script comme le workflow ; rend code de sortie et sortie complète (standard + erreur). */
  function lancer(args: string[]): { code: number; sortie: string } {
    try {
      const sortie = execFileSync('node', [SCRIPT, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
      return { code: 0, sortie };
    } catch (e) {
      const erreur = e as { status: number; stdout: string; stderr: string };
      return { code: erreur.status, sortie: `${erreur.stdout}${erreur.stderr}` };
    }
  }
  function ecrireSecrets(contenu: string): void {
    writeFileSync(secretsFichier, contenu, { mode: 0o600 });
  }

  test('code dans un journal : trouvé, entre deux caractères qui ne sont ni chiffre ni lettre', () => {
    const f = poser('coeur.log', `2026-12-18 INFO sms envoyé\nVotre code FIDJU : ${CODE}. Ne le donnez pas\n{"otp":"${AUTRE_CODE}"}\n`);
    expect(controler([cible()], { secrets: SECRETS })).toEqual([{ fichier: f, jwt: 0, numeros: 0, codes: 2, jetons: 0, cle: 0, sms: 1 }]);
  });

  test('code dans une pièce jointe encodée (base64 de rapport.json) et dans le zip de l\'index HTML', () => {
    const f1 = poser('test-results/rapport.json', JSON.stringify({ attachments: [{ body: base64(`{"sms":"code ${CODE} reçu"}`) }] }));
    const f2 = poser('playwright-report/index.html', `<script>data:application/zip;base64,${base64(zip({ 'r.json': `{"c":"${AUTRE_CODE}"}` }))}</script>`);
    const trouves = controler([cible()], { secrets: SECRETS });
    expect(trouves.map((t) => t.fichier).sort()).toEqual([f1, f2].sort());
    expect(trouves.every((t) => t.codes >= 1)).toBe(true);
  });

  test('un nombre plus long ou collé à une lettre n\'est pas le code', () => {
    poser(
      'coeur.log',
      [`id ${CODE}0`, `id 9${CODE}`, `ref abc${CODE}`, `ref ${CODE}xyz`, `suite ${CODE}${AUTRE_CODE}`, `heure 12:${CODE.slice(0, 2)}:${CODE.slice(2, 4)}`].join('\n'),
    );
    expect(controler([cible()], { secrets: SECRETS })).toEqual([]);
  });

  test('trois cas de la revue : phrase avec « vérifié », ligne à plusieurs « ✓ », chemin d\'URL', () => {
    const phrase = poser('a.log', `Le numéro a été vérifié, code ${CODE} déjà utilisé, réessayez\n`);
    const coches = poser('b.log', `✓ connexion ✓ ${CODE} ✓ jeton obtenu ✓ fin\n`);
    const chemin = poser('c.log', `GET /api/v1/auth/otp/requests/3f2b8c1e-9d4a-4e7b-8a1c-5d6e7f8a9b0c/${CODE} 404\n`);
    const trouves = controler([cible()], { secrets: SECRETS });
    expect(trouves.map((t) => t.fichier).sort()).toEqual([phrase, coches, chemin].sort());
    expect(trouves.every((t) => t.codes === 1)).toBe(true);
  });

  test('un code entouré d\'octets non imprimables est trouvé, en clair comme en base64', () => {
    const binaire = Buffer.concat([Buffer.from([0x00, 0xff, 0xfe, 0x80, 0x01, 0x90, 0xa1, 0xb2, 0xc3, 0xd4]), Buffer.from(` ${CODE} `), Buffer.from([0xe5, 0xf6, 0x07, 0x88, 0x99, 0x00, 0xaa, 0xbb, 0xcc, 0xdd])]);
    const brut = poser('piece.bin', binaire);
    const encode = poser('piece.json', JSON.stringify({ body: base64(binaire) }));
    const blob = poser('blob.txt', `x ${'A'.repeat(30)}+${CODE}/${'B'.repeat(30)} y`);
    const trouves = controler([cible()], { secrets: SECRETS });
    expect(trouves.map((t) => t.fichier).sort()).toEqual([brut, encode, blob].sort());
  });

  /** Octets pseudo-aléatoires déterministes (générateur congruentiel linéaire). */
  function pseudoAleatoire(taille: number, graine: number): Buffer {
    const octets = Buffer.alloc(taille);
    let etat = graine;
    for (let i = 0; i < taille; i++) {
      etat = (Math.imul(etat, 1103515245) + 12345) >>> 0;
      octets[i] = etat >>> 24;
    }
    return octets;
  }

  test('faux positifs : du binaire et du base64 déterministes qui ne contiennent pas le code ne donnent rien', () => {
    const binaire = pseudoAleatoire(64 * 1024, 42);
    const encode = base64(binaire);
    // Garde-fou du test : ni le contenu, ni son base64 ne portent le code (sinon le test ne prouverait rien).
    for (const secret of [CODE, AUTRE_CODE]) {
      expect(binaire.toString('latin1')).not.toContain(secret);
      expect(encode).not.toContain(secret);
    }
    poser('piece.bin', binaire);
    poser('piece.json', JSON.stringify({ body: encode }));
    poser('blob.txt', `x ${'A'.repeat(30)}+${'0123456789'.repeat(3)}/${'B'.repeat(30)} y`);
    expect(controler([cible()], { secrets: SECRETS })).toEqual([]);
  });

  test('un fichier binaire de 8 Mo pseudo-aléatoire sans le code ne donne pas de faux positif', () => {
    const octets = pseudoAleatoire(8 * 1024 * 1024, 123456789);
    expect(octets.toString('latin1')).not.toContain(CODE);
    expect(octets.toString('latin1')).not.toContain(AUTRE_CODE);
    poser('trace.bin', octets);
    expect(controler([cible()], { secrets: SECRETS })).toEqual([]);
  });

  test('une suite base64 de 20 Mo ne fait pas planter le script', () => {
    poser('gros.b64', base64(pseudoAleatoire(15 * 1024 * 1024, 7)));
    const { code, sortie } = lancer([cible()]);
    expect(sortie).not.toContain('Maximum call stack');
    expect(code).toBe(0);
  });

  test('jeton exact : trouvé en clair, en base64 et sans avoir la forme d\'un JWT', () => {
    poser('a.log', `refresh ${JETON_OPAQUE} fin`);
    poser('b.json', JSON.stringify({ body: base64(`{"refresh_token":"${JETON_OPAQUE}"}`) }));
    const trouves = controler([cible()], { secrets: SECRETS });
    expect(trouves).toHaveLength(2);
    expect(trouves.every((t) => t.jetons >= 1 && t.jwt === 0)).toBe(true);
  });

  test('en ligne de commande : code trouvé, fichier fautif supprimé, sortie 1, rien d\'affiché, fichier des secrets supprimé', () => {
    ecrireSecrets(`debut\ncode ${CODE}\ncode ${AUTRE_CODE}\njeton ${JETON_OPAQUE}\n`);
    const fautif = poser('coeur.log', `ligne\nsms ${CODE}\n`);
    const propre = poser('compose.log', 'rien\n');
    const { code, sortie } = lancer(['--supprimer', '--secrets', secretsFichier, '--exiger-secrets', cible()]);
    expect(code).toBe(1);
    expect(sortie).toContain('FUITE');
    expect(sortie).toContain('codes de test : 1');
    for (const secret of [CODE, AUTRE_CODE, JETON_OPAQUE]) {
      expect(sortie).not.toContain(secret);
    }
    expect(existsSync(fautif)).toBe(false);
    expect(existsSync(propre)).toBe(true);
    expect(existsSync(secretsFichier)).toBe(false);
  });

  test('en ligne de commande : un contenu propre réussit, sans rien afficher des secrets, et supprime le fichier des secrets', () => {
    ecrireSecrets(`debut\ncode ${CODE}\njeton ${JETON_OPAQUE}\n`);
    poser('coeur.log', 'journal sans secret\n');
    const { code, sortie } = lancer(['--supprimer', '--secrets', secretsFichier, '--exiger-secrets', cible()]);
    expect(code).toBe(0);
    expect(sortie).not.toContain(CODE);
    expect(existsSync(secretsFichier)).toBe(false);
  });

  test('fichier des secrets absent alors que les scénarios ont été joués : échec ; sinon les journaux restent disponibles', () => {
    const journal = poser('coeur.log', 'journal sans secret\n');
    const exige = lancer(['--supprimer', '--secrets', secretsFichier, '--exiger-secrets', cible()]);
    expect(exige.code).toBe(1);
    expect(exige.sortie).toContain('CONTRÔLE INCOMPLET');
    expect(exige.sortie).toContain('absent');
    const tolere = lancer(['--supprimer', '--secrets', secretsFichier, cible()]);
    expect(tolere.code).toBe(0);
    expect(existsSync(journal)).toBe(true);
    // Les contrôles de forme gardent leur effet sans le fichier des secrets.
    const fautif = poser('jeton.log', `x ${FAUX_JWT}`);
    expect(lancer(['--supprimer', '--secrets', secretsFichier, cible()]).code).toBe(1);
    expect(existsSync(fautif)).toBe(false);
  });

  test('fichier des secrets sans marque de début : le scénario n\'a pas commencé, rien à chercher, les journaux restent', () => {
    ecrireSecrets('');
    const journal = poser('coeur.log', `un nombre ${CODE} sans lien\n`);
    const { code, sortie } = lancer(['--supprimer', '--secrets', secretsFichier, '--exiger-secrets', cible()]);
    expect(code).toBe(0);
    expect(sortie).toContain('n\'a pas commencé');
    expect(existsSync(journal)).toBe(true);
    expect(existsSync(secretsFichier)).toBe(false);
  });

  test('fichier des secrets mal formé ou illisible : échec, sans afficher la ligne', () => {
    ecrireSecrets(`debut\ncode ${CODE} en trop\n`);
    poser('coeur.log', 'journal\n');
    const mal = lancer(['--secrets', secretsFichier, '--exiger-secrets', cible()]);
    expect(mal.code).toBe(1);
    expect(mal.sortie).toContain('mal formée');
    expect(mal.sortie).not.toContain(CODE);
    // Un dossier à la place du fichier : illisible.
    mkdirSync(join(dossier, 'dossier'));
    const illisible = lancer(['--secrets', join(dossier, 'dossier'), '--exiger-secrets', cible()]);
    expect(illisible.code).toBe(1);
    expect(illisible.sortie).toContain('illisible');
  });

  test('lireSecrets : lignes valides, marque de début, aucune valeur dans l\'erreur', () => {
    ecrireSecrets(`debut\ncode ${CODE}\njeton ${JETON_OPAQUE}\n\n`);
    expect(lireSecrets(secretsFichier)).toEqual({ present: true, debut: true, codes: [CODE], jetons: [JETON_OPAQUE], erreur: undefined });
    expect(lireSecrets(join(dossier, 'absent')).present).toBe(false);
    ecrireSecrets(`debut\ncode 12\n`);
    expect(JSON.stringify(lireSecrets(secretsFichier))).not.toContain('"12"');
    expect(lireSecrets(secretsFichier).erreur).toContain('ligne 2');
  });
});

test.describe('fichier des secrets écrit par le scénario', () => {
  let dossier: string;
  test.beforeEach(() => {
    dossier = mkdtempSync(join(tmpdir(), 'fichier-secrets-'));
  });
  test.afterEach(() => {
    rmSync(dossier, { recursive: true, force: true });
  });

  test('écrit la marque de début puis chaque secret, en droits 0600, lisible par le contrôle', () => {
    const chemin = join(dossier, 's.txt');
    const f = FichierDesSecrets.ouvrir({ [VARIABLE_FICHIER_SECRETS]: chemin });
    f.noter('code', CODE);
    f.noter('jeton', JETON_OPAQUE);
    expect(statSync(chemin).mode & 0o777).toBe(0o600);
    expect(lireSecrets(chemin)).toEqual({ present: true, debut: true, codes: [CODE], jetons: [JETON_OPAQUE], erreur: undefined });
  });

  test('garde les droits 0600 d\'un fichier créé d\'avance par le workflow', () => {
    const chemin = join(dossier, 's.txt');
    writeFileSync(chemin, '', { mode: 0o600 });
    FichierDesSecrets.ouvrir({ [VARIABLE_FICHIER_SECRETS]: chemin }).noter('code', CODE);
    expect(statSync(chemin).mode & 0o777).toBe(0o600);
  });

  test('en CI la variable est exigée ; hors CI, sans variable, rien n\'est écrit ; une valeur avec espace est refusée', () => {
    expect(() => FichierDesSecrets.ouvrir({ CI: 'true' })).toThrow(VARIABLE_FICHIER_SECRETS);
    expect(() => FichierDesSecrets.ouvrir({}).noter('code', CODE)).not.toThrow();
    const f = FichierDesSecrets.ouvrir({ [VARIABLE_FICHIER_SECRETS]: join(dossier, 's.txt') });
    expect(() => f.noter('code', 'deux mots')).toThrow('espace');
    expect(() => f.noter('code', 'deux mots')).not.toThrow(CODE);
  });
});

test.describe('conditions du workflow pour les codes et les jetons exacts', () => {
  const workflow = readFileSync(resolve(__dirname, '..', '..', '..', '.github', 'workflows', 'e2e.yml'), 'utf8');

  test('le fichier des secrets est sous RUNNER_TEMP, en 0600, hors des dossiers déposés, créé avant les scénarios', () => {
    const prepare = workflow.indexOf('- name: Préparer le fichier des secrets du scénario de connexion');
    const scenarios = workflow.indexOf('- name: Jouer les scénarios');
    const controle = workflow.indexOf('id: controle-fuites');
    expect(prepare).toBeGreaterThan(0);
    expect(prepare).toBeLessThan(scenarios);
    expect(scenarios).toBeLessThan(controle);
    const bloc = workflow.slice(prepare, scenarios);
    expect(bloc).toContain('umask 077');
    expect(bloc).toContain('chmod 600');
    expect(bloc).toContain('fichier="$RUNNER_TEMP/secrets-e2e.txt"');
    expect(bloc).toContain(`${VARIABLE_FICHIER_SECRETS}=$fichier`);
    expect(bloc).toContain('"$GITHUB_ENV"');
    // Les dossiers déposés (artefacts) ne contiennent pas RUNNER_TEMP.
    const depots = [...workflow.matchAll(/uses: actions\/upload-artifact[\s\S]*?retention-days/g)].map((m) => m[0]).join('\n');
    expect(depots).not.toContain('RUNNER_TEMP');
    expect(depots).not.toContain('secrets-e2e');
    expect(workflow).toContain('id: scenarios');
  });

  test('le contrôle lit les secrets, les exige si les scénarios ont été joués, et supprime le fichier', () => {
    const debut = workflow.indexOf('id: controle-fuites');
    const bloc = workflow.slice(debut, workflow.indexOf('# Affichage de diagnostic'));
    expect(bloc).toContain('if: always()');
    expect(bloc).toContain('ISSUE_DES_SCENARIOS: ${{ steps.scenarios.outcome }}');
    expect(bloc).toContain('options=(--supprimer --secrets "$fichier_secrets")');
    expect(bloc).toContain('--exiger-secrets');
    // Les scénarios sautés (pile en échec avant) ne doivent PAS exiger le fichier : les journaux restent disponibles.
    const condition = /if \[ (.*) \]; then\n\s+options\+=\(--exiger-secrets\)/.exec(bloc)?.[1] as string;
    expect(condition).toContain('success');
    expect(condition).toContain('failure');
    expect(condition).not.toContain('skipped');
    expect(bloc).toContain('rm -f "$fichier_secrets"');
    // Le shell de l'étape est `bash -e` : sans « || », un contrôle en échec l'arrêterait avant la suppression des rapports.
    expect(bloc).toContain('"$JOURNAUX" || code=$?');
    expect(bloc).toContain('rm -rf tests/e2e/playwright-report tests/e2e/test-results');
    // Les cibles contrôlées restent les mêmes ; le fichier des secrets n'en fait pas partie.
    expect(bloc).toContain('tests/e2e/playwright-report tests/e2e/test-results "$JOURNAUX"');
  });

  test('aucun affichage de journal avant le contrôle, et rien ne l\'affiche dans les étapes qui ont lu les secrets', () => {
    const debut = workflow.indexOf('id: controle-fuites');
    const avant = workflow.slice(0, debut);
    expect(avant).not.toMatch(/cat "?\$(FIDJU_E2E_SECRETS_FICHIER|RUNNER_TEMP)/);
    expect(avant).not.toContain('tail -n 100 "$JOURNAUX/coeur.log"');
    const bloc = workflow.slice(debut, workflow.indexOf('# Affichage de diagnostic'));
    expect(bloc).not.toMatch(/\bcat\b|\bechoer\b|printf/);
  });
});
