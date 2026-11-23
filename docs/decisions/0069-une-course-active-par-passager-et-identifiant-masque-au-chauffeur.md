# 0069 — Une seule course active par passager, identifiant du passager masqué au chauffeur

- Statut : acceptée
- Date : 23 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse du 23 novembre 2026 (heure de Dakar), donnée hors de GitHub et consignée par l'agent `product-owner` dans l'issue #413 : « option A aux deux questions de l'avis de conformité ».
- Complète : L1-RID-01 (commande depuis l'app passager), ADR 0061 (connexion au moment de commander).
- Numérotation : 0068 est réservé par la proposition de la PR #412 ; 0069 était libre sur `main` le 23 novembre 2026.
- Source : avis de l'agent `conformite` sur la PR #409, questions 1 et 2 : https://github.com/moustapha-abi/fidju/pull/409#issuecomment-7087347171

## Contexte

La PR #409 (fusionnée le 23 novembre) ouvre `createPassengerRide`. L'avis de conformité relève deux points :

1. Un passager peut avoir plusieurs courses actives en même temps : avec des clés d'idempotence différentes, un seul compte peut occuper les 8 chauffeurs du pilote (OWASP API6). Options : A, une seule course active (409) ; B, une limite de débit ; C, rien au pilote.
2. L'identifiant du compte passager (`PassengerSummary.id` dans `getRide`, `actor.userId` du passager dans `listRideEvents`) est visible par le chauffeur, alors que le registre des traitements (T2) ne lui prévoit que le prénom. Options : A, le masquer dans les vues du chauffeur ; B, le garder et l'écrire au registre.

## Décision

1. **Une seule course active par passager.** `createPassengerRide` refuse une nouvelle commande, avec un code `409`, tant que le passager a une course active. Aucune course n'est créée.
2. **Identifiant du compte passager masqué dans les vues du chauffeur** : `passenger.id` dans `getRide` et dans les réponses rejouées vues par le chauffeur, `actor.userId` du passager dans `listRideEvents`. Le prénom reste visible.

La liste des statuts comptés comme « actifs » n'est pas fixée par cette décision : l'agent `architecte` la propose d'après les statuts existants, et le product owner titulaire la valide.

## Conséquences

- Agent `architecte` : nouvelle version du contrat (code d'erreur `409` de `createPassengerRide`, statuts actifs proposés, masquage dans les vues du chauffeur).
- Agent `backend` : code et tests après le contrat, critères d'acceptation de l'issue #413.
- Agent `conformite` : registre T2 mis à jour (données visibles du chauffeur).
- Options écartées : limite de débit (1-B), aucune limite au pilote (1-C), identifiant gardé et inscrit au registre (2-B).
