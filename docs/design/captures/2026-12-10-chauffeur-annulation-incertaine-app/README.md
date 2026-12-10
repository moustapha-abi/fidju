# Annulation non confirmée et indice de défilement, app chauffeur (L1-RID-04, #594)

Captures de l'app chauffeur (téléphone en portrait, 360 × 800 dp, données fictives), produites par `mobile/chauffeur/test/features/cancel/cancel_captures_test.dart` (`scripts/captures-tests.sh`, workflow `mobile-outillage`, action `captures-tests`).

| Fichier | Contenu |
| --- | --- |
| `01-non-confirmee-reseau-revenu.png` | Demande partie sans réponse, réseau revenu : motif verrouillé, texte « cœur occupé » avec pictogramme d'erreur (plus « Le passager sera prévenu ») |
| `02-sans-reseau-100.png` | Sans réseau, texte à 100 % |
| `03-sans-reseau-200-indice.png` | Sans réseau, texte à 200 % : indice de défilement (dégradé et chevron) au pied du corps, sous le champ |

Référence : `docs/design/captures/2026-12-10-chauffeur-annulation-incertaine/` et point 19 du README du design.
