// Captures des écrans de l'app passager rendus depuis le prototype cliquable, au gabarit de l'app (téléphone 360 × 800 dp, densité 2).
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-passager.js <dossier de sortie> [--lot=annulation|noter|wave|tout] [--sans-outfit]
//
// Lot « annulation » (L1-RID-04, issue #652, proposition 59) : portes d'entrée, confirmation et motif, envoi, sans réseau, réponse non
// confirmée, refus du contrat, course annulée par le passager, par le chauffeur et par l'opérateur, et des captures à 130 % de taille de texte.
//
// Lot « noter » (L1-SAF-02, issue #704, proposition 62) : « Course payée » avec la note de la course (aucune étoile, étoiles choisies avec et sans commentaire,
// clavier ouvert, envoi, enregistrée, sans réseau, non confirmée, refus du contrat, renvoi) et les mêmes états à 130 % de taille de texte. Le clavier est
// simulé : le script réserve 300 dp en bas du cadre et pose la classe `clavier-sim` ; il vérifie que le champ et « Envoyer et terminer » restent visibles.
//
// Lot « wave » (L1-PAY-02, issue #268, proposition 77) : paiement Wave en ligne après la course, du montant dû au reçu, avec les replis,
// les erreurs du contrat, le hors réseau et les mêmes états à 130 % de taille de texte.
//
// Le prototype affiche l'app passager dans un cadre de 390 × 844 ; le script le ramène à 360 × 800 pour la capture (les écrans à plein cadre
// suivent le cadre ; les cartes sont rognées sur le côté droit). Chaque capture est contrôlée : aucun élément ne déborde du cadre, zones tactiles
// d'au moins 48 dp (56 dp pour une ligne de choix), espace d'au moins 8 dp entre deux boutons, contraste WCAG AA de chaque texte visible.
// Le script échoue si un contrôle échoue ou si la console du prototype signale une erreur. Données : celles du prototype, toutes fictives.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const L = 360, H = 800;

