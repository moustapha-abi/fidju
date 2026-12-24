// Captures et contrôles du prototype : fermeture d'un service oublié par le gestionnaire de flotte (parcours 8, issue #735).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-backoffice.js <dossier de sortie>
//
// Ouvre docs/design/prototype/index.html (file://), rejoue le parcours 8 au clic, enregistre chaque état à 1280 × 800
// (facteur d'échelle 2) et contrôle, pour chaque état : débordements, zones tactiles d'au moins 48 px, contraste WCAG AA
// de chaque texte, erreurs de console. La police Outfit du site (site/fonts) est chargée pour la capture : le prototype
// la nomme sans l'embarquer. Données affichées : celles du prototype, toutes fictives.
// Sortie : les PNG, controles.json et un résumé sur la sortie standard. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');

/* Chaque état : fichier, étape du parcours 8 et gestes joués avant la capture. */
const ETATS = [
  { f: '01-liste-gestionnaire', etape: 'fs-liste', note: 'Chauffeurs et services, gestionnaire de flotte : « Fermer le service » sous chaque statut Ouvert' },
  { f: '02-liste-administrateur', etape: 'fs-liste-admin', note: 'Même liste, administrateur : le service sans l\'action' },
  { f: '03-volet-saisie', etape: 'fs-volet', gestes: [{ vider: '#fs-km' }], note: 'Volet, étape 1 : service, invitation à joindre le chauffeur, champ du kilométrage vide' },
  { f: '04-volet-champ-vide', etape: 'fs-volet', gestes: [{ vider: '#fs-km' }, { clic: '[data-act="fsControler"]' }], note: 'Volet, kilométrage non saisi' },
  { f: '05-volet-dernier-releve-non-lu', etape: 'fs-volet', gestes: [{ variante: 'Dernier relevé du tricycle non lu' }], note: 'Volet, dernier relevé du tricycle non lu' },
  { f: '06-confirmation', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }], note: 'Volet, étape 2 : ce que produit la fermeture, ce que fait le téléphone' },
  { f: '07-envoi-en-cours', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }, { clic: '[data-act="fsConfirmer"]' }], note: 'Envoi en cours : volet verrouillé' },
  { f: '08-reussite', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }, { clic: '[data-act="fsConfirmer"]' }, { evt: true }], note: 'Service fermé : récapitulatif et remise de caisse créée' },
  { f: '09-liste-apres-fermeture', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }, { clic: '[data-act="fsConfirmer"]' }, { evt: true }, { texte: 'Revenir à la liste', dans: '.fsb-actions' }], note: 'Liste après fermeture : « fermé par un gestionnaire de flotte »' },
  { f: '10-caisse-remise-creee', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }, { clic: '[data-act="fsConfirmer"]' }, { evt: true }, { texte: 'Voir la remise de caisse' }], note: 'Caisse : la remise créée à la fermeture, À valider' },
  { f: '11-kilometrage-refuse-422', etape: 'fs-volet', gestes: [{ remplir: ['#fs-km', '12400'] }, { clic: '[data-act="fsControler"]' }, { clic: '[data-act="fsConfirmer"]' }], note: '422 ODOMETER_INVALID : retour à la saisie, valeur gardée' },
  { f: '12-service-deja-ferme-409', etape: 'fs-envoi', gestes: [{ variante: 'Service déjà fermé' }], note: '409 NO_OPEN_SHIFT' },
  { f: '13-liste-actualisee-ferme-par-chauffeur', etape: 'fs-envoi', gestes: [{ variante: 'Service déjà fermé' }, { texte: 'Actualiser la liste' }], note: 'Liste actualisée : fermé par le chauffeur, sans mention' },
  { f: '14-course-en-cours-409', etape: 'fs-envoi', gestes: [{ variante: 'Course en cours' }], note: '409 RIDE_IN_PROGRESS : les deux cas, sans geste promis' },
  { f: '15-paiement-wave-en-attente-409', etape: 'fs-envoi', gestes: [{ variante: 'Paiement Wave en attente' }], note: '409 WAVE_PAYMENT_PENDING : courses listées sans donnée du passager' },
  { f: '16-reponse-non-recue', etape: 'fs-volet', gestes: [{ clic: '[data-act="fsControler"]' }, { reseau: false }, { clic: '[data-act="fsConfirmer"]' }], note: 'Sans réseau : fermeture non confirmée' },
  { f: '17-acces-refuse-403', etape: 'fs-envoi', gestes: [{ variante: 'Accès refusé' }], note: '403 FORBIDDEN' },
];

