# Captures : course du chauffeur en portrait

Issue #301 (troisième pull request), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles 64 / 72 / 96 dp, mot « téléphone »). Captures des écrans `c_offre`, `c_offre_refusee`, `c_vers`, `c_surplace`, `c_encourse`, `c_helee` et `c_helee_dest` du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives (chauffeur « Modou DÉMO », tricycle 02, passager « Awa », « Client démo » pour la course de l'opérateur). Aucune bascule de langue. La barre de temps restant de la course proposée est figée à mi-course pour la capture (l'animation du prototype est une démonstration, le délai de réponse étant un paramètre d'administration).

| Fichier | Écran et état |
| --- | --- |
| `01-offre-nominal-fr.png` | Course proposée (app passager, Wave) : « Accepter » en principal (72 dp), « Refuser » en secondaire (64 dp) |
| `02-offre-operateur-fr.png` | Course proposée par l'opérateur : origine « Opérateur », paiement en espèces |
| `03-offre-sans-reseau-fr.png` | Course proposée sans réseau : les deux boutons sont inactifs, la raison est écrite au-dessus |
| `04-offre-refusee-fr.png` | Après « Refuser » : retour à Disponible avec le message « Course refusée. Elle est proposée à un autre tricycle, ou transmise à l'opérateur. » |
| `05-offre-delai-ecoule-fr.png` | Délai de réponse écoulé : même écran, message « Délai écoulé. La course est proposée à un autre tricycle, ou transmise à l'opérateur. » |
| `06-offre-refusee-sans-reseau-fr.png` | Retour à Disponible sans réseau : le bloc d'état dit qu'aucune nouvelle course n'arrive, la course hélée reste possible |
| `07-vers-le-passager-nominal-fr.png` | Vers le passager : prise en charge, prénom du passager, distance et temps restants ; « Je suis arrivé » en principal, « Appeler le passager » et « Annuler la course » en secondaires |
| `08-vers-le-passager-operateur-fr.png` | Vers le passager, course de l'opérateur (Gare routière) |
| `09-vers-le-passager-sans-reseau-fr.png` | Vers le passager sans réseau : bandeau, distance et temps restants retirés |
| `10-sur-place-nominal-fr.png` | Sur place : « Démarrer la course » en principal, « Passager absent : annuler » en secondaire |
| `11-sur-place-sans-reseau-fr.png` | Sur place sans réseau |
| `12-en-course-nominal-fr.png` | En course : arrivée, distance et temps restants, montant dû et mode de paiement ; « Terminer la course » (96 dp), « Alerte » en rouge |
| `13-en-course-operateur-fr.png` | En course, course de l'opérateur (Hôpital régional, espèces) |
| `14-en-course-sans-reseau-fr.png` | En course sans réseau : « Terminer la course » reste actif (mis en file) |
| `15-helee-nominal-fr.png` | Course hélée démarrée : départ à la position actuelle, prix fixé au départ ; « Terminer la course » (96 dp), « Ajouter la destination », « Alerte » |
| `16-helee-destination-choisie-fr.png` | Course hélée avec la destination choisie (Gare routière) : le bouton « Ajouter la destination » disparaît |
| `17-helee-sans-reseau-fr.png` | Course hélée sans réseau : le message dit qu'elle sera envoyée au retour du réseau |
| `18-helee-destination-choix-fr.png` | Destination (requise pour terminer, voir `../2026-12-06-chauffeur-helee-destination-requise/`) : trois repères de 64 dp et « Plus tard » |
| `19-helee-destination-sans-reseau-fr.png` | Destination facultative sans réseau |

## Ce qui change par rapport à la tablette en paysage

- Un geste principal par écran, en jaune, en tête des actions : « Accepter », « Je suis arrivé », « Démarrer la course » (72 dp), « Terminer la course » (96 dp). Les actions secondaires sont des boutons à contour blanc de 64 dp, l'un sous l'autre ; « Accepter » et « Refuser » ne sont plus côte à côte. « Alerte » reste le seul bouton rouge. Plus aucun lien sur un geste de la course : « Annuler la course » et « Passager absent : annuler » passent de lien à bouton de 64 dp.
- Gabarit commun : carte en haut, panneau noir en bas avec le statut en pastille, comme l'écran Disponible.
- **Retirés** : le bouton « Course hélée : démarrer » inactif sous la proposition (un seul geste par écran) ; « Revoir la proposition » (le chauffeur qui refuse n'est pas reproposé pour la course, `declineDispatchOffer`) ; le « 15 s pour répondre » (le délai est un paramètre d'administration, aucun chiffre n'est écrit dans les sources) ; les consignes de guidage « Dans 300 m, tournez à gauche » (aucune story ne décrit un guidage : seuls la distance et le temps restants sont affichés).
- **Corrigés** : « à encaisser à l'arrivée » est devenu « Wave, après la course » ou « Espèces, après la course » (ADR 0009) ; le message d'un refus ne dit plus « tricycle suivant » mais « un autre tricycle, ou transmise à l'opérateur » (dossier de conception, section 6) ; la bascule de langue FR · WO n'apparaît plus sur aucun écran du chauffeur, tablette paysage comprise.
- **Ajoutés** : l'état « délai écoulé » ; l'état sans réseau de la proposition (réponse impossible) ; les deux textes de la course hélée sans réseau.
- Les écrans de la course sont reliés dans le prototype : « Accepter » mène à « Vers le passager », « Je suis arrivé » à « Sur place », « Démarrer la course » à « En course », « Terminer la course » à l'encaissement (encore en paysage).

## Écrans laissés en paysage (lots suivants de l'issue #301)

Paiement, encaissement, course payée, alerte (et alerte envoyée), récapitulatif, fermeture refusée, fermeture avec paiement Wave en attente. L'annulation par le chauffeur (motif obligatoire) n'est dessinée dans aucun lot : voir la proposition 19 de `docs/design/README.md`.

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=course` : le script joue chaque état et contrôle, pour chacun : cadre de 360 × 800, aucun élément hors du cadre, aucune zone qui défile (le bouton principal est visible sans défiler dans tous les états), zones tactiles (48 dp au moins, 64 dp pour les boutons secondaires et les lignes de choix, 72 dp pour le bouton principal, 96 dp pour « Terminer la course » et « Course hélée »), 8 dp au moins entre deux boutons, contraste WCAG AA de chaque texte. Résultat : 19 captures, aucune erreur ; contraste le plus faible 5,43 (blanc sur vert `#1B7A2E`). Contrôle aussi passé avec la police de repli du poste (`--sans-outfit`), plus large qu'Outfit. Les 162 états du prototype (tous les parcours, avec et sans réseau) s'ouvrent sans erreur dans la console, et les parcours se jouent au clic de la proposition à l'encaissement (parcours 1 et 2) et de la course hélée à la destination (parcours 3).

## À éprouver sur l'appareil d'essai

Lisibilité au soleil du panneau noir et du bouton « Terminer la course », taille des boutons empilés avec des mains de chauffeur en roulant (ADR 0058 : « Accepter » et « Refuser » sont à 8 dp l'un de l'autre), lisibilité de la carte à 250 dp de haut pendant la proposition.

Les captures 15 à 19 (course hélée) sont remplacées par celles de `../2026-12-06-chauffeur-helee-destination-requise/` : la destination n'y est plus facultative (option A, décision du 6 décembre 2026 sur la PR #541, issues #129 et #301).
