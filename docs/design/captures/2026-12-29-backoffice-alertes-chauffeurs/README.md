# Captures : alertes chauffeurs au back-office

Stories L1-DRV-03 (issue #823, permis bientôt expiré) et L1-DRV-04 (issue #147, prise de service hors planning), partie back-office. Branche `lot1/backoffice-alertes-chauffeurs`. Aucune maquette de ces alertes dans `docs/design/` : les cartes reprennent « Entretiens dus ».

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le navigateur de capture (Playwright), le temps réel ne répond pas. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-gestionnaire-permis-et-hors-planning-1280` | Gestionnaire de flotte : une alerte de chaque type, à traiter |
| `02-volet-prise-en-charge-permis-1280` | Volet de prise en charge de l'alerte de permis |
| `03-permis-pris-en-charge-1280` | Alerte de permis prise en charge, avec rôle, heure et commentaire |
| `04-volet-prise-en-charge-hors-planning-1280` | Volet de prise en charge de la prise de service hors planning |
| `05-hors-planning-pris-en-charge-retire-1280` | Prise de service hors planning prise en charge, retirée de la liste |
| `06-administrateur-permis-seul-1280` | Administrateur : l'alerte de permis seule |
| `07-etat-vide-avis-1280` | Gestionnaire de flotte : aucune alerte, avec l'avis « pas encore créées » |

L'avis « Les alertes chauffeurs ne sont pas encore créées » figure sur chaque état tant que le cœur ne les crée pas ; les alertes montrées ici sont simulées.

## Limites de ces captures

- Données et réponses simulées : le cœur ne crée pas encore ces alertes, aucun essai contre lui.
- Comptes, chauffeurs et tricycle « DÉMO », dates d'exemple ni décidées ni recommandées.
- Contrastes non mesurés, zoom à 200 %, lecteur d'écran et ordre du focus au clavier non vérifiés.
