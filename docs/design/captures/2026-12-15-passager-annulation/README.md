# Annulation par le passager (L1-RID-04, issue #652, partie maquette)

Captures du prototype (`docs/design/prototype/index.html`, parcours 1, étapes hors chemin principal), app passager ramenée à 360 × 800 dp (le cadre du prototype est de 390 × 844), rendu ×2. Données fictives. Produites par `docs/design/apercus/capturer-passager.js --lot=annulation`, qui contrôle aussi le cadre, les zones tactiles, l'espacement des boutons et les contrastes. Le logo est celui du client (SVG de `docs/design/logo/vectoriel/`). Les cartes sont rognées sur le côté droit par le passage à 360 dp. Raison d'exemple : « L'attente est trop longue ». Libellés des raisons à valider par le product owner titulaire (proposition 59 de `docs/design/README.md`).

| Fichier | Contenu |
| --- | --- |
| `01-portes-recherche.png` | Recherche : bouton « Annuler la demande » |
| `02-portes-attente-operateur.png` | Attente de l'opérateur : « Annuler la demande » |
| `03-portes-chauffeur-arrive.png` | Suivi `ACCEPTEE` : lien « Annuler » |
| `04-portes-chauffeur-sur-place.png` | Suivi `SUR_PLACE` : lien « Annuler » |
| `05-pas-de-porte-en-course.png` | Suivi `EN_COURSE` : aucun lien d'annulation |
| `06-confirmation-course-sans-raison.png` | « Annuler la course ? », aucune raison choisie, « Confirmer l'annulation » inactif |
| `07-confirmation-course-raison-choisie.png` | Raison choisie, « Votre chauffeur sera prévenu. », bouton actif |
| `08-confirmation-demande-raison-choisie.png` | Avant l'attribution : « Annuler la demande ? », « Votre demande de course sera arrêtée. » |
| `09-confirmation-sans-reseau.png` | Sans réseau : bouton inactif, la course n'est pas annulée |
| `10-annulation-en-cours.png` | Envoi en cours : liste verrouillée, boutons inactifs |
| `11-course-annulee-par-le-passager.png` | Réponse du cœur : « Course annulée » |
| `12-non-confirmee-serveur-occupe.png` | Réponse non confirmée, serveur occupé : « Réessayer l'envoi » |
| `13-non-confirmee-reseau-coupe.png` | Réponse non confirmée, réseau coupé : bouton inactif jusqu'au retour du réseau |
| `14-non-confirmee-en-cours-de-traitement.png` | Renvoi pendant le traitement de la demande précédente |
| `15-refus-409-deja-prise-en-charge.png` | Refus `409 RIDE_NOT_CANCELLABLE` : « Annulation impossible » |
| `16-refus-404-course-d-un-autre-compte.png` | Refus `404` (course introuvable, ou d'un autre compte) : « Annulation refusée » |
| `17-refus-401-session-terminee.png` | Refus `401` : session terminée, « Annulation refusée » |
| `18-annulee-par-le-chauffeur.png` | Ce que voit le passager quand le chauffeur annule |
| `19-annulee-par-l-operateur.png` | Ce que voit le passager quand l'opérateur annule |
| `20-confirmation-sans-raison-texte-130.png` | Taille de texte à 130 % : confirmation sans raison, indice de défilement |
| `21-confirmation-raison-choisie-texte-130-bas.png` | 130 %, bas de la zone : « Autre raison » choisie |
| `22-non-confirmee-texte-130.png` | 130 % : annulation non confirmée |
| `23-refus-409-texte-130.png` | 130 % : refus 409 |
| `24-renvoi-refus-404-premier-envoi-peut-etre-enregistre.png` | Refus `404` reçu au renvoi, après une réponse perdue : « Annulation non confirmée », « Votre premier envoi a peut-être été enregistré » |
| `25-renvoi-refus-409-premier-envoi-peut-etre-enregistre.png` | Refus `409` reçu au renvoi : la suite ne dit plus « Rien n'a été annulé » |
| `26-renvoi-refus-404-texte-130.png` | 130 % : refus `404` au renvoi |
| `27-doute-garde-apres-retour-au-suivi-sans-reseau.png` | Réponse perdue, « Retour au suivi » sans réseau, puis « Annuler » : l'écran reste « Annulation non confirmée » (même raison, même clé) |

Les refus `403` et `400` ont le même gabarit que `404` et `401` ; ils se jouent dans le prototype (« Annulation en cours », variantes) mais ne sont pas capturés.