const OUVRIR = '[data-act="annulerOuvrir"]';
const MOTIF = (m) => '[data-motif-choix="' + m + '"]';
const OK = '[data-ann-ok]';
const VAR = (i) => '.pn-bloc .var >> nth=' + i;
// Réponses jouées depuis « Annulation en cours » (ordre des variantes de l'étape annuler-envoi)
const V = { r409: 0, r401: 1, r403: 2, r404: 3, r400: 4, perdu: 5, occupe: 6, cours: 7 };
const ENVOI = [OUVRIR, MOTIF('attente'), OK];
const ETOILES = '[data-act="note"][data-v="4"]';
const COMM = 'Course rapide et sans histoire, merci.';
const ENVOI_N = [ETOILES, { fill: ['#note-comm', COMM] }, '[data-note-ok]'];
// Réponses jouées depuis « Envoi de la note » (ordre des variantes de l'étape payee-envoi)
const N = { deja: 0, nonfini: 1, r401: 2, r403: 3, r404: 4, r400: 5, perdu: 6, occupe: 7, cours: 8 };
// Réponses jouées depuis « Ouverture de Wave » et « Paiement en attente » (ordre des variantes des étapes wave-ouverture et wave-attente)
const O = { pasOuvert: 0, incertain: 1, fournisseur: 2, ferme: 3, enCours: 4, deja: 5, nonPayable: 6, retour: 7 };
const A = { refuse: 0, abandon: 1, delai: 2, delaiSans: 3, horsReseau: 4, lectureErr: 5, especes: 6, qr: 8 };
const PAYER = '[data-go="wave-ouverture"]';
const EVT = '[data-evt]';
const W = (f, extra) => Object.assign({ lot: 'wave', f, hash: 'p1/arrivee' }, extra);
const OUV = (n, f, extra) => W(f, Object.assign({ clics: [PAYER], variante: n }, extra));
const ATT = (n, f, extra) => W(f, Object.assign({ clics: [PAYER, EVT], variante: n }, extra));
const WAVE = [
  W('01-arrivee-montant-du'),
  W('02-arrivee-sans-reseau', { horsLigne: true }),
  W('03-ouverture-de-wave', { clics: [PAYER] }),
  OUV(O.retour, '04-page-web-de-retour'),
  OUV(O.retour, '05-verification-au-retour', { suite: [EVT] }),
  W('06-paiement-en-attente', { clics: [PAYER, EVT] }),
  W('07-attente-sans-reseau', { clics: [PAYER, EVT, '[data-net]'] }),
  W('08-confirmer-especes', { clics: [PAYER, EVT, '[data-go="wave-confirmer"]'] }),
  W('09-especes-en-attente-du-chauffeur', { clics: [PAYER, EVT, '[data-go="wave-confirmer"]', '.dialogue [data-go="especes-attente"]'] }),
  W('10-paiement-recu-par-wave', { clics: [PAYER, EVT, EVT] }),
  ATT(A.especes, '11-encaisse-en-especes-par-le-chauffeur'),
  ATT(A.qr, '27-paiement-wave-declare-par-le-chauffeur'),
  ATT(A.refuse, '12-paiement-refuse'),
  ATT(A.abandon, '13-paiement-abandonne'),
  ATT(A.delai, '14-delai-ecoule-demande-en-attente'),
  ATT(A.delaiSans, '15-delai-ecoule-sans-demande'),
  ATT(A.lectureErr, '16-lecture-en-echec'),
  OUV(O.pasOuvert, '17-wave-ne-s-ouvre-pas'),
  OUV(O.incertain, '18-demande-non-confirmee'),
  OUV(O.fournisseur, '19-wave-ne-repond-pas-502'),
  OUV(O.ferme, '20-paiement-wave-indisponible-422'),
  OUV(O.enCours, '21-409-paiement-deja-en-cours'),
  OUV(O.deja, '22-409-course-deja-payee'),
  OUV(O.nonPayable, '23-409-course-non-payable'),
  ATT(A.refuse, '24-refus-sans-reseau', { suite: ['[data-net]'] }),
  W('26-especes-sans-reseau', { clics: [PAYER, EVT, '[data-go="wave-confirmer"]', '.dialogue [data-go="especes-attente"]', '[data-net]'] }),
  W('25-accueil-course-a-payer', { clics: ['[data-go="accueil-a-payer"]'] }),
  W('30-texte-130-arrivee', { texte: 1.3 }),
  W('31-texte-130-attente', { clics: [PAYER, EVT], texte: 1.3 }),
  ATT(A.delai, '32-texte-130-delai-ecoule', { texte: 1.3 }),
  W('33-texte-130-confirmer-especes', { clics: [PAYER, EVT, '[data-go="wave-confirmer"]'], texte: 1.3 })
];
const NOTER = [
  { lot: 'noter', f: '01-course-payee-aucune-etoile', hash: 'p1/payee' },
  { lot: 'noter', f: '02-etoiles-choisies-sans-commentaire', hash: 'p1/payee', clics: [ETOILES] },
  { lot: 'noter', f: '03-etoiles-choisies-avec-commentaire', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }] },
  { lot: 'noter', f: '04-clavier-ouvert-commentaire', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }], clavier: true },
  { lot: 'noter', f: '05-envoi-en-cours', hash: 'p1/payee', clics: ENVOI_N },
  { lot: 'noter', f: '06-note-enregistree', hash: 'p1/payee', clics: ENVOI_N, evt: true },
  { lot: 'noter', f: '07-sans-reseau', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }], horsLigne: true },
  { lot: 'noter', f: '08-non-confirmee-serveur-occupe', hash: 'p1/payee', clics: ENVOI_N, variante: N.occupe },
  { lot: 'noter', f: '09-non-confirmee-reseau-coupe', hash: 'p1/payee', clics: ENVOI_N, variante: N.perdu },
  { lot: 'noter', f: '10-non-confirmee-en-cours-de-traitement', hash: 'p1/payee', clics: ENVOI_N, variante: N.cours },
  { lot: 'noter', f: '11-refus-409-deja-notee', hash: 'p1/payee', clics: ENVOI_N, variante: N.deja },
  { lot: 'noter', f: '12-refus-409-course-non-terminee', hash: 'p1/payee', clics: ENVOI_N, variante: N.nonfini },
  { lot: 'noter', f: '13-refus-404-course-introuvable', hash: 'p1/payee', clics: ENVOI_N, variante: N.r404 },
  { lot: 'noter', f: '14-refus-401-session-terminee', hash: 'p1/payee', clics: ENVOI_N, variante: N.r401 },
  { lot: 'noter', f: '15-refus-403-compte-sans-droit', hash: 'p1/payee', clics: ENVOI_N, variante: N.r403 },
  { lot: 'noter', f: '16-refus-400-note-refusee', hash: 'p1/payee', clics: ENVOI_N, variante: N.r400 },
  { lot: 'noter', f: '17-renvoi-refus-404-premier-envoi-peut-etre-enregistre', hash: 'p1/payee', clics: ENVOI_N, variante: N.perdu, suite: ['[data-net]', '[data-note-ok]', VAR(3)] },
  { lot: 'noter', f: '18-renvoi-note-enregistree', hash: 'p1/payee', clics: ENVOI_N, variante: N.perdu, suite: ['[data-net]', '[data-note-ok]'], evtFin: true },
  { lot: 'noter', f: '20-texte-130-aucune-etoile', hash: 'p1/payee', texte: 1.3 },
  { lot: 'noter', f: '21-texte-130-etoiles-choisies-bas', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }], texte: 1.3, defiler: 'fin' },
  { lot: 'noter', f: '22-texte-130-clavier-ouvert', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }], texte: 1.3, clavier: true },
  { lot: 'noter', f: '23-texte-130-sans-reseau', hash: 'p1/payee', clics: [ETOILES, { fill: ['#note-comm', COMM] }], texte: 1.3, horsLigne: true, defiler: 'fin' },
  { lot: 'noter', f: '24-texte-130-non-confirmee', hash: 'p1/payee', clics: ENVOI_N, variante: N.occupe, texte: 1.3, defiler: 'fin' },
  { lot: 'noter', f: '25-texte-130-note-enregistree', hash: 'p1/payee', clics: ENVOI_N, evt: true, texte: 1.3 },
  { lot: 'noter', f: '26-texte-130-refus-deja-notee', hash: 'p1/payee', clics: ENVOI_N, variante: N.deja, texte: 1.3 }
];
const CAPTURES = [
  { lot: 'annulation', f: '01-portes-recherche', hash: 'p1/recherche' },
  { lot: 'annulation', f: '02-portes-attente-operateur', hash: 'p1/aucun' },
  { lot: 'annulation', f: '03-portes-chauffeur-arrive', hash: 'p1/vers' },
  { lot: 'annulation', f: '04-portes-chauffeur-sur-place', hash: 'p1/suivi-surplace' },
  { lot: 'annulation', f: '05-pas-de-porte-en-course', hash: 'p1/suivi-encourse' },
  { lot: 'annulation', f: '06-confirmation-course-sans-raison', hash: 'p1/vers', clics: [OUVRIR] },
  { lot: 'annulation', f: '07-confirmation-course-raison-choisie', hash: 'p1/vers', clics: [OUVRIR, MOTIF('attente')] },
  { lot: 'annulation', f: '08-confirmation-demande-raison-choisie', hash: 'p1/recherche', clics: [OUVRIR, MOTIF('avis')] },
  { lot: 'annulation', f: '09-confirmation-sans-reseau', hash: 'p1/vers', clics: [OUVRIR, MOTIF('attente')], horsLigne: true },
  { lot: 'annulation', f: '10-annulation-en-cours', hash: 'p1/vers', clics: ENVOI },
  { lot: 'annulation', f: '11-course-annulee-par-le-passager', hash: 'p1/vers', clics: ENVOI, evt: true },
  { lot: 'annulation', f: '12-non-confirmee-serveur-occupe', hash: 'p1/vers', clics: ENVOI, variante: V.occupe },
  { lot: 'annulation', f: '13-non-confirmee-reseau-coupe', hash: 'p1/vers', clics: ENVOI, variante: V.perdu },
  { lot: 'annulation', f: '14-non-confirmee-en-cours-de-traitement', hash: 'p1/vers', clics: ENVOI, variante: V.cours },
  { lot: 'annulation', f: '15-refus-409-deja-prise-en-charge', hash: 'p1/vers', clics: ENVOI, variante: V.r409 },
  { lot: 'annulation', f: '16-refus-404-course-d-un-autre-compte', hash: 'p1/vers', clics: ENVOI, variante: V.r404 },
  { lot: 'annulation', f: '17-refus-401-session-terminee', hash: 'p1/vers', clics: ENVOI, variante: V.r401 },
  { lot: 'annulation', f: '18-annulee-par-le-chauffeur', hash: 'p1/annulee-chauffeur' },
  { lot: 'annulation', f: '19-annulee-par-l-operateur', hash: 'p1/annulee-operateur' },
  // Refus reçus au renvoi, après une réponse perdue (réseau coupé, puis retour du réseau et « Réessayer l'envoi ») : le premier envoi a pu aboutir
  { lot: 'annulation', f: '24-renvoi-refus-404-premier-envoi-peut-etre-enregistre', hash: 'p1/vers', clics: ENVOI, variante: V.perdu, suite: ['[data-net]', OK, VAR(V.r404)] },
  { lot: 'annulation', f: '25-renvoi-refus-409-premier-envoi-peut-etre-enregistre', hash: 'p1/vers', clics: ENVOI, variante: V.perdu, suite: ['[data-net]', OK, VAR(V.r409)] },
  { lot: 'annulation', f: '26-renvoi-refus-404-texte-130', hash: 'p1/vers', clics: ENVOI, variante: V.perdu, suite: ['[data-net]', OK, VAR(V.r404)], texte: 1.3 },
  // Doute gardé : réseau coupé pendant l'envoi, « Retour au suivi » (relecture impossible), puis « Annuler » : l'écran reste « non confirmée »
  { lot: 'annulation', f: '27-doute-garde-apres-retour-au-suivi-sans-reseau', hash: 'p1/vers', clics: ENVOI, variante: V.perdu, suite: ['.p-annuler [data-go="vers"]', OUVRIR] },
  { lot: 'annulation', f: '20-confirmation-sans-raison-texte-130', hash: 'p1/vers', clics: [OUVRIR], texte: 1.3 },
  { lot: 'annulation', f: '21-confirmation-raison-choisie-texte-130-bas', hash: 'p1/vers', clics: [OUVRIR, MOTIF('autreRaison')], texte: 1.3, defiler: 'fin' },
  { lot: 'annulation', f: '22-non-confirmee-texte-130', hash: 'p1/vers', clics: ENVOI, variante: V.occupe, texte: 1.3 },
  { lot: 'annulation', f: '23-refus-409-texte-130', hash: 'p1/vers', clics: ENVOI, variante: V.r409, texte: 1.3 }
].concat(NOTER, WAVE);