const hex = (c) => c;
function luminance([r, g, b]) {
  const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
}
function rapport(a, b) {
  const la = luminance(a), lb = luminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

/* Contrôles faits dans la page, sur la couche active : le volet s'il y en a un, sinon la page entière. */
function controlesDansLaPage() {
  const racine = document.querySelector('.appareil.app-bo');
  const volet = racine.querySelector('.fsb-volet');
  const couche = volet || racine;
  const res = { debordements: [], cibles: [], contrastes: [], texteMin: 99 };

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

  /* Débordements : un élément dont le contenu dépasse sa boîte, hors zones de défilement voulues */
  couche.querySelectorAll('*').forEach((el) => {
    const s = getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden') return;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) return;
    if (el.scrollWidth > el.clientWidth + 1 && !el.closest('.fsb-cache') && !/auto|scroll/.test(s.overflowX) && el.clientWidth > 0 && el.tagName !== 'svg' && !el.closest('svg')) {
      res.debordements.push(`${el.tagName.toLowerCase()}.${el.className && el.className.baseVal === undefined ? el.className : ''} ${el.scrollWidth}>${el.clientWidth}`);
    }
  });
  const racineBox = racine.getBoundingClientRect();
  couche.querySelectorAll('*').forEach((el) => {
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) return;
    if (r.right > racineBox.right + 1 || r.bottom > racineBox.bottom + 1 && !el.closest('.fsb-contenu, .fsb-vcorps')) res.debordements.push(`hors cadre : ${el.tagName.toLowerCase()}.${typeof el.className === 'string' ? el.className : ''}`);
  });
  /* Tableaux : aucun défilement horizontal interne */
  racine.querySelectorAll('.fsb-tableau').forEach((t) => { if (t.scrollWidth > t.clientWidth + 1) res.debordements.push(`tableau défile : ${t.scrollWidth}>${t.clientWidth}`); });
  /* Volet : le corps défile-t-il ? les boutons d'action sont-ils visibles sans défiler ? */
  if (volet) {
    const corps = volet.querySelector('.fsb-vcorps');
    res.voletDefile = corps.scrollHeight > corps.clientHeight + 1;
    const act = volet.querySelector('.fsb-actions');
    if (act) { const b = act.getBoundingClientRect(); res.actionsVisibles = b.bottom <= racineBox.bottom && b.top >= racineBox.top; }
  }

  /* Zones tactiles : boutons, liens, champs de la couche active (48 px au moins dans les deux sens) */
  couche.querySelectorAll('button, a[href], input, select, textarea, [role="button"], .fsb-saisie').forEach((el) => {
    const s = getComputedStyle(el); if (s.display === 'none' || s.visibility === 'hidden') return;
    if (el.matches('input') && el.closest('.fsb-saisie')) return; /* le champ est mesuré par son conteneur */
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) return;
    if (r.height < 47.5 || r.width < 47.5) res.cibles.push(`${(el.textContent || el.id || el.tagName).trim().slice(0, 40)} : ${Math.round(r.width)} × ${Math.round(r.height)}`);
  });

  /* Contrastes : chaque nœud de texte, couleur de l'élément contre son fond effectif */
  const vus = new Set();
  const walker = document.createTreeWalker(couche, NodeFilter.SHOW_TEXT);
  for (let n = walker.nextNode(); n; n = walker.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement; if (vus.has(el)) continue; vus.add(el);
    const s = getComputedStyle(el); if (s.display === 'none' || s.visibility === 'hidden') continue;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) continue;
    if (el.closest('.fsb-cache')) continue;
    const c = parse(s.color); const fond = fondDe(el);
    const fg = [c.r * c.a + fond[0] * (1 - c.a), c.g * c.a + fond[1] * (1 - c.a), c.b * c.a + fond[2] * (1 - c.a)];
    const taille = parseFloat(s.fontSize);
    res.texteMin = Math.min(res.texteMin, taille);
    res.contrastes.push({ t: n.nodeValue.trim().slice(0, 36), fg, bg: fond, taille, gras: parseInt(s.fontWeight, 10) >= 700 });
  }
  return res;
}

