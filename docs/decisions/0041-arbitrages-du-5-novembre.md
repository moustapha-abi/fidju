# 0041 — Arbitrages du 5 novembre 2026

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner. Deux séries de réponses, données le 5 novembre 2026 :
  - PR #180 (contrat 3.2.0) : accord de fusion « Je donne mon accord », avec les recommandations de la description sur les questions 32 à 37 de `docs/api/README.md` : « 32-B, 33-A pour l'instant, 34-A, 35-B, 36-A, 37-A » ;
  - issue #83 (L1-ACC-02, partie 2b, PR #181) : « 1. Journalisation des consultations `getUser` : oui (A) […] 2. Schéma résumé pour `listUsers` : oui (A) […] 3. Maquette 5 : ajouter l'entrée « Comptes » en fin de menu, réservée à l'administrateur. »
- Complète : ADR 0040 (point 9, règles de la révocation laissées à proposer ; questions 32 à 37 du contrat 3.2.0)
- Remplace en partie : ADR 0040, point 9, premier geste (« déclenché par le gestionnaire de flotte depuis le back-office ») et conséquence « Architecte » (« route de révocation réservée au gestionnaire de flotte ») : la révocation peut aussi être déclenchée par l'administrateur (point 1 ci-dessous). Le reste de l'ADR 0040 est inchangé.

## Contexte

### Contrat 3.2.0, identité et révocation de la tablette

La PR #180 a publié le contrat 3.2.0, qui applique l'ADR 0040 (identité de la tablette, révocation). Elle a été fusionnée le 5 novembre 2026. Sa description posait six questions de détail au product owner titulaire, numérotées 32 à 37 dans `docs/api/README.md`, avec la recommandation de l'architecte. L'avis de l'agent `conformite` sur la PR #180 (favorable avec réserves) en a commenté chacune et relevé sept constats. Deux d'entre eux concernent la présente décision :

- constat 4 : la durée de conservation du journal de `revokeTablet` n'est pas fixée, et la journalisation d'un second appel sans effet n'est pas précisée ;
- constat 7 : avec l'option A de la question 36, une alerte de sécurité d'un chauffeur connecté sur la tablette d'un autre véhicule serait refusée. Le cas est improbable, mais il touche à la sécurité des personnes.

### Annuaire des comptes, L1-ACC-02 partie 2b

La PR #181 a livré l'écran de consultation de l'annuaire des comptes au back-office, réservé à l'administrateur (`listUsers`, `getUser`). Elle a été fusionnée le 5 novembre 2026. Elle a soulevé trois questions, posées dans l'issue #83 et à trancher avant la création de comptes réels :

- la revue de conformité relève que les consultations de `getUser`, qui rend le numéro de permis, ne sont pas journalisées, alors que le dossier de conception (section 8) demande de journaliser les consultations du dossier chauffeur ;
- la liste reçoit de `listUsers` le téléphone, le courriel et le numéro de permis, sans les afficher ;
- la nouvelle entrée « Comptes » du menu ne figure pas dans la description de la maquette 5 (`docs/conception/maquettes.md`), qui compte 7 entrées.

## Décision

### Contrat 3.2.0 (questions 32 à 37)

