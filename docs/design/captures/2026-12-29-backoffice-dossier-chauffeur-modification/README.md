# Captures du dossier du chauffeur au back-office (partie 3 : modification et suppression d'une pièce)

Story L1-DRV-03, maquette #828 (proposition 76 de `docs/design/README.md`). Branche `lot1/backoffice-dossier-chauffeur-modification`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak et l'API sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO »). Horloge réglée au 28 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-dossier-actions` | « Consulter », « Modifier », « Supprimer » (la photo ne se modifie pas) |
| `02-fiche-piece-actions` | Fiche d'une pièce avec ses actions |
| `03-modifier` | Volet de modification, sans changement |
| `04-modification-sans-date` | Date d'expiration du permis effacée |
| `05-modification-sans-reseau` | Réseau coupé avant l'envoi |
| `06-modification-refusee` | Refus `409` du serveur |
| `07-modification-non-confirmee` | Réponse non reçue : saisie verrouillée, « Réessayer » renvoie la même demande, « Actualiser le dossier » permet de relire avant de changer |
| `08-modification-non-confirmee-sans-reseau` | Réponse non reçue puis réseau coupé : renvoi et actualisation inactifs |
| `09-dossier-piece-modifiee` | Confirmation de modification |
| `10-suppression-confirmation` | Demande de confirmation |
| `11-suppression-sans-reseau` | Réseau coupé avant la confirmation |
| `12-suppression-en-cours` | Suppression en cours, volet non refermable |
| `13-suppression-erreur-serveur` | Erreur du serveur |
| `14-suppression-non-confirmee` | Réponse non reçue |
| `15-suppression-non-confirmee-sans-reseau` | Réponse non reçue puis réseau coupé : renvoi et actualisation inactifs |
| `16-dossier-ferme-sans-reseau` | Volet refermé sans réseau : le dossier déjà lu reste affiché |
| `17-piece-deja-supprimee` | `404` à la suppression |
| `18-piece-deja-supprimee-sans-reseau` | `404` puis réseau coupé : actualisation inactive |
| `19-dossier-piece-supprimee` | Confirmation de suppression |

Contrôles du script : aucun débordement horizontal, boutons et champs d'au moins 48 px, logo officiel chargé, aucune clé non traduite, aucune erreur de console autre que les réponses simulées, contraste des textes actifs du volet d'au moins 4,5 : 1 (le plus faible mesuré : 5,22 : 1).

## Limites de ces captures

- Données et réponses simulées : aucun essai contre le cœur.
- Contrastes non mesurés hors du volet ; zoom à 200 %, lecteur d'écran et parcours au clavier non vérifiés.
