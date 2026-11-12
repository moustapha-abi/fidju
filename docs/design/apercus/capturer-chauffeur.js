// Captures des écrans de l'app chauffeur en téléphone portrait (360 × 800), rendues depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-chauffeur.js <dossier de sortie> [--sans-outfit]
//
// Le script ouvre docs/design/prototype/index.html (file://), joue chaque état listé dans CAPTURES, enregistre
// l'écran du téléphone (360 × 800 dp, densité 2) puis contrôle l'écran : aucun élément ne déborde du cadre,
// aucun défilement dans la colonne, zones tactiles d'au moins 48 dp (64 dp pour les champs, 72 dp pour le
// bouton principal), contraste WCAG AA de chaque texte visible. Le script échoue si un contrôle échoue ou si
// la console du prototype signale une erreur.
//
// Police : le prototype ne charge aucune police depuis Internet. Pour que les captures soient en Outfit, le
// script injecte la police du site (site/fonts/outfit-latin-wght.woff2, fichier local). Avec --sans-outfit,
// la police de repli du poste est utilisée : c'est le cas le plus défavorable pour les débordements.
//
// Données affichées : celles du prototype, toutes fictives (matricule DEMO-002, plaque DEMO-ZG-02).

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const L = 360, H = 800;

// Chaque capture : adresse du parcours, langue, actions jouées avant la capture (variante, réseau, focus).
const CAPTURES = [
  { f: '01-connexion-nominal', hash: 'p4/connexion' },
  { f: '02-connexion-echec', hash: 'p4/connexion', variante: 0 },
  { f: '03-connexion-trop-d-essais', hash: 'p4/connexion', variante: 1 },
  { f: '04-connexion-sans-reseau', hash: 'p4/connexion', horsLigne: true },
  { f: '05-connexion-zone-keycloak', hash: 'p4/connexion', variante: 2, langues: ['fr'] },
  { f: '06-connexion-apres-fermeture-du-service', hash: 'p5/connexion', langues: ['fr'] },
  { f: '07-connexion-clavier-ouvert', hash: 'p4/connexion', focus: '#ident', langues: ['fr'] },
];

// Luminance relative et rapport de contraste (WCAG 2.1), exécutés dans la page.
function controleDansLaPage({ L, H }) {
  const app = document.querySelector('.appareil.app-chf');
  const boite = app.getBoundingClientRect();
  const lum = ([r, g, b]) => {
    const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
  };
  const lire = (c) => { const m = c.match(/rgba?\(([^)]+)\)/); const p = m[1].split(',').map(Number); return { rgb: p.slice(0, 3), a: p.length > 3 ? p[3] : 1 }; };
  const fond = (el) => {
    for (let n = el; n && n !== document.documentElement; n = n.parentElement) {
      const c = lire(getComputedStyle(n).backgroundColor);
      if (c.a > 0.99) return c.rgb;
    }
    return [255, 255, 255];
  };
  const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
  const pb = [];
  const decrit = (el) => (el.className && typeof el.className === 'string' ? '.' + el.className.split(' ')[0] : el.tagName.toLowerCase()) + ' « ' + (el.textContent || '').trim().slice(0, 28) + ' »';
  // 1. Débordements : tout élément visible doit rester dans le cadre (hors toast, invisible)
  app.querySelectorAll('*').forEach((el) => {
    if (el.closest('.toast') || el.tagName === 'path' || el.tagName === 'rect' || el.tagName === 'circle' || el.tagName === 'svg' && el.closest('svg') !== el) return;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return;
    if (r.left < boite.left - 0.5 || r.right > boite.right + 0.5 || r.top < boite.top - 0.5 || r.bottom > boite.bottom + 0.5) pb.push('déborde du cadre : ' + decrit(el));
    if (el.scrollWidth > el.clientWidth + 1 && getComputedStyle(el).display !== 'inline' && !el.closest('svg')) pb.push('texte plus large que sa boîte : ' + decrit(el));
  });
  const bas = app.querySelector('.chf-bas');
  if (bas && bas.scrollHeight > bas.clientHeight + 1) pb.push('la zone du bas défile (' + bas.scrollHeight + ' > ' + bas.clientHeight + ')');
  const cnx = app.querySelector('.chf-cnx');
  if (cnx && cnx.scrollHeight > cnx.clientHeight + 1) pb.push('la colonne défile');
  // 2. Zones tactiles
  const tactiles = [];
  app.querySelectorAll('button, input').forEach((el) => {
    const r = el.getBoundingClientRect();
    const zone = el.closest('label.champ') && el.tagName === 'INPUT' ? el.closest('label.champ').getBoundingClientRect() : r;
    let mini = 48;
    if (el.classList.contains('tab-btn')) mini = 72;
    else if (el.tagName === 'INPUT') mini = 64;
    tactiles.push(decrit(el) + ' : ' + Math.round(zone.width) + ' × ' + Math.round(zone.height) + ' (mini ' + mini + ')');
    if (zone.height < mini - 0.5 || zone.width < 48 - 0.5) pb.push('zone tactile trop petite : ' + decrit(el) + ' ' + Math.round(zone.width) + ' × ' + Math.round(zone.height));
  });
  // 3. Contrastes : chaque nœud de texte visible
  const contrastes = {};
  const w = document.createTreeWalker(app, NodeFilter.SHOW_TEXT);
  for (let n = w.nextNode(); n; n = w.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement;
    if (el.closest('.toast')) continue;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) continue;
    const cs = getComputedStyle(el);
    const c = lire(cs.color); let f = fond(el);
    // Langue active de la bascule FR · WO : la pastille est dessinée par ::before
    if (el.matches('.langue button.on')) { const pb2 = lire(getComputedStyle(el, '::before').backgroundColor); if (pb2.a > 0.99) f = pb2.rgb; }
    const rr = ratio(c.rgb, f);
    const px = parseFloat(cs.fontSize), gras = parseInt(cs.fontWeight, 10) >= 700;
    const seuil = px >= 24 || (px >= 18.66 && gras) ? 3 : 4.5;
    const cle = cs.color + ' sur rgb(' + f.join(', ') + ')';
    contrastes[cle] = Math.round(rr * 100) / 100;
    if (rr < seuil) pb.push('contraste insuffisant ' + rr.toFixed(2) + ' (seuil ' + seuil + ') : ' + decrit(el));
  }
  const rect = (sel) => { const e = app.querySelector(sel); if (!e) return null; const r = e.getBoundingClientRect(); return { bas: Math.round(r.bottom - boite.top), haut: Math.round(r.top - boite.top) }; };
  return { cadre: [Math.round(boite.width), Math.round(boite.height)], pb, tactiles, contrastes, bouton: rect('.tab-btn'), aide: rect('.chf-kc .aide') };
}

