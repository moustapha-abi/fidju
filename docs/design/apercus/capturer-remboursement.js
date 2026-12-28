// Captures et contrôles du prototype : remboursement d'une course (parcours 12, L1-PAY-03, issue #813, proposition 73).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-remboursement.js [dossier de sortie]
//
// Enregistre l'écran seul : back-office à 1280 × 800, app passager à 360 × 800 en densité 2 ; quelques écrans aussi au
// zoom 200 % (back-office) et à 130 % de texte (app). Contrôles : débordements, zones tactiles d'au moins 48 px, contraste
// d'au moins 4,5 : 1 de chaque texte, police Outfit chargée, logo présent, erreurs de console. Puis joue le parcours au clic
// et ouvre toutes les étapes de tous les parcours. Données toutes fictives. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = path.resolve(process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-28-backoffice-remboursement-course'));

const BO = { width: 1280, height: 800 };
const TEL = { width: 360, height: 800 };
/* [fichier, étape, options] */
const ETATS = [
  ['01-detail-course-payee', 'rb-course'],
  ['02-saisie', 'rb-form'],
  ['03-saisie-incomplete', 'rb-form-erreurs'],
  ['04-saisie-notee-a-la-main', 'rb-form-manuel'],
  ['05-saisie-especes', 'rb-form-especes'],
  ['06-saisie-wave-qr', 'rb-form-qr'],
  ['07-variante-b-montant-partiel', 'rb-form-partiel'],
  ['08-confirmation-wave', 'rb-confirme'],
  ['09-confirmation-especes', 'rb-confirme-especes'],
  ['10-sms-passager', 'rb-sms', { tel: true, sansLogo: true }],
  ['11-envoi', 'rb-envoi'],
  ['12-en-attente', 'rb-attente'],
  ['13-effectue', 'rb-ok'],
  ['14-effectue-note-a-la-main', 'rb-ok-manuel'],
  ['15-echec-refus-wave', 'rb-echec'],
  ['16-echec-sans-reponse', 'rb-echec-muet'],
  ['17-apres-nouvelle-tentative', 'rb-echec-ok'],
  ['18-deja-remboursee', 'rb-course-rembourse'],
  ['19-deux-parts', 'rb-course-mixte'],
  ['20-administrateur', 'rb-course-admin'],
  ['21-operateur-sans-action', 'rb-course-operateur'],
  ['22-historique-chargement', 'rb-hist-chargement'],
  ['23-historique-erreur', 'rb-hist-erreur'],
  ['24-refus-deja-en-attente', 'rb-r-pending'],
  ['25-refus-deja-rembourse', 'rb-r-deja'],
  ['26-refus-paiement-non-reussi', 'rb-r-paiement'],
  ['27-refus-wave-indisponible', 'rb-r-fournisseur'],
  ['28-fournisseur-502', 'rb-r-502'],
  ['29-reponse-non-recue', 'rb-r-incertain'],
  ['30-erreur-serveur', 'rb-r-serveur'],
  ['31-acces-refuse', 'rb-r-403'],
  ['32-reseau-coupe', 'rb-form', { horsLigne: true }],
  ['33-zoom-200-saisie', 'rb-form-erreurs', { zoom: true }],
  ['34-zoom-200-historique', 'rb-echec-muet', { zoom: true }],
  ['35-deux-parts-une-remboursee', 'rb-course-mixte', { parts: ['q'], defile: 'rb-pay' }],
  ['36-deux-parts-les-deux-remboursees', 'rb-course-mixte', { parts: ['q', 'e'], defile: 'rb-pay' }],
  ['37-deux-parts-historique', 'rb-course-mixte', { parts: ['q', 'e'], defile: 'rb-hist' }],
  ['40-recu-rembourse', 'rb-recu', { tel: true }],
  ['41-recu-especes', 'rb-recu-especes', { tel: true }],
  ['42-recu-variante-b-partiels', 'rb-recu-partiel', { tel: true }],
  ['43-recu-hors-ligne', 'rb-recu', { tel: true, horsLigne: true }],
  ['44-recu-chargement', 'rb-recu-chargement', { tel: true }],
  ['45-recu-erreur', 'rb-recu-erreur', { tel: true }],
  ['46-recu-texte-130', 'rb-recu', { tel: true, texte: 1.3 }],
  ['47-recu-deux-parts', 'rb-course-mixte', { tel: true, parts: ['q', 'e'], recu: true }],
  ['48-recu-deux-parts-texte-130', 'rb-recu-mixte', { tel: true, texte: 1.3 }],
  ['49-sms-passager-texte-130', 'rb-sms', { tel: true, texte: 1.3, sansLogo: true }],
];

