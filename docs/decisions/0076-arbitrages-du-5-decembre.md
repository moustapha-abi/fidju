# 0076 — Arbitrages du 5 décembre : échec du fournisseur SMS, écran de démarrage, identifiants masqués au passager, conservation des sauvegardes, file locale, séance Wave

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session du point quotidien, aux décisions attendues en tête du point du 5 décembre : « 2-b, 3A, 4 masquer, 5A, 6 oui, 7A ». Les options et la recommandation de chaque décision sont celles du point (`docs/rapports/2026-12-05.md`, branche `rapports`). Chaque réponse suit la recommandation de l'agent `product-owner`.
- Remplace : ADR 0074, décision 3 (conservation de 29 jours). Le reste de l'ADR 0074 est inchangé.
- Complète : ADR 0062 (point 4, erreur du fournisseur SMS visible), ADR 0010 (numéros du personnel indiscernables), ADR 0049 (accord de fusion).
- Numérotation : 0076 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0075).
- Issues et pull requests : #512 et PR #515 ; PR #502 ; PR #506 ; #469 et PR #508 ; PR #396 et #286 ; #12.

## Décision

1. **Échec du fournisseur SMS à la demande de code (PR #515, question 1) : B.** Le code SMS est envoyé de façon asynchrone, après la validation de la transaction de la demande. `202` signifie « envoi demandé », pour un passager comme pour un numéro du personnel ; `Retry-After` et les horodatages sont calculés avant l'envoi. L'échec du fournisseur ne change pas la réponse de `requestOtp`. Options écartées : A, `202` pour tous avec l'envoi gardé dans la transaction ; C, avenant au contrat pour une réponse `503`.
2. **Écran de démarrage sur réseau lent (PR #502, question 3) : A.** La question est traitée après la fusion, dans une suite de L1-RID-04 ; #502 est fusionnée telle quelle. Option écartée : B, trancher avant la fusion.
3. **`actor.userId` dans la vue du passager (PR #506, question 1) : masqué.** Le cœur écrit `actor.userId` à `null` dans les messages de statut envoyés au passager ; le rôle reste rendu. Option écartée : le montrer, comme l'exemple actuel de `websocket.md` §3.4.
4. **Durée de conservation des sauvegardes (PR #508, issue #469) : A, 28 jours** (`FIDJU_BACKUP_RETENTION_DAYS=28`). Avec une sauvegarde complète par nuit, une donnée supprimée sort des sauvegardes en 30 jours au plus. La politique publiée « 30 jours glissants » reste exacte. Options écartées : B, 29 jours et politique « jusqu'à 31 » ; C, 29 jours et écart accepté.
5. **File locale (PR #396) fusionnée avant le chiffrement de #286 : oui.** Condition de l'avis `conformite` du 30 novembre maintenue : aucune app ne branche la file sur un appareil tant que #286 n'est pas fusionnée (réserve R1).
6. **Compte Wave : A.** Séance avec M. THIAM le lundi 7 décembre (formulaire Wave, appel au 200 600, dépôt des pièces, puis comptes des stores si le D-U-N-S est trouvé), selon le déroulé de #12. Option écartée : B, essai réel reporté en janvier.

## Ce qui reste ouvert

- **Décision 1** : le canal qui rend l'échec d'envoi visible au passager (critère de L1-ACC-01, ADR 0062 point 4), la supervision des échecs et le renvoi sans pénalité. Proposition à faire par `architecte` et `backend`.
- **Mécanisme des jetons Keycloak du passager** (#512) et **valeurs des limites de `requestOtp`** (question 2 de #515) : non tranchés le 5 décembre.
- **Décision 3** : `recordedBy.userId` rendu au passager par `getPayment` et `listRidePayments` (question 2 de #506) : non tranché.

## Conséquences

- Agent `backend` : envoi asynchrone dans #515 ; les trois fils P1 de Codex rattachés sont traités par ce changement. Nouvel avis `conformite` et nouvelle revue Codex sur le commit qui l'applique.
- Agent `architecte` : contrat de `requestOtp` (sens de `202`, aucune réponse `5xx`) ; exemple et description de `Actor.userId` dans `websocket.md` §3.4 alignés sur le masquage.
- Agent `devops` : valeur 28 dans #508 (workflow et contrôles de la CI) ; le reste de la PR est inchangé.
- Agent `conformite` : registre T10 (28 jours, durée maximale de 30 jours).
- Agent `mobile` : #396 à mettre à jour avec `main` (conflit) avant la fusion ; la réserve R1 bloque toute PR qui branche la file avant #286.
- Agent `product-owner` : fusion de #502 et #506 sous l'ADR 0049 ; suivi de la séance du 7 décembre dans #12.
- Aucune autre ADR n'est modifiée.
