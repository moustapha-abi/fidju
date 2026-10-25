# 0023 — Montant dû rappelé sur le reçu en cas d'écart

- Statut : acceptée
- Date : 25 octobre 2026
- Décideur : Moustapha, product owner (accord écrit du 25 octobre 2026 en réponse au point quotidien, décision 3 ; PR #67, question 1)

## Contexte

En espèces, le chauffeur peut encaisser un montant différent du montant dû. Il indique alors le motif de l'écart (ADR 0012 ; PR #67).

Le reçu montre le prix annoncé, la réduction et le montant payé (L1-PAY-04). Avec un écart, ces trois lignes ne s'additionnent pas. Exemple : prix annoncé 500 FCFA, réduction 100 FCFA, montant payé 300 FCFA.

La revue de conformité de la PR #67 relève un risque : « 400 dus, 300 payés » peut se lire comme une reconnaissance de dette, alors qu'aucune règle ne dit que le passager doit le reste.

## Décision

- **Cas d'écart.** Quand le montant payé diffère du montant dû, le reçu ajoute une ligne « Montant dû ». Le montant payé reste le montant principal du reçu.
- **Libellés.** Aucune formulation ne suggère un solde à payer : pas de « reste à payer », de « solde » ni de « à régler ».
- **Motif.** Le motif de l'écart n'est pas montré au passager.
- **Cas sans écart.** Sans écart, le reçu ne porte pas de ligne « Montant dû ».

## Conséquences

- L1-PAY-04 reçoit le critère correspondant.
- Le prototype de la PR #67 est conforme à cette décision.
- Les mentions légales du reçu restent à fixer : raison sociale et NINEA de Kanuuren SUARL (ADR 0017), numérotation (#31). Elles sont à faire valider par le comptable ou le juriste.
- Le cas d'un trop-perçu reste à trancher. Une question ouverte est ajoutée à L1-PAY-01.
