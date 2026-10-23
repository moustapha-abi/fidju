# Back-end FIDJU

Cœur applicatif Spring Boot 3, monolithe modulaire (Spring Modulith, ADR 0006). Ce dossier contient pour l'instant le squelette de la story L0-04 : aucune fonction métier.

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

Le squelette démarre sans base de données ni service externe.

## Route de santé

| Route | Rôle |
| --- | --- |
| `GET /actuator/health` | État global : `{"status":"UP"}` |
| `GET /actuator/health/liveness` | Sonde de vivacité, pour les conteneurs |
| `GET /actuator/health/readiness` | Sonde de disponibilité, pour les conteneurs |

Aucune autre route Actuator n'est exposée et le détail des indicateurs n'est pas publié (`show-details: never`).

## Tests du squelette

| Test | Vérifie |
| --- | --- |
| `FidjuApplicationTests` | le contexte Spring démarre |
| `HealthEndpointTests` | la route de santé et les deux sondes répondent `UP` sur un vrai port HTTP ; `/actuator/env` n'est pas exposé |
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
- Spring Security en serveur de ressources OAuth2 (jetons Keycloak) ;
- WebSocket STOMP sous `/ws` ;
- `backend/.env.example` pour les variables d'environnement des intégrations.

## Intégration continue

Le workflow `.github/workflows/backend.yml` tourne sur chaque pull request qui touche `backend/**` ou ce workflow, et sur `main` : JDK 21 Temurin, cache des dépendances Maven, puis `./mvnw verify`. Les rapports de tests sont conservés 14 jours comme artefact du job.

Règles du module : voir `CLAUDE.md` à la racine et `.claude/agents/backend.md`.
