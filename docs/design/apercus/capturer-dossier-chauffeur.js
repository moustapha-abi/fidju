// Captures et contrôles du prototype : dossier du chauffeur au back-office (L1-DRV-03, issue #823, parcours 15, proposition 76).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-dossier-chauffeur.js [dossier de sortie]
//
// Enregistre l'écran seul à 1280 × 800 (facteur d'échelle 2), puis des états au zoom 200 % (fenêtre de 640 × 400 px CSS,
// facteur 4, menu et bandeau du haut masqués par le script). Contrôles : débordements, zones tactiles d'au moins 48 px,
// contraste d'au moins 4,5 : 1, logo du client chargé, textes attendus et interdits (aucune valeur non décidée), erreurs de
// console. Puis joue le parcours au clic et affiche chaque étape et chaque variante de tous les parcours, console surveillée.
// Données toutes fictives. Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const SORTIE = path.resolve(process.argv[2] || path.join(RACINE, 'docs', 'design', 'captures', '2026-12-28-backoffice-dossier-chauffeur'));

/* Valeurs non décidées : aucune ne doit apparaître dans un écran */
const INTERDITS = /\b\d+\s?Mo\b(?! ·)|15 jours|60 jours|12 mois|3 mois|service est bloqué|ne peut pas prendre son service/i;

/* Gestes au clic : sélecteur à toucher, ou [champ, valeur à saisir] */
const SUPPRIMER = (type) => [`.appareil [data-v="dc-supprimer:${type}"]`, '.appareil [data-go="dc-suppr-envoi"]', '[data-evt]'];
const AJOUTER = (bouton) => ['.appareil ' + bouton, '.appareil [data-act="dcChoisir"]', '.appareil [data-act="dcEnvoyer"]', '[data-evt]'];

