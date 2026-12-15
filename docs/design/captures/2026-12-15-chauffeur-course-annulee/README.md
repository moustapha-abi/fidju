# Course annulée par le passager ou l'opérateur, vue du chauffeur

Issue #654 (L1-RID-04), partie maquette. Téléphone du chauffeur, portrait 360 × 800 dp, densité 2, police Outfit. Données fictives. Proposition 60 de `docs/design/README.md`.

Rejouer : `node docs/design/apercus/capturer-chauffeur.js docs/design/captures/2026-12-15-chauffeur-course-annulee --lot=course-annulee`

| N° | Capture | Ce qu'elle montre |
| --- | --- | --- |
| 01 | `01-annulee-par-le-passager-fr.png` | « Course annulée », « Le passager a annulé la course. », « Je suis disponible » (72 dp) ; carte centrée sur le tricycle, sans épingle de prise en charge |
| 02 | `02-annulee-par-l-operateur-fr.png` | Même écran, course de l'opérateur : « Un opérateur FIDJU a annulé la course. » |
| 03 | `03-annulee-auteur-non-precise-fr.png` | Auteur autre ou non lu : texte de l'app « Cette course a été annulée. » |
| 04 | `04-annulee-par-le-passager-sans-reseau-fr.png` | Sans réseau : bandeau « Hors réseau » seul, bouton actif (le geste est local) ; ce bandeau est une proposition, choix 3 |
| 05 | `05-parcours-apres-je-suis-disponible-fr.png` | Parcours joué au clic depuis « Vers le passager » : « Le passager annule », puis « Je suis disponible » : « Disponible » |
| 06 | `06-disponible-existant-sans-reseau-apres-annulation-fr.png` | L'écran « Disponible » **existant**, sans réseau. Son bandeau (« les actions seront envoyées au retour du réseau ») n'est pas dessiné par cette proposition : écart signalé à `mobile` (choix 3) |
| 07 | `07-nouvelle-proposition-apres-disponible-fr.png` | Une nouvelle proposition s'affiche après le retour à « Disponible » |
| 08 | `08-proposition-recue-sur-l-ecran-d-annulation-fr.png` | Option A : une proposition reçue sur l'écran d'annulation passe devant. État d'arrivée, identique à la 07 ; le passage se joue dans le prototype |
| 09 | `09-attribution-recue-sur-l-ecran-d-annulation-fr.png` | Option A : une course attribuée par l'opérateur passe devant et s'ouvre à « Vers le passager » |
| 10 à 13 | `10` à `13-…-texte-130-fr.png` | Passager, opérateur, auteur non précisé, sans réseau, à 130 % de taille de texte |

Le parcours depuis « Sur place » (parcours 2, opérateur) se joue au clic dans le prototype ; il ne fait pas de capture de plus, l'écran est celui de la capture 02.

Annulation apprise après une coupure de réseau : même écran, même geste (code des deux écrans comparé, identique). **Le redémarrage après l'annulation n'est pas couvert** : l'app arrive sur « Disponible » sans écran ni message (question pour l'issue : faut-il prévenir le chauffeur ?).

Contrôles du script : aucun débordement du cadre, aucun défilement à 100 %, zones tactiles (72 dp pour le bouton), contraste WCAG AA de chaque texte (le plus faible de l'écran, 11,10 : 1), aucun rouge, console sans erreur.
