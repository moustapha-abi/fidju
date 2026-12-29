# Captures : remboursement d'une course au back-office (code)

Story L1-PAY-03 (issue #813), partie back-office. Branche `lot1/backoffice-remboursement-course`. Maquette : parcours 12 du prototype, proposition 73 du `README.md` de design, captures `../2026-12-28-backoffice-remboursement-course/`.

Back-office Angular (build de production), 1280 × 800, Chromium, fuseau `Africa/Dakar`, avec la politique de sécurité du contenu de la recette (`infra/recette/caddy/Caddyfile`). Keycloak, l'API et le temps réel sont simulés par le navigateur de capture (Playwright). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné. Données et comptes « DÉMO » fictifs.

| Fichier (`-1280x800.png`) | État |
| --- | --- |
| `01-detail-course-payee-action` | Support, course payée : « Rembourser » sous le paiement, aucun remboursement |
| `02-saisie-vide` | Saisie d'un paiement Wave en ligne : montant total, mode sans présélection |
| `03-saisie-incomplete` | Mode non choisi et motif vide |
| `04-confirmation-wave` | Confirmation d'une demande à Wave et ses effets |
| `05-envoi-en-cours` | Envoi en cours : boutons et « Fermer » inactifs |
| `06-en-attente-annonce` | Retour au détail : annonce de la demande envoyée, course « Payée » |
| `07-en-attente-historique` | Remboursement en attente, aucune autre demande possible |
| `08-a-verifier` | Remboursement à vérifier, avec sa cause en français |
| `09-reussi-wave` | Remboursement effectué par Wave, avec sa référence |
| `10-echec` | Échec avec sa cause, « Nouvelle tentative » |
| `11-saisie-especes` | Espèces : à la main seulement, motif et détail |
| `12-confirmation-especes` | Confirmation : remise de caisse non modifiée |
| `13-reussi-trace-a-la-main` | Remboursement tracé à la main, effectué |
| `14-refus-deja-en-attente` | `409 REFUND_PENDING` |
| `15-refus-wave-indisponible` | `422 REFUND_PROVIDER_NOT_SUPPORTED`, bascule à la main |
| `16-reponse-non-recue` | Réponse perdue : renvoi de la même demande |
| `17-refus-de-role` | `403` à l'envoi : « Retour à l'accueil » |
| `18-remboursements-non-lus` | `listRefunds` en échec : aucun remboursement proposé |
| `19-operateur-sans-action` | Opérateur : ni action ni historique, montant remboursé lu sur le paiement |

Après la relecture `design` : les refus (14 à 17) rappellent la demande (paiement, montant à rembourser, motif) ; la carte « À vérifier » (08) dit de ne pas rembourser par un autre moyen ; les cartes (07 à 10 et 13) séparent « Paiement remboursé » et « Mode ».

## Limites de ces captures

- Le cœur ne sert pas encore `createRefund` ni `listRefunds` : aucun essai de bout en bout.
- Pas de capture de l'administrateur : le contrat ne lui ouvre pas la course (question 140 de `docs/api/README.md`).
- La cause d'échec affichée est un exemple : le contrat n'en fixe pas les valeurs.
- Contrastes non mesurés, zoom à 200 %, lecteur d'écran et ordre du focus au clavier non vérifiés.