function controleDansLaPage({ L, H, texte }) {
  const app = document.querySelector('.appareil.app-tel');
  const boite = app.getBoundingClientRect();
  const lum = ([r, g, b]) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const lire = (c) => { const m = c.match(/rgba?\(([^)]+)\)/); const p = m[1].split(',').map(Number); return { rgb: p.slice(0, 3), a: p.length > 3 ? p[3] : 1 }; };
  const fond = (el) => { for (let n = el; n && n !== document.documentElement; n = n.parentElement) { const c = lire(getComputedStyle(n).backgroundColor); if (c.a > 0.99) return c.rgb; } return [255, 255, 255]; };
  const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
  const pb = [];
  const decrit = (el) => (el.className && typeof el.className === 'string' ? '.' + el.className.split(' ')[0] : el.tagName.toLowerCase()) + ' « ' + (el.textContent || '').trim().slice(0, 28) + ' »';
  // Zone qui défile : un élément coupé par elle n'est contrôlé que pour sa largeur
  const coupe = (el) => { for (let n = el.parentElement; n && n !== app; n = n.parentElement) { const oy = getComputedStyle(n).overflowY; if (oy === 'auto' || oy === 'scroll') return n; } return null; };
  app.querySelectorAll('*').forEach((el) => {
    if (el.closest('.toast') || el.closest('svg') || el.closest('.carte-svg')) return;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return;
    const z = coupe(el);
    if (r.left < boite.left - 0.5 || r.right > boite.right + 0.5 || (!z && (r.top < boite.top - 0.5 || r.bottom > boite.bottom + 0.5))) pb.push('déborde du cadre : ' + decrit(el));
    if ((el.textContent || '').trim() && el.scrollWidth > el.clientWidth + 1 && getComputedStyle(el).display !== 'inline') pb.push('texte plus large que sa boîte : ' + decrit(el));
  });
  // À la taille de texte par défaut, la zone des choix ne défile pas (sauf hors réseau, où le bandeau et la raison prennent la place)
  const hl = !!app.querySelector('.bandeau-hl');
  app.querySelectorAll('.ann-defile').forEach((z) => {
    const ind = z.parentElement.querySelector('.indice-defile');
    const reste = z.scrollTop < z.scrollHeight - z.clientHeight - 1;
    const visible = !!ind && !ind.hidden && ind.getBoundingClientRect().height > 0;
    if (!ind) pb.push('indice de défilement absent');
    else if (visible !== reste) pb.push('indice de défilement ' + (visible ? 'visible sans contenu dessous' : 'absent alors qu\'il reste du contenu'));
    if (!texte && !hl && !app.classList.contains('clavier-sim') && z.scrollHeight > z.clientHeight + 1) pb.push('la zone des choix défile à la taille de texte par défaut (' + z.scrollHeight + ' > ' + z.clientHeight + ')');
  });
  // Clavier ouvert (simulé) : le champ du commentaire est entièrement visible dans la zone qui défile, « Envoyer et terminer » reste au-dessus du clavier
  if (app.classList.contains('clavier-sim')) {
    const ta = app.querySelector('.champ.zone'), zone = app.querySelector('.ann-defile'), ok = app.querySelector('[data-note-ok]');
    if (ta && zone) {
      const r = ta.getBoundingClientRect(), zr = zone.getBoundingClientRect();
      const ind = zone.parentElement.querySelector('.indice-defile'), marge = ind && !ind.hidden ? 24 : 0;
      if (r.top < zr.top - 0.5 || r.bottom + marge > zr.bottom + 0.5) pb.push('clavier ouvert : le champ du commentaire n\'est pas entièrement visible');
    }
    // À 100 %, la ligne d'avertissement (entre le libellé et le champ) reste entièrement visible clavier ouvert ; à 130 % elle peut défiler, le champ reste visible
    const av = app.querySelector('.note-aide');
    if (av && !texte && av.getBoundingClientRect().top < zone.getBoundingClientRect().top - 0.5) pb.push('clavier ouvert : la ligne d\'avertissement sort de la zone visible');
    if (ok && ok.getBoundingClientRect().bottom > boite.bottom - 300 + 0.5) pb.push('clavier ouvert : « Envoyer et terminer » passe sous le clavier');
    if (app.querySelector('[data-note-quitter]') && app.querySelector('[data-note-quitter]').getBoundingClientRect().width) pb.push('clavier ouvert : « Retour à l\'accueil » devrait être masqué');
  }
  const tactiles = [];
  app.querySelectorAll('button, input').forEach((el) => {
    const r = el.getBoundingClientRect();
    if (!r.width) return;
    const z = coupe(el);
    if (z) { const zr = z.getBoundingClientRect(); if (r.bottom <= zr.top || r.top >= zr.bottom) return; }
    const mini = el.classList.contains('motif') || el.closest('.etoiles') ? 56 : (el.classList.contains('btn') && !el.classList.contains('btn-court') ? 60 : 48);
    tactiles.push(decrit(el) + ' : ' + Math.round(r.width) + ' × ' + Math.round(r.height) + ' (mini ' + mini + ')');
    // Une ligne de choix ou un bouton coupé par la zone qui défile n'est contrôlé que s'il est entier dans la zone
    const entier = !z || (r.top >= z.getBoundingClientRect().top - 0.5 && r.bottom <= z.getBoundingClientRect().bottom + 0.5);
    if (entier && (r.height < mini - 0.5 || r.width < 48 - 0.5)) pb.push('zone tactile trop petite : ' + decrit(el) + ' ' + Math.round(r.width) + ' × ' + Math.round(r.height));
  });
  // Une fenêtre de confirmation est modale : les boutons sous le voile ne se touchent pas. Les onglets de la barre de navigation se suivent.
  const bs = Array.from((app.querySelector('.dialogue') || app).querySelectorAll('button')).filter((b) => b.getBoundingClientRect().width && !b.closest('.nav-tel'));
  for (let i = 0; i < bs.length; i++) for (let j = i + 1; j < bs.length; j++) {
    const a = bs[i].getBoundingClientRect(), b = bs[j].getBoundingClientRect();
    const ex = Math.max(b.left - a.right, a.left - b.right), ey = Math.max(b.top - a.bottom, a.top - b.bottom);
    if (Math.max(ex, ey) < 8 - 0.5 && !(bs[i].classList.contains('act') || bs[j].classList.contains('act'))) pb.push('boutons trop proches (' + Math.round(Math.max(ex, ey)) + ' dp) : ' + decrit(bs[i]) + ' / ' + decrit(bs[j]));
  }
  const contrastes = {};
  const w = document.createTreeWalker(app, NodeFilter.SHOW_TEXT);
  for (let n = w.nextNode(); n; n = w.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement;
    // La barre d'état du téléphone (heure, réseau) est celle de l'appareil : blanche sur le bandeau noir du suivi (18 : 1), hors maquette
    if (el.closest('.toast') || el.closest('svg') || el.closest('.barre-tel')) continue;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) continue;
    const z = coupe(el); if (z) { const zr = z.getBoundingClientRect(); if (r.bottom <= zr.top || r.top >= zr.bottom) continue; }
    const cs = getComputedStyle(el);
    const c = lire(cs.color); const f = fond(el);
    const rr = ratio(c.rgb, f);
    const px = parseFloat(cs.fontSize), gras = parseInt(cs.fontWeight, 10) >= 700;
    const seuil = px >= 24 || (px >= 18.66 && gras) ? 3 : 4.5;
    contrastes[cs.color + ' sur rgb(' + f.join(', ') + ')'] = Math.round(rr * 100) / 100;
    if (rr < seuil) pb.push('contraste insuffisant ' + rr.toFixed(2) + ' (seuil ' + seuil + ') : ' + decrit(el));
  }
  return { cadre: [Math.round(boite.width), Math.round(boite.height)], pb, tactiles, contrastes };
}

