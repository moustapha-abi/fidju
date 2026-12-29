// Captures de l'accueil avec « Mes courses », de la liste et du reçu ouvert depuis la liste (L1-PAY-04, issue #814, proposition 79).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-mes-courses.js <dossier de sortie>
//
// App passager à 360 × 800, densité 2, texte à 100 % et, pour quelques écrans, à 130 %. Chaque capture est contrôlée (débordement
// du cadre, zones tactiles d'au moins 48 dp, contrastes WCAG AA, police, logo chargé, console). Données toutes fictives.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');

// [fichier, étape, hors ligne, défilé jusqu'en bas, aussi à 130 %]
const CAPTURES = [
  ['00-accueil', 'mc-accueil', false, false, true],
  ['00b-accueil-course-a-payer', 'mc-accueil-a-payer', false, false, true],
  ['00c-accueil-sans-compte', 'mc-accueil-visiteur'],
  ['01-liste', 'mc-liste', false, false, true],
  ['02-liste-bas', 'mc-liste', false, true],
  ['03-liste-fin-course-anonymisee', 'mc-fin', false, true],
  ['04-courses-plus-anciennes-chargement', 'mc-suite', false, true],
  ['05-courses-plus-anciennes-echec', 'mc-suite-erreur', false, true],
  ['06-course-en-cours', 'mc-encours'],
  ['07-course-non-payee', 'mc-impayee', false, false, true],
  ['08-chargement', 'mc-chargement'],
  ['09-aucune-course', 'mc-vide', false, false, true],
  ['10-hors-ligne-liste-gardee', 'mc-liste', true, false, true],
  ['10b-hors-ligne-courses-anciennes-inactif', 'mc-liste', true, true],
  ['11-hors-ligne-rien-de-charge', 'mc-hl', true],
  ['12-erreur-serveur', 'mc-erreur'],
  ['13-actualisation-en-echec', 'mc-perime'],
  ['14-compte-desactive', 'mc-refus'],
  ['15-sans-compte', 'mc-visiteur'],
  ['16-session-terminee', 'mc-session'],
  ['17-recu', 'mc-recu', false, false, true],
  ['18-recu-chargement', 'mc-recu-chargement'],
  ['19-recu-hors-ligne-deja-charge', 'mc-recu', true],
  ['20-recu-hors-ligne-jamais-charge', 'mc-recu-hl', true],
  ['21-recu-erreur-serveur', 'mc-recu-erreur'],
  ['22-recu-course-anonymisee', 'mc-recu-ancien'],
  ['23-recu-course-remboursee', 'mc-recu-remboursee', false, false, true]
];

function controle(selecteur) {
  const app = document.querySelector(selecteur);
  const boite = app.getBoundingClientRect();
  const lum = ([r, g, b]) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const lire = (c) => { const p = c.match(/rgba?\(([^)]+)\)/)[1].split(',').map(Number); return { rgb: p.slice(0, 3), a: p.length > 3 ? p[3] : 1 }; };
  const fond = (el) => { for (let n = el; n && n !== document.documentElement; n = n.parentElement) { const c = lire(getComputedStyle(n).backgroundColor); if (c.a > 0.99) return c.rgb; } return [255, 255, 255]; };
  const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
  const coupe = (el) => { for (let n = el.parentElement; n && n !== app; n = n.parentElement) { const oy = getComputedStyle(n).overflowY; if (oy === 'auto' || oy === 'scroll') return n; } return null; };
  const decrit = (el) => el.tagName.toLowerCase() + ' « ' + (el.textContent || '').trim().slice(0, 30) + ' »';
  const pb = [];
  const voile = app.querySelector('.bo-voile');
  const cache = (el) => voile && !el.closest('.bo-tiroir');
  app.querySelectorAll('*').forEach((el) => {
    if (el.closest('.toast') || el.closest('svg') || el.closest('.carte-svg') || el.closest('.mc-sr')) return;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return;
    if (r.left < boite.left - 0.5 || r.right > boite.right + 0.5 || (!coupe(el) && (r.top < boite.top - 0.5 || r.bottom > boite.bottom + 0.5))) pb.push('déborde du cadre : ' + decrit(el));
    if ((el.textContent || '').trim() && el.scrollWidth > el.clientWidth + 1 && !['inline', 'contents'].includes(getComputedStyle(el).display)) pb.push('texte plus large que sa boîte : ' + decrit(el));
  });
  app.querySelectorAll('button, input').forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || cache(el)) return;
    const z = coupe(el);
    if (z) { const zr = z.getBoundingClientRect(); if (r.top < zr.top - 0.5 || r.bottom > zr.bottom + 0.5) return; }
    // Un champ de saisie se mesure avec son cadre
    const cible = el.tagName === 'INPUT' ? el.closest('.champ').getBoundingClientRect() : r;
    const mini = el.closest('.bo-menu') ? 40 : 48;
    if (cible.height < mini - 0.5 || cible.width < 48 - 0.5) pb.push('zone tactile trop petite : ' + decrit(el) + ' ' + Math.round(cible.width) + ' × ' + Math.round(cible.height));
  });
  let pire = 99, couple = '';
  const w = document.createTreeWalker(app, NodeFilter.SHOW_TEXT);
  for (let n = w.nextNode(); n; n = w.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement;
    if (el.closest('.toast') || el.closest('svg') || el.closest('.barre-tel') || el.closest('button:disabled') || cache(el)) continue;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) continue;
    const z = coupe(el); if (z) { const zr = z.getBoundingClientRect(); if (r.bottom <= zr.top || r.top >= zr.bottom) continue; }
    const cs = getComputedStyle(el), c = lire(cs.color), f = fond(el), rr = ratio(c.rgb, f);
    const px = parseFloat(cs.fontSize), seuil = px >= 24 || (px >= 18.66 && parseInt(cs.fontWeight, 10) >= 700) ? 3 : 4.5;
    if (rr < pire) { pire = rr; couple = cs.color + ' sur rgb(' + f.join(', ') + ')'; }
    if (rr < seuil) pb.push('contraste insuffisant ' + rr.toFixed(2) + ' (seuil ' + seuil + ') : ' + decrit(el));
  }
  return { cadre: [Math.round(boite.width), Math.round(boite.height)], pb, pire, couple };
}

