# Captures du dossier du chauffeur au back-office (partie 2 : ajout d'une pièce)

Story L1-DRV-03, maquette #828 (proposition 76 de `docs/design/README.md`). Branche `lot1/backoffice-dossier-chauffeur-ajout`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO »). Horloge réglée au 28 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-dossier-actions` | Dossier avec « Ajouter une pièce » |
| `02-dossier-vide` | Dossier vide avec son aide |
| `03-ajout-formulaire-vide` | Volet d'ajout |
| `04-ajout-champs-manquants` | Ni fichier ni date d'expiration |
| `05-ajout-formulaire-rempli` | Saisie complète, remplacement annoncé |
| `06-envoi-en-cours` | Envoi en cours, volet non refermable |
| `07-envoi-traitement-occupe` | `503 DOCUMENT_PROCESSING_BUSY`, `Retry-After` de 30 s (valeur fictive) |
| `08-envoi-non-confirme` | Réponse non reçue |
| `09-envoi-erreur-serveur` | Erreur du serveur |
| `10-ajout-fichier-refuse` | `422 DOCUMENT_FILE_INVALID` |
| `11-dossier-piece-ajoutee` | Confirmation d'ajout |
| `12-piece-introuvable` | Pièce supprimée entre-temps, avertissement jaune clair |
| `13-dossier-sans-reseau` | Réseau coupé après la lecture |
| `14-envoi-en-attente-sans-reseau` | Envoi non confirmé puis réseau coupé : renvoi et actualisation inactifs |

Contrôles du script : aucun débordement horizontal, boutons et champs d'au moins 48 px, aucune clé non traduite, aucune erreur de console autre que les réponses simulées.

## Limites de ces captures

- Données et réponses simulées : aucun essai contre le cœur.
- Contrastes non mesurés par ce script, zoom à 200 %, lecteur d'écran et ordre du focus au clavier non vérifiés.
