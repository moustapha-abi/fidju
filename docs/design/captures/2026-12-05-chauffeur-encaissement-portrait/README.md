# Captures : encaissement et fin de service du chauffeur en portrait

Issue #301 (quatrième pull request), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles 64 / 72 / 96 dp, mot « téléphone »), ADR 0009 (paiement après la course), ADR 0012 (remise de caisse créée par le système), ADR 0061, point 6 (fermeture refusée tant qu'un paiement Wave est en attente). Captures des écrans `c_paiement`, `c_encaisser`, `c_paye`, `c_recap`, `c_fin_refusee` et `c_fin_wave` du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives (chauffeur « Modou DÉMO », tricycle 02, courses `C-DEMO-…`). Aucune bascule de langue.

| Fichier | Écran et état |
| --- | --- |
| `01-paiement-wave-attente-fr.png` | Course terminée, paiement Wave en attente : montant dû, délai d'attente « [paramètre à fixer] », « Encaisser en espèces » (blanc, 96 dp) |
| `02-paiement-wave-attente-sans-reseau-fr.png` | Idem sans réseau : la confirmation de Wave ne peut pas arriver, l'encaissement en espèces reste possible (mis en file) |
| `03-paiement-wave-refuse-fr.png` | Paiement Wave refusé : carte rouge clair, « Encaisser 500 FCFA en espèces » (jaune, 96 dp) |
| `04-paiement-especes-helee-fr.png` | Course hélée : paiement en espèces, « Encaisser 500 FCFA en espèces » (96 dp) |
| `05-paiement-especes-operateur-sans-reseau-fr.png` | Course de l'opérateur (Hôpital régional), paiement en espèces, sans réseau |
| `06-encaissement-nominal-fr.png` | Encaissement : montant dû en grand, « Confirmer 500 FCFA encaissés » (96 dp), « Le montant reçu est différent » (64 dp) |
| `07-encaissement-sans-reseau-fr.png` | Encaissement sans réseau : même écran, l'encaissement sera mis en file |
| `08-encaissement-ecart-motif-a-choisir-fr.png` | Montant reçu différent : dû, reçu, écart en rouge, trois motifs ; « Confirmer » inactif tant qu'aucun motif n'est choisi |
| `09-encaissement-ecart-motif-choisi-fr.png` | Idem, motif choisi : « Confirmer 400 FCFA encaissés » actif |
| `10-encaissement-ecart-sans-reseau-fr.png` | Écart d'encaissement sans réseau |
| `11-course-payee-especes-fr.png` | Course payée en espèces : pastille verte, montant confirmé, compteurs du jour à jour, « Je suis disponible » (72 dp) |
| `12-course-payee-avec-ecart-fr.png` | Course payée avec écart : montant dû et écart rappelés, motif enregistré |
| `13-course-payee-sans-reseau-fr.png` | Course payée sans réseau : « Payée · en file », envoi au retour du réseau |
| `14-course-payee-wave-fr.png` | Course payée par Wave (notification de Wave reçue) : mode « Wave » |
| `15-course-payee-avant-fermeture-fr.png` | Course payée en espèces pendant la fin de service : « Revenir à la fermeture » |
| `16-recapitulatif-nominal-fr.png` | Récapitulatif de fin de service : courses, espèces, Wave, montant attendu de la remise, remise créée automatiquement ; « Fermer et me déconnecter » (72 dp) |
| `17-recapitulatif-sans-reseau-fr.png` | Récapitulatif sans réseau : la fermeture partira après les encaissements en attente |
| `18-recapitulatif-course-non-payee-fr.png` | Récapitulatif avec une course restée non payée : ligne en jaune clair, hors de la remise |
| `19-recapitulatif-course-non-payee-sans-reseau-fr.png` | Cas le plus chargé : course non payée et sans réseau |
| `20-fermeture-refusee-course-en-cours-fr.png` | Fermeture refusée : une course est en cours ; le service reste ouvert |
| `21-fermeture-refusee-wave-en-attente-fr.png` | Fermeture refusée : paiement Wave en attente ; « Encaisser en espèces » (jaune, 96 dp) est la seule issue immédiate, pas de « Fermer quand même » |
| `22-fermeture-refusee-au-renvoi-fr.png` | Fermeture enregistrée sans réseau, rejouée au retour du réseau et refusée : « Fermeture refusée au renvoi », le service reste ouvert |

