// Captures et contrôles du prototype : suites de l'alerte de sécurité gardée (issue #783, proposition 70).
// Résumé du bandeau compact (parcours 6) et carte du gestionnaire de flotte quand l'alerte de sécurité est la seule
// action gardée ou supprimée (parcours 9).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-alerte-gardee-suites.js [dossier de sortie]
//
// Enregistre l'écran seul à 1280 × 800 (facteur d'échelle 2), puis deux états au zoom 200 % (fenêtre de 640 × 400 px CSS,
// facteur 4 ; menu masqué et colonne sous la carte par le script, comme pour la proposition 69). Contrôles : débordements,
// zones tactiles d'au moins 48 px, contraste d'au moins 4,5 : 1, résumé attendu du bandeau, aucune liste vide ni titre
// sans liste dans la carte, aucun texte interdit dans la carte (montant, course, motif, passager, position), erreurs de
// console. Puis joue les gestes au clic. Données toutes fictives. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = path.resolve(process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-27-backoffice-alerte-gardee-suites'));

const TOUTES = 'Toutes les alertes de sécurité ont fait l\'objet d\'un accusé de réception.';
const INTERDITS = /FCFA|montant|course|motif|passager|position|C-DEMO/i;

/* [fichier, parcours/étape, { resume, clics, bas, zoom, carte }] ; carte : textes attendus puis absents de la carte */
const ETATS = [
  ['01-resume-seulement-accusees', 'p6/bo-alerte', { clics: ['[data-act="saAccuser"][data-v="a1"]', '[data-act="saEnvoyer"]'], resume: TOUTES }],
  ['02-resume-une-gardee-prise-en-charge', 'p6/bo-gardee-pec', { resume: '1 alerte gardée prise en charge' }],
  ['03-resume-accusee-et-gardee', 'p6/bo-gardee-pec-accusee', { resume: '1 réception accusée · 1 alerte gardée prise en charge' }],
  ['04-resume-pluriels', 'p6/bo-gardee-pec-plusieurs', { resume: '2 réceptions accusées · 2 alertes gardées prises en charge' }],
  ['05-carte-alerte-seule', 'p9/ag-seule', { bas: true, resume: '1 alerte gardée à traiter', carte: { avec: ['Alerte de sécurité gardée', 'Elle sera envoyée'], sans: ['Encore gardées sur le téléphone'] } }],
  ['06-volet-alerte-seule', 'p9/ag-volet-seule', {}],
  ['07-carte-alerte-seule-prise-en-charge', 'p9/ag-seule-prise', { bas: true, carte: { avec: ['Prise en charge à 10:26'], sans: ['Encore gardées sur le téléphone'] } }],
  ['08-carte-deux-alertes-seules', 'p9/ag-seules', { bas: true, carte: { avec: ['Elles seront envoyées'], sans: ['Encore gardées sur le téléphone'] } }],
  ['09-carte-alerte-seule-echeance-depassee', 'p9/ag-seule-depassee', { bas: true, carte: { avec: ['ce qu’est devenue cette alerte'], sans: ['Encore gardées sur le téléphone', 'ces actions'] } }],
  ['10-carte-alerte-seule-supprimee', 'p9/ag-perdue-seule', { bas: true, carte: { avec: ['l’a supprimée à 72 h', 'Accuser réception', 'ne garde plus aucune action'], sans: ['Actions supprimées à 72 h', 'Encore gardées sur le téléphone'] } }],
  ['11-volet-alerte-supprimee', 'p9/ag-volet-perdue-seule', {}],
  ['12-carte-supprimee-autres-gardees', 'p9/ag-perdue-autres', { bas: true, carte: { avec: ['l’a supprimée à 72 h', 'Encore gardées sur le téléphone', 'Étape de course'], sans: ['Actions supprimées à 72 h'] }, autresTypes: true }],
  ['13-zoom-200-resume', 'p6/bo-gardee-pec', { zoom: true, resume: '1 alerte gardée prise en charge' }],
  ['14-zoom-200-carte-alerte-seule', 'p9/ag-seule', { zoom: true, bas: true, carte: { avec: ['Elle sera envoyée'], sans: ['Encore gardées sur le téléphone'] } }],
];

