# Page de connexion du chauffeur servie par Keycloak (thème `fidju`, issue #294)

Captures de la zone web seule (390 x 800 px, rendu 2x, Chrome), produites par `infra/scripts/verifier-connexion-navigateur.mjs` sur un Keycloak 26.7.5 de développement. La partie native au-dessus de la vue web n'y figure pas. Aucune capture n'a été prise sur un appareil Android : à faire en recette.

| Fichier | État |
| --- | --- |
| `01-connexion-nominal-fr.png` | Écran de connexion |
| `02-connexion-echec-fr.png` | Matricule ou mot de passe incorrect (même page pour tout échec) |
| `03-connexion-trop-d-essais-fr.png` | « Trop d'essais » : champs et « Afficher » désactivés |
| `04-mot-de-passe-initial-fr.png` | Choix du mot de passe initial |
| `05-mot-de-passe-initial-erreur-fr.png` | Deux mots de passe différents |
| `08-mot-de-passe-affiche-fr.png` | « Afficher » touché : mot de passe visible |

Pour les refaire : `infra/scripts/essayer-connexion-chauffeur.sh … --navigateur --captures <dossier>` (voir `infra/README.md`).
