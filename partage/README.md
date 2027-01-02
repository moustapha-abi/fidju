# Page du proche (`partage/`)

Page web ouverte par le lien de partage du trajet (L1-RID-04, issue #822, ADR 0097). Adresse :
`https://<sous-domaine>/#<jeton>`. La page lit le jeton après `#`, appelle
`GET /api/v1/shared-rides/{shareToken}` **sur sa propre origine** et montre le statut, le prénom du
chauffeur, le tricycle, la plaque, la carte de la dernière position du tricycle et l'heure de son
relevé. Pas de temps réel : bouton « Actualiser ».

HTML, CSS et TypeScript, sans cadriciel ni empaqueteur : rien n'est chargé en dehors des fichiers de
`dist/`, de la route ci-dessus et du fond de carte `/carte/*`, sur la même origine.

## Carte

- Affichée seulement quand la réponse porte une position et son heure. Sans position (course sans
  chauffeur, position pas encore reçue, course terminée ou annulée, lien arrêté) : pas de carte.
- Carte à regarder, sans déplacement ni zoom (elle ne retient pas le défilement du téléphone),
  centrée sur le tricycle au zoom 15 ; « Actualiser » déplace le marqueur et recentre.
- Si elle ne peut pas être dessinée (WebGL absent, fichiers ou fond de carte injoignables), la page
  garde l'heure du relevé seule et retente à l'actualisation suivante.
- MapLibre GL JS, PMTiles et les styles Protomaps sont des dépendances npm aux versions du
  back-office, copiées telles quelles dans `dist/vendor/` (licences jointes) et chargées à la
  première carte. Environ 1,7 Mo avant compression.
- Fond de carte de FIDJU (`infra/recette/README.md`, « Fond de carte ») : `/carte/ziguinchor.pmtiles`
  et `/carte/polices/…`. Attribution OpenStreetMap toujours visible (ODbL).

## Commandes

Node de la version de `engines` (`package.json`).

| Commande | Effet |
| --- | --- |
| `npm ci` | installe les outils |
| `npm start` | construit puis sert la page, le bouchon et un fond de carte fictif sur `http://127.0.0.1:4300/#bouchon-acceptee` |
| `npm run lint` | ESLint et contrôle des types |
| `npm test` | tests unitaires (Vitest), construction comprise |
| `npm run build` | construit `dist/`, à servir à la racine du sous-domaine |
| `npm run captures` | captures à 360 et 1280 px dans `docs/design/captures/2027-01-02-page-du-proche-carte/` et contrôles (Playwright et Chromium du poste) ; autre dossier : `npm run captures -- <dossier>` |

## Organisation

| Chemin | Contenu |
| --- | --- |
| `index.html`, `style.css` | gabarit et charte ; les `{{clés}}` sont remplacées à la construction |
| `src/textes.fr.ts` | tous les textes (français seul, ADR 0057) |
| `src/` | jeton, appel, lecture de la réponse, choix de l'écran, affichage |
| `src/carte/` | fond de carte (style), carte MapLibre, maintien de la carte entre deux affichages |
| `public/` | logo et icônes, copies exactes de ceux de `site/` (contrôlé par un test) |
| `bouchon/` | réponses et fond de carte schématique fictifs (développement, tests, captures) ; jamais dans `dist/` |

Jetons du bouchon : `bouchon/reponses.js` (un par état ; tout autre jeton donne le lien
indisponible).

## Pour la mise en ligne (agent `devops`, ADR 0097)

La page porte déjà une politique de contenu (`<meta>`) et `referrer: no-referrer`. Le frontal doit
poser les en-têtes du point 1 de l'ADR (dont `frame-ancestors 'none'`, qu'une balise `<meta>` ne
peut pas porter, et `Cache-Control: no-store` sur la page) et masquer le jeton dans ses journaux.

Le bloc du sous-domaine sert, et rien d'autre :

| Chemin | Vers |
| --- | --- |
| fichiers de `dist/` (dont `js/` et `vendor/`) | la page ; les `.mjs` avec un type JavaScript (`text/javascript`), sans quoi le navigateur les refuse |
| `GET /api/v1/shared-rides/*` | le cœur |
| `/carte/*` | le service `carte`, comme pour `recette.fidju.sn` (plages `Range`, réponses 206, en-têtes et `log_skip` du bloc actuel) |

Attention à l'en-tête `Content-Security-Policy` posé sur les fichiers de la page : le fil de calcul
de la carte (`vendor/maplibre-gl-worker.mjs`) obéit à la politique reçue **avec son propre
fichier**. `frame-ancestors 'none'` seul convient ; un `default-src 'none'` sur ce fichier, sans
`connect-src 'self'`, viderait la carte.

La page ne s'ouvre pas au public avant l'alignement de la politique de confidentialité (ADR 0097,
point 3).