function controles() {
  const racine = document.querySelector('.appareil');
  const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
  const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
  const res = { contrasteMin: 99, petites: [], debordements: [], listesVides: 0 };
  const zones = racine.querySelectorAll(racine.querySelector('.bo-tiroir, .fsb-volet') ? '.bo-tiroir, .fsb-volet' : '.sa, .ag-panneau');
  zones.forEach((z) => [z, ...z.querySelectorAll('*')].forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || el.closest('svg, .fsb-cache')) return;
    if ([...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) {
      const a = lum(rgba(getComputedStyle(el).color).slice(0, 3)), b = lum(fond(el));
      res.contrasteMin = Math.min(res.contrasteMin, Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 100) / 100);
    }
    if (el.matches('button, textarea') && (r.width < 47.5 || r.height < 47.5)) res.petites.push(el.textContent.trim().slice(0, 30));
    if (el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1 && !/auto|scroll/.test(getComputedStyle(el).overflowX)) res.debordements.push(el.className || el.tagName);
  }));
  racine.querySelectorAll('.ag-carte dl').forEach((l) => { if (!l.children.length) res.listesVides++; });
  const resume = racine.querySelector('.sa-tete p');
  res.resume = resume ? resume.textContent : null;
  res.cartes = [...racine.querySelectorAll('.ag-carte')].map((c) => c.textContent);
  return res;
}

