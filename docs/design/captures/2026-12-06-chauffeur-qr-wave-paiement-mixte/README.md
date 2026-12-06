# Captures : paiement Wave par le QR fixe du marchand et paiement en deux parts (téléphone du chauffeur)

Issue #547, suite de l'ADR 0081 (6 décembre 2026). Écrans du téléphone du chauffeur en portrait (ADR 0056, 0058), français seul (ADR 0057). Maquettes seules : aucun code d'app, aucun contrat, aucune décision modifiée.

## Comment elles sont produites

Rendues depuis le prototype cliquable (`docs/design/prototype/index.html`, Chromium, `file://`) par le lot `wave-qr` du script `docs/design/apercus/capturer-chauffeur.js` : chaque capture joue le parcours au clic (choix du mode, pavé de la part Wave, déclaration, encaissement du solde), puis le script contrôle l'écran.

```
node docs/design/apercus/capturer-chauffeur.js docs/design/captures/2026-12-06-chauffeur-qr-wave-paiement-mixte --lot=wave-qr
```

- **Taille** : 720 × 1600 px, soit 360 × 800 dp à la densité 2 (PNG). Police Outfit.
- **Contrôles passés sur les 20 captures** (et à nouveau avec la police de repli du poste, `--sans-outfit`) : cadre exact de 360 × 800, aucun élément hors du cadre, aucune zone qui défile, actions principales visibles sans défilement, zones tactiles d'au moins 48 dp (64 dp pour les touches, les champs et les boutons secondaires, 72 dp pour l'action principale, 96 dp pour les gestes clés), 8 dp au moins entre deux boutons, contraste WCAG 2.1 AA de chaque texte visible, aucune erreur ni avertissement dans la console.
- **Données fictives** : « Modou DÉMO », tricycle 02, courses C-DEMO-xxxx. Aucun QR réel, aucun numéro et aucun nom de compte Wave (question 12 de l'ADR 0081, #12) : pictogramme générique, nom du marchand écrit « [à fournir] ».

## Liste

| Capture | Écran | Geste principal (zone) |
| --- | --- | --- |
| `01-choix-du-mode-helee-fr.png` | Course hélée terminée : « Comment le passager paie ? » (espèces, Wave, une partie par Wave) | « Encaisser 500 FCFA en espèces » (96 dp) |
| `02-choix-du-mode-helee-sans-reseau-fr.png` | Idem, sans réseau (bandeau « Hors réseau ») | idem |
| `03-paiement-par-wave-qr-fr.png` | « Paiement par Wave » : montant, autocollant à montrer, trois points à vérifier | « Le passager a payé par Wave » (96 dp) |
| `04-paiement-par-wave-qr-sans-reseau-fr.png` | Idem, sans réseau : la déclaration partira au retour du réseau | idem |
| `05-course-payee-par-wave-qr-fr.png` | Course payée par Wave (QR), « déclaré sur le téléphone » | « Je suis disponible » (72 dp) |
| `06-course-payee-par-wave-qr-sans-reseau-fr.png` | Idem, « Payée · en file » | idem |
| `07-part-wave-saisie-vide-fr.png` | Part payée par Wave : pavé numérique, rien de saisi | « Valider la part Wave » (72 dp) |
| `08-part-wave-saisie-200-fr.png` | Part de 200 FCFA saisie, solde en espèces de 300 FCFA calculé | idem |
| `09-part-wave-erreur-montant-du-atteint-fr.png` | Part égale au montant dû : refusée, message qui dit la borne | idem |
| `10-part-wave-erreur-vide-fr.png` | Aucun montant saisi : message | idem |
| `11-part-wave-sans-reseau-fr.png` | Saisie sans réseau (bandeau « Hors réseau ») | idem |
| `12-part-wave-a-payer-par-qr-fr.png` | Part de 200 FCFA à payer par Wave (même écran que 03), avec les deux replis en boutons secondaires : « Modifier la part Wave » et « Le passager paie tout en espèces » | « Le passager a payé 200 FCFA par Wave » (96 dp) |
| `13-solde-en-especes-apres-la-part-wave-fr.png` | Encaissement du solde : « Solde dû en espèces 300 FCFA », « Déjà payé par Wave : 200 FCFA » | « Confirmer 300 FCFA encaissés » (96 dp) |
| `14-solde-en-especes-ecart-fr.png` | Solde reçu différent : solde dû, reçu, écart, motif | « Confirmer 200 FCFA encaissés » (72 dp) |
| `15-course-payee-deux-parts-fr.png` | Course payée en deux parts : Wave 200, Espèces 300, Total payé 500 | « Je suis disponible » (72 dp) |
| `16-course-payee-deux-parts-sans-reseau-fr.png` | Idem, « Payée · en file » | idem |
| `17-course-payee-deux-parts-ecart-fr.png` | Deux parts avec écart : total payé 400, montant dû et écart rappelés | idem |
| `18-paiement-espece-operateur-avec-lien-deux-parts-fr.png` | Course de l'opérateur : lien « Une partie par Wave, le reste en espèces » | « Encaisser 500 FCFA en espèces » (96 dp) |
| `19-recapitulatif-wave-declare-fr.png` | Fin de service : remise attendue 1 200 FCFA (espèces seules), parts Wave déclarées 700 FCFA à part | « Terminer » (72 dp) |
| `20-recapitulatif-wave-declare-sans-reseau-fr.png` | Idem, sans réseau | idem |
| `21-solde-50-ecart-borne-au-solde-fr.png` | Part Wave de 450 FCFA, solde de 50 : l'écart d'exemple est borné au solde (reçu 0, écart −50), jamais de montant négatif | « Confirmer 0 FCFA encaissés » (72 dp) |
| `22-back-office-course-deux-parts-fr.png` | Back-office, parcours 2 (capture de l'étape entière du prototype, 1700 × 1000) : course d'opérateur payée en deux parts, ligne PAYEE « Wave déclaré 200 FCFA + espèces 300 FCFA · total 500 FCFA », sans motif d'écart ; pas de reçu SMS, mention « Reçu à deux parts : présentation à décider (question 7) » | « Fermer la course » |

Hors de ces captures : le prototype joue aussi le repli « Le passager paie en espèces » depuis l'écran du QR d'une course entière (retour à l'encaissement du montant dû) et « Modifier la part Wave » (retour à la saisie). Depuis l'écran de la part Wave (capture 12), « Le passager paie tout en espèces » annule la part et ramène à l'encaissement du montant dû en entier.

## Contrastes mesurés (WCAG 2.1, formule de luminance relative)

Mesurés par le script sur chaque nœud de texte visible des 21 captures ; le plus faible est 5,43. Seuils AA : 4,5 pour le texte courant, 3 pour le grand texte et les éléments graphiques.

| Texte | Fond | Rapport | Où |
| --- | --- | --- | --- |
| Noir `#141414` | Jaune `#F6C21C` | 11,10 | Boutons principaux |
| Noir `#141414` | Blanc | 18,42 | Titres, montants, bouton « Le passager paie en espèces » (contour blanc sur noir : blanc sur `#141414`, 18,42) |
| Blanc | Noir `#141414` | 18,42 | Panneau, boutons à contour |
| Blanc | `#262626` | 15,13 | Montant dû et solde sur la carte sombre |
| Jaune `#F6C21C` | `#262626` | 9,12 | « Déjà payé par Wave : 200 FCFA » |
| `#B9BCB3` | `#262626` | 7,86 | « Solde dû en espèces », « Montant dû » |
| Noir `#141414` | Jaune clair `#FEF3CD` | 16,59 | Encart « Sur l'écran du passager, vérifiez », solde valide |
| Noir `#141414` | Vert clair `#E6F2E8` | 15,99 | Course payée |
| Gris `#5A5D55` | Vert clair `#E6F2E8` | 5,82 | « Wave », « Espèces », « Wave, QR du tricycle » |
| Gris `#5A5D55` | `#F4F5F0` | 6,12 | « Solde en espèces » sans valeur, « Parts Wave déclarées », « Hors remise · … » |
| Gris `#5A5D55` | Blanc | 6,71 | Consigne de la saisie |
| Noir `#141414` | `#F4F5F0` | 16,81 | Montant saisi, pictogramme du QR |
| Rouge `#B42318` | Rouge clair `#FCE9E7` | 5,62 | Messages d'erreur de la part Wave |
| Blanc | Vert `#1B7A2E` | 5,43 | Pastille « Payée » |
| Vert `#1B7A2E` | Jaune clair `#FEF3CD` | 4,88 (calculé, élément graphique, seuil 3) | Coches de l'encart de vérification |

## Propositions portées par ces écrans

Détail, alternative et question ouverte de l'ADR 0081 concernée : `docs/design/README.md`, propositions 39 à 49. À trancher par le product owner.

| N° | Proposition | Questions de l'ADR 0081 |
| --- | --- | --- |
| 39 | Choix du mode d'une course hélée : espèces en jaune, Wave en blanc, partie par Wave en contour | 1, décisions 1 et 2 |
| 40 | Trois points à vérifier à l'écran du passager (montant, nom du marchand, paiement réussi à l'instant), référence non saisie | 2 |
| 41 | Part saisie après la fin de la course ; passager qui ne paie pas : « Modifier la part Wave » ou espèces | 1, 10 |
| 42 | Part libre en FCFA entiers, strictement positive et inférieure au montant dû, pavé numérique | 15 |
| 43 | Déclaration en un seul toucher, sans confirmation ni annulation sur le téléphone, par le chauffeur affecté | 10, 13 |
| 44 | Solde en espèces inférieur au solde dû : même écart avec motif ; trop-perçu non dessiné | 14, 6 |
| 45 | Course de l'opérateur payée en deux parts par le même écran du QR ; pas sur l'attente Wave d'une course de l'app | 4, 5, 16 |
| 46 | Sans réseau : déclaration et encaissement gardés sur le téléphone, « Payée · en file » | 13 |
| 47 | Récapitulatif : remise attendue = part espèces seule, parts Wave déclarées à part (hors remise) | 3, 11, 19, 22 |
| 48 | Pictogramme neutre du QR, nom du marchand « [à fournir] » | 12, 19 |
| 49 | Course payée à deux parts : une ligne par part et son mode, puis le total ; reçu du passager non dessiné | 7 |
