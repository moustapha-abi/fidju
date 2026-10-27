# Back-end FIDJU

Cœur applicatif Spring Boot 3, monolithe modulaire (Spring Modulith, ADR 0006). Ce dossier contient le squelette de la story L0-04 et la vérification des jetons et des rôles par l'API (L1-ACC-02, partie 1). Aucune route métier pour l'instant.

## Versions

| Élément | Version | Remarque |
| --- | --- | --- |
| Java | 21 | JDK Temurin en CI |
| Spring Boot | 3.5.16 | dernière version libre publiée de la branche 3.x |
| Spring Modulith | 1.4.13 | branche 1.4, compatible Spring Boot 3.5 |
| Maven | 3.9.11 | fourni par le wrapper (`mvnw`) |

## Pourquoi Maven

- La pile de l'agent `backend` retient Maven, et sa liste de contrôle avant pull request demande `./mvnw verify`. Garder un seul outil évite deux conventions de construction dans l'équipe.
- Le wrapper est en mode `only-script` (Maven Wrapper 3.3.4) : `mvnw` télécharge directement la distribution Maven indiquée dans `.mvn/wrapper/maven-wrapper.properties`. Aucun jar binaire n'est versionné dans le dépôt.
- Seul prérequis sur un poste : un JDK 21 (`JAVA_HOME` ou `java` dans le `PATH`), et `curl` ou `wget` pour le premier téléchargement de Maven.

## Construire, tester, lancer

Depuis `backend/` :

```sh
./mvnw verify            # compilation, tests, empaquetage
./mvnw test              # tests seuls
./mvnw spring-boot:run   # lance le cœur sur http://localhost:8080
```

Sous Windows, remplacer `./mvnw` par `mvnw.cmd`. Le port se change avec la variable d'environnement `PORT`.

Le cœur démarre sans base de données ni service externe ; Keycloak n'est contacté qu'à la première requête portant un jeton. Sur un poste de développeur, lancer avec le profil `dev`, qui fixe l'émetteur par défaut au royaume local (`http://localhost:8180/realms/fidju`) et accepte les jetons du client `fidju-dev-cli` ; sans ce profil ni `FIDJU_OIDC_ISSUER_URI`, tous les jetons sont refusés :

