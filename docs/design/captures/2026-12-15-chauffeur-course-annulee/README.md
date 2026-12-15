# Course annulée par le passager ou l'opérateur, vue du chauffeur

Issue #654 (L1-RID-04), partie maquette. Téléphone du chauffeur, portrait 360 × 800 dp, densité 2, police Outfit. Données fictives (prénom, plaque, références `C-DEMO-…`). Proposition 60 de `docs/design/README.md`.

Rejouer : `node docs/design/apercus/capturer-chauffeur.js docs/design/captures/2026-12-15-chauffeur-course-annulee --lot=course-annulee`

| N° | Capture | Ce qu'elle montre |
| --- | --- | --- |
| 01 | `01-annulee-par-le-passager-fr.png` | « Course annulée », « Le passager a annulé la course. », « Je suis disponible » (72 dp) |
| 02 | `02-annulee-par-l-operateur-fr.png` | Même écran, course de l'opérateur : « Un opérateur FIDJU a annulé la course. » |
| 03 | `03-annulee-auteur-non-precise-fr.png` | Auteur autre ou non lu : texte de l'app « Cette course a été annulée. » |
| 04 | `04-annulee-par-le-passager-sans-reseau-fr.png` | Sans réseau : bandeau « Hors réseau » seul, bouton actif (le geste est local) |
| 05 | `05-parcours-vers-le-passager-puis-disponible-fr.png` | Depuis « Vers le passager » : « Le passager annule », puis clic sur « Je suis disponible » : « Disponible » |
| 06 | `06-parcours-sur-place-operateur-puis-disponible-fr.png` | Depuis « Sur place » (parcours 2) : « L'opérateur annule la course », puis « Je suis disponible » |
| 07 | `07-disponible-sans-reseau-apres-annulation-fr.png` | « Disponible » sans réseau après le geste (écran existant) |
| 08 | `08-nouvelle-proposition-apres-annulation-fr.png` | Une nouvelle proposition s'affiche après le retour à « Disponible » |
| 09 à 12 | `09` à `12-…-texte-130-fr.png` | Passager, opérateur, auteur non précisé, sans réseau, à 130 % de taille de texte |

L'annulation apprise après une coupure ou un redémarrage montre le même écran : pas de capture de plus : le code des deux écrans a été comparé, il est identique.

Contrôles faits par le script : aucun débordement du cadre, aucun défilement à 100 %, zones tactiles (72 dp pour le bouton), contraste WCAG AA de chaque texte (le plus faible de l'écran, 6,71 : 1), aucun rouge, console sans erreur.