/* [fichier, étape, { gestes, var (libellé d'une variante à toucher), envoyer, avec, sans, zoom, voir (sélecteur à amener à l'écran), hl }] */
const ETATS = [
  ['01-chauffeurs-ouvrir-dossier', 'dc-chauffeurs', { avec: ['Ouvrir le dossier'] }],
  ['02-chauffeurs-operateur-sans-dossier', 'dc-chauffeurs-operateur', { avec: ['Opérateur d’exploitation'], sans: ['Ouvrir le dossier'] }],
  ['03-dossier-permis-bientot-expire', 'dc-liste', { avec: ['Expire bientôt', 'Signalé à partir de 30\u00a0jours avant l’expiration', 'dans 12 jours', '[durée de conservation à fixer]', 'journalisé'] }],
  ['04-dossier-permis-expire', 'dc-liste', { var: 'Permis expiré', avec: ['a expiré le 14/12/2026'] }],
  ['05-dossier-vide', 'dc-vide', { avec: ['Aucune pièce dans ce dossier'] }],
  ['06-dossier-chargement', 'dc-charge', { avec: ['Chargement du dossier'] }],
  ['07-dossier-sans-reseau-ouverture', 'dc-hl', { avec: ['Rien n’est gardé'] }],
  ['08-dossier-sans-reseau-affiche', 'dc-liste', { hl: true, avec: ['peut ne plus être à jour'] }],
  ['09-dossier-erreur-serveur', 'dc-erreur', { avec: ['Dossier non affiché'] }],
  ['10-dossier-acces-refuse', 'dc-403', { avec: ['Accès refusé'], sans: ['Pape'] }],
  ['11-ajout-formulaire', 'dc-ajout', { avec: ['[taille maximale à fixer]', 'remplacera'] }],
  ['12-ajout-aucun-fichier', 'dc-ajout', { var: 'Aucun fichier choisi', avec: ['Choisissez un fichier.'] }],
  ['13-ajout-format-refuse', 'dc-ajout', { var: 'Fichier refusé : format', avec: ['Format non accepté'] }],
  ['14-ajout-taille-refusee', 'dc-ajout', { var: 'Fichier refusé : taille', avec: ['Fichier trop volumineux : [taille maximale à fixer]'] }],
  ['15-ajout-refus-serveur', 'dc-ajout', { var: 'Refus du serveur', avec: ['image illisible'] }],
  ['16-ajout-sans-date-expiration', 'dc-ajout', { var: 'Permis sans date', avec: ['obligatoire pour le permis'], voir: '#dc-exp-err' }],
  ['17-ajout-permis-deja-expire', 'dc-ajout', { var: 'Permis déjà expiré', avec: ['enregistré comme expiré'], voir: '.dcb-dates' }],
  ['18-ajout-sans-reseau', 'dc-ajout', { hl: true, avec: ['L’envoi n’est pas possible'] }],
  ['19-envoi-en-cours', 'dc-envoi', { avec: ['Envoi en cours'] }],
  ['20-envoi-interrompu', 'dc-interrompu', { avec: ['aucune pièce partielle'] }],
  ['21-envoi-non-confirme', 'dc-nonconfirme', { avec: ['peut-être enregistrée'] }],
  ['22-envoi-erreur-serveur', 'dc-serveur', { avec: ['n’est pas confirmé'] }],
  ['23-envoi-acces-refuse', 'dc-envoi-403', { avec: ['Rien n’a été enregistré'] }],
  ['24-dossier-piece-ajoutee', 'dc-ajoutee', { avec: ['Pièce enregistrée', 'En vigueur'], sans: ['Expire bientôt'] }],
  ['25-dossier-pieces-remplacees', 'dc-ajoutee', { var: 'Pièces remplacées affichées', avec: ['Remplacée'], voir: '.dcb-remp' }],
  ['26-fiche-piece', 'dc-voir', { apres: true, avec: ['DEMO-PERMIS-0107', 'journalisé'] }],
  ['27-fiche-telechargee', 'dc-voir', { apres: true, var: 'Télécharger le fichier', avec: ['plus protégée par FIDJU'] }],
  ['28-fichier-affiche', 'dc-fichier', { apres: true, avec: ['SPÉCIMEN FICTIF'] }],
  ['29-fichier-lecture', 'dc-fichier-charge', { apres: true, avec: ['Lecture du fichier'] }],
  ['30-fichier-echec', 'dc-fichier-echec', { apres: true, avec: ['Fichier non affiché'] }],
  ['31-modifier', 'dc-modifier', { apres: true, avec: ['Le fichier ne se modifie pas', 'Modifiez une information'] }],
  ['32-modifier-sans-date', 'dc-modifier', { apres: true, var: 'Date d’expiration effacée', varAlt: "Date d'expiration effacée", avec: ['obligatoire pour le permis'], voir: '#dc-mexp-err' }],
  ['33-modifier-non-confirmee', 'dc-modifier-echec', { apres: true, avec: ['Modification non confirmée'] }],
  ['34-dossier-piece-modifiee', 'dc-modifiee', { apres: true, avec: ['Pièce modifiée'] }],
  ['35-supprimer-confirmation', 'dc-supprimer', { apres: true, avec: ['effacés définitivement', 'Supprimer définitivement'] }],
  ['36-suppression-en-cours', 'dc-suppr-envoi', { apres: true, avec: ['Suppression en cours'] }],
  ['37-suppression-non-confirmee', 'dc-suppr-nonconfirme', { apres: true, avec: ['Suppression non confirmée'] }],
  ['38-suppression-erreur-serveur', 'dc-suppr-serveur', { apres: true, avec: ['Erreur du serveur'] }],
  ['39-suppression-deja-faite', 'dc-suppr-deja', { apres: true, avec: ['déjà été supprimée'] }],
  ['40-dossier-piece-supprimee', 'dc-supprimee', { apres: true, avec: ['Pièce supprimée', 'Aucune pièce'] }],
  ['41-zoom-200-dossier', 'dc-liste', { zoom: true, avec: ['Expire bientôt'] }],
  ['42-zoom-200-tableau', 'dc-liste', { zoom: true, voir: '#dc-pi', avec: ['Consulter'] }],
  ['43-zoom-200-ajout', 'dc-ajout', { zoom: true, avec: ['[taille maximale à fixer]'] }],
  ['44-zoom-200-suppression', 'dc-supprimer', { zoom: true, avec: ['Supprimer définitivement'] }],
  ['45-dossier-permis-expire-enregistre', 'dc-ajout', { var: 'Permis déjà expiré', envoyer: true, avec: ['enregistré comme expiré', 'a expiré le 14/12/2026', 'depuis 14 jours'], sans: ['En vigueur jusqu', '08/01/2032'] }],
  ['46-suppression-permis-confirme', 'dc-liste', { gestes: [...SUPPRIMER('DRIVING_LICENSE')], avec: ['Le permis de conduire et son fichier sont effacés', 'Aucune pièce', 'Consulter'], sans: ['Expire bientôt', 'La photo du chauffeur et son fichier'] }],
  ['47-suppression-piece-remplacee', 'dc-ajoutee', { gestes: ['.appareil .dcb-remp', '.appareil [data-v^="dc-supprimer:DRIVING_LICENSE:"]', '.appareil [data-go="dc-suppr-envoi"]', '[data-evt]'], avec: ['L’ancien permis et son fichier sont effacés', 'En vigueur'], sans: ['Aucune pièce', 'Afficher les pièces remplacées'] }],
  ['48-dossier-vide-piece-identite-ajoutee', 'dc-vide', { gestes: AJOUTER('.dcb-vide [data-act="dcOuvrirAjout"]'), avec: ['La pièce d’identité est ajoutée au dossier', 'Aucune pièce'], sans: ['permis est gardé', 'pièces remplacées', 'Expire bientôt'] }],
  ['49-dossier-vide-permis-ajoute-ensuite', 'dc-vide', { gestes: [...AJOUTER('.dcb-vide [data-act="dcOuvrirAjout"]'), ...AJOUTER('[data-act="dcOuvrirAjout"][data-v="DRIVING_LICENSE"][aria-label]')], avec: ['Permis de conduire en vigueur jusqu’au 08/01/2032', 'Aucune pièce'], sans: ['pièces remplacées'] }],
  ['50-permis-expiration-modifiee', 'dc-liste', { gestes: ['.appareil [data-v="dc-modifier:DRIVING_LICENSE"]', ['#dc-mexp', '08/01/2032'], '.appareil [data-dcm-ok]'], avec: ['Pièce modifiée', '08/01/2032', 'En vigueur'], sans: ['Expire bientôt', '09/01/2027'] }],
];

