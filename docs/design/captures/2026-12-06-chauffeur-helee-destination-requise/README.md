# Captures : course hélée, destination requise avant la fin

Issues #301 et #129 (L1-RID-03). Le 6 décembre 2026, le product owner titulaire a tranché sur la PR #541 l'option A : la fin d'une course hélée exige une destination. Le cœur refuse `completeRide` avec `422 DROPOFF_REQUIRED` tant qu'aucune n'est enregistrée ; l'écran dit le refus et propose « Ajouter la destination ». Captures des écrans `c_helee` et `c_helee_dest` du prototype (parcours 3), à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives. Elles remplacent les captures 15 à 19 du dossier `../2026-12-05-chauffeur-course-portrait/`.

| Fichier | Écran et état |
| --- | --- |
| `15-helee-nominal-fr.png` | Course hélée démarrée, pas encore de destination : « Terminer la course » (96 dp), « Ajouter la destination » (64 dp), « Alerte » |
| `16-helee-destination-choisie-fr.png` | Destination choisie (Gare routière) : « Arrivée » affichée, plus de bouton « Ajouter la destination » ; « Terminer la course » sera accepté |
| `17-helee-sans-reseau-fr.png` | Idem 15 sans réseau : la course est enregistrée sur le téléphone |
| `18-helee-destination-choix-fr.png` | Choix du repère : « Requise pour terminer la course. Sans effet sur le prix. » (le texte disait « Facultatif ») |
| `19-helee-destination-sans-reseau-fr.png` | Idem 18 sans réseau |
| `20-helee-destination-requise-fr.png` | **Nouveau.** « Terminer la course » touché sans destination : le serveur refuse, message à filet jaune « Le serveur demande la destination pour terminer une course hélée. Ajoutez-la, puis touchez « Terminer la course ». », mêmes boutons |

Pas de capture « destination requise sans réseau » : seul le serveur refuse. Sans réseau, la fin de course est mise en file ; le refus au renvoi n'est pas dessiné (question ouverte, README du design, point 38).

## Textes alignés sur l'app (PR #541)

Le message de la capture 20 reprend mot pour mot la clé `hailedDropoffRequired` de `mobile/chauffeur/lib/l10n/app_fr.arb`, et « Ajouter la destination » la clé `hailedAddDropoff`. La maquette a le même gabarit que la capture `10-course-helee-destination-requise.png` de l'app.

## Écart avec l'app

La clé `hailedDropoffPickerHint` de l'app dit encore « Facultatif : sans effet sur le prix. » : à remplacer par « Requise pour terminer la course. Sans effet sur le prix. » (texte de la capture 18). Remarque pour l'agent `mobile`, sans modification du code mobile ici.

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=course` : 22 captures du lot « course », aucune erreur (cadre de 360 × 800, aucun élément hors cadre, pas de défilement, zones tactiles, contraste WCAG AA) ; contrôle repassé avec `--sans-outfit` ; les 86 captures des cinq lots sont sans erreur. Le parcours 3 est joué au clic : « Course hélée », « Terminer la course » sans destination (refus), « Ajouter la destination », choix du repère, « Terminer la course » (encaissement) ; aucune erreur dans la console. Contraste le plus faible du lot « course » : 5,43 (blanc sur vert `#1B7A2E`).
