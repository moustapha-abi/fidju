# « Course annulée » par le passager ou l'opérateur, app chauffeur (écran réel)

Issue #654 (L1-RID-04), partie app. Écran réel de l'app chauffeur rendu par un golden test (vraies polices et icônes), téléphone en portrait 360 × 800 dp, données fictives. Maquette de référence : `../2026-12-15-chauffeur-course-annulee/` (proposition 60 de `docs/design/README.md`).

Régénérer : action `captures-tests` du workflow `mobile-outillage.yml` (test `mobile/chauffeur/test/features/ride/ride_cancelled_captures_test.dart`).

| N° | Capture | Ce qu'elle montre |
| --- | --- | --- |
| 01 | `01-annulee-par-le-passager.png` | « Le passager a annulé la course. », repère de prise en charge en texte, « Je suis disponible » (jaune, 72 dp) |
| 02 | `02-annulee-par-l-operateur.png` | « Un opérateur FIDJU a annulé la course. » |
| 03 | `03-annulee-auteur-non-precise.png` | Autre rôle ou rôle inconnu : « Cette course a été annulée. » |
| 04 | `04-annulee-par-le-passager-sans-reseau.png` | Sans réseau : bandeau « Hors réseau » seul, bouton actif |
| 05 à 08 | `05` à `08-…-texte-130.png` | Les quatre mêmes écrans à 130 % de taille de texte |

La carte de la maquette n'existe pas encore dans l'app : le haut de l'écran est le panneau noir sans carte, donc sans épingle ni position du passager.

Le logo en haut à gauche vient du gabarit commun des écrans de course de l'app (`RideScaffold`), comme sur les autres écrans ; il n'est pas propre à cet écran.
