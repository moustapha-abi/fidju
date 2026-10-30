// Aperçus de l'app passager pour le site public fidju.sn, rendus depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer.js <dossier de sortie>
//   python3 -I docs/design/apercus/convertir.py <dossier de sortie>
//
// Le premier script ouvre docs/design/prototype/index.html (file://), affiche l'écran demandé du
// parcours 1 à 100 %, retire le fond de la page et l'ombre portée du cadre, et enregistre le
// téléphone avec son cadre noir (PNG à fond transparent, 560 px de large). Le second produit les
// fichiers WebP du site (site/images/apercu-*.webp, 280 et 560 px de large).
//
// Données affichées : celles du prototype, toutes fictives (chauffeur « Modou », plaque DEMO-ZG-02).

const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const ECRANS = [
  { fichier: 'apercu-commande.png', etape: 'p1/prix' },  // prix et paiement : 500 FCFA
  { fichier: 'apercu-suivi.png', etape: 'p1/vers' },     // suivi : le chauffeur arrive
];
const CADRE = 14;      // anneau noir de 12 px et liseré de 2 px du cadre de téléphone du prototype
const LARGEUR = 560;   // largeur de sortie, en pixels

(async () => {
  const sortie = process.argv[2];
  if (!sortie) {
    console.error('usage : node docs/design/apercus/capturer.js <dossier de sortie>');
    process.exit(2);
  }
  const navigateur = await chromium.launch();
  const largeurCss = 390 + 2 * CADRE;
  const page = await navigateur.newPage({
    viewport: { width: 1600, height: 1100 },
    deviceScaleFactor: LARGEUR / largeurCss,
  });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));

  for (const ecran of ECRANS) {
    await page.goto(PROTOTYPE + '#' + ecran.etape);
    await page.waitForSelector('.appareil.app-tel');
    await page.addStyleTag({
      content: [
        'html, body { background: transparent !important; }',
        'body *:not(.appareil):not(.appareil *) { background: transparent !important; background-image: none !important; }',
        '.appareil.app-tel { box-shadow: 0 0 0 12px #141414, 0 0 0 14px #44463F !important; }',
      ].join('\n'),
    });
    await page.waitForTimeout(600);
    const boite = await page.locator('.appareil.app-tel').boundingBox();
    if (Math.round(boite.width) !== 390 || Math.round(boite.height) !== 844) {
      throw new Error(`cadre du téléphone à ${boite.width} × ${boite.height}, 390 × 844 attendu`);
    }
    await page.screenshot({
      path: path.join(sortie, ecran.fichier),
      omitBackground: true,
      animations: 'disabled',
      clip: { x: boite.x - CADRE, y: boite.y - CADRE, width: largeurCss, height: 844 + 2 * CADRE },
    });
    console.log(`${ecran.etape} -> ${ecran.fichier}`);
  }
  await navigateur.close();
  if (erreurs.length) {
    console.error('Erreurs dans la console du prototype :\n' + erreurs.join('\n'));
    process.exit(1);
  }
})();
