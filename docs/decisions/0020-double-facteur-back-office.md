# 0020 — Double facteur obligatoire pour les rôles du back-office dès la recette

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 24 octobre 2026, issue #50)

## Contexte

L'ADR 0010 prévoit une connexion au back-office par mot de passe et double facteur. Aujourd'hui, ce double facteur est réglé compte par compte. Il se contourne de deux façons : un compte non enrôlé, ou un code à usage unique supprimé depuis la console de compte. La revue de conformité de la PR #48 (constats B10 et C21) recommande de l'imposer par le flux de connexion.

## Décision

Le double facteur est obligatoire pour les quatre rôles du back-office (`OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`). Il s'applique dès l'environnement de recette et dans tous les environnements suivants.

## Conséquences

- Keycloak exige le double facteur dans le flux de connexion, comme étape requise. Il s'applique à tout compte qui porte un rôle du back-office, quel que soit le client.
- Un compte ne peut pas le retirer depuis la console de compte. La mise en œuvre est suivie dans #51 (C21).
- Les autres points de #50 restent à faire par les agents responsables :
  - une portée de rôles par client ;
  - la vérification du client émetteur par le cœur ;
  - le contrôle dans `infra/scripts/check-stack.sh`.
- L'environnement de développement peut l'appliquer plus tôt (recommandation de la conformité), sans obligation.