function controles() {
  const racine = document.querySelector('.appareil');
  const lum = (c) => { const [r, g, b] = c.map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const rgba = (s) => (s.match(/[\d.]+/g) || []).map(Number);
  const fond = (el) => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c.length === 3 || c[3] > 0.5) return c.slice(0, 3); } return [255, 255, 255]; };
  const res = { contrasteMin: 99, contrasteSur: '', petites: [], debordements: [] };
  const volet = racine.querySelector('.fsb-volet');
  const zones = volet ? [volet] : [racine.querySelector('.fsb')];
  zones.forEach((z) => [z, ...z.querySelectorAll('*')].forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || el.closest('svg, .fsb-cache') || getComputedStyle(el).position === 'absolute' && r.width <= 1) return;
    if (el.closest('thead') && el.closest('thead').getBoundingClientRect().width <= 1) return;
    const texte = [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim()) || el.matches('input');
    if (texte) {
      const a = lum(rgba(getComputedStyle(el).color).slice(0, 3)), b = lum(fond(el));
      const k = Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 100) / 100;
      if (k < res.contrasteMin) { res.contrasteMin = k; res.contrasteSur = (el.textContent || el.value || '').trim().slice(0, 30); }
    }
    if (el.matches('button, input') && (r.width < 47.5 || r.height < 47.5)) res.petites.push(el.textContent.trim().slice(0, 30));
    if (el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1 && !/auto|scroll/.test(getComputedStyle(el).overflowX) && !el.matches('input')) res.debordements.push(el.className || el.tagName);
  }));
  const logo = racine.querySelector('.fsb-plaque img');
  res.logo = !!logo && logo.complete && logo.naturalWidth > 0 && /logo-fidju-sans-slogan\.svg$/.test(logo.src);
  res.texte = (volet || racine.querySelector('.fsb')).textContent;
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
  for (const [f, etape, o] of ETATS) {
    const taille = o.zoom ? { width: 640, height: 400 } : { width: 1280, height: 800 };
    const erreurs = [];
    const page = await ouvrir('p15/' + (o.apres ? 'dc-ajoutee' : etape), { width: 1700, height: 1100 }, o.zoom ? 4 : 2, erreurs);
    /* Étapes qui suivent le remplacement du permis : on passe d'abord par le dossier mis à jour, comme au clic */
    if (o.apres) await page.evaluate((h) => { location.hash = h; }, '#p15/' + etape);
    if (o.apres) await page.waitForFunction((h) => location.hash === h, '#p15/' + etape);
    if (o.var) {
      let v = page.locator('.panneau .var', { hasText: o.var });
      if (!(await v.count()) && o.varAlt) v = page.locator('.panneau .var', { hasText: o.varAlt });
      await v.first().click();
    }
    for (const g of o.gestes || []) {
      if (Array.isArray(g)) await page.fill(g[0], g[1]); else await page.click(g);
    }
    if (o.envoyer) {
      await page.click('.appareil [data-act="dcEnvoyer"]');
      await page.click('[data-evt]');
      await page.waitForFunction(() => location.hash === '#p15/dc-ajoutee');
    }
    if (o.hl) await page.click('[data-net]');
    /* L'écran seul, à sa taille réelle */
    await page.setViewportSize(taille);
    await page.evaluate((t) => {
      const a = document.querySelector('.appareil');
      a.style.cssText = `width:${t.width}px;height:${t.height}px;border-radius:0;box-shadow:none;position:fixed;left:0;top:0`;
      document.body.style.margin = '0';
      document.body.replaceChildren(a);
      a.lang = 'fr';
    }, taille);
    if (o.zoom) await page.addStyleTag({ content: '.fsb-side,.fsb-top{display:none!important} .fsb{display:block!important} #fsb-contenu{height:400px!important;flex:none!important;overflow:auto!important;padding:16px!important}' });
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(250);
    if (o.voir) await page.evaluate((s) => { const c = document.querySelector(s); if (!c) return;
      /* Seule la zone qui défile bouge (page ou volet), jamais la coque */
      const z = c.closest('.fsb-vcorps, #fsb-contenu'), a = c.getBoundingClientRect(), b = z.getBoundingClientRect();
      z.scrollTop += s === '#dc-pi' ? a.top - b.top - 8 : a.top - b.top - (b.height - a.height) / 2; }, o.voir);
    const r = await page.evaluate(controles);
    const fautes = [];
    (o.avec || []).forEach((x) => { if (!r.texte.includes(x)) fautes.push('absent : ' + x); });
    (o.sans || []).forEach((x) => { if (r.texte.includes(x)) fautes.push('présent : ' + x); });
    if (INTERDITS.test(r.texte)) fautes.push('valeur non décidée : ' + r.texte.match(INTERDITS)[0]);
    if (!o.zoom && !r.logo) fautes.push('logo du client absent');
    delete r.texte;
    await page.screenshot({ path: path.join(SORTIE, `${f}-1280x800.png`), animations: 'disabled' });
    const ok = !erreurs.length && !r.petites.length && !r.debordements.length && !fautes.length && r.contrasteMin >= 4.5;
    if (!ok) echecs++;
    bilan.push({ fichier: `${f}-1280x800.png`, etape: 'p15/' + etape, zoom: o.zoom ? '200 %' : '100 %', ...r, fautes, erreursConsole: erreurs, ok });
    console.log(ok ? 'OK' : 'KO', f, ok ? r.contrasteMin : JSON.stringify(r) + ' ' + fautes.join(' ; ') + ' ' + erreurs.join(' | '));
    await page.close();
  }

  /* Le parcours au clic, de bout en bout, cas d'erreur de saisie compris */
  let erreurs = [];
  let page = await ouvrir('accueil', { width: 1700, height: 1100 }, 1, erreurs);
  const attend = (h) => page.waitForFunction((x) => location.hash === '#p15/' + x, h, { timeout: 3000 });
  const a = (s) => page.click('.appareil ' + s);
  try {
    await page.click('[data-demarre="p15"]'); await attend('dc-chauffeurs');
    await a('[data-go="dc-liste"]'); await attend('dc-liste');
    await a('.dcb-tete [data-act="dcOuvrirAjout"]'); await attend('dc-ajout');
    await a('[data-act="dcEnvoyer"]'); await page.waitForSelector('#dc-fic-err');
    await a('[data-act="dcChoisir"]');
    await page.fill('#dc-exp', ''); await a('[data-act="dcEnvoyer"]'); await page.waitForSelector('#dc-exp-err');
    await page.fill('#dc-exp', '31/02/2032'); await a('[data-act="dcEnvoyer"]'); await page.waitForSelector('#dc-exp-err');
    await page.fill('#dc-exp', '08/01/2032'); await a('[data-act="dcEnvoyer"]'); await attend('dc-envoi');
    await page.click('[data-evt]'); await attend('dc-ajoutee');
    await a('.dcb-remp'); await a('.dcb-remp');
    await a('[data-v="dc-voir:DRIVING_LICENSE"]'); await attend('dc-voir');
    await a('[data-go="dc-fichier"]'); await attend('dc-fichier');
    await a('[data-act="dcTelecharger"]'); await page.waitForSelector('.dcb-msg-tele');
    await a('[data-go="dc-voir"]'); await attend('dc-voir');
    await a('.fsb-actions [data-go="dc-modifier"]'); await attend('dc-modifier');
    if (!(await page.locator('.appareil [data-dcm-ok]').isDisabled())) erreurs.push('Enregistrer actif sans changement');
    await page.fill('#dc-mnum', 'DEMO-PERMIS-0170');
    await a('[data-dcm-ok]'); await attend('dc-modifiee');
    await a('[data-v="dc-supprimer:PHOTO"]'); await attend('dc-supprimer');
    await a('[data-go="dc-suppr-envoi"]'); await attend('dc-suppr-envoi');
    await page.click('[data-evt]'); await attend('dc-supprimee');
    await page.click('[data-go="fin"]'); await page.waitForSelector('.fin-carte');
  } catch (e) { erreurs.push(String(e)); }
  console.log(`${erreurs.length ? 'KO' : 'OK'} parcours 15 au clic`, erreurs.length ? erreurs : '');
  if (erreurs.length) echecs++;
  bilan.push({ fichier: null, etape: 'parcours 15 au clic', erreursConsole: erreurs, ok: !erreurs.length });
  await page.close();

  /* Tout le prototype : chaque étape et chaque variante de chaque parcours */
  erreurs = [];
  page = await ouvrir('accueil', { width: 1700, height: 1100 }, 1, erreurs);
  const plan = await page.evaluate(() => window.PARCOURS.map((p) => ({ id: p.id, etapes: Object.keys(p.etapes).map((k) => [k, (p.etapes[k].variantes || []).length]) })));
  let rendus = 0;
  for (const p of plan) for (const [k, n] of p.etapes) for (let i = -1; i < n; i++) {
    await page.goto(PROTOTYPE + '#accueil');
    await page.evaluate((h) => { location.hash = h; }, `#${p.id}/${k}`);
    await page.waitForSelector('.appareil', { timeout: 3000 }).catch(() => erreurs.push(`${p.id}/${k} : écran absent`));
    if (i >= 0) await page.click(`[data-variante="${i}"]`).catch((e) => erreurs.push(`${p.id}/${k} variante ${i} : ${e.message.split('\n')[0]}`));
    rendus++;
  }
  console.log(`${erreurs.length ? 'KO' : 'OK'} ${plan.length} parcours, ${rendus} rendus, console ${erreurs.length}`, erreurs.slice(0, 8));
  if (erreurs.length) echecs++;
  bilan.push({ fichier: null, etape: `tout le prototype : ${plan.length} parcours, ${rendus} rendus`, erreursConsole: erreurs, ok: !erreurs.length });

  fs.writeFileSync(path.join(SORTIE, 'controles.json'), JSON.stringify(bilan, null, 2) + '\n');
  await nav.close();
  console.log('contraste minimal : ' + Math.min(...bilan.filter((b) => b.contrasteMin).map((b) => b.contrasteMin)));
  process.exit(echecs ? 1 : 0);
})();
