// Captures et contrôles du prototype : actions gardées sur un téléphone, back-office (parcours 9, issue #783, proposition 68).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-actions-gardees.js [dossier de sortie]
//
// Ouvre docs/design/prototype/index.html (file://), affiche chaque état à 1280 × 800 (et un à 1440 × 900), facteur d'échelle 2,
// et contrôle pour chacun : débordements, zones tactiles d'au moins 48 px, contraste d'au moins 4,5 : 1 pour chaque texte
// (seuil unique, sans l'exception des grands textes), erreurs de console, et l'absence du panneau pour les autres rôles.
// Il joue aussi le parcours au clic. La police Outfit du site (site/fonts) est chargée pour la capture.
// Données affichées : celles du prototype, toutes fictives. Sortie : les PNG et controles.json. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-27-backoffice-actions-gardees');

/* [fichier, étape, ce que montre la capture, options] ; bas : la colonne de page est défilée pour montrer le bas du panneau */
const ETATS = [
  ['01-une-alerte-ouverte', 'ag-flotte', 'Une alerte ouverte, rien de supprimé, « Prendre en charge »'],
  ['02-nombres-changes', 'ag-nombres', 'Nouveau signalement : les nombres changent sur la même carte'],
  ['03-volet-prendre-en-charge', 'ag-volet-pec', 'Volet de prise en charge, sans suppression'],
  ['04-prise-en-charge', 'ag-prise', 'ACKNOWLEDGED sans suppression'],
  ['05-close-d-elle-meme', 'ag-close-auto', 'RESOLVED sans suppression : la carte disparaît, une ligne dit pourquoi'],
  ['06-actions-supprimees', 'ag-supprimees', 'Actions supprimées à 72 h, « Accuser réception »'],
  ['07-actions-supprimees-bas', 'ag-supprimees', 'Même écran défilé : la carte en entier, puis le début de la seconde alerte', { bas: true }],
  ['08-volet-accuser-reception', 'ag-volet-acc', 'Volet d’accusé de réception, des actions restent gardées'],
  ['09-reception-accusee', 'ag-accusee', 'ACKNOWLEDGED après suppression, des actions restent gardées', { bas: true }],
  ['10-nouvelle-alerte', 'ag-nouvelle', 'Le 28/12 à 10:24 : suppression nouvelle après l’accusé, nouvelle alerte à accuser'],
  ['11-supprimees-plus-rien-garde', 'ag-supprimees-rien', 'Actions supprimées, plus rien de gardé'],
  ['12-volet-accuse-qui-ferme', 'ag-volet-rien', 'Volet : l’accusé ferme l’alerte'],
  ['13-close-par-l-accuse', 'ag-close-acc', 'RESOLVED par l’accusé de réception'],
  ['14-echeance-depassee', 'ag-depassee', 'Échéance de 72 h passée, sans nouveau signalement', { bas: true }],
  ['15-accuse-non-confirme', 'ag-volet-incertain', 'Volet : réponse du serveur non reçue'],
  ['16-alerte-deja-accusee', 'ag-volet-perime', 'Volet : alerte déjà accusée depuis un autre poste'],
  ['17-aucune-alerte', 'ag-vide', 'Panneau vide'],
  ['18-chargement', 'ag-chargement', 'Chargement'],
  ['19-lecture-en-echec', 'ag-erreur', 'Lecture en échec'],
  ['20-relecture-en-echec', 'ag-relecture', 'Relecture en échec (réseau)'],
  ['21-role-operateur', 'ag-operateur', 'Opérateur d’exploitation : aucun panneau', { sansPanneau: true }],
  ['22-role-administrateur', 'ag-admin', 'Administrateur : aucun panneau', { sansPanneau: true }],
  ['23-actions-supprimees', 'ag-supprimees', 'Actions supprimées, fenêtre 1440 × 900', { w: 1440, h: 900 }],
];
/* Textes que le panneau ne doit jamais porter (critère 1) */
const INTERDITS = /FCFA|C-DEMO|passager|motif|77 000/i;

