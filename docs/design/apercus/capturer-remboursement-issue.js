// Captures et contrôles du prototype : issue d'un remboursement « à vérifier » (parcours 17, L1-PAY-03, proposition 80).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-remboursement-issue.js [dossier de sortie]
//
// Back-office à 1280 × 800 ; quelques écrans au zoom 200 % (640 × 400, menu et bandeau du haut masqués). Contrôles : débordements,
// zones tactiles d'au moins 48 px, contraste d'au moins 4,5 : 1 de chaque texte, police Outfit chargée, logo, erreurs de console.
// Puis joue le parcours au clic et ouvre toutes les étapes de tous les parcours. Données fictives. Code de retour 1 en cas d'échec.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = path.resolve(process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-29-backoffice-remboursement-issue'));

/* [fichier, étape, options] */
const ETATS = [
  ['01-bandeau-support', 'ri-alerte'],
  ['02-bandeau-deux-remboursements', 'ri-alerte-deux'],
  ['03-bandeau-non-lu', 'ri-alerte-erreur'],
  ['04-a-verifier-renvois-en-cours', 'ri-renvois'],
  ['05-a-verifier-a-noter', 'ri-course'],
  ['06-a-verifier-administrateur', 'ri-admin'],
  ['07-saisie-vide', 'ri-saisie'],
  ['08-saisie-incomplete', 'ri-saisie-erreurs'],
  ['09-saisie-remboursee', 'ri-saisie-oui'],
  ['10-saisie-non-remboursee', 'ri-saisie-non'],
  ['11-confirmation-remboursee', 'ri-confirme'],
  ['12-confirmation-non-remboursee', 'ri-confirme-non'],
  ['13-envoi', 'ri-envoi'],
  ['14-note-effectue', 'ri-effectue'],
  ['15-note-effectue-detail', 'ri-effectue', { defile: 'ri-hist' }],
  ['16-note-echec', 'ri-echec'],
  ['17-note-echec-detail', 'ri-echec', { defile: 'ri-hist' }],
  ['18-refus-409', 'ri-r-plus'],
  ['19-course-relue-apres-refus', 'ri-relue'],
  ['20-refus-422-reference', 'ri-r-reference'],
  ['21-refus-400-texte', 'ri-r-texte'],
  ['22-refus-404', 'ri-r-404'],
  ['23-reponse-non-recue', 'ri-r-perdue'],
  ['24-erreur-serveur', 'ri-r-500'],
  ['25-acces-refuse', 'ri-r-403'],
  ['26-reseau-coupe', 'ri-saisie', { horsLigne: true, defile: 'bas' }],
  ['30-zoom-200-bandeau', 'ri-alerte', { zoom: true, page: true }],
  ['31-zoom-200-a-noter', 'ri-course', { zoom: true }],
  ['32-zoom-200-saisie', 'ri-saisie-erreurs', { zoom: true, defile: 'ri-ref-bloc' }],
  ['33-zoom-200-saisie-bas', 'ri-saisie-erreurs', { zoom: true, defile: 'bas' }],
  ['34-zoom-200-confirmation', 'ri-confirme-non', { zoom: true }],
  ['35-zoom-200-confirmation-bas', 'ri-confirme-non', { zoom: true, defile: 'bas' }],
];

