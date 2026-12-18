import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { deflateRawSync, gzipSync } from 'node:zlib';
import { expect, test } from '@playwright/test';
import { controler } from '../outils/controle-fuites.cjs';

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
    expect(controler([dossier])).toEqual([{ fichier: f, jwt: 1, numeros: 1 }]);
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
    expect(controler([dossier])).toEqual([{ fichier: f, jwt: 0, numeros: 1 }]);
  });

  test('base64url et gzip', () => {
    const f1 = poser('url.txt', `x ${Buffer.from(`a ${FAUX_JWT} b`).toString('base64url')} y`);
    const f2 = poser('journal.gz', gzipSync(`ligne ${NUMERO}`));
    expect(controler([dossier]).map((x) => x.fichier).sort()).toEqual([f1, f2].sort());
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
    expect(workflow).toContain('node tests/e2e/outils/controle-fuites.cjs --supprimer');
    for (const etape of ['Conserver les rapports Playwright', 'Conserver les journaux']) {
      const condition = new RegExp(`- name: ${etape}\\n\\s+if: (.*)\\n`).exec(workflow)?.[1];
      expect(condition, etape).toBe("${{ always() && steps.controle-fuites.outcome == 'success' }}");
    }
  });

  test('les journaux du cœur ne sont affichés qu\'après le contrôle, jetons et numéros masqués', () => {
    const affichage = workflow.indexOf('tail -n 100 "$JOURNAUX/coeur.log"');
    expect(affichage).toBeGreaterThan(workflow.indexOf('id: controle-fuites'));
    expect(workflow.slice(affichage, affichage + 80)).toContain('| masquer');
    const definition = workflow.slice(workflow.indexOf('masquer() {'), affichage);
    expect(definition).toContain('[jeton masqué]');
    expect(definition).toContain('22100000[0-9]{7}');
  });
});