1. **Rôles de `revokeTablet`** (question 32). **Réponse : B.** `FLEET_MANAGER` et `ADMIN` peuvent révoquer une tablette, comme pour les autres routes de gestion des tablettes. Un vol signalé en l'absence du gestionnaire est ainsi bloqué sans attendre. Le contrat 3.2.0 réserve encore la route à `FLEET_MANAGER` : il est à mettre à jour.
2. **Levée d'une révocation, tablette retrouvée** (question 33). **Réponse : A, pour l'instant.** Aucune levée : une tablette révoquée le reste. L'option B (levée par le gestionnaire de flotte après effacement par la MDM et nouvel enrôlement de la clé, journalisée) sera proposée par une nouvelle ADR, avant la première tablette retrouvée. Pour cette option B, la conformité demande au minimum : effacement par la MDM, nouvelle clé, auteur et motif au journal, association remise à zéro.
3. **Service ouvert au moment de la révocation** (question 34). **Réponse : A.** La révocation ne touche pas le service. Il est fermé selon l'ADR 0021 (fermeture automatique, ou par le gestionnaire quand la route sera au contrat).
4. **Association d'une tablette révoquée** (question 35). **Réponse : B.** `assignTabletToVehicle` refuse une tablette révoquée par un nouveau code `409`. La dissociation reste admise, pour poser la tablette de rechange.
5. **Action du chauffeur depuis la tablette d'un autre véhicule** (question 36). **Réponse : A.** L'action est refusée (`404 RESOURCE_NOT_FOUND` ou `409 NO_OPEN_SHIFT`) : le service doit être sur le véhicule de la tablette appelante (constat C2). Un service resté ouvert sur une tablette hors d'usage est fermé par le gestionnaire (ADR 0021).
   **Réserve de la conformité (constat 7 de son avis sur la PR #180).** Avec cette règle, une alerte de sécurité d'un chauffeur connecté sur la tablette d'un autre véhicule serait refusée. Le cas est improbable, mais il touche à la sécurité des personnes. Il est à traiter avec L1-SAF-01 (bouton d'alerte). La réponse reste une question ouverte pour le product owner titulaire (voir « Questions ouvertes »).
6. **Classement de la version 3.2.0** (question 37). **Réponse : A.** Version mineure, sous `/api/v1`. Écart reconnu au critère de la 3.0.0 (ADR 0037) : des règles d'entrée sont durcies. Il est accepté parce qu'aucun jeton `DRIVER` ni `TABLET` n'est délivré en recette : aucune requête qu'un client servi peut envoyer n'est refusée.

### Annuaire des comptes (issue #83, partie 2b)

7. **Journalisation des consultations de `getUser`** (question 1). **Réponse : A, oui.** Chaque consultation est journalisée côté cœur : auteur, compte consulté, heure, sans les valeurs consultées. À faire avant la création de comptes réels.
8. **Schéma résumé pour `listUsers`** (question 2). **Réponse : A, oui.** La liste ne reçoit plus que ce qu'elle affiche. L'architecte propose le schéma dans le contrat.
9. **Maquette 5** (question 3). **Réponse : oui.** La description de la maquette 5 reçoit l'entrée « Comptes », en fin de menu, réservée à l'administrateur.

## Questions au product owner titulaire et réponses

| N° | Question | Options | Recommandation | Réponse |
| --- | --- | --- | --- | --- |
| 32 | Rôles de `revokeTablet` | A, `FLEET_MANAGER` seul ; B, `FLEET_MANAGER` et `ADMIN` | B (architecte, conformité) | **B** |
| 33 | Levée d'une révocation | A, aucune levée ; B, levée par le gestionnaire après effacement MDM et nouvelle clé, journalisée | B par une nouvelle ADR ; A d'ici là | **A pour l'instant** |
| 34 | Service ouvert à la révocation | A, non touché, fermé selon l'ADR 0021 ; B, fermé par la révocation | A | **A** |
| 35 | Association d'une tablette révoquée | A, admise ; B, refusée par un `409`, dissociation admise | B | **B** |
| 36 | Action depuis la tablette d'un autre véhicule | A, refusée ; B, fin de service admise depuis toute tablette de la flotte | A, sous réserve du constat 7 | **A** (réserve du constat 7 ouverte) |
| 37 | Classement de la 3.2.0 | A, mineure sous `/api/v1` ; B, majeure 4.0.0 | A | **A** |
| #83-1 | Journal des consultations de `getUser` | A, oui ; B, non | A | **A** |
| #83-2 | Schéma résumé pour `listUsers` | A, proposition de l'architecte ; B, schéma actuel | A | **A** |
| #83-3 | Entrée « Comptes » dans la maquette 5 | oui ; non | oui | **oui** |

### Questions ouvertes

- **Alerte de sécurité depuis la tablette d'un autre véhicule** (constat 7) : à trancher avec L1-SAF-01, avant sa réalisation.
- **Durée de conservation du journal de `revokeTablet`** (constat 4), et journalisation d'un second appel sans effet : aucune durée n'est fixée par cette ADR.
- **Durée de conservation du journal des consultations de `getUser`** : aucune durée n'est fixée par cette ADR.
- **Règles de levée d'une révocation** (question 33, option B) : nouvelle ADR avant la première tablette retrouvée.
- Restent ouvertes dans l'issue #83 les questions de la partie 2a : nom d'utilisateur Keycloak d'un compte back-office, durées de conservation des réponses mémorisées et du journal des appels d'administration Keycloak, création d'un compte `ADMIN` par l'API (C22, #52).

## Conséquences

### Architecte

- Contrat 3.2.x (`docs/api/openapi.yaml`, `docs/api/README.md`) :
  - `revokeTablet` : `x-roles` `FLEET_MANAGER` et `ADMIN` (point 1) ;
  - `assignTabletToVehicle` : nouveau code `409` pour une tablette révoquée, dissociation toujours admise (point 4) ;
  - schéma résumé pour la réponse de `listUsers` (point 8) ;
  - journalisation des consultations de `getUser`, si le contrat la décrit (point 7) ;
  - questions 32 à 37 de `docs/api/README.md` levées par renvoi à cette ADR.
- Proposition sur la levée d'une révocation, par une nouvelle ADR, avant la première tablette retrouvée (point 2).

### Back-end

- Révocation selon le contrat mis à jour, ouverte à `ADMIN` (point 1).
- Refus d'association d'une tablette révoquée, avec tests (point 4).
- Journal des consultations de `getUser` (auteur, compte consulté, heure, sans les valeurs), avec tests, avant la création de comptes réels (point 7).
- Schéma résumé de `listUsers` après le contrat (point 8).

### Back-office

- Bouton « Révoquer » sur la fiche d'une tablette, après le contrat mis à jour, pour `FLEET_MANAGER` et `ADMIN`, sans levée (points 1 et 2). Écran relu par l'agent `design`.
- Liste de l'annuaire branchée sur le schéma résumé, une fois au contrat (point 8).

### Design

- Description de la maquette 5 : entrée « Comptes » en fin de menu, réservée à l'administrateur (point 9). Mise à jour faite dans une pull request à part, par l'agent qui tient ces maquettes (`docs/conception/maquettes.md` ou `docs/design/`, ADR 0028).

### Conformité

- Registre des traitements : journal de `revokeTablet` (constat 4) et journal des consultations de `getUser`. Les durées de conservation restent à proposer au product owner titulaire.
- Constat 7 : à reprendre à la revue de L1-SAF-01.

### Product owner

- Suivi dans l'issue #123 (révocation) et dans l'issue #83 (journal de `getUser` avant les comptes réels, schéma résumé).
- Questions ouvertes ci-dessus rappelées au point quotidien jusqu'à leur réponse. La réserve du constat 7 est ajoutée comme question ouverte à L1-SAF-01 dans `docs/backlog/lot-1.md`.
