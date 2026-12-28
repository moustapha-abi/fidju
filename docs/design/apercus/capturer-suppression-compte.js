// Captures de la suppression du compte passager (L1-ACC-03, issue #808, proposition 78), depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-suppression-compte.js <dossier app passager> <dossier back-office>
//
// App passager : 360 × 800 dp, densité 2, à 100 % et, pour les écrans qui portent le plus de texte, à 130 % et 200 %.
// Back-office : 1280 × 800, densité 2. Chaque capture est contrôlée (aucun débordement du cadre, zones tactiles d'au moins 48 dp,
// contrastes WCAG AA) ; le script échoue si un contrôle échoue ou si la console signale une erreur. Données : toutes fictives.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');

const VAR = (i) => '.pn-bloc .var >> nth=' + i;
// Ordre des variantes de l'étape « Envoi en cours »
const V = { erreur: 0, incertain: 1, course: 2, impaye: 3 };
const ENVOI = ['[data-act="supConfirmer"]'];

const APP = [
  { f: '01-compte', hash: 'p10/sc-compte', grand: true },
  { f: '02-confirmation', hash: 'p10/sc-confirmer', grand: true },
  { f: '03-envoi-en-cours', hash: 'p10/sc-confirmer', clics: ENVOI },
  { f: '04-sans-reseau', hash: 'p10/sc-confirmer', horsLigne: true, grand: true },
  { f: '05-erreur-serveur', hash: 'p10/sc-confirmer', clics: ENVOI, variante: V.erreur, grand: true },
  { f: '06-reponse-non-recue', hash: 'p10/sc-confirmer', clics: ENVOI, variante: V.incertain },
  { f: '06-reponse-non-recue-puis-erreur', hash: 'p10/sc-confirmer', clics: [...ENVOI, VAR(V.incertain), ...ENVOI], variante: V.erreur, grand: true },
  { f: '07-refus-course-en-cours', hash: 'p10/sc-confirmer', clics: ENVOI, variante: V.course, grand: true },
  { f: '08-refus-course-non-payee', hash: 'p10/sc-confirmer', clics: ENVOI, variante: V.impaye, grand: true },
  { f: '09-compte-supprime', hash: 'p10/sc-confirmer', clics: ENVOI, evt: true, grand: true },
  { f: '10-retour-connexion', hash: 'p10/sc-connexion' }
];
const BO = [
  { f: '01-liste-des-demandes', hash: 'p11/sb-liste' },
  { f: '02-compte-trouve', hash: 'p11/sb-trouve' },
  { f: '03-volet-a-completer', hash: 'p11/sb-trouve', clics: ['[data-act="boOuvrir"]'] },
  { f: '04-volet-pret', hash: 'p11/sb-volet' },
  { f: '05-suppression-lancee', hash: 'p11/sb-lancee' },
  { f: '06-demande-recue', hash: 'p11/sb-recue' },
  { f: '07-refus-course-en-cours', hash: 'p11/sb-course' },
  { f: '07b-refus-course-non-payee', hash: 'p11/sb-impaye' },
  { f: '08-erreur-serveur', hash: 'p11/sb-erreur' },
  { f: '09-reponse-non-recue', hash: 'p11/sb-incertain' },
  { f: '10-aucun-compte', hash: 'p11/sb-aucun' },
  { f: '11-numero-incomplet', hash: 'p11/sb-invalide' },
  { f: '12-liste-en-echec', hash: 'p11/sb-panne' },
  { f: '13-liste-vide', hash: 'p11/sb-vide' },
  { f: '14-role-operateur-refus', hash: 'p11/sb-refus' }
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
    if (el.closest('.toast') || el.closest('svg') || el.closest('.carte-svg')) return;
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
  const [dossierApp, dossierBo] = process.argv.slice(2);
  if (!dossierApp || !dossierBo) { console.error('Usage : node capturer-suppression-compte.js <dossier app> <dossier back-office>'); process.exit(2); }
  fs.mkdirSync(dossierApp, { recursive: true });
  fs.mkdirSync(dossierBo, { recursive: true });
  const navigateur = await chromium.launch();
  const page = await navigateur.newPage({ viewport: { width: 1900, height: 1100 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));
  let echecs = 0, pire = null, total = 0;

  async function jouer(cap, bo, taille) {
    await page.goto(PROTOTYPE + '#' + cap.hash);
    await page.reload();
    await page.waitForSelector('.appareil');
    await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
    await page.addStyleTag({ content: '.echelle { transform: none !important; margin: 0 !important; } .appareil { box-shadow: none !important; border-radius: 0 !important; } .appareil.app-tel { width: 360px !important; height: 800px !important; } .echelle[data-w="390"] { width: 360px !important; } .spinner { animation: none !important; }' });
    if (cap.horsLigne) await page.click('[data-net]');
    for (const a of cap.clics || []) await page.click(a);
    if (cap.variante != null) await page.click(VAR(cap.variante));
    if (cap.evt) await page.click('[data-evt]');
    await page.evaluate(() => document.fonts.ready);
    if (taille > 1) {
      // Taille de texte à N × : chaque élément qui porte du texte voit sa taille multipliée
      await page.evaluate((k) => {
        const app = document.querySelector('.appareil');
        const els = Array.from(app.querySelectorAll('.p-plein *, .nav-tel span')).filter((e) => !e.closest('svg') && Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim()));
        const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
        // Libellés de la barre de navigation plafonnés à 130 %, comme la barre de navigation de Flutter
        els.forEach((e, i) => { e.style.fontSize = (tailles[i] * (e.closest('.nav-tel') ? Math.min(k, 1.3) : k)) + 'px'; });
      }, taille);
      await page.addStyleTag({ content: '.appareil.app-tel .btn { height: auto; min-height: 60px; padding-top: 10px; padding-bottom: 10px; white-space: normal; } .appareil.app-tel .nav-tel { height: auto; } .appareil.app-tel .p-plein { overflow-y: auto; } .appareil.app-tel .sup-defwrap { min-height: 120px; } .appareil.app-tel .p-plein.centre { justify-content: safe center; }' });
    }
    await page.mouse.move(0, 0);
    await page.waitForTimeout(250);
    const selecteur = bo ? '.appareil.app-bo' : '.appareil.app-tel';
    const images = [''];
    async function capturer(suffixe) {
      const res = await page.evaluate(controle, selecteur);
      const nom = cap.f + (bo ? '-1280x800' : '-' + taille * 100) + suffixe + '.png';
      await page.locator(selecteur).screenshot({ path: path.join(bo ? dossierBo : dossierApp, nom), animations: 'disabled' });
      const attendu = bo ? [1280, 800] : [360, 800];
      // Au-delà de 100 %, l'écran entier peut défiler : ce qui passe sous le bas du cadre reste atteignable
      const pb = res.pb.filter((p) => !(taille > 1 && p.startsWith('déborde')));
      if (res.cadre[0] !== attendu[0] || res.cadre[1] !== attendu[1]) pb.push('cadre ' + res.cadre.join(' × '));
      total++;
      if (pb.length) echecs++;
      console.log((pb.length ? 'ECHEC ' : 'OK    ') + nom);
      pb.forEach((p) => console.log('      - ' + p));
      if (!pire || res.pire < pire.v) pire = { v: res.pire, c: res.couple, f: nom };
    }
    await capturer('');
    // Seconde capture, défilée jusqu'en bas, quand il reste du contenu (taille de texte agrandie)
    if (taille > 1) {
      const reste = await page.evaluate(() => {
        let r = false;
        document.querySelectorAll('.appareil .sup-defile, .appareil .p-plein').forEach((z) => {
          if (z.scrollHeight > z.clientHeight + 1 && getComputedStyle(z).overflowY !== 'visible') { z.scrollTop = z.scrollHeight; r = true; }
        });
        return r;
      });
      if (reste) { await page.waitForTimeout(150); await capturer('-bas'); }
    }
  }

  for (const cap of APP) for (const t of cap.grand ? [1, 1.3, 2] : [1]) await jouer(cap, false, t);
  for (const cap of BO) await jouer(cap, true, 1);
  console.log(total + ' captures. Contraste le plus faible : ' + pire.v.toFixed(2) + ' (' + pire.c + ') dans ' + pire.f);
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
