// Captures de chaque état de la page construite, sur le bouchon (réponses et fond de carte
// fictifs), à 360 × 800 et 1280 × 800 en densité 2, avec contrôle des débordements, des zones
// tactiles, des contrastes, de la présence de la carte, des adresses appelées et de la console. Playwright et Chromium sont ceux du poste : `npm run captures [dossier]`.
import { mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { creerServeur } from './serveur.mjs';

const { chromium } = createRequire(import.meta.url)('playwright');
const racine = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const sortie =
  process.argv[2] ?? join(racine, 'docs', 'design', 'captures', '2027-01-02-page-du-proche-carte');
mkdirSync(sortie, { recursive: true });

const API = '**/api/v1/shared-rides/*';
const ETATS = [
  { nom: '01-chauffeur-en-route', jeton: 'bouchon-acceptee', carte: true },
  { nom: '02-chauffeur-sur-place', jeton: 'bouchon-sur-place', carte: true },
  { nom: '03-course-en-cours', jeton: 'bouchon-en-course', carte: true },
  { nom: '04-position-indisponible', jeton: 'bouchon-sans-position' },
  {
    nom: '05-actualisation-en-echec',
    jeton: 'bouchon-acceptee',
    carte: true,
    async apres(page) {
      await page.route(API, (route) => route.fulfill({ status: 500, body: '{}' }));
      await page.click('#relire');
      await page.waitForSelector('.msg-err');
    },
  },
  {
    nom: '06-sans-reseau',
    jeton: 'bouchon-acceptee',
    carte: true,
    async apres(page) {
      await page.context().setOffline(true);
      await page.waitForSelector('.msg-hl');
    },
  },
  { nom: '07-en-attente-de-chauffeur', jeton: 'bouchon-recherche' },
  { nom: '08-course-terminee', jeton: 'bouchon-terminee' },
  { nom: '09-course-annulee', jeton: 'bouchon-course-annulee' },
  { nom: '10-lien-indisponible', jeton: 'bouchon-lien-inconnu' },
  {
    nom: '11-chargement',
    jeton: 'bouchon-acceptee',
    avant: (page) => page.route(API, () => undefined),
    attendre: '.spinner',
  },
  { nom: '12-chargement-impossible', jeton: 'bouchon-erreur-serveur' },
];

function controler() {
  const pb = [];
  const lum = (c) => {
    const [r, g, b] = c.map((v) =>
      v / 255 <= 0.03928 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4,
    );
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const lire = (c) => c.match(/[\d.]+/g).map(Number);
  const fond = (el) => {
    for (let n = el; n; n = n.parentElement) {
      const c = lire(getComputedStyle(n).backgroundColor);
      if (c.length < 4 || c[3] > 0.99) return c.slice(0, 3);
    }
    return [255, 255, 255];
  };
  if (document.documentElement.scrollWidth > document.documentElement.clientWidth)
    pb.push('défilement horizontal');
  for (const el of document.querySelectorAll('button, a')) {
    const r = el.getBoundingClientRect();
    if (r.height < 48 || r.width < 48) pb.push(`zone tactile trop petite : ${el.textContent}`);
  }
  for (const el of document.querySelectorAll('body *:not(.hors-ecran):not(button:disabled *)')) {
    const propre = [...el.childNodes].some((n) => n.nodeType === 3 && n.nodeValue.trim());
    if (!propre || !el.getClientRects().length || el.closest('button:disabled, noscript')) continue;
    const s = getComputedStyle(el);
    const a = lum(lire(s.color).slice(0, 3));
    const b = lum(fond(el));
    const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    const grand = parseFloat(s.fontSize) >= 24;
    if (ratio < (grand ? 3 : 4.5)) pb.push(`contraste ${ratio.toFixed(2)} : ${el.textContent}`);
  }
  return pb;
}

const serveur = creerServeur();
await new Promise((pret) => serveur.listen(0, '127.0.0.1', pret));
const origine = `http://127.0.0.1:${serveur.address().port}`;
const navigateur = await chromium.launch();
const echecs = [];

for (const [largeur, etat] of [360, 1280].flatMap((l) => ETATS.map((e) => [l, e]))) {
  // Texte à 100 % (capturé) puis à 200 % (contrôlé seulement).
  for (const taille of [100, 200]) {
    const contexte = await navigateur.newContext({
      viewport: { width: largeur, height: 800 },
      deviceScaleFactor: 2,
      locale: 'fr-FR',
      timezoneId: 'Europe/Paris',
      bypassCSP: false,
    });
    const page = await contexte.newPage();
    const signaler = (message) => echecs.push(`${etat.nom} (${largeur} px) à ${taille} % : ${message}`);
    page.on('pageerror', (e) => signaler(String(e)));
    page.on('console', (m) => {
      // Les réponses 404 et 500 du bouchon sont voulues : Chromium les note dans la console.
      if (m.type() === 'error' && !m.text().startsWith('Failed to load resource'))
        signaler(m.text());
    });
    contexte.on('request', (requete) => {
      if (!requete.url().startsWith(`${origine}/`)) signaler(`tiers appelé : ${requete.url()}`);
      if (requete.url().includes('/api/') && requete.headers()['referer'])
        signaler('en-tête Referer envoyé au cœur');
    });
    await etat.avant?.(page);
    await page.goto(`${origine}/#${etat.jeton}`);
    await page.waitForSelector(etat.attendre ?? '#contenu > div:not(:has(.spinner))');
    const carteDessinee = () => page.waitForSelector('.pw-plan[data-prete]', { timeout: 15_000 });
    if (etat.carte) await carteDessinee();
    await etat.apres?.(page);
    if ((await page.locator('.pw-plan canvas').count()) !== (etat.carte ? 1 : 0))
      signaler(etat.carte ? 'carte absente' : 'carte inattendue');
    await page.evaluate(() => document.fonts.ready);
    if (taille === 200) {
      await page.evaluate(() => {
        document.documentElement.style.fontSize = '200%';
      });
    }
    (await page.evaluate(controler)).forEach(signaler);
    if (taille === 100) {
      await page.mouse.move(0, 0);
      await page.screenshot({
        path: join(sortie, `${etat.nom}-${largeur}.png`),
        animations: 'disabled',
        fullPage: true,
      });
    }
    await contexte.close();
  }
}

await navigateur.close();
serveur.close();
if (echecs.length) {
  console.error(echecs.join('\n'));
  process.exit(1);
}
console.log(`${2 * ETATS.length} captures dans ${sortie}, contrôles passés.`);
