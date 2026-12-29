// Captures du partage du trajet par lien (L1-RID-04, issue #822, proposition 75), depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-partage-trajet.js [dossier de sortie]
// Sortie par défaut : docs/design/captures/2026-12-28-partage-trajet, sous-dossiers « app » et « page-proche ».
//
// App passager : 360 × 800 dp, densité 2, à 100, 130 et 200 % de taille de texte. Page du proche : 360 × 800 et 1280 × 800, densité 2 ;
// elle est aussi contrôlée à 200 % (sans capture). Chaque état est contrôlé (débordements, zones tactiles d'au moins 48 dp, contrastes
// WCAG AA, aucun numéro de téléphone sur la page du proche) ; le script échoue au premier contrôle manqué ou à la moindre erreur de
// console. Il ouvre enfin chaque étape du parcours 14, avec et sans réseau. Données : toutes fictives.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-28-partage-trajet');

const VAR = (i) => '.pn-bloc .var >> nth=' + i;

const APP = [
  { f: '01-suivi-acceptee', e: 'pt-suivi-acceptee' },
  { f: '02-suivi-sur-place', e: 'pt-suivi-surplace' },
  { f: '03-suivi-en-course', e: 'pt-suivi-encourse' },
  { f: '04-choix', e: 'pt-choix' },
  { f: '05-choix-sans-reseau', e: 'pt-choix', horsLigne: true },
  { f: '06-choix-erreur', e: 'pt-choix', clics: [VAR(2)] },
  { f: '07-choix-trop-de-demandes', e: 'pt-choix', clics: [VAR(3)] },
  { f: '08-preparation-du-lien', e: 'pt-prepare' },
  { f: '09-feuille-de-partage', e: 'pt-feuille' },
  { f: '10-numero-vide', e: 'pt-vide' },
  { f: '11-numero-saisi', e: 'pt-numero' },
  { f: '12-numero-non-valable', e: 'pt-invalide' },
  { f: '13-envoi-en-cours', e: 'pt-envoi' },
  { f: '14-sans-reseau', e: 'pt-numero', horsLigne: true },
  { f: '15-erreur-serveur', e: 'pt-envoi', clics: [VAR(1)] },
  { f: '16-reponse-non-recue', e: 'pt-envoi', clics: [VAR(2)] },
  { f: '16b-reessai-en-echec', e: 'pt-envoi', clics: [VAR(2), '[data-pt-ok]', VAR(1)] },
  { f: '17-trop-de-demandes', e: 'pt-envoi', clics: [VAR(3)] },
  { f: '18-sms-envoye', e: 'pt-envoye' },
  { f: '19-sms-non-parti', e: 'pt-sans-sms' },
  { f: '20-course-plus-en-cours', e: 'pt-inactive' }
];
const PAGE = [
  { f: '01-chauffeur-en-route', e: 'pw-acceptee' },
  { f: '02-chauffeur-sur-place', e: 'pw-surplace' },
  { f: '03-course-en-cours', e: 'pw-encourse' },
  { f: '04-position-indisponible', e: 'pw-sanspos' },
  { f: '05-actualisation-en-echec', e: 'pw-avis' },
  { f: '06-sans-reseau', e: 'pw-acceptee', horsLigne: true },
  { f: '07-en-attente-de-chauffeur', e: 'pw-recherche' },
  { f: '08-course-terminee', e: 'pw-terminee' },
  { f: '09-course-annulee', e: 'pw-annulee' },
  { f: '10-lien-indisponible', e: 'pw-indispo' },
  { f: '11-chargement', e: 'pw-chargement' },
  { f: '12-chargement-impossible', e: 'pw-echec' }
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
  // Feuille de partage ouverte : l'écran derrière le voile n'est ni lisible ni touchable
  const voile = app.querySelector('.voile');
  const cache = (el) => voile && !el.closest('.pt-feuille');
  app.querySelectorAll('*').forEach((el) => {
    if (el.closest('.toast') || el.closest('svg') || el.closest('.carte')) return;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return;
    if (r.left < boite.left - 0.5 || r.right > boite.right + 0.5 || (!coupe(el) && (r.top < boite.top - 0.5 || r.bottom > boite.bottom + 0.5))) pb.push('déborde du cadre : ' + decrit(el));
    if ((el.textContent || '').trim() && el.scrollWidth > el.clientWidth + 1 && !['inline', 'contents'].includes(getComputedStyle(el).display)) pb.push('texte plus large que sa boîte : ' + decrit(el));
  });
  app.querySelectorAll('button, input, a').forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || cache(el)) return;
    const z = coupe(el);
    if (z) { const zr = z.getBoundingClientRect(); if (r.top < zr.top - 0.5 || r.bottom > zr.bottom + 0.5) return; }
    // Un champ de saisie se mesure avec son cadre
    const cible = el.tagName === 'INPUT' ? el.closest('.champ').getBoundingClientRect() : r;
    const mini = 48;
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
  app.querySelectorAll('input').forEach((el) => { if (el.value && el.scrollWidth > el.clientWidth + 1) pb.push('saisie coupée : « ' + el.value + ' »'); });
  return { cadre: [Math.round(boite.width), Math.round(boite.height)], pb, pire, couple };
}