```sh
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

## Route de santé

| Route | Rôle |
| --- | --- |
| `GET /actuator/health` | État global : `{"status":"UP"}` |
| `GET /actuator/health/liveness` | Sonde de vivacité, pour les conteneurs |
| `GET /actuator/health/readiness` | Sonde de disponibilité, pour les conteneurs |

Aucune autre route Actuator n'est exposée et le détail des indicateurs n'est pas publié (`show-details: never`). Les routes de santé sont publiques ; toute autre route Actuator est en plus fermée par la sécurité (401 sans jeton, 403 avec).

## Sécurité : jetons et rôles

Le cœur est un serveur de ressources OAuth2 : il vérifie les jetons d'accès émis par Keycloak (`Authorization: Bearer <jwt>`) et ne signe jamais de jeton. Code : `sn.fidju.account.security` ; liste des rôles : `sn.fidju.account.Role`.

### Règles d'accès

| Routes | Accès |
| --- | --- |
| `/actuator/health`, `/actuator/health/**` | public |
| `/api/**` | jeton valide et au moins un des sept rôles du contrat ; chaque route précise ses rôles (voir plus bas) |
| tout le reste | refusé |

Sans état : aucune session HTTP, aucun cookie, CSRF désactivé (l'API n'accepte que des jetons Bearer).

### Contrôles d'un jeton

Un jeton est accepté seulement si tous ces contrôles passent ; sinon la réponse est `401 UNAUTHENTICATED` :

- signature par une clé publique du royaume (algorithme RS256), clés lues à la première requête puis mises en cache ;
- émetteur (`iss`) égal à `FIDJU_OIDC_ISSUER_URI` (en `https://` hors du profil `dev`, voir les variables d'environnement) ;
- dates : `exp` présente et non dépassée, `nbf` respectée (tolérance de 60 secondes) ;
- audience (`aud`) contenant `FIDJU_OIDC_AUDIENCE` (`fidju-backend`). Chaque client du royaume de développement pose cette audience par un mappeur d'audience ; un jeton obtenu pour un autre service est refusé ;
- type de jeton (`typ`) égal à `Bearer`, que Keycloak pose sur ses jetons d'accès : un jeton d'identité est refusé ;
- client émetteur (`azp`) présent et connu dans l'environnement (table ci-dessous).

### Rôles par client émetteur (issue #50)

Seuls les sept rôles de royaume du contrat (`PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`, `TABLET`), lus dans `realm_access.roles`, deviennent des autorités `ROLE_*`. Tout autre rôle (`default-roles-fidju`, `offline_access`, `uma_authorization`…) est ignoré.

Parmi ces rôles, le cœur ne retient que ceux que le client émetteur a le droit de faire valoir :

| Client (`azp`) | Rôles retenus | Profils |
| --- | --- | --- |
| `fidju-passenger-app` | `PASSENGER` | tous |
| `fidju-driver-app` | `DRIVER` | tous |
| `fidju-backoffice` | `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | tous |
| clients des tablettes (`^fidju-tablette-[a-z0-9-]+$`) | `TABLET` | tous |
| `fidju-dev-cli` | les sept rôles | `dev` seulement ; refusé (401) partout ailleurs, même s'il est ajouté à la configuration |
| tout autre client, ou `azp` absent | aucun : jeton refusé (401) | tous |

**Rôle non autorisé pour son client : retiré, pas de refus du jeton.** Un compte `ADMIN` connecté par `fidju-driver-app` n'obtient aucun rôle du back-office ; s'il porte aussi `DRIVER`, il garde `DRIVER`. Le jeton reste authentique et son client est légitime : c'est un défaut de droit, donc `403 FORBIDDEN`, et le compte qui porte plusieurs rôles peut utiliser chaque app dans la limite de son rôle. Un jeton sans aucun rôle retenu reçoit `403` sur toute route de `/api`.

La table est réglée par `fidju.security.clients` et `fidju.security.tablet-client-pattern` (`application.yml`, complétés par `application-dev.yml`). Un nom de rôle inconnu dans cette table empêche le démarrage.

### Déclarer les rôles d'une route

Chaque route reprend l'extension `x-roles` de son opération dans `docs/api/openapi.yaml`, par une annotation (la sécurité par méthode est activée) :

```java
@PreAuthorize("hasAnyRole('OPERATOR', 'ADMIN')")
@GetMapping("/api/v1/...")
```

**L'annotation est obligatoire sur toute route de `/api`**, sur la méthode du contrôleur ou sur sa classe. La règle générale de `/api/**` n'exige qu'un des sept rôles : une route sans `@PreAuthorize` serait ouverte à tous les rôles, y compris `PASSENGER` et `TABLET`. Une route réellement ouverte à tous les rôles le déclare donc explicitement, avec les sept rôles.

Le test `ApiRoutesDeclareRolesTests` parcourt les routes enregistrées par Spring MVC (`RequestMappingHandlerMapping`) et échoue en nommant chaque méthode de contrôleur dont un chemin commence par `/api/` sans `@PreAuthorize`. Il ne compare pas encore les rôles déclarés avec les `x-roles` du contrat : cette concordance reste à vérifier à la relecture.

Routes publiques du contrat (`x-roles: []`) : elles figurent dans la liste blanche `ApiRoutesDeclareRolesTests.PUBLIC_API_ROUTES`, **vide aujourd'hui**, par leur motif de chemin (`/api/v1/...`). Ajouter une entrée suppose, dans la même pull request : l'opération porte `x-roles: []` dans `docs/api/openapi.yaml`, la route est ouverte explicitement dans `SecurityConfiguration` (sinon la règle de `/api/**` la ferme quand même), et la pull request porte le label `validation-humaine`.

### Réponses d'erreur

Format Problem Details (RFC 9457), type `application/problem+json`, avec le champ `code` du contrat. Le corps est le même quelle que soit la cause précise : il n'indique pas ce qui a échoué. Ni le jeton ni son contenu ne sont écrits dans une réponse ou dans les journaux.

| Statut | `code` | Cas |
| --- | --- | --- |
| 401 | `UNAUTHENTICATED` | jeton absent, mal formé, mal signé, expiré, d'un autre émetteur ou d'une autre audience, jeton d'identité, client émetteur absent, inconnu ou refusé. En-tête `WWW-Authenticate: Bearer` |
| 403 | `FORBIDDEN` | jeton valide mais rôle non autorisé pour la route (ou retiré parce que non autorisé pour son client) |

### Variables d'environnement

| Variable | Défaut | Rôle |
| --- | --- | --- |
| `FIDJU_OIDC_ISSUER_URI` | **aucun**, sauf en profil `dev` : `http://localhost:8180/realms/fidju` (royaume de développement, `application-dev.yml`) | émetteur attendu (`iss`). Vide : le cœur démarre, ses sondes répondent, mais tous les jetons sont refusés (avertissement au démarrage). Hors du profil `dev`, une valeur non vide doit être une adresse `https://` : sinon le démarrage échoue avec un message qui nomme la variable. Recette : `https://<domaine>/auth/realms/fidju` |
| `FIDJU_OIDC_JWK_SET_URI` | vide : `<émetteur>/protocol/openid-connect/certs` | adresse des clés publiques, à régler quand le cœur joint Keycloak par une adresse interne (recette : `http://keycloak:8080/auth/realms/fidju/protocol/openid-connect/certs`). Une adresse interne en `http://` reste admise dans tous les profils |
| `FIDJU_OIDC_AUDIENCE` | `fidju-backend` | audience attendue (`aud`). Vide : tous les jetons sont refusés |
| `SPRING_PROFILES_ACTIVE` | aucun | `dev` sur le poste du développeur, `recette` en recette |

Aucune de ces variables n'est un secret. Le fichier `backend/.env.example` reste à créer (voir la pull request) : il reprendra ce tableau.

## Tests

| Test | Vérifie |
| --- | --- |
| `FidjuApplicationTests` | le contexte Spring démarre |
| `HealthEndpointTests` | la route de santé et les deux sondes répondent `UP` sur un vrai port HTTP ; `/actuator/env` n'est pas exposé (401 sans jeton) |
| `account.security.ApiSecurityTests` | émetteur fixé par une propriété de test à une adresse `https://` fictive, jamais contactée ; jetons signés localement par une clé RSA de test, contrôles réels du cœur : 401 `UNAUTHENTICATED` (jeton absent, mal formé, expiré, sans `exp`, mal signé, autre émetteur, autre audience, jeton d'identité, `azp` absent ou inconnu, `fidju-dev-cli` hors `dev`) ; 200 avec le bon rôle et le bon client ; 403 `FORBIDDEN` (mauvais rôle, `ADMIN` par `fidju-driver-app`, rôles hors contrat seulement) ; santé publique ; autres routes fermées ; aucune session ; jeton absent des réponses et des journaux |
| `account.security.DevProfileSecurityTests` | profil `dev` : jeton du royaume local en `http://` accepté, `fidju-dev-cli` accepté, rôles hors contrat toujours ignorés, portée des autres clients inchangée |
| `account.security.DefaultProfileWithoutIssuerTests` | profil par défaut sans émetteur : aucun émetteur par défaut, le cœur démarre, les sondes répondent, tout jeton est refusé (401) |
| `account.security.IssuerConfigurationTests` | hors du profil `dev`, émetteur vide ou en `https://` admis, toute autre valeur refusée ; profil par défaut avec un émetteur `http://` : le démarrage échoue ; émetteur `https://` et clés à une adresse interne `http://` : le cœur démarre |
| `account.security.RecetteProfileSecurityTests` | profil `recette` sans émetteur : le cœur démarre, les sondes répondent, tout jeton est refusé ; `fidju-dev-cli` inconnu |
| `account.security.ClientRolePolicyTests`, `KeycloakRoleConverterTests` | table client → rôles, motif des tablettes, filtrage des rôles |
| `ApiRoutesDeclareRolesTests` | toute méthode de contrôleur sous `/api/` porte `@PreAuthorize` (méthode ou classe), hors liste blanche des routes publiques (vide) ; la règle elle-même est éprouvée sur des classes de test non enregistrées |
| `ModularityTests` | `ApplicationModules.of(FidjuApplication.class).verify()` passe et les dix modules du domaine sont détectés |

## Modules (`sn.fidju`)

Chaque module est un sous-paquet direct de `sn.fidju`, annoté `@ApplicationModule` dans son `package-info.java`.

| Module | Rôle |
| --- | --- |
| `account` | Comptes, connexion par SMS, rôles |
| `pricing` | Zones, tarifs, estimation du prix |
| `ride` | Courses, cycle de statuts, événements de course |
| `dispatch` | Recherche et proposition aux chauffeurs, bascule opérateur |
| `tracking` | Positions GPS, géofences, alerte tablette silencieuse |
| `payment` | Espèces, Wave, Orange Money, webhooks |
| `driver` | Services, pointage, remises de caisse |
| `fleet` | Véhicules, tablettes |
| `safety` | Bouton d'alerte, notation, signalements |
| `notification` | Push FCM, SMS, gabarits FR et WO |

## Ce qui viendra avec les premières stories du lot 1

Ces dépendances, prévues au dossier de conception, ne sont pas dans le squelette. Elles arrivent avec la première story qui en a besoin, pour que le squelette reste démarrable et testable sans base :

- PostgreSQL (PostGIS, TimescaleDB), Spring Data JPA et Flyway, avec la première migration ; tests d'intégration Testcontainers ;
- WebSocket STOMP sous `/ws` ;
- `backend/.env.example` pour les variables d'environnement (vérification des jetons d'abord, puis intégrations).

## Intégration continue

Le workflow `.github/workflows/backend.yml` tourne sur chaque pull request qui touche `backend/**` ou ce workflow, et sur `main` : JDK 21 Temurin, cache des dépendances Maven, puis `./mvnw verify`. Les rapports de tests sont conservés 14 jours comme artefact du job.

Règles du module : voir `CLAUDE.md` à la racine et `.claude/agents/backend.md`.