(async () => {
  fs.mkdirSync(SORTIE, { recursive: true });
  const nav = await chromium.launch();
  const bilan = [];
  let echecs = 0;
  const ouvrir = async (hash, taille, facteur, erreurs) => {
    const page = await nav.newPage({ viewport: taille, deviceScaleFactor: facteur });
    page.on('console', (m) => { if (['error', 'warning'].includes(m.type())) erreurs.push(m.text()); });
    page.on('pageerror', (x) => erreurs.push(x.message));
    await page.goto(PROTOTYPE + '#' + hash);
    await page.addStyleTag({ content: `@font-face{font-family:'Outfit';src:url('${POLICE}') format('woff2');font-weight:100 900}` });
    return page;
  };
  for (const [f, hash, o] of ETATS) {
    const taille = o.zoom ? { width: 640, height: 400 } : { width: 1280, height: 800 };
    const erreurs = [];
    const page = await ouvrir(hash, { width: 1700, height: 1100 }, o.zoom ? 4 : 2, erreurs);
    for (const c of o.clics || []) await page.locator('.appareil ' + c).click();
    /* L'écran seul, à sa taille réelle */
    await page.setViewportSize(taille);
    await page.evaluate((t) => {
      const a = document.querySelector('.appareil');
      a.style.cssText = `width:${t.width}px;height:${t.height}px;border-radius:0;box-shadow:none;position:fixed;left:0;top:0`;
      document.body.style.margin = '0';
      document.body.replaceChildren(a);
      a.lang = 'fr';
    }, taille);
    if (o.zoom) await page.addStyleTag({ content: '.bo-menu,.fsb-side,.bo-tete,.fsb-top{display:none!important} .bo,.fsb{display:block!important} .bo-main,#fsb-contenu{height:400px!important;flex:none!important;overflow:auto!important;padding:16px!important} .sa-rangee,.ag-grille{grid-template-columns:minmax(0,1fr)!important} .sa-titre-page{flex-wrap:wrap}' });
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(250);
    if (o.bas || o.zoom) {
      await page.evaluate(() => {
        const cible = document.querySelector('.ag-panneau .ag-carte') || document.querySelector('.sa');
        for (let n = cible.parentElement; n; n = n.parentElement) {
          if (n.scrollHeight > n.clientHeight + 1 && /auto|scroll/.test(getComputedStyle(n).overflowY)) { n.scrollTop += cible.getBoundingClientRect().top - n.getBoundingClientRect().top - 8; break; }
        }
      });
    }
    const r = await page.evaluate(controles);
    const fautes = [];
    if (o.resume && r.resume !== o.resume) fautes.push(`résumé : ${r.resume}`);
    if (r.listesVides) fautes.push('liste vide dans la carte');
    const texte = r.cartes.join(' ');
    if (o.carte) {
      if (!r.cartes.length) fautes.push('carte absente');
      o.carte.avec.forEach((x) => { if (!texte.includes(x)) fautes.push('absent : ' + x); });
      o.carte.sans.forEach((x) => { if (texte.includes(x)) fautes.push('présent : ' + x); });
      /* Sans autre type d'action, la carte ne porte aucun des mots interdits ; avec, le libellé « Étape de course » est admis */
      if (INTERDITS.test(o.autresTypes ? texte.replace(/Étape de course|Encaissement en espèces/g, '') : texte)) fautes.push('texte interdit dans la carte');
    }
    delete r.cartes;
    await page.screenshot({ path: path.join(SORTIE, `${f}-1280x800.png`), animations: 'disabled' });
    const ok = !erreurs.length && !r.petites.length && !r.debordements.length && !fautes.length && r.contrasteMin >= 4.5;
    if (!ok) echecs++;
    bilan.push({ fichier: `${f}-1280x800.png`, etape: hash, zoom: o.zoom ? '200 %' : '100 %', ...r, fautes, erreursConsole: erreurs, ok });
    console.log(ok ? 'OK' : 'KO', f, JSON.stringify(r), fautes.join(' ; '), erreurs.length ? erreurs : '');
    await page.close();
  }

  /* Gestes au clic */
  const erreurs = [];
  const page = await ouvrir('p6/bo-gardee', { width: 1700, height: 1100 }, 1, erreurs);
  const attend = (h) => page.waitForFunction((x) => location.hash === '#' + x, h, { timeout: 3000 });
  const resume = () => page.locator('.appareil .sa-tete p').first().innerText();
  const exige = (ok, quoi) => { if (!ok) erreurs.push(quoi); };
  const aller = async (h) => { await page.evaluate((x) => { location.hash = x; }, '#' + h); await attend(h); await page.waitForSelector('.appareil'); };
  try {
    exige((await resume()) === '1 alerte gardée à traiter', 'résumé avant prise en charge');
    await page.click('.appareil .sg-btn[data-v="g1"]'); await page.click('[data-act="saEnvoyer"]');
    await page.waitForSelector('.sg-pec');
    exige((await resume()) === '1 alerte gardée prise en charge', 'résumé après prise en charge');
    await aller('p9/ag-seule');
    await page.click('.appareil .ag-action'); await attend('p9/ag-volet-seule');
    await page.click('.appareil .fsb-volet .fsb-b-p'); await attend('p9/ag-seule-prise');
    await aller('p9/ag-perdue-seule');
    await page.click('.appareil .ag-action'); await attend('p9/ag-volet-perdue-seule');
    await page.click('.appareil .fsb-volet .fsb-b-p'); await attend('p9/ag-close-perdue-seule');
  } catch (e) { erreurs.push(String(e)); }
  console.log(`${erreurs.length ? 'KO' : 'OK'} gestes au clic, console ${erreurs.length}`, erreurs.length ? erreurs : '');
  if (erreurs.length) echecs++;
  bilan.push({ fichier: null, etape: 'gestes au clic', erreursConsole: erreurs, ok: !erreurs.length });
  fs.writeFileSync(path.join(SORTIE, 'controles.json'), JSON.stringify(bilan, null, 2) + '\n');
  await nav.close();
  console.log('contraste minimal : ' + Math.min(...bilan.filter((b) => b.contrasteMin).map((b) => b.contrasteMin)));
  process.exit(echecs ? 1 : 0);
})();