function luminance([r, g, b]) {
  const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
}
function rapport(a, b) {
  const la = luminance(a), lb = luminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

function controlesDansLaPage() {
  const racine = document.querySelector('.appareil.app-bo');
  const volet = racine.querySelector('.fsb-volet');
  const couche = volet || racine;
  const res = { debordements: [], cibles: [], contrastes: [] };
  const parse = (s) => { const m = s.match(/rgba?\(([^)]+)\)/); if (!m) return null; const p = m[1].split(/[ ,/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p[3] == null ? 1 : p[3] }; };
  const fondDe = (el) => {
    const pile = [];
    for (let n = el; n && n !== document.documentElement; n = n.parentElement) {
      const c = parse(getComputedStyle(n).backgroundColor);
      if (c && c.a > 0) { pile.push(c); if (c.a >= 1) break; }
    }
    let base = { r: 255, g: 255, b: 255 };
    for (let i = pile.length - 1; i >= 0; i--) { const c = pile[i]; base = { r: c.r * c.a + base.r * (1 - c.a), g: c.g * c.a + base.g * (1 - c.a), b: c.b * c.a + base.b * (1 - c.a) }; }
    return [base.r, base.g, base.b];
  };
  const visible = (el) => { const s = getComputedStyle(el); if (s.display === 'none' || s.visibility === 'hidden') return false; const r = el.getBoundingClientRect(); return !!(r.width && r.height); };
  couche.querySelectorAll('*').forEach((el) => {
    if (!visible(el) || el.closest('svg') || el.closest('.fsb-cache, .ag-carte-geo')) return;
    if (el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1 && !/auto|scroll/.test(getComputedStyle(el).overflowX)) res.debordements.push(`${el.tagName.toLowerCase()}.${el.className} ${el.scrollWidth}>${el.clientWidth}`);
    if (el.getBoundingClientRect().right > racine.getBoundingClientRect().right + 1) res.debordements.push(`hors cadre : ${el.tagName.toLowerCase()}.${el.className}`);
  });
  couche.querySelectorAll('button, a[href], input, select, textarea, [role="button"]').forEach((el) => {
    if (!visible(el)) return;
    const r = el.getBoundingClientRect();
    if (r.height < 47.5 || r.width < 47.5) res.cibles.push(`${(el.textContent || el.id || el.tagName).trim().slice(0, 40)} : ${Math.round(r.width)} × ${Math.round(r.height)}`);
  });
  const vus = new Set();
  const walker = document.createTreeWalker(couche, NodeFilter.SHOW_TEXT);
  for (let n = walker.nextNode(); n; n = walker.nextNode()) {
    const el = n.parentElement;
    if (!n.nodeValue.trim() || vus.has(el) || el.closest('svg, .fsb-cache')) continue;
    vus.add(el);
    if (!visible(el)) continue;
    const s = getComputedStyle(el);
    const c = parse(s.color), fond = fondDe(el);
    res.contrastes.push({ t: n.nodeValue.trim().slice(0, 36), fg: [c.r * c.a + fond[0] * (1 - c.a), c.g * c.a + fond[1] * (1 - c.a), c.b * c.a + fond[2] * (1 - c.a)], bg: fond, taille: parseFloat(s.fontSize) });
  }
  /* Le plan reste dans son cadre */
  const plan = racine.querySelector('.ag-carte-geo .carte');
  if (plan) {
    const a = plan.getBoundingClientRect(), b = plan.closest('.ag-carte-geo').getBoundingClientRect();
    if (Math.abs(a.left - b.left) > 1 || Math.abs(a.top - b.top) > 1 || a.right > b.right + 1 || Math.abs(a.width - b.width) > 2) res.debordements.push('le plan sort de son cadre');
  }
  /* Aucune zone annoncée ne porte le nom d'un chauffeur : la plaque seule */
  res.annonces = [...racine.querySelectorAll('[role="status"], [role="alert"], [aria-live]')].map((el) => el.textContent.trim()).filter(Boolean);
  const panneau = racine.querySelector('.ag-panneau');
  res.panneau = panneau ? panneau.textContent : null;
  return res;
}

async function ouvrir(navigateur, w, h, etape, erreurs) {
  const page = await navigateur.newPage({ viewport: { width: 1920, height: 1300 }, deviceScaleFactor: 2 });
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  await page.goto(PROTOTYPE + '#p9/' + etape);
  await page.addStyleTag({ content: `@font-face { font-family: 'Outfit'; src: url('${POLICE}') format('woff2'); font-weight: 100 900; font-style: normal; font-display: block; }` });
  await page.waitForSelector('.appareil.app-bo');
  return page;
}

(async () => {
  fs.mkdirSync(SORTIE, { recursive: true });
  const navigateur = await chromium.launch();
  const bilan = [];
  let echecs = 0;

  for (const [f, etape, note, o = {}] of ETATS) {
    const w = o.w || 1280, h = o.h || 800;
    const erreurs = [];
    const page = await ouvrir(navigateur, w, h, etape, erreurs);
    /* Cadre du back-office aux dimensions demandées, sans la mise à l'échelle du lecteur */
    await page.addStyleTag({ content: `#echelle { transform: none !important; width: ${w}px !important; margin: 0 !important; } .appareil.app-bo { width: ${w}px !important; height: ${h}px !important; box-shadow: none !important; } .ag-carte-geo { height: ${h - 320}px !important; } .toast { display: none !important; }` });
    await page.evaluate(() => document.fonts.ready);
    if (o.bas) {
      await page.evaluate(() => {
        const c = document.getElementById('fsb-contenu'), p = document.querySelector('.ag-panneau');
        c.scrollTop = p.getBoundingClientRect().top - c.getBoundingClientRect().top - 16;
      });
    }
    await page.waitForTimeout(200);
    await page.locator('.appareil.app-bo').screenshot({ path: path.join(SORTIE, `${f}-${w}x${h}.png`), animations: 'disabled' });
    const c = await page.evaluate(controlesDansLaPage);
    let pire = 99, pireTxt = '';
    c.contrastes.forEach((x) => { x.r = rapport(x.fg, x.bg); if (x.r < pire) { pire = x.r; pireTxt = x.t; } });
    const faibles = c.contrastes.filter((x) => x.r < 4.5).map((x) => `${x.t} (${x.r.toFixed(2)})`);
    const fautes = [];
    if (o.sansPanneau && c.panneau !== null) fautes.push('panneau présent pour un autre rôle');
    if (!o.sansPanneau && c.panneau === null) fautes.push('panneau absent');
    if (c.panneau && INTERDITS.test(c.panneau)) fautes.push('texte interdit dans le panneau');
    if (c.annonces.some((a) => /DÉMO(?!-)/.test(a))) fautes.push('nom de chauffeur dans une zone annoncée');
    const ok = !c.debordements.length && !c.cibles.length && !faibles.length && !erreurs.length && !fautes.length;
    if (!ok) echecs++;
    bilan.push({ fichier: `${f}-${w}x${h}.png`, note, contrasteMin: Number(pire.toFixed(2)), contrasteMinTexte: pireTxt, contrastesFaibles: faibles, annonces: c.annonces, cibles: c.cibles, debordements: c.debordements, erreursConsole: erreurs, fautes, ok });
    console.log(`${ok ? 'OK ' : 'KO '} ${f} · contraste min ${pire.toFixed(2)} (${pireTxt}) · débordements ${c.debordements.length} · cibles ${c.cibles.length} · console ${erreurs.length} ${fautes.join(', ')}`);
    if (!ok) console.log(faibles, c.cibles, c.debordements, erreurs);
    await page.close();
  }

  /* Le parcours au clic : chaque étape atteinte par l'écran ou par l'événement du panneau */
  const erreurs = [];
  const page = await ouvrir(navigateur, 1280, 800, 'ag-flotte', erreurs);
  const attend = async (etape) => { await page.waitForFunction((e) => location.hash === '#p9/' + e, etape, { timeout: 3000 }); };
  try {
    await page.click('button[data-evt]'); await attend('ag-nombres');
    await page.click('button[data-evt]'); await attend('ag-supprimees');
    await page.click('.ag-carte[data-alerte="pape"] .ag-action'); await attend('ag-volet-acc');
    await page.click('.fsb-actions .fsb-b-p'); await attend('ag-accusee');
    await page.click('button[data-evt]'); await attend('ag-nouvelle');
    await page.click('.ag-carte[data-alerte="pape"] .ag-action'); await attend('ag-volet-neuve');
    await page.click('.fsb-actions .fsb-b-p'); await attend('ag-accusee-2');
    /* Tous les états du parcours s'ouvrent sans erreur */
    const etapes = await page.evaluate(() => Object.keys(window.PARCOURS.filter((p) => p.id === 'p9')[0].etapes));
    for (const e of etapes) { await page.evaluate((x) => { location.hash = '#p9/' + x; }, e); await attend(e); await page.waitForSelector('.appareil.app-bo'); }
    console.log(`${erreurs.length ? 'KO ' : 'OK '} parcours au clic et ${etapes.length} états ouverts · console ${erreurs.length}`);
  } catch (e) { erreurs.push(String(e)); console.log('KO  parcours au clic : ' + e); }
  if (erreurs.length) echecs++;

  const min = Math.min(...bilan.map((b) => b.contrasteMin));
  fs.writeFileSync(path.join(SORTIE, 'controles.json'), JSON.stringify(bilan, null, 2) + '\n');
  await navigateur.close();
  console.log(`contraste minimal de l'ensemble : ${min}`);
  if (echecs) { console.error(`${echecs} contrôle(s) en échec`); process.exit(1); }
})();
