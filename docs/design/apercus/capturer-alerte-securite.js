// Captures et contrôles du prototype : bandeau compact des alertes de sécurité au back-office (parcours 6, issue #771).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-alerte-securite.js <dossier de sortie>
//
// Ouvre docs/design/prototype/index.html (file://), rejoue l'étape « Alerte reçue au back-office » et ses cas,
// enregistre l'écran seul à 1280 × 800 et 1440 × 900 (facteur d'échelle 2) et contrôle pour chaque état : carte et
// boutons de zoom visibles sans défiler (carte entière, repère de l'alerte compris, tant qu'aucune alerte n'est dépliée ni trop d'alertes à accuser), alertes à accuser jamais cachées, débordements, zones tactiles d'au moins 48 px et contraste AA dans le
// bandeau, erreurs de console. La police Outfit du site est chargée pour la capture. Données toutes fictives.
// Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');

const cas = (nom) => ({ variante: nom });
const ETATS = [
  { f: '01-une-alerte-a-accuser-1280x800', gestes: [] },
  { f: '02-une-a-accuser-une-accusee-1280x800', gestes: [cas('Une à accuser, une accusée')] },
  { f: '03-trois-alertes-1280x800', gestes: [cas('Trois alertes, dont une sans position')] },
  { f: '04-quatre-alertes-accusees-defilantes-1280x800', gestes: [cas('Quatre alertes')] },
  { f: '05-alerte-depliee-1280x800', gestes: [{ clic: '[data-act="saDetail"][data-v="a1"]' }], depliee: true },
  { f: '06-accusee-depliee-avec-commentaire-1280x800', gestes: [cas('Une à accuser, une accusée'), { clic: '[data-act="saDetail"][data-v="a2"]' }], depliee: true },
  { f: '07-trois-alertes-depliee-sms-1280x800', gestes: [cas('Trois alertes, dont une sans position'), { clic: '[data-act="saDetail"][data-v="a3"]' }], depliee: true },
  { f: '08-voir-sur-la-carte-1280x800', gestes: [cas('Une à accuser, une accusée'), { clic: '[data-act="saLocaliser"][data-v="a2"]' }] },
  { f: '09-volet-accuse-reception-1280x800', gestes: [{ clic: '[data-act="saAccuser"][data-v="a1"]' }], volet: true },
  { f: '10-reception-accusee-1280x800', gestes: [{ clic: '[data-act="saAccuser"][data-v="a1"]' }, { clic: '[data-act="saEnvoyer"]' }] },
  { f: '11-une-alerte-a-accuser-1440x900', gestes: [], grand: true },
  { f: '12-trois-alertes-1440x900', gestes: [cas('Trois alertes, dont une sans position')], grand: true },
  { f: '13-cinq-alertes-dont-trois-accusees-1280x800', gestes: [cas('Cinq alertes')] },
  { f: '14-cinq-alertes-accusees-defilees-1280x800', gestes: [cas('Cinq alertes')], defiler: true },
  /* Plus d'alertes à accuser que la fenêtre n'en loge au-dessus de la carte : la carte passe en partie sous le pli */
  { f: '15-six-alertes-cinq-a-accuser-1280x800', gestes: [cas('Six alertes')], deborde: true },
];

