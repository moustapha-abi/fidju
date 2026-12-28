// Captures et contrôles du prototype : alerte de sécurité gardée sur le téléphone, dans le bandeau des alertes de sécurité
// (parcours 6) et mise en avant dans le panneau du gestionnaire de flotte (parcours 9). Issue #783, proposition 69.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-alerte-gardee.js [dossier de sortie]
//
// Enregistre l'écran seul à 1280 × 800 (facteur d'échelle 2), puis quelques états au zoom 200 % (fenêtre de 640 × 400 px CSS,
// facteur 4 ; le menu est masqué et la colonne de droite passe sous la carte par le script : la page entière à cette
// largeur n'est pas maquettée). Contrôles : débordements, zones tactiles d'au moins 48 px, contraste d'au moins 4,5 : 1 de chaque texte
// du bandeau et du panneau, lignes à accuser jamais dans une zone qui défile, ni position ni course ni passager sur la ligne
// gardée, erreurs de console. Puis joue les parcours au clic. Données toutes fictives. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = path.resolve(process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-27-backoffice-alerte-securite-gardee'));

/* [fichier, parcours/étape, options] */
const pec = '.sg-btn[data-v="g1"]';
const ETATS = [
  ['01-en-cours-a-prendre-en-charge', 'p6/bo-gardee'],
  ['02-volet-prendre-en-charge', 'p6/bo-gardee', { clics: [pec] }],
  ['03-prise-en-charge', 'p6/bo-gardee', { clics: [pec, '[data-act="saEnvoyer"]'] }],
  ['04-alerte-arrivee-ligne-fermee', 'p6/bo-gardee-recue'],
  ['05-supprimee-sur-le-telephone', 'p6/bo-gardee-expiree'],
  ['06-volet-accuser-perdue', 'p6/bo-gardee-expiree', { clics: ['.sg-btn'] }],
  ['07-renvoi-refuse-ou-plus-gardee', 'p6/bo-gardee-refusee'],
  ['08-plusieurs-en-attente-meme-chauffeur', 'p6/bo-gardee-plusieurs'],
  ['09-avec-alertes-recues', 'p6/bo-gardee-melange'],
  ['10-au-dela-de-trois-lignes', 'p6/bo-gardee-six', { deborde: true }],
  ['11-heure-et-vehicule-inconnus', 'p6/bo-gardee-inconnue'],
  ['12-echeance-depassee', 'p6/bo-gardee-depassee'],
  ['13-role-support-sans-accuse', 'p6/bo-gardee-support'],
  ['14-role-gestionnaire', 'p6/bo-gardee-gestionnaire'],
  ['15-gestionnaire-alerte-mise-en-avant', 'p9/ag-securite'],
  ['16-gestionnaire-carte-entiere', 'p9/ag-securite', { bas: true }],
  ['17-gestionnaire-alerte-supprimee', 'p9/ag-securite-supprimee', { bas: true }],
  ['18-zoom-200-bandeau', 'p6/bo-gardee', { zoom: true }],
  ['19-zoom-200-perdues', 'p6/bo-gardee-plusieurs', { zoom: true }],
  ['20-zoom-200-panneau', 'p9/ag-securite', { zoom: true, bas: true }],
  ['21-gestionnaire-volet-du-bandeau', 'p9/ag-securite', { clics: [pec] }],
  ['22-gestionnaire-carte-prise-en-charge', 'p9/ag-securite', { clics: [pec, '[data-act="saEnvoyer"]', '.ag-action', '.fsb-volet .fsb-b-p'], bas: true }],
  ['23-gestionnaire-carte-accusee', 'p9/ag-securite-supprimee', { clics: ['.ag-action', '.fsb-volet .fsb-b-p'], bas: true }],
];