/* Course payée en deux parts : rembourse au clic les parts demandées (« q » : QR, « e » : espèces), depuis le détail */
async function rembourserParts(page, parts) {
  for (const p of parts) {
    await page.click(`.appareil [data-act="rbOuvrir"][data-v="${p}"]`);
    await page.fill('#rb-motif', 'Réclamation du passager (exemple fictif), part ' + (p === 'q' ? 'QR' : 'espèces'));
    await page.fill('#rb-detail', (p === 'q' ? '200' : '300') + ' FCFA remis en espèces au bureau (exemple fictif)');
    await page.click('.appareil [data-act="rbVerifier"]');
    await page.click('.appareil [data-act="rbEnvoyer"]');
    await page.click('button[data-evt]');
    await page.waitForFunction(() => location.hash === '#p12/rb-ok');
  }
}

/* Du résultat au reçu : le passager reçoit le SMS, puis ouvre son reçu */
async function versRecu(page) {
  await page.click('button[data-evt]'); await page.waitForFunction(() => location.hash === '#p12/rb-sms');
  await page.click('button[data-evt]'); await page.waitForFunction(() => location.hash === '#p12/rb-recu');
}

function controles() {
  const racine = document.querySelector('.appareil');
  const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
  const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
  const res = { contrasteMin: 99, petites: [], debordements: [] };
  const zone = racine.querySelector('.fsb-volet') || racine.querySelector('.recu-page') || racine;
  [zone, ...zone.querySelectorAll('*')].forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || el.closest('svg, .fsb-cache, :disabled, .barre-tel')) return;
    if ([...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) {
      const a = lum(rgba(getComputedStyle(el).color).slice(0, 3)), b = lum(fond(el));
      res.contrasteMin = Math.min(res.contrasteMin, Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 100) / 100);
    }
    if (el.matches('button, input, textarea') && (r.width < 47.5 || r.height < 47.5)) res.petites.push((el.textContent.trim() || el.id).slice(0, 30));
    if (el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1 && !/auto|scroll/.test(getComputedStyle(el).overflowX) && !el.matches('input, textarea')) res.debordements.push(String(el.className || el.tagName));
  });
  res.police = document.fonts.check("16px Outfit") && [...document.fonts].some((f) => f.family.replace(/'|"/g, '') === 'Outfit' && f.status === 'loaded');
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
    const taille = o.tel ? TEL : (o.zoom ? { width: 640, height: 400 } : BO);
    const erreurs = [];
    const page = await ouvrir('p12/' + etape, o.zoom ? 4 : 2, erreurs);
    if (o.horsLigne) await page.click('[data-net]');
    if (o.parts) await rembourserParts(page, o.parts);
    if (o.recu) { await versRecu(page); }
    await page.setViewportSize(taille);
    await page.evaluate((t) => {
      const a = document.querySelector('.appareil');
      a.style.cssText = `width:${t.width}px;height:${t.height}px;border-radius:0;box-shadow:none;position:fixed;left:0;top:0`;
      document.body.style.margin = '0';
      document.body.replaceChildren(a);
      a.lang = 'fr';
    }, taille);
    /* Zoom 200 % : le menu et le bandeau sont masqués, le volet prend la largeur (la page entière à cette largeur n'est pas maquettée) */
    if (o.zoom) await page.addStyleTag({ content: '.fsb-side,.fsb-top{display:none!important} .fsb{display:block!important;height:400px!important} .fsb-volet{width:460px}' });
    if (o.texte) await page.evaluate((k) => { document.querySelectorAll('.appareil *').forEach((el) => { el.dataset.t = parseFloat(getComputedStyle(el).fontSize); }); document.querySelectorAll('.appareil *').forEach((el) => { el.style.fontSize = el.dataset.t * k + 'px'; }); }, o.texte);
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(300);
    /* La taille de l'écran a changé : replacer le volet sur la section voulue */
    await page.evaluate((voulu) => {
      const z = document.querySelector('.fsb-vcorps');
      const id = voulu || (z && z.getAttribute('data-rb-defile'));
      if (!z || !id) return;
      const c = document.getElementById(id);
      z.scrollTop = c ? c.offsetTop - z.offsetTop - 12 : z.scrollHeight;
    }, o.defile);
    const r = await page.evaluate(controles);
    const nom = `${f}-${taille.width}x${taille.height}.png`;
    await page.screenshot({ path: path.join(SORTIE, nom), animations: 'disabled' });
    const ok = !erreurs.length && !r.petites.length && !r.debordements.length && r.contrasteMin >= 4.5 && r.police && r.logo;
    /* Logo non exigé au zoom 200 % (menu masqué) ni sur le SMS (application SMS du téléphone) */
    const juge = ok || ((o.zoom || o.sansLogo) && !erreurs.length && !r.petites.length && !r.debordements.length && r.contrasteMin >= 4.5);
    if (!juge) echecs++;
    bilan.push({ fichier: nom, etape: 'p12/' + etape, ...r, erreursConsole: erreurs, ok: juge });
    console.log(juge ? 'OK' : 'KO', f, JSON.stringify(r), erreurs.length ? erreurs : '');
    await page.close();
  }

  /* Parcours au clic, puis toutes les étapes de tous les parcours */
  const erreurs = [];
  const page = await ouvrir('p12/rb-course', 1, erreurs);
  const attend = (h) => page.waitForFunction((x) => location.hash === '#' + x, h, { timeout: 3000 });
  const app = (s) => page.click('.appareil ' + s);
  try {
    await app('[data-act="rbOuvrir"]'); await attend('p12/rb-form');
    await app('[data-act="rbVerifier"]'); await page.waitForSelector('.fsb-fe');
    await app('[data-act="rbComment"][data-v="wave"]');
    await page.fill('#rb-motif', 'Motif saisi pendant le contrôle');
    await app('[data-act="rbVerifier"]'); await attend('p12/rb-confirme');
    await app('[data-act="rbEnvoyer"]'); await attend('p12/rb-envoi');
    await page.click('button[data-evt]'); await attend('p12/rb-attente');
    if (!(await page.locator('.appareil').innerText()).includes('Motif saisi pendant le contrôle')) erreurs.push('le motif saisi est perdu');
    if (await page.locator('.appareil [data-act="rbOuvrir"]').count()) erreurs.push('« Rembourser » proposé pendant l’attente');
    await app('[data-act="rbActualiser"]'); await attend('p12/rb-ok');
    if (await page.locator('.appareil [data-act="rbOuvrir"]').count()) erreurs.push('« Rembourser » proposé après un remboursement effectué');
    await versRecu(page);
    await page.click('[data-go="fin"]'); await attend('p12/fin');
    /* Échec puis nouvelle tentative : l'échec reste dans l'historique */
    await page.evaluate(() => { location.hash = '#p12/rb-echec'; }); await attend('p12/rb-echec');
    await app('.rb-carte [data-act="rbOuvrir"].fsb-b-p'); await attend('p12/rb-form');
    await app('[data-act="rbComment"][data-v="wave"]');
    await app('[data-act="rbVerifier"]'); await app('[data-act="rbEnvoyer"]');
    await page.click('button[data-evt]'); await attend('p12/rb-attente');
    const badges = await page.locator('.appareil .rb-carte .fsb-badge').allInnerTexts();
    if (!badges.includes('En attente') || !badges.includes('Échec')) erreurs.push('historique après nouvelle tentative : ' + badges.join(', '));
    /* Noté à la main, espèces et QR : effectué dès la saisie, avec le paiement, le motif et le détail saisis, reçu compris */
    for (const [depart, mode, mention] of [['rb-form', 'manuel', 'Wave'], ['rb-form-especes', null, 'Espèces'], ['rb-form-qr', null, 'QR du marchand']]) {
      await page.evaluate(() => { location.hash = '#accueil'; }); await page.waitForSelector('.appareil', { state: 'detached' });
      await page.evaluate((h) => { location.hash = h; }, '#p12/' + depart); await attend('p12/' + depart);
      if (mode) await app(`[data-act="rbComment"][data-v="${mode}"]`);
      await page.fill('#rb-motif', 'Motif du contrôle ' + depart);
      await page.fill('#rb-detail', 'Détail du contrôle ' + depart);
      await app('[data-act="rbVerifier"]'); await app('[data-act="rbEnvoyer"]'); await attend('p12/rb-envoi');
      await page.click('button[data-evt]'); await attend('p12/rb-ok');
      const texte = await page.locator('.appareil').innerText();
      for (const x of ['Motif du contrôle ' + depart, 'Détail du contrôle ' + depart, mention]) if (!texte.includes(x)) erreurs.push(depart + ' : absent du résultat : ' + x);
      if (texte.includes('TEST-WAVE-R-')) erreurs.push(depart + ' : référence Wave sur un remboursement noté à la main');
      await versRecu(page);
      const recu = await page.locator('.appareil').innerText();
      if (depart === 'rb-form-especes' && !recu.includes('Espèces')) erreurs.push('reçu : le paiement en espèces est perdu');
      if (depart === 'rb-form-qr' && recu.includes('TEST-WAVE-000123')) erreurs.push('reçu : référence sur un paiement déclaré par QR');
    }
    /* Payée en deux parts : chaque remboursement reste, aucune part remboursée ne se propose à nouveau, ni après « Fermer » */
    const boutons = () => page.locator('.appareil [data-act="rbOuvrir"]').evaluateAll((l) => l.map((b) => b.dataset.v).join());
    const cartes = () => page.locator('.appareil .rb-carte').filter({ hasText: 'Paiement remboursé' }).count();
    const exige = async (quoi, attendu, lu) => { const x = await lu(); if (x !== attendu) erreurs.push(`deux parts, ${quoi} : attendu « ${attendu} », lu « ${x} »`); };
    await page.evaluate(() => { location.hash = '#accueil'; }); await page.waitForSelector('.appareil', { state: 'detached' });
    await page.evaluate(() => { location.hash = '#p12/rb-course-mixte'; }); await attend('p12/rb-course-mixte');
    await exige('au départ', 'q,e', boutons);
    await rembourserParts(page, ['q']);
    await exige('après les 200 FCFA du QR', 'e', boutons);
    await exige('historique après une part', 1, cartes);
    await app('.fsb-vtete button'); await attend('p12/rb-retour');
    await exige('après « Fermer »', 'e', boutons);
    await app('[data-act="rbOuvrir"][data-v="e"]'); await attend('p12/rb-form');
    await app('.fsb-actions [data-go="rb-retour"]'); await attend('p12/rb-retour');
    await exige('après « Annuler »', 'e', boutons);
    await exige('historique après « Annuler »', 1, cartes);
    await rembourserParts(page, ['e']);
    await exige('après les 300 FCFA en espèces', '', boutons);
    await exige('historique après les deux parts', 2, cartes);
    await exige('cartes « entièrement remboursé »', 2, () => page.locator('.appareil .rb-carte').filter({ hasText: 'entièrement remboursé' }).count());
    await versRecu(page);
    const recuMixte = (await page.locator('.appareil .rb-recu').innerText()).replace(/\s+/g, ' ');
    if (!/11:05 200 FCFA .*11:15 300 FCFA .*Total remboursé 500 FCFA/.test(recuMixte)) erreurs.push('reçu des deux parts : ' + recuMixte);
    const lignesParts = (await page.locator('.appareil .recu > dl').innerText()).replace(/\s+/g, ' ');
    if (!/Wave, déclaré par le chauffeur 200 FCFA .*Espèces 300 FCFA/.test(lignesParts)) erreurs.push('reçu en deux parts, une ligne par part : ' + lignesParts);
    /* Rejouer un résultat ne crée pas de doublon */
    await page.evaluate(() => { location.hash = '#p12/rb-ok'; }); await attend('p12/rb-ok');
    await exige('résultat rouvert', 2, cartes);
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
