# 0079 — Exception de développement à l'ADR 0055 : client de tablette de test à connexion directe pour les tests de bout en bout

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session de pilotage : « Ok A #522 ». Options et recommandation : commentaire « Décision attendue du product owner titulaire : exception à l'ADR 0055 pour les tests de bout en bout » de la PR #522. La réponse suit la recommandation de l'équipe (A).
- Origine : remarque P1 de Codex sur la PR #522 ; avis de l'agent `conformite` sur la même PR, point 4 bis.
- Déroge, sur la pile de développement seulement :
  - ADR 0055, décision 3, « Mécanisme », point 2 : « La connexion directe par mot de passe reste refusée sur tous les clients » ;
  - ADR 0055, décision 3, paragraphe « Réglages exigés de chaque client de tablette » : connexion directe par mot de passe fermée, code d'autorisation avec PKCE `S256` obligatoire, authentification du client par JWT signé ES256 ;
  - par voie de conséquence, les points de l'ADR 0040 que l'ADR 0055 maintient : point 1 (client confidentiel, « Connexion directe par mot de passe refusée ») et point 3, règle « Rôles selon le flux », pour la seule parenthèse « flux code d'autorisation » ;
  - ADR 0040, point 2 : un client public n'a aucune authentification de client (ni JWT signé ES256, ni secret).
- Inchangé : ADR 0055 et ADR 0040 en recette et en production, sans exception ; ADR 0010 ; connexion du chauffeur sur le téléphone (ADR 0055, décision 3).
- Numérotation : 0079 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0078).
- Issues et pull requests : #521 (préalable P2 des scénarios de bout en bout), PR #522, #523 (contrôle du royaume de recette), #484 (page de connexion du chauffeur).

## Contexte

Les scénarios de bout en bout (`tests/e2e/`) jouent le chauffeur par l'API. Le cœur n'accepte le rôle `DRIVER` que d'un jeton d'utilisateur émis par un client `fidju-tablette-<tabletId>` (ADR 0040, points 3 et 4). Or ces clients n'admettent que le code d'autorisation avec PKCE, joué dans une page de Keycloak (ADR 0055, décision 3). Un script ne peut pas obtenir ce jeton sans navigateur.

La PR #522 crée donc, à l'exécution, un client de tablette de test à connexion directe par mot de passe. Codex (P1) et l'agent `conformite` (point 4 bis) ont relevé que ce réglage contredit l'ADR 0055. La question a été posée au product owner titulaire.

## Décision

1. **Option A retenue.** Un client de tablette de test est admis, aux conditions suivantes :
   - client **public**, nommé `fidju-tablette-<tabletId>`, d'après une fiche `Tablet` fictive créée par la préparation ;
   - connexion directe par mot de passe ouverte ; flux navigateur et flux implicite fermés ; aucun compte de service ;
   - `fullScopeAllowed: false`, **seul le rôle `DRIVER`** mappé au client ;
   - créé à l'exécution par `tests/e2e/outils/keycloak-admin.ts` (préalable P2, issue #521), par l'API d'administration du Keycloak de développement. Il n'est écrit ni dans `infra/keycloak/realm-fidju.json`, ni dans aucun fichier de royaume.
2. **Périmètre strict.** L'exception ne vaut que sur la pile de développement : `infra/docker-compose.yml`, royaume `fidju` de développement, démarrée sur un poste de développeur ou sur un exécuteur de CI éphémère ; jamais sur le serveur de recette ou de production, et jamais dans un job qui déclare l'environnement GitHub `recette`. Toute reprise de ce client, ou d'un client qui lui ressemble, en recette ou en production est **interdite**. Aucun client `fidju-tablette-*` de la recette ou de la production n'a la connexion directe par mot de passe, ni ne devient public.
3. **Garde-fous exigés de l'outil**, tels que la PR #522 les pose. Tous sont contrôlés **avant toute écriture**, dans le cœur comme dans Keycloak :
   - adresses du cœur et de Keycloak sur un hôte admis (`localhost`, `127.0.0.1`, `[::1]`, `keycloak`), **sans chemin** : `http://localhost:8180/auth`, tunnel vers la console de la recette, est refusé ;
   - royaume `fidju` seulement ;
   - émetteur annoncé par la découverte OIDC du royaume exactement égal à `http://<hôte admis>:8180/realms/fidju` ;
   - mot de passe administrateur : `FIDJU_E2E_KC_ADMIN_PASSWORD`, sinon `infra/.env.example`, sinon la valeur documentée dans `infra/README.md`. `FIDJU_E2E_KC_ADMIN_PASSWORD` ne porte que la valeur publique de développement et n'est jamais déclarée comme secret de l'environnement `recette` ; l'outil ne lit jamais `KC_BOOTSTRAP_ADMIN_PASSWORD` de l'environnement ;
   - données fictives seulement.
   Retirer ou affaiblir un de ces garde-fous demande une nouvelle ADR.
4. **Le cœur ne change pas.** Aucun cas particulier n'y est ajouté pour ce client : il passe par les mêmes contrôles qu'une tablette réelle (`azp`, fiche `Tablet`, révocation).
5. **Option écartée : B.** Client confidentiel avec PKCE (ADR 0040), connexion jouée par un navigateur sans tête Playwright. Motif : les scénarios visent le contrat de l'API ; la page de connexion du chauffeur est couverte par #484.

## Ce qui reste ouvert

- **#523** : contrôle du royaume de recette déployé, selon le paragraphe « Réglages exigés de chaque client de tablette » de l'ADR 0055. Il doit détecter tout client `fidju-tablette-*` public ou à connexion directe par mot de passe, et être en place avant la création du premier client `fidju-tablette-*` en recette (ADR 0040, point 12).
- **Validation par les agents `backend` et `devops`** du préalable P2, notée comme attendue dans `tests/e2e/README.md`.

## Conséquences

- Agent `qa` : `tests/e2e/README.md` renvoie à l'ADR 0079 pour l'exception. Fait dans la PR #522, par un commit séparé.
- Agent `devops` : #523 ; validation du préalable P2. Le job de CI des scénarios n'utilise que la pile de développement, sans secret de recette.
- Agent `backend` : validation du préalable P2 ; aucun changement du cœur (décision 4).
- Agent `conformite` : avis sur #523.
- Agent `mobile` : aucun changement. L'app chauffeur garde le mécanisme de l'ADR 0055.
- Aucune autre ADR n'est modifiée.