(async () => {
  const sortie = path.resolve(process.argv[2] || 'captures-alerte');
  fs.mkdirSync(sortie, { recursive: true });
  const nav = await chromium.launch();
  let echecs = 0;
  for (const e of ETATS) {
    const taille = e.grand ? { width: 1440, height: 900 } : { width: 1280, height: 800 };
    const page = await nav.newPage({ viewport: { width: 1700, height: 1100 }, deviceScaleFactor: 2 });
    const erreurs = [];
    page.on('console', (m) => { if (['error', 'warning'].includes(m.type())) erreurs.push(m.text()); });
    page.on('pageerror', (x) => erreurs.push(x.message));
    await page.goto(PROTOTYPE + '#p6/bo-alerte');
    await page.addStyleTag({ content: `@font-face{font-family:'Outfit';src:url('${POLICE}') format('woff2');font-weight:100 900}` });
    for (const g of e.gestes) {
      if (g.variante) await page.locator('button.var', { hasText: g.variante }).click();
      else await page.locator('.appareil ' + g.clic).click();
    }
    /* L'écran seul, à sa taille réelle */
    await page.setViewportSize(taille);
    await page.evaluate((t) => {
      const a = document.querySelector('.appareil');
      a.style.cssText = `width:${t.width}px;height:${t.height}px;border-radius:0;box-shadow:none;position:fixed;left:0;top:0`;
      document.body.style.margin = '0';
      document.body.replaceChildren(a);
      a.lang = 'fr';
    }, taille);
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(250);
    if (e.defiler) await page.evaluate(() => { const l = document.querySelector('.sa-liste.bornee'); l.scrollTop = l.scrollHeight; });
    const r = await page.evaluate(() => {
      const boite = (s) => document.querySelector(s).getBoundingClientRect();
      const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
      const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
      const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
      const contrastes = [], petites = [], coupes = [];
      document.querySelectorAll('.sa, .sa *').forEach((el) => {
        if (!el.offsetParent && el.tagName !== 'UL') return;
        if ([...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) {
          const a = lum(rgba(getComputedStyle(el).color).slice(0, 3)), b = lum(fond(el));
          contrastes.push((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05));
        }
        if (el.tagName === 'BUTTON') { const b = el.getBoundingClientRect(); if (b.width < 48 || b.height < 48) petites.push(el.textContent); }
        if (el.scrollWidth > el.clientWidth + 1 && el.clientWidth > 0) coupes.push(el.className || el.tagName);
      });
      const main = boite('.bo-main'), mq = [...document.querySelectorAll('.sa-rangee .carte text')].find((t) => t.textContent === 'Alerte de sécurité'), m = mq && mq.getBoundingClientRect(), carte = boite('.sa-rangee .bo-carte'), zoom = boite('.sa-zoom'), bornee = document.querySelector('.sa-liste.bornee');
      /* Une alerte à accuser n'est jamais dans une zone qui défile et reste entière dans la fenêtre */
      const cachees = [...document.querySelectorAll('.sa-carte.aaccuser')].filter((x) => { const b = x.getBoundingClientRect(); return x.closest('.bornee') || b.top < main.top || b.bottom > main.bottom; }).length;
      /* Le nom d'un passager ne sort jamais du bandeau */
      const hors = document.querySelector('.appareil').cloneNode(true);
      hors.querySelectorAll('.sa').forEach((n) => n.remove());
      const passagerHorsBandeau = /(Awa|Binta|Moussa|Ndèye|Coumba|Sény|Yaya|Astou) DÉMO/.test(hors.textContent);
      return {
        passagerHorsBandeau,
        marqueurVisible: !!m && m.top >= carte.top && m.bottom <= carte.bottom,
        hauteurBandeau: Math.round(boite('.sa').height), hautCarte: Math.round(carte.top), carte: Math.round(carte.height),
        carteVisible: Math.round(Math.min(carte.bottom, main.bottom) - carte.top), zoomVisible: zoom.bottom <= main.bottom && zoom.top >= main.top,
        contrasteMin: Math.round(Math.min(...contrastes) * 100) / 100, petites, coupes, cachees, accuseesDefilent: !!bornee && bornee.scrollHeight > bornee.clientHeight,
      };
    });
    const marqueur = r.marqueurVisible;
    await page.screenshot({ path: path.join(sortie, e.f + '.png') });
    const ko = erreurs.length || r.petites.length || r.coupes.length || r.passagerHorsBandeau || r.contrasteMin < 4.5 || r.cachees || (!e.deborde && (!r.zoomVisible || !marqueur || (!e.depliee && r.carteVisible < r.carte)));
    if (ko) echecs++;
    console.log(e.f, JSON.stringify(r), erreurs.length ? erreurs : '', ko ? 'ECHEC' : 'ok');
    await page.close();
  }
  await nav.close();
  process.exit(echecs ? 1 : 0);
})();
