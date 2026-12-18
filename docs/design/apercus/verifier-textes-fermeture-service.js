// Contrôle des textes d'interface du parcours 8 (fermeture d'un service oublié, issue #735).
//
// Usage (depuis la racine du dépôt) : node docs/design/apercus/verifier-textes-fermeture-service.js
//
// 1. Chaque clé bo.fs.* utilisée dans ecrans-fermeture-service.js et parcours-fermeture-service.js existe dans i18n.js.
// 2. Chaque clé bo.fs.* de i18n.js est utilisée (aucune orpheline).
// 3. Dans ecrans-fermeture-service.js, aucun texte français d'interface en dur : une fois les balises retirées, les littéraux
//    ne contiennent que des signes, des identifiants, des unités ou des données fictives de la liste ci-dessous.
//    Une valeur d'attribut lisible (aria-label, title, alt, placeholder, data-toast) écrite en dur est refusée, hors alt="FIDJU".
// Code de retour 1 si un contrôle échoue.

const fs = require('fs');
const path = require('path');

const JS = path.resolve(__dirname, '..', 'prototype', 'js');
const lire = (f) => fs.readFileSync(path.join(JS, f), 'utf8');
const i18n = lire('i18n.js');
const ecrans = lire('ecrans-fermeture-service.js');
const parcours = lire('parcours-fermeture-service.js');

/* Données fictives et formats autorisés en dur (voir le commentaire d'en-tête de ecrans-fermeture-service.js). */
const DONNEES = new Set([
  'Pape DÉMO', 'Modou DÉMO', 'Lamine DÉMO', 'Gestionnaire démo', 'Administrateur démo', 'GD', 'AD',
  '77 000 00 03', 'DEMO-ZG-01', 'DEMO-ZG-02', 'DEMO-ZG-03', 'FIDJU', 'FLEET_MANAGER', 'DRIVER',
  '18/12/2026 · 07:04', '18/12/2026 · 15:10', '18/12/2026 · 07:02', '17/12/2026 · 15:09', '17/12/2026 · 07:03',
  '18/12/2026 · 18:43', '18/12/2026 · 18:31', '18/12/2026 · 15:06', '17/12/2026 · 21:01', '17/12/2026 · 15:04',
  '11 h 39', '11 h 27', '8 h 04', '5 h 52', '8 h 01', '18:43', '18:50', '18:58', '7f3a91c2', 'b04e5d18',
  '18/12 · 07:04 – ', '17/12 · 15:09 – 21:01', 'fr-FR',
]);

const erreurs = [];

/* 1 et 2 : clés */
const cle = /bo\.fs\.[A-Za-z0-9_.]+/g;
const definies = new Set();
for (const l of i18n.split('\n')) { const m = l.match(/^\s*'(bo\.fs\.[^']+)'\s*:/); if (m) definies.add(m[1]); }
const utilisees = new Set([...(ecrans.match(cle) || []), ...(parcours.match(cle) || [])]);
for (const k of utilisees) if (!definies.has(k)) erreurs.push('clé absente de i18n.js : ' + k);
for (const k of definies) if (!utilisees.has(k)) erreurs.push('clé orpheline : ' + k);
/* Les clés communes réutilisées doivent exister aussi */
for (const k of new Set([...(ecrans + parcours).matchAll(/'((?:commun|proto)\.[A-Za-z0-9_.]+)'/g)].map((m) => m[1]))) {
  if (!new RegExp("'" + k.replace(/\./g, '\\.') + "'\\s*:").test(i18n)) erreurs.push('clé commune absente : ' + k);
}

/* 3 : littéraux de texte français en dur dans ecrans-fermeture-service.js */
const sansCommentaires = ecrans.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
const litteraux = [];
const re = /'((?:[^'\\\n]|\\.)*)'/g;
let m;
while ((m = re.exec(sansCommentaires))) litteraux.push(m[1].replace(/\\u([0-9a-fA-F]{4})/g, (_, h) => String.fromCharCode(parseInt(h, 16))));
let controles = 0;
for (const l of litteraux) {
  controles++;
  if (DONNEES.has(l)) continue;
  // attributs lisibles écrits en dur
  for (const a of l.matchAll(/\b(aria-label|title|alt|placeholder|data-toast)="([^"]*)"/g)) {
    if (a[2] && !/^[\s']*$/.test(a[2]) && !(a[1] === 'alt' && a[2] === 'FIDJU')) erreurs.push('attribut ' + a[1] + ' en dur : "' + a[2] + '"');
  }
  if (/^(?:bo|commun|proto)\.[A-Za-z0-9_.]+$/.test(l)) continue; // clé de traduction
  /* Retire les balises, y compris les fragments coupés par une concaténation, puis les attributs restants */
  const texte = l.replace(/<[^>]*>?/g, ' ').replace(/^[^<>]*>/, ' ').replace(/&[a-z]+;/g, ' ').replace(/^\s*"/, ' ')
    .replace(/[A-Za-z-]+="[^"]*"/g, ' ').replace(/[A-Za-z-]+="[^"\s]*$/, ' ').replace(/^\s*"?[^\sA-Za-zÀ-ÿ]*[A-Za-z-]+="?\s*$/, ' ').trim();
  if (!texte) continue;
  if (/^[A-Za-z0-9_\-.:#\/\[\]=,()"]+$/.test(texte)) continue; // identifiant, classe, nom d'action ou de rôle, attribut sans valeur lisible
  if (/^[^A-Za-zÀ-ÿ]+$/.test(texte)) continue; // signes, chiffres, séparateurs
  erreurs.push('texte en dur : "' + l.slice(0, 80) + '"');
}

console.log('Clés bo.fs.* définies : ' + definies.size + ' · utilisées : ' + utilisees.size + ' · littéraux examinés : ' + controles);
if (erreurs.length) { console.log('ÉCHEC (' + erreurs.length + ')'); erreurs.forEach((e) => console.log(' - ' + e)); process.exit(1); }
console.log('OK : aucune clé absente ni orpheline, aucun texte français d\'interface en dur.');