function controles() {
  const racine = document.querySelector('.appareil');
  const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
  const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
  const res = { contrasteMin: 99, petites: [], debordements: [] };
  const zone = racine.querySelector('.fsb-volet') || racine.querySelector('.fsb-contenu');
  [zone, ...zone.querySelectorAll('*')].forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || el.closest('svg, .fsb-cache, :disabled')) return;
    if ([...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) {
      const a = lum(rgba(getComputedStyle(el).color).slice(0, 3)), b = lum(fond(el));
      res.contrasteMin = Math.min(res.contrasteMin, Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 100) / 100);
    }
    if (el.matches('button, input, textarea') && (r.width < 47.5 || r.height < 47.5)) res.petites.push((el.textContent.trim() || el.id).slice(0, 30));
    if (el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1 && !/auto|scroll/.test(getComputedStyle(el).overflowX) && !el.matches('input, textarea')) res.debordements.push(String(el.className || el.tagName));
  });
  res.police = document.fonts.check('16px Outfit') && [...document.fonts].some((f) => f.family.replace(/'|"/g, '') === 'Outfit' && f.status === 'loaded');
  const logo = racine.querySelector('img[alt="FIDJU"]');
  res.logo = !!logo && logo.complete && logo.naturalWidth > 0;
  return res;
}

(async () => {
  fs.mkdirSync(SORTIE, { recursive: true });
  const nav = await chromium.launch();
  const bilan = [];
  let echecs = 0;
  const ouvrir = async (hash, facteur, erreurs) => {
    const page = await nav.newPage({ viewport: { width: 1700, height: 1100 }, deviceScaleFactor: facteur });
    page.on('console', (m) => { if (['error', 'warning'].includes(m.type())) erreurs.push(m.text()); });
    page.on('pageerror', (x) => erreurs.push(x.message));
    await page.goto(PROTOTYPE + '#' + hash);
    await page.addStyleTag({ content: `@font-face{font-family:'Outfit';src:url('${POLICE}') format('woff2');font-weight:100 900}` });
    return page;
  };
  for (const [f, etape, o = {}] of ETATS) {
    const taille = o.zoom ? { width: 640, height: 400 } : { width: 1280, height: 800 };
    const erreurs = [];
    const page = await ouvrir('p17/' + etape, o.zoom ? 4 : 2, erreurs);
    if (o.horsLigne) await page.click('[data-net]');
    await page.setViewportSize(taille);
    await page.evaluate((t) => {
      const a = document.querySelector('.appareil');
      a.style.cssText = `width:${t.width}px;height:${t.height}px;border-radius:0;box-shadow:none;position:fixed;left:0;top:0`;
      document.body.style.margin = '0';
      document.body.replaceChildren(a);
      a.lang = 'fr';
    }, taille);
    /* Zoom 200 % : le menu et le bandeau du haut sont masqués, le volet (460 px) ou la page prend la largeur */
    if (o.zoom) await page.addStyleTag({ content: '.fsb-side,.fsb-top{display:none!important} .fsb{display:block!important;height:400px!important} .fsb-volet{width:460px}' + (o.page ? ' .fsb-contenu{height:400px;overflow:auto}' : '') });
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(300);
    await page.evaluate((voulu) => {
      const z = document.querySelector('.fsb-vcorps');
      const id = voulu || (z && z.getAttribute('data-ri-defile'));
      if (!z || !id) return;
      const c = id === 'ri-ref-bloc' ? document.getElementById('ri-ref').closest('.fsb-champ') : document.getElementById(id);
      window.RI_DEFILER(z, c);
    }, o.defile);
    if (o.page) await page.evaluate(() => document.querySelector('.ri-alerte').scrollIntoView({ block: 'start' }));
    const r = await page.evaluate(controles);
    const nom = `${f}-${taille.width}x${taille.height}.png`;
    await page.screenshot({ path: path.join(SORTIE, nom), animations: 'disabled' });
    /* Logo non exigé au zoom 200 % (menu masqué) */
    const ok = !erreurs.length && !r.petites.length && !r.debordements.length && r.contrasteMin >= 4.5 && r.police && (o.zoom || r.logo);
    if (!ok) echecs++;
    bilan.push({ fichier: nom, etape: 'p17/' + etape, ...r, erreursConsole: erreurs, ok });
    console.log(ok ? 'OK' : 'KO', f, JSON.stringify(r), erreurs.length ? erreurs : '');
    await page.close();
  }

  /* Parcours au clic, puis toutes les étapes de tous les parcours */
  const erreurs = [];
  const page = await ouvrir('p17/ri-alerte', 1, erreurs);
  const attend = (h) => page.waitForFunction((x) => location.hash === '#' + x, h, { timeout: 3000 });
  const app = (s) => page.click('.appareil ' + s);
  const texte = () => page.locator('.appareil').innerText();
  const nb = (s) => page.locator('.appareil ' + s).count();
  const depart = async (etape) => {
    await page.evaluate(() => { location.hash = '#accueil'; }); await page.waitForSelector('.appareil', { state: 'detached' });
    await page.evaluate((h) => { location.hash = h; }, '#p17/' + etape); await attend('p17/' + etape);
  };
  try {
    /* Wave a remboursé */
    await app('.ri-alerte [data-go="ri-course"]'); await attend('p17/ri-course');
    await app('[data-act="riOuvrir"]'); await attend('p17/ri-saisie');
    await app('[data-act="riVerifier"]'); if ((await nb('.fsb-fe')) !== 2) erreurs.push('saisie vide : deux erreurs attendues (issue, vérification)');
    await app('[data-act="riIssue"][data-v="SUCCEEDED"]');
    await page.fill('#ri-com', 'Vérification saisie pendant le contrôle');
    await app('[data-act="riVerifier"]'); if (!(await texte()).includes('Saisissez la référence')) erreurs.push('référence non exigée');
    await page.fill('#ri-ref', 'TEST-WAVE-R-CONTROLE');
    await app('[data-act="riVerifier"]'); await attend('p17/ri-confirme');
    /* « Modifier » puis retour du navigateur : la saisie est conservée */
    const conservee = async (moyen) => {
      await attend('p17/ri-saisie');
      if (await page.locator('.appareil [data-v="SUCCEEDED"][aria-checked="true"]').count() !== 1) erreurs.push(moyen + ' : issue effacée');
      if (await page.inputValue('#ri-ref') !== 'TEST-WAVE-R-CONTROLE') erreurs.push(moyen + ' : référence effacée');
      if (await page.inputValue('#ri-com') !== 'Vérification saisie pendant le contrôle') erreurs.push(moyen + ' : vérification effacée');
      await app('[data-act="riVerifier"]'); await attend('p17/ri-confirme');
    };
    await app('[data-go="ri-saisie"]'); await conservee('Modifier');
    await page.goBack(); await conservee('retour du navigateur');
    await app('[data-act="riEnvoyer"]'); await attend('p17/ri-envoi');
    await page.click('button[data-evt]'); await attend('p17/ri-note');
    let x = await texte();
    for (const s of ['TEST-WAVE-R-CONTROLE', 'Vérification saisie pendant le contrôle', 'Effectué', 'Issue notée par']) if (!x.includes(s)) erreurs.push('effectué : absent : ' + s);
    if (await nb('[data-act="riOuvrir"]')) erreurs.push('seconde saisie proposée');
    if (await nb('.ri-alerte')) erreurs.push('alerte encore affichée après la saisie');
    await page.click('[data-go="fin"]'); await attend('p17/fin');
    /* Wave n'a pas remboursé */
    await depart('ri-course');
    await app('[data-act="riOuvrir"]'); await attend('p17/ri-saisie');
    await app('[data-act="riIssue"][data-v="FAILED"]');
    if (await page.locator('#ri-ref').count()) erreurs.push('référence demandée pour un échec');
    await page.fill('#ri-com', 'Vérification de l’échec');
    await app('[data-act="riVerifier"]'); await attend('p17/ri-confirme');
    await app('[data-act="riEnvoyer"]'); await attend('p17/ri-envoi');
    await page.click('button[data-evt]'); await attend('p17/ri-note');
    x = await texte();
    for (const s of ['Vérification de l’échec', 'Échec', '[à fixer]', 'Nouvelle tentative']) if (!x.includes(s)) erreurs.push('échec : absent : ' + s);
    /* Saisie quittée depuis la confirmation : une nouvelle saisie repart vide */
    await depart('ri-confirme');
    await app('.fsb-vtete [data-go="ri-course"]'); await attend('p17/ri-course');
    await app('[data-act="riOuvrir"]'); await attend('p17/ri-saisie');
    if (await nb('[role="radio"][aria-checked="true"]') || await page.inputValue('#ri-com') !== '') erreurs.push('nouvelle saisie non vide');
    /* 409 puis relecture */
    await depart('ri-r-plus');
    await app('[data-act="riRelireCourse"]'); await attend('p17/ri-relue');
    if ((await texte()).includes('Issue notée par')) erreurs.push('réponse de Wave présentée comme notée par le support');
    /* Rôles et renvois : aucune saisie */
    for (const e of ['ri-admin', 'ri-renvois']) { await depart(e); if (await nb('[data-act="riOuvrir"]')) erreurs.push(e + ' : saisie proposée'); }
    await depart('ri-admin'); if (await nb('.ri-alerte')) erreurs.push('alerte montrée à l’administrateur');
    let n = 0;
    for (const [p, e] of await page.evaluate(() => window.PARCOURS.flatMap((q) => Object.keys(q.etapes).map((k) => [q.id, k])))) {
      await page.evaluate(() => { location.hash = '#accueil'; }); await page.waitForSelector('.appareil', { state: 'detached' });
      await page.evaluate((h) => { location.hash = h; }, `#${p}/${e}`); await attend(`${p}/${e}`); await page.waitForSelector('.appareil'); n++;
    }
    console.log(`parcours au clic et ${n} étapes ouvertes, console ${erreurs.length}`);
  } catch (e) { erreurs.push(String(e)); }
  if (erreurs.length) { echecs++; console.log('KO parcours', erreurs); }
  fs.writeFileSync(path.join(SORTIE, 'controles.json'), JSON.stringify(bilan, null, 2) + '\n');
  await nav.close();
  console.log('contraste minimal : ' + Math.min(...bilan.map((b) => b.contrasteMin)) + ', échecs : ' + echecs);
  process.exit(echecs ? 1 : 0);
})();
