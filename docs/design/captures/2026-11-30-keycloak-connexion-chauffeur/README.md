# Page de connexion du chauffeur servie par Keycloak (thème `fidju`, issue #294)

Captures de la zone web seule (720 × 1600 px, soit 360 × 800 dp en rendu 2x, Chrome), produites par `infra/scripts/verifier-connexion-navigateur.mjs` sur un Keycloak 26.7.5 de développement. La partie native au-dessus de la vue web n'y figure pas. Aucune capture n'a été prise sur un appareil Android : à faire en recette.

| Fichier | État |
| --- | --- |
| `01-connexion-nominal-fr.png` | Écran de connexion |
| `02-connexion-echec-fr.png` | Matricule ou mot de passe incorrect (même page pour tout échec) |
| `03-connexion-trop-d-essais-fr.png` | « Trop d'essais » : champs et « Afficher » désactivés |
| `04-mot-de-passe-initial-fr.png` | Choix du mot de passe initial |
| `05-mot-de-passe-initial-erreur-fr.png` | Deux mots de passe différents |
| `08-mot-de-passe-affiche-fr.png` | « Afficher » touché : mot de passe visible |

Numéros réservés, captures à produire par la CI « Pile de recette » (`06`, `07` : page d'erreur du chauffeur avec « Réessayer » et page « connexion expirée » ; `09` : connexion du back-office ; `10-mot-de-passe-initial-politique-fr.png` : refus de la politique de mot de passe sur la page du mot de passe initial) : le dossier ne contient pas ces fichiers tant qu'ils n'ont pas été produits.

**Captures 02 et 03 à refaire.** Elles précèdent le commit 624295e, qui impose `value=""` sur le champ Matricule : elles montrent un matricule prérempli après l'échec, ce qui n'est plus le comportement livré. Elles seront régénérées à la prochaine exécution de la pile de recette (aucun démon Docker disponible pour le faire ici) ; ne pas les prendre comme référence du champ Matricule.

Pour les refaire : `infra/scripts/essayer-connexion-chauffeur.sh … --navigateur --captures <dossier>` (voir `infra/README.md`).