Les captures 16 à 19 (récapitulatif) sont remplacées par celles de `../2026-12-06-chauffeur-recapitulatif-terminer/` : « Fermer et me déconnecter » et « Revenir au service » y deviennent « Terminer » (décision du 6 décembre 2026, issue #107).

Pas de capture « fermeture refusée sans réseau » : seul le serveur refuse. Sans réseau, le téléphone enregistre la fermeture et le dit (écran « Service fermé » sans réseau, capture 19 du lot « service ») ; le refus n'apparaît qu'au renvoi (capture 22).

## Ce qui change par rapport à la tablette en paysage

- **Gabarits** : paiement, encaissement et course payée gardent le gabarit « course » (carte en haut, panneau noir) ; l'écart d'encaissement, le récapitulatif et les fermetures refusées prennent le gabarit « formulaire » (partie haute noire avec le logo FIDJU, feuille blanche).
- **Un geste principal par écran, en jaune** : « Encaisser » (blanc pendant l'attente Wave, jaune sinon) et « Confirmer … encaissés » en 96 dp (geste clé de l'ADR 0058) ; « Fermer et me déconnecter », « Je suis disponible », « Revenir à la course » en 72 dp. Les actions secondaires sont des boutons de 64 dp l'un sous l'autre.
- **Écart** : trois lignes (dû, reçu, écart) au lieu de trois colonnes, qui ne tiennent pas en 328 dp ; les motifs sont des choix de 64 dp.
- **Fermeture refusée avec un paiement Wave en attente** : l'option B du prototype d'origine (« Fermer quand même ») est retirée, l'ADR 0061 (point 6) ayant tranché. Une ligne rappelle que le service reste ouvert et que le chauffeur reste connecté.
- **Ajoutés** : l'état sans réseau du paiement Wave en attente, la fermeture refusée au renvoi, le récapitulatif avec une course non payée, la course payée par Wave, la course payée pendant la fin de service.
- **Vocabulaire** : « tablette » devient « téléphone » (« Enregistré sur le téléphone »).
- Les écrans sont reliés au clic dans le prototype : parcours 1, 2 et 3 (de la course terminée à la course payée), parcours 5 (récapitulatif, fermetures refusées, encaissement avant fermeture, retour au récapitulatif).

## Écrans laissés en paysage (partie suivante de l'issue #301)

Alerte du chauffeur et alerte envoyée (`c_alerte`, `c_alerte_envoyee`), et les états d'exception : téléphone désactivé, changement du mot de passe initial, note de l'étape `c-hs`.

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=encaissement` : le script joue chaque état et contrôle, pour chacun : cadre de 360 × 800, aucun élément hors du cadre, aucune zone qui défile (le bouton principal est visible sans défiler dans tous les états), zones tactiles (48 dp au moins, 64 dp pour les boutons secondaires et les lignes de choix, 72 dp pour le bouton principal, 96 dp pour « Encaisser » et « Confirmer … encaissés »), 8 dp au moins entre deux boutons, contraste WCAG AA de chaque texte. Résultat : 22 captures, aucune erreur ; contraste le plus faible 5,43 (blanc sur vert `#1B7A2E`). Contrôle aussi passé avec la police de repli du poste (`--sans-outfit`), plus large qu'Outfit, et sur les 49 captures des trois lots déjà livrés (aucune régression). Les 162 états du prototype (tous les parcours, avec et sans réseau) s'ouvrent sans erreur dans la console ; les parcours 1, 3 et 5 se jouent au clic jusqu'au bout, cas d'erreur compris.

## À éprouver sur l'appareil d'essai

Lisibilité au soleil des cartes blanche, rouge clair et verte sur le panneau noir ; taille des boutons « Encaisser » (96 dp) avec des mains de chauffeur ; lisibilité du récapitulatif dans le cas le plus chargé (capture 19), qui remplit presque toute la hauteur disponible.
