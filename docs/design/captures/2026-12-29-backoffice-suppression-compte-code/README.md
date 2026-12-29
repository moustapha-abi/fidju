# Captures de la suppression du compte passager au back-office

Story L1-ACC-03, maquettes `captures/2026-12-28-backoffice-suppression-compte/` (proposition 78). Branche `lot1/backoffice-suppression-compte`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le script de capture (Playwright), avec des données fictives. Horloge réglée au 23 octobre 2026, 10:24, comme les maquettes. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-liste-des-demandes-1280x800.png` | Support : recherche et suivi |
| `02-compte-trouve-1280x800.png` | Compte trouvé |
| `03-volet-a-completer-1280x800.png` | Volet à compléter |
| `04-volet-pret-1280x800.png` | Volet prêt |
| `05-suppression-lancee-1280x800.png` | Suppression lancée |
| `06-demande-recue-1280x800.png` | Demande à l'état « Reçue » |
| `07-refus-course-en-cours-1280x800.png` | Refus : course en cours |
| `07b-refus-course-non-payee-1280x800.png` | Refus : course non payée |
| `08-erreur-serveur-1280x800.png` | Erreur du serveur |
| `09-reponse-non-recue-1280x800.png` | Réponse non reçue |
| `10-aucun-compte-1280x800.png` | Aucun compte |
| `11-numero-incomplet-1280x800.png` | Numéro incomplet |
| `12-liste-en-echec-1280x800.png` | Liste en échec |
| `13-liste-vide-1280x800.png` | Liste vide |
| `14-role-operateur-refus-1280x800.png` | Opérateur : refus, sans appel à l'API |

## Écarts aux maquettes

- Champ « Courriel reçu le » ajouté au volet : le contrat exige `receivedAt`. La consigne « pour continuer » le cite. Le format affiché est celui du navigateur.
- Numéro toujours masqué dans le suivi, y compris à l'état « Reçue » (capture 06) : le contrat ne rend jamais le numéro entier.
- En-tête, menu et tailles de texte : ceux du back-office livré. Le tableau se poursuit sous la ligne de flottaison.
- « Retour à l'accueil » sous le refus, comme sur les autres refus du back-office.

## Limites de ces captures

- Barre de défilement verticale masquée. Contrôle à part à 1265 px de large : aucune colonne rognée ; la page défile de 15 px (largeur minimale de 1280 px commune au back-office).
- Lecteur d'écran et ordre du focus au clavier non vérifiés dans un vrai navigateur.
