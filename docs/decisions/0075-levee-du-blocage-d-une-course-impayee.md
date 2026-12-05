# 0075 — Levée du blocage d'une course impayée : rôles, effet, trace, information du passager

- Statut : Acceptée
- Date : 30 novembre 2026
- Décideur : Moustapha, product owner titulaire. Source : réponses écrites du 30 novembre 2026, dans la session de pilotage, aux questions 73 à 78 de `docs/api/README.md` : « 73B 74A 75A 76B 77A 78A ». Réponses reprises dans l'issue #413.
- Complète : ADR 0072 (décision 3, levée du blocage par une action du back-office avec un motif journalisé), ADR 0071 (décision 1, course `TERMINEE` non payée comptée comme ouverte), ADR 0069.
- Numérotation : 0075 était libre sur `origin/main` le 1er décembre 2026 (dernière ADR : 0074).

## Décision

1. **Question 73, rôle : B.** Le blocage est levé par l'`OPERATOR` ou l'`ADMIN`. Le `FLEET_MANAGER` est exclu.
2. **Question 74, effet sur la course : A.** La course reste `TERMINEE` et porte une marque de levée (heure, auteur, motif). Elle sort du filtre « course ouverte ». Le cycle des statuts ne change pas.
3. **Question 75, dette : A.** La dette est gardée. La course reste dans « Courses non payées » et peut encore être payée. Garde technique : la levée est refusée tant qu'un paiement de la course est `PENDING`.
4. **Question 76, motif et trace : B.** Le motif se choisit dans une liste fermée. Trace : course, auteur, heure du serveur et motif, gardés tant que la course existe. Ni le passager ni le chauffeur ne lisent le motif.
5. **Question 77, information du passager : A.** Le passager n'est pas informé de la levée pendant le pilote.
6. **Question 78, version du contrat : A, version mineure.** Constat : la réponse visait « 3.19.0 », or 3.19.0 a été prise entre-temps par la PR #489 (paramètres de suivi, fusionnée le 1er décembre 2026). L'esprit de la réponse est « version mineure » ; la levée prendra la prochaine version mineure libre au moment du contrat. Ce n'est pas une nouvelle décision.

## Reste à fixer par le titulaire

- **La liste fermée des motifs** (décision 4). Elle n'est pas fixée ; aucune valeur n'est proposée ici. Le contrat n'est pas rédigé avant sa réception.

## Suites

- Agent `architecte` : contrat de l'opération de levée, après réception de la liste des motifs.
- Agent `backend` : migration et cœur (marque de levée, trace, garde sur paiement `PENDING`, sortie du filtre « course ouverte »).
- Agent `backoffice` : action de levée dans « Courses non payées », pour `OPERATOR` et `ADMIN`.
- Agent `conformite` : avis sur la trace ; registres T2 et T5 à compléter.
- Aucune autre ADR n'est modifiée.
