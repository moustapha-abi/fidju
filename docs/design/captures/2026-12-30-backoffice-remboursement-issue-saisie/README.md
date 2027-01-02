# Captures : issue d'un remboursement notée par le support (code)

Story L1-PAY-03 (issue #813), partie back-office, saisie dans le volet de la course. Branche
`lot1/backoffice-remboursement-issue-saisie`. Maquette : proposition 80, parcours 17 du prototype.

Back-office Angular (build de production ; captures 03 à 06 et 31 refaites au commit `35c683b9`, les autres au
commit `a45fd796`), 1280 × 800, Chromium, fuseau
`Africa/Dakar`, avec la politique de sécurité du contenu de la recette
(`infra/recette/caddy/Caddyfile`). Keycloak, l'API et le temps réel sont simulés par le navigateur
de capture (Playwright). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.
Données et comptes « DÉMO » fictifs. Le bandeau du support n'existe pas sur ce commit.

| Fichier (`-1280x800.png`) | État |
| --- | --- |
| `01-a-verifier-renvois-en-cours` | « À vérifier », FIDJU redemande encore à Wave : rien à noter |
| `02-a-verifier-a-noter` | « À vérifier », renvois terminés : « Noter l'issue » |
| `03-saisie-incomplete` | Champs obligatoires manquants |
| `04-saisie-remboursee` | Saisie « Wave a remboursé », avec référence et vérification |
| `05-confirmation-remboursee` | Confirmation avant « Effectué » |
| `06-confirmation-non-remboursee` | Confirmation avant « Échec » |
| `07-note-effectue` | Message après l'enregistrement « Effectué » |
| `08-note-effectue-detail` | Remboursement « Effectué » dans le détail de la course |
| `09-note-echec` | Message après l'enregistrement « Échec » |
| `10-note-echec-detail` | Remboursement « Échec » dans le détail, nouvelle tentative possible |
| `11-refus-409` | Refus 409 : plus de saisie attendue |
| `12-erreur-serveur` | Erreur serveur : renvoyer la même saisie |
| `13-reponse-non-recue` | Réponse non reçue : renvoyer la même saisie |
| `14-reseau-coupe` | Réseau coupé : envoi impossible, saisie gardée |

Zoom 200 % (fenêtre de 640 × 400 points, fichiers `-640x400.png`) :

| Fichier | État |
| --- | --- |
| `30-zoom-200-a-noter` | « À vérifier », à noter |
| `31-zoom-200-saisie-bas` | Bas de la saisie |
| `32-zoom-200-confirmation-bas` | Bas de la confirmation |

Au zoom 200 %, la page garde la largeur minimale de 1280 px du back-office et défile
horizontalement : ce comportement existait avant cette story.
