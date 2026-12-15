# 0084 — Annulation par le passager : cinq raisons à toucher, rien de gardé sans réseau

- Statut : acceptée
- Date : 15 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 15 décembre 2026, dans la session de travail : « #657 A A A A A, #644 AAA, #512 1A 2A 3A, #641 A A ». La présente ADR consigne la partie « #657 A A A A A ». Options et recommandation : description de la PR #657. Chaque réponse suit la recommandation.
- Exception à : ADR 0014 (file locale et renvoi), pour l'annulation par le passager seulement. Le texte de l'ADR 0014 n'est pas modifié et sa règle reste en vigueur pour le reste.
- Complète : ADR 0009 (paiement après la course), ADR 0046 (motif d'annulation au back-office).
- Numérotation : 0084 était libre sur `main` et sur les branches distantes le 15 décembre 2026 (dernière ADR : 0083).
- Issues et pull requests : #652 (L1-RID-04), PR #657 (maquette, proposition 59 de `docs/design/README.md`), PR #649 (cœur).

## Contexte

Le passager peut annuler sa demande ou sa course jusqu'à sa prise en charge (L1-RID-04). Le contrat exige un motif (`RideCancellation.reason`). L'ADR 0014 pose que « toute action est mise en file sur l'appareil et renvoyée » ; une annulation gardée ferait croire au passager qu'elle est faite alors que le chauffeur arrive.

## Décision

1. **Motif : cinq raisons à toucher, sans rien écrire.** Les libellés exacts sont retenus avec la réponse :
   - « J'ai changé d'avis »
   - « L'attente est trop longue »
   - « Le trajet n'est pas le bon »
   - « J'ai trouvé un autre moyen de transport »
   - « Autre raison »

   Options écartées : B, texte libre avec avertissement ; C, liste avec un champ libre sous « Autre raison ».
2. **Sans réseau : bouton inactif, rien de gardé.** L'annulation n'entre pas dans la file locale et l'écran dit que la course n'est pas annulée. C'est l'exception à l'ADR 0014. Options écartées : B, annulation gardée et envoyée plus tard ; C, bouton actif qui finit en « Annulation non confirmée ».
3. **Motif du chauffeur ou de l'opérateur : non montré au passager.** Options écartées : B, montré tel quel ; C, montré depuis une liste fermée à créer.
4. **Argent : aucune phrase avant la confirmation.** « Rien ne vous a été débité. » s'affiche après. Option écartée : B, « Rien ne vous sera débité. » avant.
5. **Position du passager : non jointe à l'annulation.** Option écartée : B, la joindre.

Les autres textes nouveaux ou adaptés de la proposition 59 sont retenus avec la réponse, comme l'annonçait la description de la PR #657.

## Précisions de l'équipe

- **Le renvoi d'un envoi parti n'est pas une mise en file.** Si la demande est partie et que la réponse n'arrive pas, l'écran dit « Annulation non confirmée ». Le passager renvoie lui-même, avec la même `Idempotency-Key`. Ce doute dure jusqu'à une relecture réussie de la course, une réponse de succès ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne le lève pas.
- **Masquer à l'écran ne protège pas la donnée.** Le cœur rend encore au passager le motif saisi par le chauffeur ou l'opérateur. La décision 3 demande de le retirer de la vue du passager, partout où elle est servie.

## Ce qui reste ouvert

- Le chauffeur doit-il lire le motif du passager ? Le cœur le lui rend, son app ne l'affiche pas.
- Limite des commandes et annulations en boucle, avant l'ouverture au public.
- « Votre chauffeur sera prévenu. » : par le direct seulement aujourd'hui, sans notification de secours ; à vérifier en recette.
- Frais d'annulation : la décision 4 ne dit ni qu'il y en aura, ni qu'il n'y en aura pas.

## Conséquences

- Agent `architecte` : contrat et `docs/api/websocket.md` : motif du chauffeur ou de l'opérateur absent de la vue du passager (`cancellation.reason` de `Ride`, `reason` de `listRideEvents`, messages du sujet de la course). Le rôle de l'auteur reste rendu : l'écran en a besoin. Vues du back-office inchangées (ADR 0046).
- Agent `backend` : appliquer ce retrait après le contrat, avec un test par vue.
- Agent `mobile` : écran de l'app passager ; aucune écriture de l'annulation dans la file locale (test) ; aucune `position` envoyée (test) ; doute gardé après un refus au renvoi (test) ; bandeau « Vos actions seront envoyées au retour du réseau » corrigé, car faux pour l'annulation.
- Agent `design` : proposition 59, marquer les choix comme tranchés ; relecture des captures de l'app.
- Agent `conformite` : registre T2, politique de confidentialité et note des chauffeurs : motif du passager et ses lecteurs. **Position** : la politique (« En bref » et §3.1, et la page publiée `site/confidentialite.html`) et le registre T2 disent que l'app envoie la position du passager à l'annulation ; à corriger selon la décision 5.
- Agent `qa` : scénarios sans réseau, réponse perdue, refus au renvoi.
- Aucune autre ADR n'est modifiée.
