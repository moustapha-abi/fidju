# 0042 — Arbitrages du 5 novembre 2026, suite

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses données le 5 novembre 2026 au point quotidien du jour (`docs/rapports/2026-11-05.md`, branche `rapports`), en direct dans la session de l'agent `product-owner` : « 1-Accord, 2- Accord, 3-Accord, 4 - Accord option B ».
- Complète : ADR 0041 (contrat 3.3.0), ADR 0037 (règle 2 des versions)

## Contexte

Le point quotidien du 5 novembre posait quatre décisions :

1. la fusion de la PR #183 (tablette appelante résolue par `azp`, L1-TRK-01, partie backend 1) ;
2. la fusion de la PR #185 (contrat 3.3.0) et le classement de cette version (question 38 de `docs/api/README.md`) : A, mineure 3.3.0 sous `/api/v1`, avec un écart reconnu à la règle 2 ; B, majeure 4.0.0 ;
3. la fusion de la PR #188 (création d'un compte au back-office, L1-ACC-02, partie 2c) et la création d'un compte `ADMIN` depuis l'écran : A, jamais par l'écran, seulement dans Keycloak ; B, case Administrateur ajoutée après la réponse à la question C22 (#52) ;
4. la remise du mot de passe initial (question 23 de `docs/api/README.md`, constat C3 de la revue de conformité de #188) : A, mot de passe temporaire remis en main propre pour tous les comptes ; B, mot de passe temporaire changé à la première connexion sur la tablette pour les chauffeurs, courriel d'action Keycloak pour les comptes back-office.

## Décision

1. **PR #183** : accord de fusion. Fusionnée le 5 novembre 2026.
2. **Classement de la version 3.3.0** (question 38) : **A**. Version mineure, sous `/api/v1`. Écart reconnu à la règle 2 (ADR 0037) : des champs sont retirés de la réponse de `listUsers`, dont le seul client servi (écran « Comptes » du back-office) ne lit aucun ; une association jusque-là acceptée (tablette révoquée) est refusée alors qu'aucune tablette n'est révoquée en recette. PR #185 fusionnée le 5 novembre 2026.
3. **Compte `ADMIN` depuis le back-office** : **A**. Aucun compte `ADMIN` n'est créé depuis l'écran « Comptes » ; il est créé dans Keycloak par l'administrateur technique. Cette réponse vaut tant que la question C22 (#52, création d'un compte `ADMIN` par l'API) est ouverte. PR #188 fusionnée le 5 novembre 2026.
4. **Remise des identifiants initiaux** (question 23) : **B**.
   - Chauffeurs : mot de passe temporaire, changement obligatoire à la première connexion sur la tablette.
   - Comptes back-office : courriel d'action Keycloak (définition du mot de passe par la personne elle-même).
   - Cette ADR ne fixe ni la façon dont le mot de passe temporaire est transmis au chauffeur ni le cas d'un compte back-office sans courriel : questions ouvertes.

## Questions ouvertes

- Transmission du mot de passe temporaire au chauffeur (qui le remet, par quel moyen).
- Compte back-office créé sans courriel (le courriel est facultatif dans `UserCreate`) : courriel rendu obligatoire pour les comptes back-office, ou autre modalité.
- Restent ouvertes dans #83 : nom d'utilisateur Keycloak d'un compte back-office, durées de conservation des réponses mémorisées et du journal d'administration Keycloak, C22 (#52).

## Conséquences

- **Architecte** : question 38 levée par renvoi à cette ADR ; question 23 précisée (option B) dans `docs/api/README.md`.
- **Back-office** : phrase d'aide sur le mot de passe du volet « Nouveau compte » ajustée à l'option B (remarque 2 de la relecture design et constat C3 de la conformité sur #188).
- **Back-end** : PR #189 (repères locaux) à reprendre après #183 : intégration de `main`, migration V20 après V19, tests de `SecurityConfiguration` adaptés (constat 1 de la conformité sur #189).
- **Product owner** : réponses consignées dans #83 et #123 ; questions ouvertes rappelées au point quotidien.
