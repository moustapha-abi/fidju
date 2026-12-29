# Suppression du compte passager, app livrée (L1-ACC-03, #808)

Golden tests de l'app passager, 360 × 800 dp, densité 2, police Outfit, données fictives. Test : `mobile/passager/test/features/account/account_deletion_captures_test.dart`, lancé par l'action `captures-tests` de `.github/workflows/mobile-outillage.yml`. Sans barre d'état du système. Numéros repris de la maquette (`../2026-12-28-passager-suppression-compte/`).

| Fichier | État |
| --- | --- |
| `00-accueil-entree-compte-100.png` | Accueil provisoire avec l'entrée « Compte » (passager connecté) |
| `01-compte-*.png` | Écran « Compte » |
| `02-confirmation-*.png` | Confirmation, durées non réglées |
| `02-confirmation-durees-fictives-100.png` | Confirmation avec des durées servies (valeurs fictives du test, non décidées) |
| `03-envoi-en-cours-100.png` | Envoi en cours |
| `04-sans-reseau-*.png` | Sans réseau |
| `05-erreur-serveur-*.png` | Erreur du serveur au premier envoi |
| `06-reponse-non-recue-100.png` | Réponse non reçue |
| `06-reponse-non-recue-puis-erreur-*.png` | Renvoi en erreur après une réponse non reçue |
| `07-refus-course-en-cours-*.png` | Refus, course en cours |
| `08-refus-course-non-payee-*.png` | Refus, course à payer |
| `09-compte-supprime-*.png` | « Compte supprimé » |
| `10-retour-connexion-100.png` | Retour à l'écran du numéro |
| `11-connexion-compte-desactive-*.png` | Écran du numéro quand la session a pris fin parce que le compte est désactivé (autre installation) |

Suffixes : `-100`, `-130`, `-200` (taille de texte) ; `-bas` : même écran défilé jusqu'en bas.

L'accueil provisoire (logo complet à la place du nom en texte, entrée « Compte ») change aussi des captures existantes du passager connecté, régénérées par les mêmes tests : `2026-12-01-mobile-course-en-cours/` (`05a`, `06a`, `06b`) et `2026-12-18-passager-alerte-hors-reseau/09-accueil-alerte-en-attente-100.png`.