(async () => {
  const sortie = process.argv[2];
  if (!sortie) { console.error('usage : node docs/design/apercus/capturer-passager.js <dossier de sortie> [--lot=annulation] [--sans-outfit]'); process.exit(2); }
  const sansOutfit = process.argv.includes('--sans-outfit');
  const lotArg = (process.argv.find((a) => a.startsWith('--lot=')) || '--lot=tout').slice(6);
  const aJouer = CAPTURES.filter((c) => lotArg === 'tout' || c.lot === lotArg);
  if (!aJouer.length) { console.error('lot inconnu : ' + lotArg); process.exit(2); }
  fs.mkdirSync(sortie, { recursive: true });
  const navigateur = await chromium.launch({ args: ['--allow-file-access-from-files'] });
  const page = await navigateur.newPage({ viewport: { width: 1700, height: 1000 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));
  let echecs = 0;
  const rapport = [];
  for (const cap of aJouer) {
    await page.goto(PROTOTYPE + '#' + cap.hash);
    await page.reload();
    await page.waitForSelector('.appareil');
    if (!sansOutfit) {
      await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
      await page.evaluate(() => document.fonts.ready);
    }
    await page.addStyleTag({ content: '.appareil.app-tel { width: 360px !important; height: 800px !important; box-shadow: none !important; border-radius: 0 !important; } .echelle { transform: none !important; width: 360px !important; } .spinner { animation: none !important; }' });
    if (cap.horsLigne) await page.click('[data-net]');
    const agir = async (a) => { if (typeof a === 'string') await page.click(a); else await page.fill(a.fill[0], a.fill[1]); };
    for (const a of cap.clics || []) await agir(a);
    if (cap.variante != null) await page.click(VAR(cap.variante));
    if (cap.evt) await page.click('[data-evt]');
    for (const a of cap.suite || []) await agir(a);
    if (cap.evtFin) await page.click('[data-evt]');
    await page.waitForSelector('.appareil.app-tel');
    if (cap.texte) {
      // Taille de texte à N × : chaque élément qui porte du texte voit sa taille multipliée (les boîtes de hauteur fixe restent)
      await page.evaluate((k) => {
        const app = document.querySelector('.appareil.app-tel');
        const els = Array.from(app.querySelectorAll(app.querySelector('.p-wave, .volet-arrivee') ? '.p-wave *, .volet *, .dialogue *' : '.p-plein *')).filter((e) => !e.closest('svg') && Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim()));
        const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
        els.forEach((e, i) => { e.style.fontSize = (tailles[i] * k) + 'px'; });
      }, cap.texte);
      await page.addStyleTag({ content: '.appareil.app-tel .btn { height: auto; min-height: 60px; padding-top: 10px; padding-bottom: 10px; } .appareil.app-tel .motif { height: auto; }' });
    }
    if (cap.clavier) {
      await page.evaluate(() => { document.querySelector('.appareil.app-tel').classList.add('clavier-sim'); });
      await page.focus('#note-comm');
      // Comme `Scrollable.ensureVisible` avec une marge de 24 dp : le champ entier (bordure comprise) reste au-dessus de l'indice de défilement
      await page.evaluate(() => { const z = document.querySelector('.ann-defile'), c = document.querySelector('.champ.zone'); if (z && c) { const d = c.getBoundingClientRect().bottom + 24 - z.getBoundingClientRect().bottom; if (d > 0) z.scrollTop += d; } });
    }
    if (cap.defiler === 'fin') await page.evaluate(() => { document.querySelectorAll('.appareil.app-tel .ann-defile').forEach((z) => { z.scrollTop = z.scrollHeight; }); });
    await page.mouse.move(0, 0);
    await page.waitForTimeout(250);
    const res = await page.evaluate(controleDansLaPage, { L, H, texte: !!cap.texte });
    const nom = cap.f + '.png';
    await page.locator('.appareil.app-tel').screenshot({ path: path.join(sortie, nom), animations: 'disabled' });
    const ok = res.cadre[0] === L && res.cadre[1] === H && res.pb.length === 0;
    if (!ok) echecs++;
    rapport.push({ nom, ok, res });
    console.log((ok ? 'OK    ' : 'ECHEC ') + nom + '  cadre ' + res.cadre.join(' × '));
    res.pb.forEach((p) => console.log('      - ' + p));
  }
  let pire = null;
  rapport.forEach((r) => Object.entries(r.res.contrastes).forEach(([k, v]) => { if (!pire || v < pire.v) pire = { v, k, f: r.nom }; }));
  if (pire) console.log('Contraste le plus faible : ' + pire.v + ' (' + pire.k + ') dans ' + pire.f);
  if (process.env.FIDJU_DETAIL) {
    const couples = {};
    rapport.forEach((r) => Object.entries(r.res.contrastes).forEach(([k, v]) => { couples[k] = v; }));
    Object.entries(couples).sort((x, y) => x[1] - y[1]).forEach(([k, v]) => console.log(v.toFixed(2) + '  ' + k));
  }
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console du prototype :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