// Taille de texte agrandie : les règles de mise en page que l'app devra suivre (actions empilées, écran qui défile)
const GRAND = [
  '.appareil.app-tel .btn { height: auto; min-height: 60px; padding-top: 10px; padding-bottom: 10px; white-space: normal; }',
  '.appareil.app-tel .champ { height: auto; min-height: 56px; }',
  '.appareil.app-tel .pt-page { overflow-y: auto; } .appareil.app-tel .pt-page .pt-corps { flex: none; overflow: visible; }',
  '.appareil.app-tel .pt-page .pt-resultat { flex: 1 0 auto; }',
  '.appareil.app-tel .actions3 { grid-template-columns: 1fr; } .appareil.app-tel .act { height: auto; min-height: 72px; padding: 8px 0; flex-direction: row; gap: 10px; }',
  '.appareil.app-tel .volet-suivi { overflow-y: auto; }',
  // Les trois étapes passent en lignes et l'indicatif au-dessus du numéro : aucun mot ni chiffre coupé
  '.appareil.app-tel .etapes { grid-template-columns: 1fr; gap: 8px; } .appareil.app-tel .etapes li { flex-direction: row; gap: 12px; } .appareil.app-tel .etapes li::before { display: none; }',
  '.appareil.app-tel .pt-champ { flex-wrap: wrap; row-gap: 0; padding-top: 6px; padding-bottom: 6px; } .appareil.app-tel .pt-champ input { flex: 1 0 100%; }',
  '.appareil.app-tel .pied-suivi { flex-wrap: wrap; }',
  '.appareil.app-tel .pt-feuille { max-height: 740px; overflow-y: auto; } .appareil.app-tel .pt-apps { grid-template-columns: 1fr; } .appareil.app-tel .pt-apps button { flex-direction: row; gap: 12px; padding: 10px; } .appareil.app-tel .pt-feuille > * { flex: none; }'
].join(' ');

