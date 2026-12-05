# 0077 — Jetons Keycloak du passager : authentificateur sur mesure et ticket à usage unique

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session du point quotidien, à la décision 1 du point du 5 décembre : « pour 1 accord B ». Options et recommandation : commentaire de l'agent `architecte` du 4 décembre dans #512. La réponse suit la recommandation de l'architecte.
- Précision demandée par le titulaire avant sa réponse, et donnée dans la même session : le passager se connecte par son numéro et un code SMS, sans application d'authentification ; le second facteur ne vise que les rôles du back-office (ADR 0020), pas le chauffeur (ADR 0055). Aucune des options ne change ce parcours.
- Complète : ADR 0010 (numéros du personnel), ADR 0020, ADR 0066 ; question 21 de `docs/api/README.md`.
- Numérotation : 0077 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0076).
- Issues et pull requests : #512 (partie 2, `verifyOtp`), PR #515 (partie 1, `requestOtp`).

## Décision

1. **Mécanisme : B.** Après la vérification du code SMS, le cœur crée un ticket signé, à usage unique et de courte durée (environ 60 s). Un flux dédié de Keycloak l'échange contre les jetons du client public `fidju-passenger-app`, au moyen d'un authentificateur sur mesure (extension Java, image Keycloak personnalisée). Ce flux refuse tout compte qui n'a pas le rôle `PASSENGER`.
2. **Variante admise** : l'octroi par assertion JWT (RFC 7523) remplace l'extension s'il est stable, sans préversion, dans la version de Keycloak en service (26.7.5). L'agent `devops` le vérifie par un essai ; à défaut, l'extension est retenue.
3. Options écartées : A, échange de jeton avec usurpation par le compte de service du cœur (fonctions en préversion, droits étendus de `fidju-backend`) ; C, jetons émis par le cœur (contraire au contrat).

## Ce qui reste ouvert

- Durée de session de `fidju-passenger-app` (ADR 0066) : à proposer par `architecte`.
- Clients `fidju-passenger-app` et `fidju-backend` absents du royaume de recette (`infra/recette/README.md`).
- Description du compte de service `fidju-backend`, qui annonce « l'obtention des jetons des passagers » : à corriger.
- Façon de se connecter en développement et en recette avec le faux fournisseur SMS.

## Conséquences

- Agent `devops` : essai de la variante RFC 7523 sur Keycloak 26.7.5 ; image Keycloak personnalisée si l'extension est retenue ; clients du royaume de recette.
- Agent `backend` : partie 2 de #512 (création idempotente du compte `PASSENGER`, `verifyOtp`, émetteur du ticket derrière l'interface d'émetteur de jetons du module `account`), label `validation-humaine`.
- Agent `architecte` : phrase du contrat sur l'émission des jetons de `verifyOtp` reformulée ; question 21 close.
- Agent `conformite` : avis sur l'usage du flux et sur la signature du ticket avant fusion.
- Aucune autre ADR n'est modifiée.