(async () => {
  const sortie = process.argv[2];
  if (!sortie) { console.error('usage : node docs/design/apercus/capturer-backoffice.js <dossier de sortie>'); process.exit(2); }
  fs.mkdirSync(sortie, { recursive: true });
  const navigateur = await chromium.launch();
  const rapportFinal = [];
  let echecs = 0;

  for (const etat of ETATS) {
    const page = await navigateur.newPage({ viewport: { width: 1920, height: 1200 }, deviceScaleFactor: 2 });
    const erreurs = [];
    page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
    page.on('pageerror', (e) => erreurs.push(String(e)));
    await page.goto(PROTOTYPE + '#p8/' + etat.etape);
    await page.addStyleTag({ content: `@font-face { font-family: 'Outfit'; src: url('${POLICE}') format('woff2'); font-weight: 100 900; font-style: normal; font-display: block; }` });
    await page.waitForSelector('.appareil.app-bo');
    await page.evaluate(() => document.fonts.ready);
    for (const g of etat.gestes || []) {
      if (g.vider) await page.fill(g.vider, '');
      if (g.remplir) await page.fill(g.remplir[0], g.remplir[1]);
      if (g.clic) await page.click(g.clic);
      if (g.variante) await page.click(`button.var:has-text("${g.variante}")`);
      if (g.evt) await page.click('button[data-evt]');
      if (g.texte) await page.click(g.dans ? `${g.dans} >> text="${g.texte}"` : `.appareil >> text="${g.texte}"`);
      if (g.reseau === false) await page.click('[data-net]');
      await page.waitForTimeout(80);
    }
    await page.waitForTimeout(250);
    const boite = await page.locator('.appareil.app-bo').boundingBox();
    if (Math.round(boite.width) !== 1280 || Math.round(boite.height) !== 800) throw new Error(`${etat.f} : cadre à ${boite.width} × ${boite.height}, 1280 × 800 attendu`);
    await page.addStyleTag({ content: '.appareil.app-bo { box-shadow: none !important; } .toast { display: none !important; }' });
    await page.locator('.appareil.app-bo').screenshot({ path: path.join(sortie, etat.f + '-1280x800.png'), animations: 'disabled' });
    const c = await page.evaluate(controlesDansLaPage);
    let pire = 99; let pireTxt = '';
    c.contrastes.forEach((x) => { const r = rapport(x.fg, x.bg); const seuil = (x.taille >= 24 || (x.taille >= 18.66 && x.gras)) ? 3 : 4.5; x.r = r; x.seuil = seuil; if (r < pire) { pire = r; pireTxt = x.t; } });
    const faibles = c.contrastes.filter((x) => x.r < x.seuil).map((x) => `${x.t} (${x.r.toFixed(2)})`);
    const ok = !c.debordements.length && !c.cibles.length && !faibles.length && !erreurs.length;
    if (!ok) echecs++;
    rapportFinal.push({ fichier: etat.f, note: etat.note, debordements: c.debordements, cibles: c.cibles, contrasteMin: Number(pire.toFixed(2)), contrasteMinTexte: pireTxt, contrastesFaibles: faibles, texteMin: c.texteMin, voletDefile: c.voletDefile, actionsVisibles: c.actionsVisibles, erreursConsole: erreurs, ok });
    console.log(`${ok ? 'OK ' : 'KO '} ${etat.f} · contraste min ${pire.toFixed(2)} (${pireTxt}) · texte min ${c.texteMin}px · débordements ${c.debordements.length} · cibles ${c.cibles.length} · console ${erreurs.length}${c.voletDefile ? ' · volet défile' : ''}${c.actionsVisibles === false ? ' · ACTIONS HORS CADRE' : ''}`);
    await page.close();
  }
  fs.writeFileSync(path.join(sortie, 'controles.json'), JSON.stringify(rapportFinal, null, 2));
  await navigateur.close();
  if (echecs) { console.error(`${echecs} état(s) en échec`); process.exit(1); }
})();
