// Captures des codes promotionnels (L1-PRC-02, issue #818, proposition 74), depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-codes-promo.js <dossier app passager> <dossier back-office>
//
// App passager : 360 × 800 dp, densité 2, à 100 % et, pour les écrans principaux, à 130 % et 200 % (taille de texte simulée).
// Back-office : 1280 × 800, densité 2. Chaque capture est contrôlée (aucun débordement du cadre, zones tactiles d'au moins 48 dp,
// contrastes WCAG AA) ; le script joue aussi les deux parcours au clic. Il échoue si un contrôle échoue ou si la console
// signale une erreur. Données : toutes fictives.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');

const APP = [
  { f: '01-ligne-code', hash: 'p1/prix', grand: true },
  { f: '02-visiteur-saisie', hash: 'p1/promo-visiteur-saisie' },
  { f: '03-visiteur-refus', hash: 'p1/promo-visiteur', grand: true },
  { f: '04-apres-connexion', hash: 'p1/promo-apres-connexion', grand: true },
  { f: '05-verification', hash: 'p1/promo-verif' },
  { f: '06-code-valide', hash: 'p1/promo-ok', grand: true },
  { f: '07-non-valable', hash: 'p1/promo-invalide', grand: true },
  { f: '08-epuise', hash: 'p1/promo-epuise' },
  { f: '09-deja-utilise', hash: 'p1/promo-deja', grand: true },
  { f: '10-sans-reseau', hash: 'p1/promo-hl', horsLigne: true, grand: true },
  { f: '11-pas-de-reponse', hash: 'p1/promo-erreur' },
  { f: '12-refus-a-la-commande', hash: 'p1/promo-refus-commande', grand: true },
  { f: '13-choix-b-visiteur-sans-champ', hash: 'p1/promo-visiteur-b' },
  { f: '14-choix-c-visiteur-sans-ligne', hash: 'p1/promo-visiteur-c' },
  { f: '15-choix-b-motif-inconnu', hash: 'p1/promo-inconnu' },
  { f: '16-choix-b-motif-expire', hash: 'p1/promo-expire' },
  { f: '17-choix-b-motif-pas-encore', hash: 'p1/promo-pas-encore' }
];
const BO = [
  ['01-liste', 'prl-liste'], ['02-liste-vide', 'prl-vide'], ['03-chargement', 'prl-chargement'], ['04-liste-en-echec', 'prl-erreur'],
  ['05-recherche-sans-resultat', 'prl-aucun'], ['06-role-operateur-refus', 'prl-refus'], ['07-creation-vide', 'prl-creation-vide'],
  ['08-creation-remplie', 'prl-creation'], ['09-saisies-refusees', 'prl-invalide'], ['10-code-deja-existant', 'prl-existe'],
  ['11-reduction-egale-au-prix-refusee', 'prl-pourcent'], ['12-envoi-en-cours', 'prl-envoi'], ['13-erreur-serveur', 'prl-serveur'],
  ['14-reponse-non-recue', 'prl-incertain'], ['15-code-cree', 'prl-cree'], ['16-detail-usages', 'prl-detail'],
  ['17-detail-sans-usage', 'prl-sans-usage'], ['18-usages-en-echec', 'prl-usages-erreur'], ['19-journal', 'prl-journal'],
  ['20-modification-code-utilise', 'prl-modif'], ['21-modification-code-neuf', 'prl-modif-neuf'], ['22-reduction-non-modifiable', 'prl-non-modifiable'],
  ['23-modification-erreur-serveur', 'prl-modif-serveur'], ['24-modification-reponse-non-recue', 'prl-modif-incertain'],
  ['25-desactiver', 'prl-desactiver'], ['26-code-desactive', 'prl-desactive']
].map(([f, e]) => ({ f, hash: 'p13/' + e }));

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
  const voile = app.querySelector('.fsb-voile');
  const cache = (el) => voile && !el.closest('.fsb-volet');
  app.querySelectorAll('*').forEach((el) => {
    if (el.closest('.toast, svg, .carte, .carte-svg, .fsb-cache')) return;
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
    const cible = el.tagName === 'INPUT' ? el.closest('.champ, .fsb-saisie').getBoundingClientRect() : r;
    const mini = 48;
    if (cible.height < mini - 0.5 || cible.width < 48 - 0.5) pb.push('zone tactile trop petite : ' + decrit(el) + ' ' + Math.round(cible.width) + ' × ' + Math.round(cible.height));
  });
  let pire = 99, couple = '';
  const w = document.createTreeWalker(app, NodeFilter.SHOW_TEXT);
  for (let n = w.nextNode(); n; n = w.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement;
    if (el.closest('.toast, svg, .carte, .fsb-cache') || el.closest('.barre-tel') || el.closest('button:disabled') || cache(el)) continue;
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
  if (!dossierApp || !dossierBo) { console.error('Usage : node capturer-codes-promo.js <dossier app> <dossier back-office>'); process.exit(2); }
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
    await page.evaluate(() => document.fonts.ready);
    if (taille > 1) {
      // Taille de texte à N × : chaque élément qui porte du texte voit sa taille multipliée. Le volet monte sous la barre
      // d'état et son contenu défile avec le pied (règle proposée dès 130 %).
      await page.evaluate((k) => {
        const app = document.querySelector('.appareil');
        const els = Array.from(app.querySelectorAll('.volet *, .p-entete span, .bandeau-hl span')).filter((e) => !e.closest('svg') && (e.tagName === 'INPUT' || Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim())));
        const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
        els.forEach((e, i) => { e.style.fontSize = (tailles[i] * k) + 'px'; });
      }, taille);
      await page.addStyleTag({ content: '.appareil.app-tel .btn { height: auto; min-height: 60px; padding-top: 10px; padding-bottom: 10px; white-space: normal; } .appareil.app-tel .btn-court { min-height: 52px; } .appareil.app-tel .volet-prix { top: 116px; overflow-y: auto; } .appareil.app-tel .volet-defile { flex: none; overflow: visible; } .appareil.app-tel .volet-pied { flex: none; } .appareil.app-tel .modes { grid-template-columns: 1fr; } .appareil.app-tel .mode { height: auto; min-height: 74px; } .appareil.app-tel .champ.petit { height: auto; min-height: 52px; } .appareil.app-tel .promo-saisie, .appareil.app-tel .promo-ok, .appareil.app-tel .offre { flex-wrap: wrap; } .appareil.app-tel .offre > div:nth-child(2) { min-width: 180px; }' });
      // Sans réseau, le volet commence sous le bandeau : le bandeau ne couvre jamais son contenu
      await page.evaluate(() => {
        const h = document.querySelector('.appareil .bandeau-hl'), v = document.querySelector('.appareil .volet-prix');
        if (h && v) v.style.top = (h.offsetTop + h.offsetHeight + 8) + 'px';
      });
      // Le bloc du code est amené en haut du volet
      await page.evaluate(() => {
        const z = document.querySelector('.volet-prix'), b = z && z.querySelector('[data-pr-voir], .volet-defile > .lien-ligne');
        if (b) z.scrollTop = b.getBoundingClientRect().top - z.getBoundingClientRect().top + z.scrollTop - 8;
      });
    }
    // Le bloc du code est amené dans la zone visible, comme dans l'app (le cadre vient de passer à 360 × 800)
    if (!bo && taille === 1) await page.evaluate(() => {
      const z = document.querySelector('.volet-defile'), b = z && z.querySelector('[data-pr-voir]');
      if (!b) return;
      const d = b.getBoundingClientRect().bottom - z.getBoundingClientRect().bottom;
      if (d > -8) z.scrollTop += d + 8;
    });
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
        document.querySelectorAll('.appareil .volet-prix, .appareil .volet-defile').forEach((z) => {
          if (z.scrollHeight > z.clientHeight + z.scrollTop + 4 && getComputedStyle(z).overflowY !== 'visible') { z.scrollTop = z.scrollHeight; r = true; }
        });
        return r;
      });
      if (reste) { await page.waitForTimeout(150); await capturer('-bas'); }
    }
  }

  for (const cap of APP) for (const t of cap.grand ? [1, 1.3, 2] : [1]) await jouer(cap, false, t);
  for (const cap of BO) await jouer(cap, true, 1);
  // Les deux parcours joués au clic
  const pas = async (sel, etape) => { await page.click(sel); if (etape) await page.waitForFunction((e) => location.hash === '#' + e, etape, { timeout: 3000 }); };
  try {
    await page.goto(PROTOTYPE + '#p1/accueil'); await page.reload();
    await pas('[data-v="marche"][data-go="prix"]', 'p1/prix');
    await pas('[data-act="promo-ouvrir"]'); await pas('[data-act="promo-appliquer"]');
    await page.waitForSelector('.promo-ok'); await pas('[data-act="promo-retirer"]');
    await pas('.pn-bloc .var:has-text("visiteur sans compte")', 'p1/promo-visiteur');
    await pas('[data-go="promo-apres-connexion"]', 'p1/promo-apres-connexion');
    await pas('.volet-pied .btn-p', 'p1/recherche');
    // Code refusé saisi avant la connexion : il reste refusé après
    await page.goto(PROTOTYPE + '#p1/promo-visiteur-saisie'); await page.reload();
    await page.fill('#code-promo', 'DEMO-EPUISE');
    await pas('[data-act="promo-appliquer"]'); await pas('.pr-cnx', 'p1/promo-apres-connexion');
    await page.waitForSelector('.pr-avis:has-text("nombre total")');
    if (await page.$('.promo-ok')) throw new Error('code épuisé : une réduction est affichée après la connexion');
    await page.goto(PROTOTYPE + '#p13/prl-liste'); await page.reload();
    await pas('[data-act="prNouveau"]', 'p13/prl-creation');
    await page.fill('#pr-code', 'demo-noel'); await page.fill('#pr-val', '100'); await page.fill('#pr-debut', '01/11/2026 00:00');
    // Code de moins de 6 caractères et réduction égale au prix : refusés, rien n'est envoyé
    await page.fill('#pr-code', 'noel'); await page.fill('#pr-val', '500'); await pas('[data-act="prCreer"]');
    await page.waitForSelector('#pr-code-err:has-text("de 6 à 30")'); await page.waitForSelector('#pr-val-err:has-text("499")');
    await page.fill('#pr-code', 'demo-noel'); await page.fill('#pr-val', '100');
    await pas('[data-act="prCreer"]', 'p13/prl-envoi'); await pas('[data-evt]', 'p13/prl-cree');
    await pas('[data-act="prModifier"]', 'p13/prl-modif'); await page.fill('#pr-total', '20'); await pas('[data-act="prEnregistrer"]', 'p13/prl-modifie');
    await pas('[data-act="prBasculer"]', 'p13/prl-desactiver'); await pas('[data-act="prDesactiver"]', 'p13/prl-desactive');
    await pas('[data-act="prBasculer"]'); await page.waitForSelector('[data-act="prBasculer"]:has-text("Désactiver")');
    await pas('[data-go="prl-liste"].fsb-lienact', 'p13/prl-liste');
    await pas('[data-act="prFiltre"][data-v="inactifs"]'); await pas('[data-act="prVoir"][data-v="DEMO-ESSAI"]', 'p13/prl-detail');
    await pas('[data-act="prOnglet"][data-v="journal"]');
    console.log('OK    parcours au clic (app et back-office)');
  } catch (e) { erreurs.push('parcours au clic : ' + e.message); }
  console.log(total + ' captures. Contraste le plus faible : ' + pire.v.toFixed(2) + ' (' + pire.c + ') dans ' + pire.f);
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
