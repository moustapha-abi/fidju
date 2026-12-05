# 0077 — Jetons Keycloak du passager : authentificateur sur mesure et ticket à usage unique

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session du point quotidien, à la décision 1 du point du 5 décembre : « pour 1 accord B ». Options et recommandation : commentaire de l'agent `architecte` du 4 décembre dans #512. La réponse suit la recommandation de l'architecte.
- Précision demandée par le titulaire avant sa réponse, et donnée dans la même session : le passager se connecte par son numéro et un code SMS, sans application d'authentification ; le second facteur ne vise que les rôles du back-office (ADR 0020), pas le chauffeur (ADR 0055). Aucune des options ne change ce parcours.
- Complète : ADR 0010 (numéros du personnel), ADR 0020, ADR 0066 ; question 21 de `docs/api/README.md`.
- Numérotation : 0077 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0076).
- Issues et pull requests : #512 (partie 2, `verifyOtp`), PR #515 (partie 1, `requestOtp`).

## Décision

1. **Mécanisme : B.** Après la vérification du code SMS, le cœur crée un ticket signé, à usage unique et de courte durée (environ 60 s). Un flux dédié de Keycloak l'échange contre les jetons du client public `fidju-passenger-app`, au moyen d'un authentificateur sur mesure (extension Java, image Keycloak personnalisée). Garde-fous de B :
   - Keycloak, au moment de l'échange, n'émet de jetons que pour un compte actif dont les rôles sont **exactement** `PASSENGER` (ADR 0010) : un compte désactivé, ou qui porte aussi un rôle du chauffeur ou du back-office, est refusé, même s'il a `PASSENGER` ;
   - le compte de service `fidju-backend` ne reçoit **aucun droit nouveau** dans Keycloak ;
   - le ticket ne vaut que pour ce flux et ce client, une seule fois, et n'ouvre aucun autre mode de connexion.
2. **Variante admise** : l'octroi par assertion JWT (RFC 7523) remplace l'extension s'il est stable, sans préversion, dans la version de Keycloak en service (26.7.5), et seulement s'il applique tous les garde-fous de la décision 1. L'agent `devops` le vérifie par un essai ; à défaut, l'extension est retenue.
3. Options écartées : A, échange de jeton avec usurpation par le compte de service du cœur (fonctions en préversion, droits étendus de `fidju-backend`) ; C, jetons émis par le cœur (contraire au contrat).

## Ce qui reste ouvert

À trancher avant la fusion de la partie 2 de #512 (réserves R3 à R9 de l'avis `conformite` du 5 décembre sur la PR #518) :

- **Clé de signature du ticket** : signature asymétrique, clé privée détenue par le cœur seul, hors du dépôt, distincte par environnement ; algorithme, `kid` et rotation à fixer.
- **Rejeu** : `jti` mémorisé par Keycloak jusqu'à l'expiration, audience propre au flux, revendications minimales, aucun numéro de téléphone dans le ticket.
- **Durée** : borne haute ferme du ticket et tolérance d'horloge fixée.
- **Qui présente le ticket** : de préférence le cœur lui-même, pour que le ticket ne quitte pas le serveur ; si le flux passe par l'octroi direct du client public, il n'accepte que le ticket, sans repli.
- **Journaux** : ni ticket, ni jetons, ni numéro complet ; échecs journalisés par motif ; durée de conservation des événements Keycloak (adresse IP) à fixer et à reporter au registre des traitements.
- **Développement et recette** : le mode de connexion retenu avec le faux fournisseur SMS n'existe pas en production.
- **Image Keycloak personnalisée** : construite par la CI depuis une version épinglée, extension testée, essai refait à chaque montée de version.

Autres points ouverts :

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
