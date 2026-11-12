# Captures : écran de connexion du chauffeur en portrait

Issue #301 (première pull request), ADR 0056 (téléphone en portrait) et ADR 0055, décision 3 (zone des champs = page Keycloak intégrée). Captures de l'écran `c_connexion` du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives (matricule DEMO-002, plaque DEMO-ZG-02). Textes wolof à relire par un locuteur natif.

| Fichier | État |
| --- | --- |
| `01-connexion-nominal-fr.png`, `-wo.png` | Écran nominal |
| `02-connexion-echec-fr.png`, `-wo.png` | Échec : message neutre, champs cerclés de rouge |
| `03-connexion-trop-d-essais-fr.png`, `-wo.png` | Blocage temporaire : champs et bouton désactivés, cause dite au-dessus du bouton |
| `04-connexion-sans-reseau-fr.png`, `-wo.png` | Sans réseau : page Keycloak non chargée, message natif et bouton « Réessayer » |
| `05-connexion-zone-keycloak-fr.png` | Repère de prototype : cadre pointillé autour de la zone servie par Keycloak |
| `06-connexion-apres-fermeture-du-service-fr.png` | Retour à la connexion après la fermeture du service |
| `07-connexion-clavier-ouvert-fr.png` | Champ actif : la partie native se replie sur logo et bascule de langue |

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier>` : le script joue chaque état, contrôle (cadre 360 × 800, aucun débordement ni défilement, zones tactiles : champs 64 dp, bouton principal 72 dp, bascule et « Afficher » 48 dp, contraste WCAG AA de chaque texte) et échoue au moindre écart. Résultat : 11 captures, aucune erreur, aucune erreur de console. Contrôle aussi passé avec la police de repli (`--sans-outfit`).
