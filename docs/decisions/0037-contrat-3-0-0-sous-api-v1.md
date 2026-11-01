# 0037 — Contrat 3.0.0 gardé sous le préfixe `/api/v1`

- Statut : acceptée
- Date : 31 octobre 2026
- Décideur : Moustapha, product owner (accord donné sur la PR #146, question 1 de l'issue #123)

## Contexte

La PR #146 corrige le constat C2 de la revue de conformité du contrat (ADR 0034, point 4 ; ADR 0035, point 1) : le service et les positions sont rattachés à la tablette et au chauffeur appelants, identifiés par le jeton. Le contrat passe en version majeure 3.0.0 : `ShiftOpen.vehicleId` est retiré et deux règles d'entrée sont durcies.

La règle 2 de `docs/api/README.md` (versionnement) tolère les ruptures sans changement de préfixe jusqu'à la première mise en recette seulement. Le cœur est servi en recette depuis le lot 0. Garder `/api/v1` pour la 3.0.0 est donc un écart à cette règle. Au 31 octobre 2026, aucun jeton `DRIVER` ni `TABLET` n'est délivré en recette et aucune app chauffeur n'y est installée : `openShift` et `submitPositions` n'ont aucun appelant.

Question posée (issue #123, question 1) : garder la 3.0.0 sous `/api/v1`, ou ouvrir `/api/v2`.

## Décision

**Le contrat 3.0.0 reste sous le préfixe `/api/v1`.** Réponse du product owner titulaire : « Accord PR#146 et version 3.0.0 reste sous api/v1 ».

L'exception vaut pour la version 3.0.0 seulement. Elle ne modifie pas la règle 2 du README pour les versions suivantes.

## Conséquences

- Aucun second préfixe à servir ni à tester : le cœur, le back-office et les futures apps ne connaissent que `/api/v1`.
- Le back-end aligne `driver` et `tracking` sur la 3.0.0 sous `/api/v1`, après l'ADR sur l'identité de la tablette (issue #123, question 2).
- Toute rupture ultérieure du contrat, une fois des clients `DRIVER`, `TABLET` ou passager servis en recette, suit la règle 2 du README ; une nouvelle exception demande une nouvelle décision.
- L'architecte remplace dans `docs/api/README.md` la mention « soumis au product owner dans l'issue #123 » par un renvoi à cette ADR, dans sa prochaine PR sur le contrat.
