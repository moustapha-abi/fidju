# Page du proche (`partage/`)

Page web ouverte par le lien de partage du trajet (L1-RID-04, issue #822, ADR 0097). Adresse :
`https://<sous-domaine>/#<jeton>`. La page lit le jeton après `#`, appelle
`GET /api/v1/shared-rides/{shareToken}` **sur sa propre origine** et montre le statut, le prénom du
chauffeur, le tricycle, la plaque et l'heure du relevé de la dernière position. Pas de temps réel :
bouton « Actualiser ». Pas de carte dans cette première partie.

HTML, CSS et TypeScript, sans cadriciel ni empaqueteur : rien n'est chargé en dehors des fichiers de
`dist/` et de la route ci-dessus.

## Commandes

Node de la version de `engines` (`package.json`).

| Commande | Effet |
| --- | --- |
| `npm ci` | installe les outils |
| `npm start` | construit puis sert la page et le bouchon sur `http://127.0.0.1:4300/#bouchon-acceptee` |
| `npm run lint` | ESLint et contrôle des types |
| `npm test` | tests unitaires (Vitest), construction comprise |
| `npm run build` | construit `dist/`, à servir à la racine du sous-domaine |
| `npm run captures` | captures à 360 et 1280 px dans `docs/design/captures/2027-01-02-page-du-proche/` et contrôles (Playwright et Chromium du poste) ; autre dossier : `npm run captures -- <dossier>` |

## Organisation

| Chemin | Contenu |
| --- | --- |
| `index.html`, `style.css` | gabarit et charte ; les `{{clés}}` sont remplacées à la construction |
| `src/textes.fr.ts` | tous les textes (français seul, ADR 0057) |
| `src/` | jeton, appel, lecture de la réponse, choix de l'écran, affichage |
| `public/` | logo et icônes, copies exactes de ceux de `site/` (contrôlé par un test) |
| `bouchon/` | réponses fictives pour le développement et les tests ; jamais dans `dist/` |

Jetons du bouchon : `bouchon/reponses.js` (un par état ; tout autre jeton donne le lien
indisponible).

## Pour la mise en ligne (agent `devops`, ADR 0097)

La page porte déjà une politique de contenu (`<meta>`) et `referrer: no-referrer`. Le frontal doit
poser les en-têtes du point 1 de l'ADR (dont `frame-ancestors 'none'`, qu'une balise `<meta>` ne
peut pas porter, et `Cache-Control: no-store` sur la page), ne router que
`GET /api/v1/shared-rides/*` vers le cœur et masquer le jeton dans ses journaux.

La page ne s'ouvre pas au public avant l'alignement de la politique de confidentialité (ADR 0097,
point 3).
