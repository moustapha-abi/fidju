# Captures : écran de connexion du chauffeur en portrait

Issue #301 (première pull request), ADR 0056 (téléphone en portrait) et ADR 0055, décision 3 (zone des champs = page Keycloak intégrée). Captures de l'écran `c_connexion` du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives (matricule DEMO-002, plaque DEMO-ZG-02). Français seul (ADR 0057) : aucune bascule de langue. Libellé « Matricule » et mot « téléphone » dans les textes du chauffeur (arbitrage du 12 novembre 2026, ADR 0058) ; tailles tactiles 64, 72 et 96 dp confirmées.

| Fichier | État |
| --- | --- |
| `01-connexion-nominal-fr.png` | Écran nominal |
| `02-connexion-echec-fr.png` | Échec : message neutre, champs cerclés de rouge |
| `03-connexion-trop-d-essais-fr.png` | Blocage temporaire : champs et bouton désactivés, cause dite au-dessus du bouton |
| `04-connexion-sans-reseau-fr.png` | Sans réseau : page Keycloak non chargée, message natif et bouton « Réessayer » |
| `05-connexion-zone-keycloak-fr.png` | Repère de prototype : cadre pointillé autour de la zone servie par Keycloak |
| `06-connexion-apres-fermeture-du-service-fr.png` | Retour à la connexion après la fermeture du service |
| `07-connexion-clavier-ouvert-fr.png` | Champ actif : la partie native se replie sur logo et bascule de langue |

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier>` : le script joue chaque état, contrôle (cadre 360 × 800, aucun débordement ni défilement, zones tactiles : champs 64 dp, bouton principal 72 dp, bascule et « Afficher » 48 dp, contraste WCAG AA de chaque texte) et échoue au moindre écart. Résultat : 7 captures, aucune erreur, aucune erreur de console. Contrôle aussi passé avec la police de repli (`--sans-outfit`).
