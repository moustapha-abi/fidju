# Captures du dossier du chauffeur au back-office (partie 1 : liste et consultation)

Story L1-DRV-03, proposition 76 de `docs/design/README.md` (choix A, maquette #828). Branche `lot1/backoffice-dossier-chauffeur`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO », pièce « SPÉCIMEN FICTIF »). Horloge réglée au 28 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-chauffeurs-colonne-dossier-1280x800.png` | Gestionnaire : colonne « Dossier » de la liste des chauffeurs |
| `02-chauffeurs-operateur-sans-dossier-1280x800.png` | Opérateur : pas de colonne |
| `03-dossier-1280x800.png` | Dossier, pièces remplacées repliées |
| `04-dossier-pieces-remplacees-1280x800.png` | Pièces remplacées dépliées |
| `05-dossier-permis-expire-1280x800.png` | Permis expiré |
| `06-dossier-vide-1280x800.png` | Dossier vide |
| `07-dossier-chargement-1280x800.png` | Chargement |
| `08-dossier-sans-reseau-1280x800.png` | Sans réseau |
| `09-dossier-erreur-serveur-1280x800.png` | Erreur du serveur |
| `10-dossier-acces-refuse-1280x800.png` | Refus 403, sans donnée du chauffeur |
| `11-fiche-piece-1280x800.png` | Fiche d'une pièce |
| `12-fichier-affiche-1280x800.png` | Image affichée après « Voir le fichier » |
| `13-fichier-echec-1280x800.png` | Fichier non lu |
| `14-fiche-pdf-telechargee-1280x800.png` | PDF : téléchargement et avertissement |
| `15-zoom-200-dossier-1280x800.png` | Zoom 200 % (fenêtre de 640 × 400, page défilée) |
| `16-fiche-piece-introuvable-1280x800.png` | Pièce déjà supprimée : « Actualiser le dossier » |

## Limites de ces captures

- Zoom à 200 % reproduit par une fenêtre de 640 × 400 en densité 2, et non par le zoom du navigateur. Sous 1280 px de large, la page défile horizontalement.
- Lecteur d'écran et ordre du focus au clavier non vérifiés dans un vrai navigateur.
