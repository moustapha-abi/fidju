# 0038 — Arbitrages du 1er novembre 2026

- Statut : acceptée
- Date : 1er novembre 2026
- Décideur : Moustapha, product owner (réponse « ok » aux décisions 1 à 5 du point du 1er novembre 2026, qui accepte les recommandations)

## Contexte

Le point du 1er novembre 2026 posait cinq questions au product owner titulaire, chacune avec des options et une recommandation de l'agent `product-owner`. Les questions 1 à 3 viennent de la partie 1 de L1-DRV-04 (issue #147, PR #150), la question 4 de la correction du constat C2 (issue #123, PR #146), la question 5 de l'accord du 31 octobre sur le préfixe du contrat 3.0.0 (ADR 0037).

## Décision

1. **Créneau passé ou commencé** (issue #147, question 1). Options : refuser / garder le contrat, qui l'autorise. **Réponse : refuser.** Un créneau ne peut être créé que dans le futur ; seul un créneau à venir (`PLANNED` dont le début n'est pas atteint) peut être modifié ou annulé, conformément au backlog (« modifier ou supprimer un créneau à venir »).
2. **Deuxième annulation d'un créneau** (issue #147, question 3). Options : `409 PLANNED_SHIFT_NOT_EDITABLE` / `200` sans effet. **Réponse : 409**, comportement actuel du code.
3. **Journal des créneaux** (issue #147, question 4). Options : texte de la note libre gardé / mention « note modifiée » seulement ; durée proposée par la conformité : 12 mois. **Réponse : journal conservé 12 mois ; il enregistre « note modifiée » sans le texte de la note.**
4. **Règle « Tablette appelante »** (issue #123, question 3). Options : étendue aux autres routes `DRIVER` (fin de service, courses, encaissements, WebSocket) / limitée à `openShift` et `submitPositions`. **Réponse : étendue**, avant tout usage par de vrais chauffeurs.
5. **ADR 0037** (contrat 3.0.0 sous `/api/v1`). Options : ouvrir et fusionner la PR / pas d'ADR. **Réponse : ouvrir et fusionner** ; l'ADR 0037 accompagne celle-ci.

## Conséquences

- **Points 1 à 3** : l'architecte aligne le contrat (`docs/api/openapi.yaml`) sur ces règles pour les créneaux planifiés ; le back-end les applique dans `driver`, avec tests, dans une partie suivante de L1-DRV-04. Le registre des traitements reçoit la durée de 12 mois du journal (agent `conformite`).
- **Point 4** : l'architecte étend la règle « Tablette appelante » aux routes `DRIVER` concernées du contrat, dans la même ADR que l'identité de la tablette (issue #123, question 2) ou à sa suite ; le back-end l'applique avant tout usage par de vrais chauffeurs.
- **Point 5** : voir l'ADR 0037.
- Restent ouvertes dans #147 : tolérance de prise de service (bloque la partie 3), horizon du planning sur la tablette, information du chauffeur, créneau hors heures d'ouverture ou sur véhicule en `MAINTENANCE`.