(async () => {
  const dossier = process.argv[2];
  if (!dossier) { console.error('Usage : node capturer-mes-courses.js <dossier de sortie>'); process.exit(2); }
  fs.mkdirSync(dossier, { recursive: true });
  const navigateur = await chromium.launch();
  const page = await navigateur.newPage({ viewport: { width: 1900, height: 1100 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));
  let echecs = 0, total = 0, pire = null;

  for (const [f, etape, horsLigne, bas, grand] of CAPTURES) {
    for (const k of grand ? [1, 1.3] : [1]) {
      await page.goto(PROTOTYPE + '#p16/' + etape);
      await page.reload();
      await page.waitForSelector('.appareil');
      await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
      await page.addStyleTag({ content: '.echelle { transform: none !important; margin: 0 !important; } .appareil { box-shadow: none !important; border-radius: 0 !important; } .spinner { animation: none !important; }' });
      if (horsLigne && (await page.locator('.appareil .reseau-txt').textContent()) === '4G') await page.click('[data-net]');
      await page.evaluate(() => document.fonts.ready);
      if (k > 1) {
        await page.evaluate((k) => {
          const els = Array.from(document.querySelectorAll('.appareil .p-plein *, .appareil .nav-tel span')).filter((e) => !e.closest('svg') && Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim()));
          const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
          els.forEach((e, i) => { e.style.fontSize = (tailles[i] * k) + 'px'; });
        }, k);
        await page.addStyleTag({ content: '.appareil .btn { height: auto; min-height: 60px; padding-top: 10px; padding-bottom: 10px; white-space: normal; }' });
      }
      if (bas) await page.evaluate(() => { const z = document.querySelector('.appareil .p-mc'); z.scrollTop = z.scrollHeight; });
      await page.mouse.move(0, 0);
      await page.waitForTimeout(250);
      const res = await page.evaluate(controle, '.appareil');
      const extra = await page.evaluate(() => ({
        police: document.fonts.check("16px 'Outfit'"),
        logo: Array.from(document.querySelectorAll('.appareil img')).every((i) => i.complete && i.naturalWidth > 0)
      }));
      const pb = res.pb.filter((p) => !(k > 1 && p.startsWith('déborde')));
      if (!extra.police) pb.push('police Outfit non chargée');
      if (!extra.logo) pb.push('logo non chargé');
      if (res.cadre[0] !== 360 || res.cadre[1] !== 800) pb.push('cadre ' + res.cadre.join(' × '));
      const nom = f + (k > 1 ? '-texte-130' : '') + '.png';
      await page.locator('.appareil').screenshot({ path: path.join(dossier, nom), animations: 'disabled' });
      total++;
      if (pb.length) echecs++;
      console.log((pb.length ? 'ECHEC ' : 'OK    ') + nom);
      pb.forEach((p) => console.log('      - ' + p));
      if (!pire || res.pire < pire.v) pire = { v: res.pire, c: res.couple, f: nom };
    }
  }
  console.log(total + ' captures. Contraste le plus faible : ' + pire.v.toFixed(2) + ' (' + pire.c + ') dans ' + pire.f);
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