function controles() {
  const racine = document.querySelector('.appareil');
  const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
  const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
  const res = { contrasteMin: 99, petites: [], debordements: [], defilantesACacher: 0, interdits: [] };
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
  res.defilantesACacher = racine.querySelectorAll('.bornee .sg-ouverte, .bornee .aaccuser').length;
  racine.querySelectorAll('.sa-carte.sg').forEach((l) => { if (/Voir|passager|C-DEMO|Position|FCFA/i.test(l.textContent)) res.interdits.push(l.textContent.slice(0, 60)); });
  const carte = racine.querySelector('.sa-rangee .bo-carte'), main = racine.querySelector('.bo-main');
  if (carte && main) res.carteVisible = Math.round(Math.min(carte.getBoundingClientRect().bottom, main.getBoundingClientRect().bottom) - carte.getBoundingClientRect().top);
  if (carte) res.carte = Math.round(carte.getBoundingClientRect().height);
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
  for (const [f, hash, o = {}] of ETATS) {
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
    await page.screenshot({ path: path.join(SORTIE, `${f}-1280x800.png`), animations: 'disabled' });
    const ok = !erreurs.length && !r.petites.length && !r.debordements.length && !r.interdits.length && !r.defilantesACacher && r.contrasteMin >= 4.5;
    if (!ok) echecs++;
    bilan.push({ fichier: `${f}-1280x800.png`, etape: hash, zoom: o.zoom ? '200 %' : '100 %', ...r, erreursConsole: erreurs, ok });
    console.log(ok ? 'OK' : 'KO', f, JSON.stringify(r), erreurs.length ? erreurs : '');
    await page.close();
  }
  /* Parcours au clic, puis toutes les étapes des parcours 6 et 9 */
  const erreurs = [];
  const page = await ouvrir('p6/bo-gardee', { width: 1700, height: 1100 }, 1, erreurs);
  const attend = (h) => page.waitForFunction((x) => location.hash === '#' + x, h, { timeout: 3000 });
  try {
    await page.click('.appareil ' + pec);
    await page.click('[data-act="saEnvoyer"]');
    await page.waitForSelector('.sg-pec');
    await page.click('button[data-evt]'); await attend('p6/bo-gardee-recue');
    await page.click('.appareil [data-act="saAccuser"][data-v="a1"]');
    await page.click('[data-act="saEnvoyer"]'); await attend('p6/bo-alerte-ack');
    await page.evaluate(() => { location.hash = '#p6/bo-gardee-plusieurs'; }); await attend('p6/bo-gardee-plusieurs');
    for (const id of ['g2', 'g3']) { await page.click(`.sg-btn[data-v="${id}"]`); await page.click('[data-act="saEnvoyer"]'); }
    if (await page.locator('.appareil .sa').count()) erreurs.push('le bandeau reste après le dernier accusé');
    /* Parcours 9 : le volet s'ouvre depuis le bandeau et depuis la carte, chacun confirme son état sans toucher à l'autre */
    const exige = async (ok, quoi) => { if (!(await ok)) erreurs.push('parcours 9 : ' + quoi); };
    const compte = (s) => page.locator('.appareil ' + s).count();
    const texte = (s) => page.locator('.appareil ' + s).innerText();
    const aller = async (h) => { await page.evaluate(() => { location.hash = '#accueil'; }); await page.waitForSelector('.appareil', { state: 'detached' }); await page.evaluate((x) => { location.hash = x; }, '#' + h); await attend(h); await page.waitForSelector('.appareil'); };
    for (const [depart, fin, ligne, carteAvant, carteApres] of [
      ['p9/ag-securite', 'p9/ag-securite-prise', 'g1', 'À traiter', 'Prise en charge à 10:26'],
      ['p9/ag-securite-supprimee', 'p9/ag-securite-accusee', 'g2', 'Réception à accuser', 'Réception accusée à 10:27']]) {
      for (const bandeauDabord of [true, false]) {
        await aller(depart);
        const geste = async () => {
          const panneau = await texte('.ag-panneau');
          await page.click(`.appareil .sg-btn[data-v="${ligne}"]`);
          await exige((async () => (await compte('.bo-tiroir[role="dialog"]')) === 1)(), depart + ' : le volet du bandeau ne s\'ouvre pas');
          await page.click('.appareil [data-act="saEnvoyer"]');
          await exige((async () => (await texte('.ag-panneau')) === panneau)(), depart + ' : l\'accusé du bandeau change le panneau');
        };
        const confirme = async () => {
          const avant = (await compte('.sa')) ? await texte('.sa') : '';
          await exige((async () => (await texte('.ag-carte')).includes(carteAvant))(), depart + ' : carte sans « ' + carteAvant + ' »');
          await page.click('.appareil .ag-action'); await page.click('.appareil .fsb-volet .fsb-b-p'); await attend(fin);
          await exige((async () => (await texte('.ag-carte')).includes(carteApres) && !(await compte('.ag-action')))(), fin + ' : carte non confirmée');
          await exige((async () => ((await compte('.sa')) ? await texte('.sa') : '') === avant)(), fin + ' : l\'accusé du panneau change le bandeau');
        };
        for (const g of bandeauDabord ? [geste, confirme] : [confirme, geste]) await g();
        await exige((async () => ligne === 'g1' ? (await texte('.sg-pec')).includes('10:26') : !(await compte('.sa')))(), fin + ' : état du bandeau après les deux gestes');
      }
    }
    let n = 0;
    for (const p of ['p6', 'p9']) {
      for (const e of await page.evaluate((x) => Object.keys(window.PARCOURS.find((q) => q.id === x).etapes), p)) {
        await page.evaluate((h) => { location.hash = h; }, `#${p}/${e}`); await attend(`${p}/${e}`); await page.waitForSelector('.appareil'); n++;
      }
    }
    console.log(`parcours au clic et ${n} étapes ouvertes, console ${erreurs.length}`);
  } catch (e) { erreurs.push(String(e)); }
  if (erreurs.length) { echecs++; console.log('KO parcours', erreurs); }
  fs.writeFileSync(path.join(SORTIE, 'controles.json'), JSON.stringify(bilan, null, 2) + '\n');
  await nav.close();
  console.log('contraste minimal : ' + Math.min(...bilan.map((b) => b.contrasteMin)));
  process.exit(echecs ? 1 : 0);
})();