(async () => {
  const sortie = process.argv[2];
  if (!sortie) { console.error('usage : node docs/design/apercus/capturer-chauffeur.js <dossier de sortie> [--sans-outfit]'); process.exit(2); }
  const sansOutfit = process.argv.includes('--sans-outfit');
  fs.mkdirSync(sortie, { recursive: true });
  const navigateur = await chromium.launch({ args: ['--allow-file-access-from-files'] });
  const page = await navigateur.newPage({ viewport: { width: 1700, height: 1000 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));

  let echecs = 0;
  const rapport = [];
  for (const cap of CAPTURES) {
    for (const lang of cap.langues || ['fr', 'wo']) {
      await page.goto(PROTOTYPE + '#' + cap.hash);
      await page.reload();
      await page.waitForSelector('.appareil.app-chf');
      if (!sansOutfit) {
        await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
        await page.evaluate(() => document.fonts.ready);
      }
      // Pas d'ombre ni de cadre autour de l'écran : on capture les 360 × 800 dp du téléphone
      await page.addStyleTag({ content: '.appareil.app-chf { box-shadow: none !important; border-radius: 0 !important; } .echelle { transform: none !important; }' });
      if (lang === 'wo') await page.click('.appareil [data-lang="wo"]');
      if (cap.horsLigne) await page.click('[data-net]');
      if (cap.variante != null) await page.click('.pn-bloc .var >> nth=' + cap.variante);
      if (cap.focus) await page.focus(cap.focus);
      await page.waitForTimeout(250);
      const el = page.locator('.appareil.app-chf');
      const res = await page.evaluate(controleDansLaPage, { L, H });
      const nom = cap.f + '-' + lang + '.png';
      await el.screenshot({ path: path.join(sortie, nom), animations: 'disabled' });
      const ok = res.cadre[0] === L && res.cadre[1] === H && res.pb.length === 0;
      if (!ok) echecs++;
      rapport.push({ nom, ok, res });
      console.log((ok ? 'OK    ' : 'ECHEC ') + nom + '  cadre ' + res.cadre.join(' × ') + (res.bouton ? '  bouton bas=' + res.bouton.bas : '') + (res.aide ? '  aide bas=' + res.aide.bas : ''));
      res.pb.forEach((p) => console.log('      - ' + p));
    }
  }
  if (process.env.FIDJU_DETAIL) console.log(JSON.stringify(rapport[0].res.tactiles, null, 1), JSON.stringify(rapport[0].res.contrastes, null, 1));
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console du prototype :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