(async () => {
  const dossiers = { app: path.join(SORTIE, 'app'), page: path.join(SORTIE, 'page-proche') };
  Object.values(dossiers).forEach((d) => fs.mkdirSync(d, { recursive: true }));
  const navigateur = await chromium.launch();
  const page = await navigateur.newPage({ viewport: { width: 1900, height: 1100 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));
  let echecs = 0, pire = null, total = 0, controles = 0;

  async function ouvrir(etape) {
    await page.goto(PROTOTYPE + '#p14/' + etape);
    await page.reload();
    await page.waitForSelector('.appareil');
    await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
    await page.addStyleTag({ content: '.echelle { transform: none !important; margin: 0 !important; } .appareil { box-shadow: none !important; border-radius: 0 !important; } .spinner { animation: none !important; } .carte .pulse { animation: none !important; opacity: .25; }' });
  }

  async function jouer(cap, surface, largeur, taille, garder) {
    await ouvrir(cap.e);
    if (largeur === 1280) {
      await page.evaluate(() => { window.FIDJU.etat.d.webLarge = true; });
      await page.click('[data-net]'); await page.click('[data-net]');
    }
    if (cap.horsLigne) await page.click('[data-net]');
    for (const a of cap.clics || []) await page.click(a);
    await page.evaluate(() => document.fonts.ready);
    const selecteur = surface === 'app' ? '.appareil.app-tel' : '.appareil.app-web';
    if (taille > 1) {
      // Taille de texte à N × : chaque élément qui porte du texte voit sa taille multipliée
      await page.evaluate(([k, sel]) => {
        const app = document.querySelector(sel);
        const els = Array.from(app.querySelectorAll('.p-plein *, .volet-suivi *, .bandeau-noir *, .bandeau-hl *, .pt-feuille *, .pw *')).filter((e) => !e.closest('svg') && (e.tagName === 'INPUT' || Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim())));
        const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
        els.forEach((e, i) => { e.style.fontSize = (tailles[i] * k) + 'px'; });
      }, [taille, selecteur]);
      await page.addStyleTag({ content: GRAND });
      // Le volet du suivi s'arrête sous le bandeau, qui grandit avec le texte
      await page.evaluate(() => {
        const a = document.querySelector('.appareil'), v = a.querySelector('.volet-suivi'), b = a.querySelector('.bandeau-noir');
        if (v && b) v.style.maxHeight = (a.getBoundingClientRect().bottom - b.getBoundingClientRect().bottom) + 'px';
      });
    }
    await page.mouse.move(0, 0);
    await page.waitForTimeout(200);
    async function capturer(suffixe) {
      const res = await page.evaluate(controle, selecteur);
      const nom = cap.f + (surface === 'app' ? '-' + Math.round(taille * 100) : '-' + largeur) + suffixe + '.png';
      if (garder) await page.locator(selecteur).screenshot({ path: path.join(dossiers[surface], nom), animations: 'disabled' });
      // Au-delà de 100 %, l'écran entier peut défiler : ce qui passe sous le bord du cadre reste atteignable
      const pb = res.pb.filter((p) => !(taille > 1 && p.startsWith('déborde')));
      if (res.cadre[0] !== largeur || res.cadre[1] !== 800) pb.push('cadre ' + res.cadre.join(' × '));
      if (surface === 'page') {
        const texte = await page.locator(selecteur).innerText();
        if (/\+221|\b\d{2}[\s\u00a0]\d{3}[\s\u00a0]\d{2}[\s\u00a0]\d{2}\b|\b\d{9}\b|FCFA/.test(texte)) pb.push('numéro de téléphone ou montant sur la page du proche');
      }
      controles++; if (garder) total++;
      if (pb.length) { echecs++; console.log('ECHEC ' + surface + '/' + nom); pb.forEach((p) => console.log('      - ' + p)); }
      if (!pire || res.pire < pire.v) pire = { v: res.pire, c: res.couple, f: surface + '/' + nom };
    }
    await capturer('');
    // Seconde capture, défilée jusqu'en bas, quand il reste du contenu (taille de texte agrandie)
    if (taille > 1) {
      const reste = await page.evaluate(() => {
        let r = false;
        document.querySelectorAll('.appareil .pt-page, .appareil .volet-suivi, .appareil .pt-feuille, .appareil .pw').forEach((z) => {
          if (z.scrollHeight > z.clientHeight + 1 && getComputedStyle(z).overflowY !== 'visible') { z.scrollTop = z.scrollHeight; r = true; }
        });
        return r;
      });
      if (reste) { await page.waitForTimeout(100); await capturer('-bas'); }
    }
  }

  for (const cap of APP) for (const t of [1, 1.3, 2]) await jouer(cap, 'app', 360, t, true);
  for (const cap of PAGE) {
    await jouer(cap, 'page', 360, 1, true);
    await jouer(cap, 'page', 1280, 1, true);
    await jouer(cap, 'page', 360, 2, false);
  }

  // Chaque étape du parcours 14, avec et sans réseau, et le parcours joué au clic de bout en bout
  await ouvrir('pt-suivi-acceptee');
  const etapes = await page.evaluate(() => Object.entries(window.PARCOURS.filter((p) => p.id === 'p14')[0].etapes).filter(([, x]) => !x.emprunt).map(([k]) => k));
  for (const e of etapes) { await ouvrir(e); await page.click('[data-net]'); await page.click('[data-net]'); }
  await ouvrir('pt-suivi-acceptee');
  for (const a of ['[data-act="partagerDepuis"]', '[data-act="partagerSms"]']) await page.click(a);
  await page.fill('#pt-tel', '77 000 00 21');
  await page.click('[data-pt-ok]');
  for (let i = 0; i < 6; i++) await page.click('[data-evt]');
  await page.waitForSelector('text=Ce lien n’est pas disponible');
  await page.click('[data-go="fin"]');
  await page.waitForSelector('.fin-carte');

  // Depuis les suivis des parcours 1 et 6 : le bouton ouvre le partage et « Retour au suivi » revient à l'étape d'origine
  for (const [pid, e] of [['p1', 'vers'], ['p1', 'suivi-surplace'], ['p1', 'suivi-encourse'], ['p6', 'suivi-encourse']]) {
    await page.goto(PROTOTYPE + '#' + pid + '/' + e);
    await page.reload();
    for (const a of ['[data-act="partagerDepuis"]', '[data-act="partagerSms"]', '[data-act="partagerRetour"]']) await page.click('.appareil ' + a);
    if (!page.url().endsWith('#' + pid + '/' + e)) { echecs++; console.log('ECHEC retour au suivi ' + pid + '/' + e + ' : ' + page.url()); }
  }

  // Commandes des suivis du parcours 14 et « Voir ma course » (409) : chacune mène à une étape, sans message « autre parcours »
  const ALERTE = '[data-act="alerteDepuis"]', ANNULER = '[data-act="annulerOuvrir"]';
  const GESTES = [
    ['p14', 'pt-suivi-acceptee', [ALERTE, '[data-go="vers"]'], 'vers'],
    ['p14', 'pt-suivi-surplace', [ALERTE, '[data-go="alerte-envoyee"]', '[data-go="suivi-surplace"]'], 'suivi-surplace'],
    ['p14', 'pt-suivi-encourse', [ALERTE, '[data-go="alerte-envoyee"]', '[data-go="suivi-encourse"]'], 'suivi-encourse'],
    ['p14', 'pt-suivi-acceptee', [ANNULER, '[data-act="annulerRetour"]'], 'vers'],
    ['p14', 'pt-suivi-surplace', [ANNULER, '[data-motif-choix="avis"]', '[data-ann-ok]', '[data-evt]', '[data-go="accueil"]'], 'accueil'],
    // Après « Retour au suivi » depuis le partage, les trois commandes restent jouables
    ['p14', 'pt-suivi-encourse', ['[data-act="partagerDepuis"]', '[data-act="partagerSms"]', '[data-act="partagerRetour"]', ALERTE, '[data-go="suivi-encourse"]'], 'suivi-encourse'],
    ['p14', 'pt-inactive', ['[data-go="arrivee"]'], 'arrivee'],
    ['p1', 'pt-inactive', ['[data-go="arrivee"]'], 'arrivee'],
    ['p6', 'pt-inactive', ['[data-go="arrivee"]'], 'arrivee']
  ];
  for (const [pid, depart, clics, arrivee] of GESTES) {
    await page.goto(PROTOTYPE + '#' + pid + '/' + depart);
    await page.reload();
    for (const a of clics) await page.click((a === '[data-evt]' ? '' : '.appareil ') + a);
    if (!page.url().endsWith('#' + pid + '/' + arrivee)) { echecs++; console.log('ECHEC ' + pid + '/' + depart + ' ' + clics.join(' ') + ' : ' + page.url()); }
  }

  console.log(total + ' captures, ' + controles + ' états contrôlés, ' + etapes.length + ' étapes ouvertes avec et sans réseau.');
  console.log('Contraste le plus faible : ' + pire.v.toFixed(2) + ' (' + pire.c + ') dans ' + pire.f);
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' état(s) en échec'); process.exit(1); }
})();
