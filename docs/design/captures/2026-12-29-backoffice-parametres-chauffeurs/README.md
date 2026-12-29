# Captures : écran « Paramètres des chauffeurs »

Story L1-DRV-04 (issues #147 et #838), partie back-office. Branche `lot1/backoffice-parametres-chauffeurs`. Aucune maquette propre à cet écran dans `docs/design/` : il reprend le gabarit des « Réglages d'attribution ».

Back-office Angular (build de production), 1280 px de large en densité 2, fenêtre ajustée à la hauteur de la page, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le navigateur de capture (Playwright). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-jamais-saisis-admin-1280` | Administrateur, `404 DRIVER_SETTINGS_NOT_SET` : formulaire vide |
| `02-jamais-saisis-gestionnaire-1280` | Gestionnaire de flotte, jamais saisis |
| `03-lecture-seule-gestionnaire-1280` | Gestionnaire de flotte : valeurs en lecture seule |
| `04-saisie-admin-1280` | Administrateur : valeurs en vigueur et formulaire prérempli |
| `05-erreur-de-borne-admin-1280` | Préavis à 0 et tolérance à -1, refusés par l'écran |

## Limites de ces captures

- L'écran attend la route du cœur de la pull request #862 (`getDriverSettings`, `updateDriverSettings`), non fusionnée à la date des captures.
- Valeurs d'exemple (111 jours, 222 minutes) et compte « DÉMO » : ni décidés ni recommandés.
- Données et réponses simulées : aucun essai contre le cœur.
- Contrastes non mesurés, zoom à 200 %, lecteur d'écran et ordre du focus au clavier non vérifiés.
