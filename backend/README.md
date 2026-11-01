# Back-end FIDJU

Cœur applicatif Spring Boot 3, monolithe modulaire (Spring Modulith, ADR 0006). Ce dossier contient le squelette de la story L0-04, la vérification des jetons et des rôles par l'API (L1-ACC-02, partie 1), la persistance des véhicules et des tablettes (L1-FLT-01, partie 2) et leurs routes REST (L1-FLT-01, partie 3), le tarif unique de la course avec son historique (L1-PRC-01, partie 1), le code SMS de connexion du passager (L1-ACC-01, partie 2), la prise et la fin de service des chauffeurs (L1-DRV-01, partie 1), l'estimation du prix avant commande (L1-RID-02, partie 1), la réception et le stockage des positions en service (L1-TRK-01, partie 1) la course hélée avec la consultation d'une course (L1-RID-03, partie 1) et les créneaux du planning des services (L1-DRV-04, partie 1).

## Versions

| Élément | Version | Remarque |
| --- | --- | --- |
| Java | 21 | JDK Temurin en CI |
| Spring Boot | 3.5.16 | dernière version libre publiée de la branche 3.x |
| Spring Modulith | 1.4.13 | branche 1.4, compatible Spring Boot 3.5 |
| Maven | 3.9.11 | fourni par le wrapper (`mvnw`) |
| PostgreSQL (pilote, Flyway, Hibernate, Testcontainers) | versions de la nomenclature Spring Boot 3.5.16 | `flyway-database-postgresql` en plus de `flyway-core` |
| java-uuid-generator | 5.1.0 | UUID version 7 (ADR 0015) |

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

Le cœur a besoin de la base PostgreSQL `fidju` (voir « Base de données ») ; Keycloak n'est contacté qu'à la première requête portant un jeton. Sur un poste de développeur, démarrer d'abord l'environnement de `infra/` (`docker compose up`, qui crée aussi les rôles de la base), puis lancer avec le profil `dev`. Ce profil vise la base de `infra/docker-compose.yml` avec ses valeurs de développement publiques, fixe l'émetteur par défaut au royaume local (`http://localhost:8180/realms/fidju`) et accepte les jetons du client `fidju-dev-cli` ; sans ce profil ni `FIDJU_OIDC_ISSUER_URI`, tous les jetons sont refusés :

```sh
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Les tests demandent Docker (Testcontainers, voir « Tests »).

## Base de données

PostgreSQL, base `fidju`, schéma `fidju`. Le schéma ne change que par les migrations Flyway de `src/main/resources/db/migration` (`V<n>__<sujet>.sql`) ; Hibernate se contente de vérifier, au démarrage, que les tables correspondent aux entités (`spring.jpa.hibernate.ddl-auto=validate`).

### Deux rôles

Les rôles et le schéma sont créés par `infra/recette/postgres/roles-coeur.sh`, rejoué à chaque `docker compose up` en développement comme en recette :

| Rôle | Utilisé par | Droits |
| --- | --- | --- |
| `fidju_migration` | Flyway seulement (`spring.flyway.user`) | propriétaire du schéma `fidju` : crée et modifie les tables |
| `fidju_app` | le cœur à l'exécution (`spring.datasource.username`) | `SELECT`, `INSERT`, `UPDATE`, `DELETE` sur les tables du schéma, rien d'autre ; moins sur l'historique de Flyway (aucun droit), sur `fares`, sur `price_estimates`, sur `otp_requests`, sur `vehicle_positions`, sur `ride_events` et sur `planned_shift_changes` (voir ci-dessous) |

Flyway se connecte à l'adresse de `spring.datasource.url` sous `fidju_migration`. Les droits de `fidju_app` sur les tables créées par une migration viennent des droits par défaut posés par le script (`ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration`) : une migration n'écrit pas de `GRANT`. Les droits plus étroits sont posés par le rappel `db/migration/afterMigrate.sql`, joué sous `fidju_migration` à chaque démarrage (même sans migration en attente), car `roles-coeur.sh` réaccorde les droits complets à chaque déploiement :

- **historique de Flyway** (`fidju.flyway_schema_history`, constat C44) : tous les droits de `fidju_app` retirés ; le rôle d'exécution ne peut ni lire ni modifier versions et sommes de contrôle ;
- **historique du tarif** (`fidju.fares`, constat C78) : `UPDATE`, `DELETE` et `TRUNCATE` retirés, `UPDATE` rendu sur la seule colonne `effective_until`. `fidju_app` lit, insère une version, verrouille la version en vigueur (`SELECT ... FOR UPDATE` n'exige `UPDATE` que sur une colonne) et la clôt ; il ne peut ni supprimer une version, ni réécrire son prix, sa date d'effet ou son auteur. Le déclencheur `fares_history_guard` de V3 complète ces droits pour tous les rôles, propriétaire compris (voir « Tables »).
- **estimations du prix** (`fidju.price_estimates`, V8) : `UPDATE` et `TRUNCATE` retirés ; `SELECT`, `INSERT` et `DELETE` (purge future) gardés. Une estimation est écrite une fois et ne se réécrit pas.
- **demandes de code SMS** (`fidju.otp_requests`, réserve R104) : `UPDATE` et `TRUNCATE` retirés, `UPDATE` rendu sur les seules colonnes `consumed_at` et `superseded_at` ; `SELECT`, `INSERT` et `DELETE` (purge) gardés. `fidju_app` crée, consomme et remplace une demande ; il ne peut réécrire ni son numéro, ni son sel, ni son empreinte, ni son expiration. `otp_phone_states` garde les droits complets (essais, blocage et horodatage sont mis à jour par le cœur).
- **positions GPS** (`fidju.vehicle_positions`, V9) : `UPDATE` et `TRUNCATE` retirés ; `SELECT`, `INSERT` et `DELETE` (purge par catégorie, ADR 0022, partie 2 de L1-TRK-01) gardés. Une position ne se réécrit pas. Le retrait est aussi rejoué explicitement sur chaque morceau existant de l'hypertable (`show_chunks`), sans compter sur le seul report de TimescaleDB : un morceau est une table que `fidju_app` pourrait sinon modifier directement.
- **journal des courses** (`fidju.ride_events`, V10) : `UPDATE` et `TRUNCATE` retirés ; `SELECT`, `INSERT` et `DELETE` (purge selon les durées de l'ADR 0030, à venir) gardés. Une transition de statut est écrite une fois : son statut, son auteur et son heure ne se réécrivent pas.
- **journal des créneaux planifiés** (`fidju.planned_shift_changes`, V12) : `UPDATE` et `TRUNCATE` retirés ; `SELECT`, `INSERT` et `DELETE` (purge future, durée de conservation à fixer) gardés. Une création, une modification ou une annulation de créneau est écrite une fois : son auteur, son heure et ses états avant et après ne se réécrivent pas.

Le rappel suppose que ces tables existent, ce qui est toujours le cas après une migration réussie (V10 incluse) ; une migration qui supprimerait ou renommerait l'une d'elles adapte `afterMigrate.sql` dans la même pull request, sinon le cœur ne démarre pas. Les extensions (`postgis`, `timescaledb`) sont créées par le superutilisateur à l'initialisation de la base, jamais par une migration.

### Règles des migrations (ADR 0015)

- Clés `uuid` sans valeur par défaut : l'identifiant est un UUID version 7 généré par le cœur (`sn.fidju.shared.IdGenerator`) avant l'insertion ;
- instants en `timestamptz` (jamais `timestamp` sans fuseau), écrits et lus en UTC (`hibernate.jdbc.time_zone=UTC`), tronqués à la milliseconde par le cœur ;
- montants en `bigint` (XOF) ;
- contraintes nommées (`<table>_<colonne>_uk`, `_ck`, `_fk`) : le cœur traduit une violation d'unicité en erreur métier par le nom de la contrainte.

### Tables

| Migration | Tables | Contraintes |
| --- | --- | --- |
| `V1__vehicles_and_tablets.sql` (L1-FLT-01) | `vehicles`, `tablets` | immatriculation unique sans tenir compte de la casse (`vehicles_plate_number_uk`) ; statut `ACTIVE`, `MAINTENANCE` ou `RETIRED` ; capacité d'au moins une place ; kilométrage positif ou nul ; IMEI unique de 15 chiffres ; une seule colonne `vehicle_id` par tablette (une tablette n'a qu'un véhicule à la fois) et `vehicle_id` unique (un véhicule n'a qu'une tablette, `tablets_vehicle_uk`) ; date d'association présente si et seulement si la tablette est associée |
| `V3__fares.sql` (L1-PRC-01) | `fares` | un seul tarif en vigueur (fin de validité nulle, index unique partiel `fares_current_uk`) ; prix d'au moins 1 XOF en `bigint` ; devise `XOF` ; fin de validité strictement après la date d'effet ; auteur `ADMIN` ou `SYSTEM`, sans compte pour `SYSTEM`, avec compte pour `ADMIN` (`fares_admin_author_ck`, C79). Déclencheur `fares_history_guard` (`BEFORE UPDATE OR DELETE`, et `fares_history_no_truncate` sur `TRUNCATE`), valable pour tous les rôles, propriétaire compris : refuse toute suppression, toute modification d'une version close (ni réouverture, ni nouvelle clôture) et toute modification d'une autre colonne que `effective_until` (code SQL `23000`, C78) ; fonction `fidju.fares_history_guard()` en plpgsql, `search_path` figé à `pg_catalog, pg_temp`. Une correction de l'historique demanderait une migration qui désactive explicitement le déclencheur. Insère le tarif initial de 500 XOF (ADR 0007), auteur `SYSTEM`. |
| `V4__otp_requests.sql` (L1-ACC-01) | `otp_requests`, `otp_phone_states` | demandes de code : numéro au format du contrat, sel de 16 octets et empreinte SHA-256 de 32 octets (jamais le code), langue `fr`, `wo` ou absente, expiration après la création, consommée ou remplacée mais pas les deux ; **un seul code actif par numéro** (index unique partiel `otp_requests_active_phone_number_uk`) ; index `(phone_number, created_at)` pour la limite par numéro. État par numéro : numéro unique (`otp_phone_states_phone_number_uk`), essais erronés positifs ou nuls, fin du blocage |
| `V5__shifts.sql` (L1-DRV-01) | `shifts`, `driver_idempotent_requests` | services : **un seul service ouvert par chauffeur** (`shifts_open_driver_uk`) **et par véhicule** (`shifts_open_vehicle_uk`), index uniques partiels sur `status = 'OPEN'` ; statut `OPEN` ou `CLOSED` ; kilométrages `bigint` positifs ou nuls, fin jamais inférieure au début ; heure et kilométrage de fin présents si et seulement si le service est fermé (`shifts_closure_ck`), fin jamais avant le début ; véhicule connu (`shifts_vehicle_fk`) ; heures déclarées par l'appareil (`start_occurred_at`, `end_occurred_at`) à côté des heures de réception. Réponses mémorisées par clé d'idempotence : une par appelant et par clé (`driver_idempotent_requests_caller_key_uk`), empreinte SHA-256 de 32 octets, statut de 200 à 499 |
| `V6__zones.sql` (L1-TRK-03) | `zones` | polygone `geography(Polygon, 4326)` de PostGIS, valide au sens de `ST_IsValid` (`zones_geometry_valid_ck`, dernier recours derrière le contrôle du cœur) ; type `SERVICE` ou `FORBIDDEN` ; nom non vide d'au plus 100 caractères ; date de modification jamais antérieure à la création ; index GiST sur le polygone, index `(name, id)` et `(type, name, id)` pour la liste. **Aucune zone insérée** : la zone de service est tracée au back-office. |
| `V7__maintenance_plans.sql` (L1-FLT-02, partie 1) | `maintenance_plans` | véhicule existant (`maintenance_plans_vehicle_fk` : un véhicule qui a des plans ne se supprime pas) ; nature non vide ; au moins une échéance, kilométrage ou date (`maintenance_plans_due_ck`) ; échéance et préavis en kilomètres positifs ou nuls (`bigint`), préavis en jours positif ou nul, périodicités d'au moins 1 ; échéance par date en `date` ; aucune valeur par défaut (ni identifiant, ni seuil, ni préavis) |
| `V8__price_estimates.sql` (L1-RID-02, partie 1) | `price_estimates`, `pricing_idempotent_requests` | estimations : version du tarif existante (`price_estimates_fare_fk`) ; prix d'au moins 1, réduction de 0 au prix, montant dû = prix − réduction, en `bigint` ; départ et arrivée en `geography(Point, 4326)` ; auteur (compte et rôle `PASSENGER`, `OPERATOR` ou `DRIVER`) ; numéro du client au format du contrat et pour l'opérateur seulement (`price_estimates_customer_phone_operator_ck`) ; expiration strictement après la création ; aucune valeur par défaut (ni identifiant, ni durée de validité). Ni distance, ni durée, ni tracé, ni code promotionnel. Réponses mémorisées par clé d'idempotence : même forme que `driver_idempotent_requests` (V5), en attendant le mécanisme commun (#115) |
| `V9__vehicle_positions.sql` (L1-TRK-01, partie 1) | `vehicle_positions` (hypertable TimescaleDB), `tracking_idempotent_requests` | positions : **hypertable** partitionnée par heure de mesure (`recorded_at`, intervalle par défaut de TimescaleDB) ; point en `geography(Point, 4326)` ; heures de mesure et de réception en `timestamptz` ; pas d'identifiant propre, **clé naturelle unique (véhicule, source, heure de mesure)** qui porte le dédoublonnage (`vehicle_positions_vehicle_source_recorded_at_uk`, ADR 0015) ; source `TABLET` ou `GPS_DEVICE` ; catégorie `on_duty` (en service ou hors service, ADR 0011), avec service de rattachement si et seulement si la position est en service (`vehicle_positions_on_duty_shift_ck`) ; véhicule et service connus (`vehicle_positions_vehicle_fk`, `vehicle_positions_shift_fk`) ; vitesse et précision positives ou nulles, cap de 0 inclus à 360 exclu ; index partiel `(vehicle_id, recorded_at DESC) WHERE on_duty` pour la dernière position en service. Réponses mémorisées par clé d'idempotence : même forme que `driver_idempotent_requests`. Aucune valeur métier (ni cadence, ni heures d'ouverture, ni durée de conservation). |
| `V10__rides.sql` (L1-RID-03, partie 1) | `rides`, `ride_events`, `ride_idempotent_requests` | courses : origine, statut et mode de paiement du contrat ; `version` d'au moins 1 et `revision` jamais sous `version` (compteurs propres à la course) ; montant dû = prix annoncé - réduction, jamais négatif (`rides_amounts_ck`) ; course hélée avec chauffeur, véhicule et service, sans réduction (`rides_hailed_ck`) ; départ et arrivée en `geography(Point, 4326)` ; véhicule et service connus (`rides_vehicle_fk`, `rides_shift_fk`) ; version du tarif (`fare_id`) sans clé étrangère, l'historique des tarifs ne se supprimant jamais (V3) ; **une seule course active par chauffeur** (`rides_active_driver_uk`, index unique partiel sur `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`). Journal des transitions : rang unique par course (`ride_events_ride_sequence_uk`), seul l'événement de rang 1 sans statut de départ, auteur avec compte sauf `SYSTEM`, heure de l'appareil (`occurred_at`) à côté de l'heure d'enregistrement ; **en ajout seul** pour `fidju_app` (`UPDATE` et `TRUNCATE` retirés par `afterMigrate.sql`). Réponses mémorisées par clé d'idempotence, comme `driver_idempotent_requests` |
| `V11__operator_rides.sql` (L1-RID-02, partie 2) | `rides` (colonnes ajoutées) | course saisie par l'opérateur : libellé et repère du départ ; numéro du client au format du contrat (`rides_customer_phone_ck`), nom (100 caractères), langue des SMS `fr` ou `wo` (`rides_customer_language_ck`), indication pour le chauffeur (500 caractères), nom, langue et indication seulement avec un numéro (`rides_customer_ck`) ; estimation reprise (`price_estimate_id`, sans clé étrangère : les estimations échues seront purgées) ; course `OPERATEUR` avec numéro, estimation et arrivée (`rides_operator_ck`). Index de la liste : `(created_at DESC, id DESC)` et `(customer_phone, created_at DESC, id DESC)` partiel. Ni code promotionnel ni compte passager |
| `V12__planned_shifts.sql` (L1-DRV-04, partie 1) | `planned_shifts`, `planned_shift_changes` | créneaux : chauffeur (compte Keycloak), véhicule connu (`planned_shifts_vehicle_fk`), début et fin en `timestamptz`, fin strictement après le début (`planned_shifts_period_ck`) ; statut enregistré `PLANNED`, `STARTED` ou `CANCELLED` (`MISSED` est calculé à la lecture) ; service rattaché présent si et seulement si le créneau est `STARTED` (`planned_shifts_started_ck`), service connu et rattaché à un seul créneau (`planned_shifts_shift_fk`, `planned_shifts_shift_uk`) ; note de 500 caractères au plus ; auteur (compte et rôle `FLEET_MANAGER` ou `ADMIN`) ; index `(starts_at, id)`, `(driver_id, starts_at, id)`, `(vehicle_id, starts_at, id)`. **Pas de contrainte d'exclusion** contre les chevauchements : elle demanderait l'extension `btree_gist`, absente (voir « Planning des services »). Journal : action `CREATED`, `UPDATED` ou `CANCELLED`, auteur (compte et rôle), heure, états avant et après en `jsonb`, état avant absent pour une création et seulement pour elle (`planned_shift_changes_before_ck`) ; **en ajout seul** pour `fidju_app` (`afterMigrate.sql`) |

### Configuration par profil

| Profil | Adresse et rôles | Mots de passe |
| --- | --- | --- |
| `dev` | `jdbc:postgresql://localhost:${FIDJU_POSTGRES_PORT:5432}/fidju`, `fidju_app`, `fidju_migration` par défaut (`application-dev.yml`) | `dev-fidju-app` et `dev-fidju-migration`, valeurs publiques de `infra/docker-compose.yml` |
| `recette` | `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_FLYWAY_USER` fournis par le service `coeur` de `infra/recette/compose.yaml` | secrets Docker `spring.datasource.password` et `spring.flyway.password`, lus par `SPRING_CONFIG_IMPORT=optional:configtree:/run/secrets/` |
| aucun | rien par défaut : sans `SPRING_DATASOURCE_URL`, le cœur ne démarre pas | variables `SPRING_DATASOURCE_PASSWORD`, `SPRING_FLYWAY_PASSWORD` ou configtree |

## Module Flotte (`sn.fidju.fleet`)

API publique : `FleetService` (créer, lire, lister, modifier un véhicule ou une tablette ; associer et dissocier une tablette), les types de lecture `Vehicle` et `Tablet`, les types d'écriture `NewVehicle`, `VehicleChanges`, `NewTablet`, `TabletChanges`, et `FleetException`, dont le `code` (`FleetErrorCode`) reprend un code `ErrorCode` du contrat et son statut HTTP. Entités, dépôts, contrôleurs et corps de requête sont en visibilité package.

| Règle | Code |
| --- | --- |
| champ absent ou hors des bornes du contrat, ou texte qui contient un caractère de contrôle Unicode (catégorie Cc : NUL, tabulation, retour à la ligne…, même en début ou en fin ; C58) | `VALIDATION_ERROR` |
| véhicule ou tablette inconnu | `RESOURCE_NOT_FOUND` |
| immatriculation déjà enregistrée (casse ignorée) | `VEHICLE_PLATE_ALREADY_EXISTS` |
| IMEI déjà enregistré | `TABLET_IMEI_ALREADY_EXISTS` |
| tablette déjà associée à un autre véhicule, ou véhicule qui a déjà une autre tablette | `TABLET_ALREADY_ASSOCIATED` |
| passage à `MAINTENANCE` ou `RETIRED`, association ou dissociation pendant un service ouvert | `VEHICLE_IN_SHIFT` |

Associer une tablette au véhicule qui la porte déjà, ou dissocier une tablette libre, est sans effet. Un véhicule créé sans statut est `ACTIVE`. Chaque modification verrouille la tablette puis le véhicule (`SELECT ... FOR UPDATE`) ; les contraintes de la base tiennent les mêmes règles en cas de requêtes concurrentes. Chaque écriture est journalisée dans le journal applicatif avec les identifiants concernés et le `sub` du jeton (identifiant technique du compte Keycloak, recopié seulement s'il a la forme d'un UUID, sinon `inconnu` ; jamais le nom, le matricule ni un numéro) ; une modification donne les noms des champs dont la valeur a changé, jamais leurs valeurs (C59). Ce n'est pas un journal d'audit : sa mise en place reste une décision du product owner.

Le service ouvert est lu par la SPI `VehicleShiftGuard`, implémentée par le module `driver` (`OpenShiftVehicleGuard`) : un véhicule est en service tant qu'il porte un service ouvert. Pour l'ouverture d'un service, `FleetService.lockVehicle(vehicleId)` verrouille la ligne du véhicule dans la transaction de l'appelant (propagation `MANDATORY`, vide si le véhicule est inconnu, aucune exception métier) : ouverture du service et changement de statut passent par le même verrou.

### Routes (tag `fleet` du contrat)

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `GET /api/v1/vehicles` | `listVehicles` (filtre `status`, tri par immatriculation) | `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `VehiclePage` |
| `POST /api/v1/vehicles` | `createVehicle` | `FLEET_MANAGER`, `ADMIN` | 201 `Vehicle` |
| `GET /api/v1/vehicles/{vehicleId}` | `getVehicle` | `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `Vehicle` |
| `PATCH /api/v1/vehicles/{vehicleId}` | `updateVehicle` (champs présents seulement) | `FLEET_MANAGER`, `ADMIN` | 200 `Vehicle` |
| `GET /api/v1/tablets` | `listTablets` (filtre `associated`, plus récentes d'abord) | `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `TabletPage` |
| `POST /api/v1/tablets` | `createTablet` (non associée) | `FLEET_MANAGER`, `ADMIN` | 201 `Tablet` |
| `GET /api/v1/tablets/{tabletId}` | `getTablet` | `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `Tablet` |
| `PATCH /api/v1/tablets/{tabletId}` | `updateTablet` (modèle, SIM, version de l'app) | `FLEET_MANAGER`, `ADMIN` | 200 `Tablet` |
| `PUT /api/v1/tablets/{tabletId}/vehicle` | `assignTabletToVehicle` | `FLEET_MANAGER`, `ADMIN` | 200 `Tablet` |
| `DELETE /api/v1/tablets/{tabletId}/vehicle` | `unassignTabletFromVehicle` | `FLEET_MANAGER`, `ADMIN` | 200 `Tablet` |
| `GET /api/v1/maintenance-plans` | `listMaintenancePlans` (filtres `vehicleId`, `dueStatus` répétable, `active` ; échéance la plus proche d'abord) | `FLEET_MANAGER`, `ADMIN` | 200 `MaintenancePlanPage` |
| `POST /api/v1/maintenance-plans` | `createMaintenancePlan` (plan actif) | `FLEET_MANAGER`, `ADMIN` | 201 `MaintenancePlan` |
| `GET /api/v1/maintenance-plans/{maintenancePlanId}` | `getMaintenancePlan` | `FLEET_MANAGER`, `ADMIN` | 200 `MaintenancePlan` |
| `PATCH /api/v1/maintenance-plans/{maintenancePlanId}` | `updateMaintenancePlan` (champs présents seulement ; `active: false` désactive) | `FLEET_MANAGER`, `ADMIN` | 200 `MaintenancePlan` |

- **Erreurs** : Problem Details (`application/problem+json`) avec le `code` du contrat, rendus par `FleetProblemHandler` (401 et 403 par la sécurité du cœur). `VALIDATION_ERROR` porte le champ en cause dans `errors[0].field` : champ du corps (absent, `null` interdit, hors bornes, type invalide, statut inconnu), paramètre `limit`, `cursor`, `status` ou `associated`, en-tête `Idempotency-Key` qui n'est pas un UUID. Corps illisible ou absent, type de contenu autre que JSON, ou `PATCH` sans aucun champ du schéma : `400 VALIDATION_ERROR` sans `errors`. Un identifiant de chemin qui n'est pas un UUID reçoit `404 RESOURCE_NOT_FOUND`, comme un identifiant inconnu. Le `detail` est toujours un texte fixe du module, jamais le message d'une exception technique.
- **`PATCH`** : un champ absent est inchangé ; seul `fleetNumber` admet `null` (il l'efface). Un champ hors du schéma (`odometerKm` d'un véhicule, `imei` d'une tablette) est ignoré.
- **Pagination** : par clé, sans décalage. `limit` de 1 à 100 (20 par défaut) ; `cursor` opaque (Base64 URL de la clé du dernier élément : immatriculation et identifiant pour les véhicules, date d'enregistrement et identifiant pour les tablettes ; ni IMEI ni SIM), refusé s'il est illisible, trop long (plus de 512 caractères) ou issu de l'autre liste.
- **Nombres** : un décimal n'est pas accepté pour un entier (`spring.jackson.deserialization.accept-float-as-int: false`) : une capacité de 2.5 est refusée, pas arrondie.
- **`Idempotency-Key`** : facultatif sur ces routes (`IdempotencyKeyOptional`) ; contrôlé (UUID) mais pas encore mémorisé, faute du mécanisme commun d'idempotence HTTP (`docs/conception/evenements-modules.md`, règle 9). Un renvoi ne crée pas de doublon (immatriculation et IMEI uniques, association et dissociation sans effet quand elles sont déjà faites, `PATCH` qui réapplique les mêmes valeurs), mais il ne reçoit pas la réponse mémorisée ni l'en-tête `Idempotent-Replayed`.
- **Journaux** : aucune route n'écrit de corps de requête ou de réponse dans les journaux ; les corps de requête des tablettes et la vue `Tablet` masquent IMEI et SIM dans leur `toString()`, qui est ce que Spring MVC écrit quand `org.springframework.web` est en `DEBUG` (vérifié par un test, R66).
- **Ne jamais activer `org.hibernate.orm.jdbc.bind` hors du poste local** (ni en recette, ni en production, ni en CI) : ce journal écrit la valeur de chaque paramètre SQL lié, donc l'IMEI, le numéro de SIM et les numéros de téléphone (ceux des demandes de code SMS, `otp_requests` et `otp_phone_states`) en clair (R66, R104). Même règle pour `org.hibernate.SQL` avec ses paramètres et pour `spring.jpa.show-sql`.
- **Filtre de sécurité** (C57) : `/api/v1/vehicles/**` et `/api/v1/tablets/**` sont réservés aux rôles `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` et `ADMIN` dès le filtre, avant toute lecture du corps, des paramètres ou du chemin : `PASSENGER`, `DRIVER` et `TABLET` reçoivent `403 FORBIDDEN`, même avec un corps illisible ou un identifiant qui n'est pas un UUID. `@PreAuthorize` précise ensuite chaque route ; pour un rôle du back-office refusé par la route, un corps illisible reste refusé en 400 avant le contrôle de la méthode.
- **Pas encore** : `403 ACCOUNT_DISABLED` (compte désactivé, module `account`) ; relevés de kilométrage, entretiens réalisés, état `COMPLETED`, alerte `MAINTENANCE_DUE` et événement `MaintenanceDueChanged` (L1-FLT-02, parties suivantes).

### Plans d'entretien (L1-FLT-02, partie 1)

API publique : `MaintenancePlanService` (planifier, lire, lister, modifier ou désactiver), les types `MaintenancePlan`, `MaintenanceDueStatus`, `NewMaintenancePlan` et `MaintenancePlanChanges`. Le gestionnaire fixe la nature (`label`, texte libre de 1 à 100 caractères) et l'échéance, par seuil de kilométrage (`dueOdometerKm`), par date (`dueDate`) ou les deux. Périodicité (`intervalKm`, `intervalDays`) et préavis (`noticeKm`, `noticeDays`) sont facultatifs et **sans valeur par défaut** : le code n'invente ni seuil, ni préavis, ni liste d'entretiens types.

| Règle | Code |
| --- | --- |
| aucune échéance (ni `dueOdometerKm` ni `dueDate`), à la création ou après une modification ; champ hors des bornes du contrat (`label` vide ou de plus de 100 caractères, kilométrages ou préavis négatifs, périodicités inférieures à 1, date au-delà de l'an 9999) | `400 VALIDATION_ERROR` |
| véhicule ou plan inconnu | `404 RESOURCE_NOT_FOUND` |
| véhicule `RETIRED` à la création | `409 VEHICLE_NOT_AVAILABLE` |

- **Échéance calculée à chaque lecture** (`MaintenanceDueRules`), jamais stockée. `remainingKm` = `dueOdometerKm` − dernier kilométrage connu du véhicule (`Vehicle.odometerKm`, colonne `vehicles.odometer_km`), négatif si l'échéance est dépassée ; `null` sans échéance par kilométrage. La date du jour est celle du fuseau métier (`fidju.business-zone`, `Africa/Dakar`), comptée en jours calendaires.
- **`dueStatus`** : `INACTIVE` pour un plan désactivé ; sinon `OVERDUE` dès que l'échéance est **atteinte** (kilomètres restants ≤ 0, ou jour de l'échéance et après) ; `DUE_SOON` dans le préavis (kilomètres restants ≤ `noticeKm`, ou jours restants ≤ `noticeDays`) ; `UPCOMING` avant. Avec les deux échéances, la première atteinte compte (état le plus avancé). Sans préavis (ou préavis nul), l'état passe directement de `UPCOMING` à `OVERDUE` à l'échéance. `COMPLETED` n'est pas encore produit.
- **Tri de la liste** (« échéance la plus proche ») : `OVERDUE`, `DUE_SOON`, `UPCOMING`, puis `INACTIVE` ; à état égal, le moins de kilomètres restants, puis la date d'échéance la plus proche (un plan sans l'échéance correspondante après) ; enfin l'identifiant. L'état dépendant du kilométrage courant et du jour, filtre `dueStatus` et tri sont faits en mémoire sur les plans qui passent les filtres `vehicleId` et `active` (volume du pilote : trois tricycles). Le curseur porte la clé de tri du dernier plan rendu (rang d'urgence, kilomètres restants, date, identifiant) : un plan dont l'état change entre deux pages peut être sauté ou revu.
- **`PATCH`** : un champ absent est inchangé ; `null` efface un champ facultatif (échéance, périodicité, préavis) ; `label` et `active` n'admettent pas `null`. `vehicleId` n'est pas un champ du schéma : ignoré (le véhicule d'un plan ne change pas).
- **Journal** : création, modification (noms des champs seulement) et désactivation, avec les identifiants du plan et du véhicule et le `sub` du compte ; jamais la nature saisie ni une valeur.
- **`Idempotency-Key`** : contrôlé, pas mémorisé (voir plus haut). Contrairement aux véhicules et aux tablettes, rien n'est unique dans un plan : **un renvoi de `POST` crée un second plan** tant que le mécanisme commun d'idempotence n'existe pas.
- **Filtre de sécurité** : `/api/v1/maintenance-plans/**` est réservé à `FLEET_MANAGER` et `ADMIN` dès le filtre (comme C57).
- **`lastMaintenanceRecordId`** : toujours `null` (entretiens réalisés à venir).

## Module Tarification (`sn.fidju.pricing`)

Tarif unique de la course (L1-PRC-01, partie 1 ; ADR 0007) et estimation du prix avant commande (L1-RID-02, partie 1, issue #117). API publique : `FareService.currentFare()`, qui renvoie `CurrentFare` (identifiant de la version et prix en XOF, `long`), pour les modules `ride` et `dispatch` qui figent le prix d'une course à sa création ; `PriceEstimates.check(estimateId, accountId, customerPhone)`, qui renvoie `EstimateCheck` (voir « Estimation du prix »), pour le module `ride`. Entités, dépôts, services internes (`FareAdministration`, `EstimateService`, `EstimateIdempotency`), contrôleurs et corps de requête et de réponse sont en visibilité package. Le module dépend de `shared` et de l'API publique de `tracking` (`ServiceZones`). Pas encore : codes promotionnels (L1-PRC-02), distance, durée et tracé OSRM dans l'estimation.

- **Versions** : une ligne par version du tarif (table `fares`). La version en vigueur n'a pas de fin de validité. Une modification verrouille la ligne de la version en vigueur, la clôt (fin de validité = date d'effet de la nouvelle) et crée la nouvelle, dans une seule transaction ; une modification concurrente attend le verrou puis relit la version en vigueur. L'index unique `fares_current_uk` garantit qu'il ne reste qu'une version en vigueur. Les dates d'effet sont strictement croissantes (heure courante, ou une milliseconde après la version en vigueur si l'horloge ne l'a pas dépassée).
- **Même prix** : un `PUT` avec le prix en vigueur ne crée pas de version et renvoie la version en vigueur (un renvoi ne crée pas de doublon).
- **Auteur obligatoire** (C79) : une modification exige un `sub` de jeton qui soit un UUID (identifiant technique du compte Keycloak). Sinon, `403 FORBIDDEN` au format habituel de la sécurité du cœur, avant toute lecture ou écriture de la base : aucune version créée, et le `sub` reçu n'est recopié ni dans la réponse, ni dans les journaux. La base refuse aussi une version `ADMIN` sans compte (`fares_admin_author_ck`).
- **Historique protégé** (C78) : une version n'est jamais supprimée ni réécrite ; seule la version en vigueur peut être close, une fois. Droits réduits de `fidju_app` (`afterMigrate.sql`) et déclencheur `fares_history_guard` (V3) : voir « Base de données ». `FareEntity` n'a que `effective_until` de modifiable (`updatable = false` ailleurs).
- **Journal** : chaque modification écrit dans le journal applicatif le `sub` du compte (UUID), l'ancien et le nouveau montant et l'identifiant de la version ; rien d'autre. Ce n'est pas un journal d'audit. L'historique (`listFareHistory`) donne l'auteur de chaque version : `userId` (le `sub` de l'administrateur, `null` pour le système), `role` (`ADMIN` ou `SYSTEM`), `displayName` toujours `null` (le module ne connaît pas les noms).

### Routes (tag `pricing` du contrat)

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `GET /api/v1/pricing/fare` | `getCurrentFare` | `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `Fare` |
| `PUT /api/v1/admin/pricing/fare` | `updateFare` | `ADMIN` | 200 `FareRecord` (version en vigueur après la modification) |
| `GET /api/v1/admin/pricing/fares` | `listFareHistory` (date d'effet décroissante, tarif en vigueur en premier) | `ADMIN` | 200 `FareRecordPage` |
| `POST /api/v1/pricing/estimates` | `createPriceEstimate` (`Idempotency-Key` obligatoire) | `PASSENGER`, `OPERATOR`, `DRIVER` | 201 `PriceEstimate` |

- **Erreurs** : `400 VALIDATION_ERROR` (Problem Details, rendu par `PricingProblemHandler`) avec le champ dans `errors[0].field` : `priceXof` absent, `null`, inférieur à 1, décimal (même `500.0` ou `1e3`), texte (`"600"`), booléen ou au-delà d'un entier 64 bits (le prix est lu comme un nœud JSON, sans conversion ni arrondi) ; `limit` hors de 1 à 100 ou non entier ; `cursor` illisible, trop long ou d'une autre liste ; `Idempotency-Key` qui n'est pas un UUID. Corps illisible, qui n'est pas un objet JSON, ou type de contenu autre que JSON : `400 VALIDATION_ERROR` sans `errors`.
- **Pagination** : par clé, comme la flotte ; `cursor` opaque (Base64 URL de la date d'effet et de l'identifiant de la dernière version de la page).
- **`Idempotency-Key`** : facultatif sur `updateFare`, contrôlé (UUID) mais pas mémorisé, même limite que la flotte (pas de réponse rejouée ni d'en-tête `Idempotent-Replayed`) ; un renvoi ne crée pas de version grâce à la règle du même prix.
- **Filtre de sécurité** : `/api/v1/admin/pricing/**` est réservé au rôle `ADMIN` dès le filtre, avant toute lecture de la requête (même principe que C57) : les autres rôles reçoivent `403 FORBIDDEN`, même avec un corps illisible. De même, `/api/v1/pricing/estimates/**` est réservé à `PASSENGER`, `OPERATOR` et `DRIVER`.

### Estimation du prix (L1-RID-02, partie 1)

- **Règle** (ADR 0007) : départ et arrivée doivent être dans la zone de service (`ServiceZones.isInServiceArea`, bord compris) ; sinon `422 OUTSIDE_SERVICE_AREA`, avec un `detail` qui dit si c'est le départ, l'arrivée ou les deux. Sans aucune zone `SERVICE` enregistrée, toute estimation est refusée de la même façon. Le prix est le tarif unique en vigueur (`priceXof`, `fareId`) ; `discountXof` vaut 0 et `amountDueXof` le prix ; `promoCode`, `distanceMeters`, `durationSeconds` et `route` valent `null` (pas d'appel OSRM).
- **Durée de validité** : propriété `fidju.pricing.estimate-validity` (variable `FIDJU_PRICING_ESTIMATE_VALIDITY`, format Spring des durées, par exemple `10m`), **sans valeur par défaut** : la valeur reste à fixer par le product owner (issue #117). Absente, le cœur démarre avec un avertissement, mais toute estimation échoue en erreur serveur, sans rien écrire ni mémoriser ; nulle ou négative, le cœur ne démarre pas. Seul le profil `dev` en fixe une, **valeur d'essai** de 10 minutes ; les tests fixent la leur. `expiresAt` = création + durée, à la milliseconde.
- **Codes promotionnels** (L1-PRC-02 non réalisé) : un `promoCode` de 1 à 30 caractères reçoit `422 PROMO_CODE_INVALID` (aucun code n'existe). Le chauffeur ne peut pas en saisir : `400 VALIDATION_ERROR` sur `promoCode` (le contrat ne donne pas de code d'erreur pour ce cas). Pour l'opérateur, `customerPhone` est alors obligatoire : `400 VALIDATION_ERROR` sur `customerPhone`.
- **Numéro du client** (`customerPhone`) : au format du contrat (`+221` et 9 chiffres, sinon `400`), conservé seulement quand il est saisi par l'opérateur ; envoyé par un passager ou un chauffeur, il est ignoré (ni conservé, ni renvoyé, ni pris dans l'empreinte d'idempotence : deux requêtes qui ne diffèrent que par ce numéro sont la même). Jamais journalisé.
- **Auteur** : le `sub` du jeton (UUID, sinon `403`) et le rôle (`PASSENGER`, `OPERATOR` ou `DRIVER` ; si un jeton de développement en porte plusieurs, `OPERATOR` puis `DRIVER` puis `PASSENGER`).
- **Idempotence** (section « Idempotence » du contrat) : clé absente, `400 IDEMPOTENCY_KEY_MISSING` ; pas un UUID, `400 VALIDATION_ERROR`. Le corps est contrôlé avant la clé : un `400` n'est jamais mémorisé. Ensuite, réponse `201` ou refus métier `422` mémorisés par appelant et par clé (table `pricing_idempotent_requests`) ; rejeu du même corps : même code, même corps, en-tête `Idempotent-Replayed: true`, aucune nouvelle estimation ; même clé, autre corps : `422 IDEMPOTENCY_KEY_REUSED` ; rejeu pendant le traitement : `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. Mécanisme propre au module, copie de celui de `driver`, à remplacer par le mécanisme commun (#115). Aucune purge : durée de conservation à fixer.
- **Contrôle à la création d'une course** (`PriceEstimates.check`, pour la partie 2) : `Unknown` (estimation inconnue ou d'un autre compte), `Expired` (fin de validité atteinte, ou tarif modifié depuis : `422 ESTIMATE_EXPIRED` du contrat), `CustomerPhoneMismatch` (estimation de l'opérateur pour un autre numéro), sinon `Valid` avec le prix annoncé, la réduction, le montant dû, le départ et l'arrivée. Une estimation sans numéro vaut pour tout numéro. La version du tarif en vigueur est verrouillée en partage (`SELECT ... FOR SHARE`) jusqu'à la fin de la transaction de l'appelant : une modification du tarif attend la création de la course.
- **Journal** : identifiant de l'estimation, `sub` de l'auteur, rôle, montant et version du tarif ; ni point, ni numéro, ni code.

## Module Suivi : zones (`sn.fidju.tracking`)

L1-TRK-03, partie 1 (issue #111) : zones de service et zones interdites, préalable de l'estimation du prix (`createPriceEstimate`, `422 OUTSIDE_SERVICE_AREA`). API publique : l'interface `ServiceZones`, `isInServiceArea(GeoPoint)` (type `sn.fidju.shared.GeoPoint`, latitude et longitude WGS84 bornées, `toString()` masqué). Service, dépôt, contrôleur, règles et corps de requête et de réponse sont en visibilité package. Les zones ne dépendent que de `shared` ; les positions (plus bas) ajoutent `driver`.

- **Aucun polygone dans le code** : ni dans les migrations, ni en données d'amorçage. La zone de service est tracée au back-office ; tant qu'elle ne l'est pas, `isInServiceArea` renvoie `false` pour tout point (le contrat ne fixe pas ce cas : choix prudent) et écrit un avertissement sans coordonnée.
- **Zone de service** : la réunion des zones `SERVICE` ; le contrat ne limite pas leur nombre, aucune unicité n'est imposée. Un point sur le bord est dans la zone (`ST_Covers`). Les zones `FORBIDDEN` sont enregistrées et listées, sans aucun traitement (lot 1).
- **PostGIS sans dépendance Java** : le polygone est écrit et lu en SQL (`ST_GeomFromGeoJSON`, `ST_AsGeoJSON`, `ST_IsValid`, `ST_Covers`) par `JdbcTemplate`, sans Hibernate Spatial ni bibliothèque géométrique (nouvelle dépendance majeure soumise à l'architecte). Le GeoJSON écrit est reconstruit à partir des seuls nombres contrôlés.
- **Contrôle du polygone**, dans cet ordre :
  - forme du schéma `GeoJsonPolygon`, `400 VALIDATION_ERROR` avec le champ en cause : `geometry` absent ou pas un objet, `geometry.type` autre que `Polygon`, `geometry.coordinates` absent ou vide, anneau de moins de 4 positions (`geometry.coordinates[i]`), position qui n'est pas un tableau de exactement deux nombres (`geometry.coordinates[i][j]`) ;
  - géométrie, `422 ZONE_GEOMETRY_INVALID` : longitude hors de -180 à 180 ou latitude hors de -90 à 90 (ordre GeoJSON `[lng, lat]`), anneau non fermé (première position différente de la dernière) ;
  - validité PostGIS (`ST_IsValid`), `422 ZONE_GEOMETRY_INVALID` sur `geometry` : auto-intersection, anneau dégénéré (points alignés), trou hors de l'enveloppe…
- **Nom** : obligatoire, de 1 à 100 caractères après retrait des espaces de début et de fin, sans caractère de contrôle (C58). Pas d'unicité (le contrat n'en prévoit pas).
- **Type** : fixé à la création ; `updateZone` remplace le nom et le polygone, un champ `type` dans son corps est ignoré.
- **Auteur obligatoire** (même règle que le tarif, C79) : une création ou une modification exige un `sub` de jeton qui soit un UUID. Sinon, `403 FORBIDDEN` au format habituel de la sécurité du cœur, avant tout contrôle et toute lecture de la base : rien n'est écrit, et le `sub` reçu n'est recopié ni dans la réponse, ni dans les journaux.
- **Journal** : création et modification écrites dans le journal applicatif avec l'identifiant, le type et le `sub` du compte (UUID) ; une modification donne les noms des champs changés. Jamais le nom ni une coordonnée. Ce n'est pas un journal d'audit (même limite que la flotte et le tarif).

### Routes (tag `tracking` du contrat)

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `GET /api/v1/zones` | `listZones` (filtre `type`, tri par nom puis identifiant) | `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `ZonePage` |
| `POST /api/v1/zones` | `createZone` | `FLEET_MANAGER`, `ADMIN` | 201 `Zone` |
| `GET /api/v1/zones/{zoneId}` | `getZone` | `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` | 200 `Zone` |
| `PUT /api/v1/zones/{zoneId}` | `updateZone` (nom et polygone) | `FLEET_MANAGER`, `ADMIN` | 200 `Zone` |

- **Erreurs** : Problem Details rendus par `ZoneProblemHandler` (401 et 403 par la sécurité du cœur) ; `errors[0].field` pour `VALIDATION_ERROR` et `ZONE_GEOMETRY_INVALID`. Corps illisible ou type de contenu autre que JSON : `400 VALIDATION_ERROR` sans `errors`. Zone inconnue ou identifiant de chemin qui n'est pas un UUID : `404 RESOURCE_NOT_FOUND`. Le `detail` est un texte fixe, qui ne cite jamais une coordonnée ni le nom.
- **Pagination** : par clé (nom, identifiant), comme la flotte ; `cursor` opaque, Base64 URL de `z2:` suivi de l'identifiant de la dernière zone de la page, soit 52 caractères quel que soit le nom (sous les 512 du contrat). Le nom n'est pas dans le curseur : le cœur le relit en base. Un curseur d'une zone inconnue (supprimée en base) ou de l'ancien format `z1:` (avec le nom) est refusé en `400 VALIDATION_ERROR` sur `cursor`, avec le message habituel ; une zone renommée entre deux pages reprend la liste à son nouveau nom.
- **`Idempotency-Key`** : facultatif, contrôlé (UUID) mais pas mémorisé, même limite que la flotte et le tarif. Un renvoi de `updateZone` est sans effet ; un renvoi de `createZone` crée une seconde zone identique (aucune unicité de zone dans le contrat).
- **`409 Conflict`** : prévu par le contrat sur `createZone` et `updateZone` sans code propre aux zones ; aucun cas ne le produit aujourd'hui (il viendra avec l'idempotence mémorisée, `IDEMPOTENCY_REQUEST_IN_PROGRESS`).

### Positions en service (L1-TRK-01, partie 1, issue #123)

Réception et stockage des positions envoyées par la tablette **sous l'identité du chauffeur, en service**. Le module dépend désormais de `driver` par son API publique `ShiftQueries` (`findShift`, type `ShiftPeriod` : chauffeur, véhicule, début et fin du service), jamais par ses classes internes.

- **Rôle** : `DRIVER` seulement, vérifié par le filtre de sécurité puis par `@PreAuthorize`. Le contrat ouvre aussi la route à `TABLET` (positions hors service, ADR 0011), mais l'authentification de la tablette n'est pas tranchée (issues #27 et #64) : un jeton `TABLET` est refusé en `403 FORBIDDEN`, avant toute lecture du corps. Le classement hors service et les heures d'ouverture ne sont pas réalisés.
- **Contrôles du lot**, dans cet ordre : `sub` du jeton qui n'est pas un UUID, `403 FORBIDDEN` ; corps illisible, champ mal typé (date sans fuseau, source inconnue, texte à la place d'un nombre), `shiftId` absent, `points` absent ou vide, `400 VALIDATION_ERROR` avec le champ, rien n'est mémorisé ; `Idempotency-Key` absent `400 IDEMPOTENCY_KEY_MISSING`, pas un UUID `400 VALIDATION_ERROR` ; puis, dans la transaction de l'idempotence : lot de plus de `fidju.tracking.max-batch-size` points, `422 POSITION_BATCH_TOO_LARGE` ; service inconnu ou d'un autre chauffeur, `404 RESOURCE_NOT_FOUND`.
- **Contrôle de chaque point** : le premier motif trouvé est renvoyé dans `rejected[]` avec le rang du point, et le point n'est pas conservé. `INVALID_POINT` (heure, point ou source absents, latitude ou longitude hors bornes, vitesse ou précision négatives, cap hors de [0, 360[) ; `SOURCE_NOT_ALLOWED` (`GPS_DEVICE`) ; `TIMESTAMP_IN_FUTURE` (heure de mesure postérieure à l'heure du serveur, **sans tolérance** : aucune n'est fixée) ; `OUTSIDE_SHIFT_PERIOD` (avant le début du service ou après sa fin, bornes comprises dans la période). La période est celle des heures de réception du serveur (`startedAt`, `endedAt`). Un service fermé reste accepté pour les points mesurés pendant sa période (renvoi après une coupure).
- **Enregistrement** : en service (`on_duty`), rattaché au service et à son véhicule, heure de mesure tronquée à la milliseconde (ADR 0015), heure de réception du serveur. **Dédoublonnage** par (véhicule, source, heure de mesure) : `INSERT ... ON CONFLICT DO NOTHING` ; un point déjà reçu, par un lot précédent ou plus haut dans le même lot, est compté dans `duplicateCount`, sans erreur.
- **Idempotence** (`PositionIdempotency`, table `tracking_idempotent_requests`) : même mécanisme que le module `driver` (verrou consultatif, rejeu avec `Idempotent-Replayed: true`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, `422 IDEMPOTENCY_KEY_REUSED`), en attendant le mécanisme commun. L'empreinte porte sur le service et sur tous les champs de chaque point, dans l'ordre ; `2` et `2.0` sont la même valeur. La réponse mémorisée ne contient aucune coordonnée.
- **Réponse** (`PositionBatchResult`) : `acceptedCount`, `offDutyCount` (toujours 0 en service), `duplicateCount`, `rejected`. **Écart au contrat** : `reportingIntervals` et `operatingHours`, requis par le schéma, ne sont pas renvoyés, faute de paramètres de suivi (`TrackingSettings`, paramètres d'administration non réalisés) ; aucune valeur n'est inventée.
- **Taille maximale d'un lot** : `fidju.tracking.max-batch-size` (variable `FIDJU_TRACKING_MAX_BATCH_SIZE`), **sans valeur par défaut** hors du profil `dev` (valeur d'essai 100, pas une valeur décidée). Absente, le cœur démarre avec un avertissement, mais tout envoi échoue en erreur serveur sans rien écrire ni mémoriser ; inférieure à 1 ou non entière, le cœur ne démarre pas.
- **Données personnelles** : aucune coordonnée, vitesse ou cap dans les journaux ni dans les `toString()` (corps de requête, points, lots, positions à enregistrer) ; le journal donne les identifiants du service, du chauffeur (`sub`) et du véhicule, et les compteurs. Aucune position ne passe par un événement (registre de publications, `evenements-modules.md`, 3.4).
- **Pas encore** : rôle `TABLET` et positions hors service ; routes de dernière position (`listLatestVehiclePositions`, `getLatestVehiclePosition`) ; SPI `VehiclePositionObserver` (module `ride` absent) et message `VEHICLE_POSITION` (WebSocket absent) ; purge par catégorie (partie 2) ; `403 ACCOUNT_DISABLED`.

| Route | Opération | Rôles réalisés (`x-roles` du contrat) | Succès |
| --- | --- | --- | --- |
| `POST /api/v1/tracking/positions` | `submitPositions` (`Idempotency-Key` obligatoire) | `DRIVER` (contrat : `DRIVER`, `TABLET`) | 200 `PositionBatchResult` (sans `reportingIntervals` ni `operatingHours`) |

## Module Comptes : code SMS de connexion (`sn.fidju.account`)

L1-ACC-01, partie 2 : génération, empreinte et vérification du code, blocage et limite par numéro. Règles du contrat : description du tag `account` de `docs/api/openapi.yaml` ; valeurs : ADR 0031.

API publique : `OtpService` avec `request(phoneNumber, language)` (renvoie `OtpRequestCreated` : `otpRequestId`, `expiresAt`, `resendAvailableAt`) et `verify(otpRequestId, phoneNumber, code)` (renvoie `VerifiedPhoneNumber`, le numéro dont la possession est prouvée), et `OtpException`, dont le `code` (`OtpErrorCode`) reprend un code `ErrorCode` du contrat et son statut HTTP, et qui porte pour les `429` le nombre de secondes avant un nouvel essai (`retryAfterSeconds()`, arrondi à la seconde supérieure, pour l'en-tête `Retry-After`). Entités, dépôts et paramètres sont en visibilité package. Types partagés : `sn.fidju.shared.PhoneNumber` (format du contrat ; `toString()` masqué) et `sn.fidju.shared.Language`.

| Cas | Code |
| --- | --- |
| numéro hors du motif `^\+221[0-9]{9}$`, code hors du motif `^[0-9]{4,8}$`, `otpRequestId` absent | `VALIDATION_ERROR` (champ en cause dans `field()`) |
| numéro bloqué, à la demande comme à la vérification, même avec le bon code ; aucun code généré, aucun SMS | `OTP_LOCKED` (temps restant du blocage) |
| plus de 3 demandes servies pour le numéro sur l'heure glissante | `RATE_LIMITED` (temps avant que la plus ancienne demande qui compte sorte de la fenêtre) |
| nouvelle demande avant la fin du délai avant renvoi, s'il est paramétré | `OTP_RESEND_TOO_SOON` (temps restant) |
| demande inconnue, expirée, consommée, remplacée, ou émise pour un autre numéro ; aucun essai compté | `OTP_EXPIRED` |
| code faux (une autre longueur que celle paramétrée compte comme un code faux) ; essai compté sur le numéro | `OTP_INVALID` ; le 5e essai erroné bloque le numéro et reçoit déjà `OTP_LOCKED` |

Ordre des contrôles d'une demande : blocage, limite par numéro, délai avant renvoi. Une demande servie remplace la précédente du même numéro. Le compteur d'essais erronés est rattaché au numéro : une nouvelle demande ne le remet pas à zéro, une vérification réussie si, et la fin du blocage aussi (ADR 0031). Le blocage dure toujours la même durée.

**Empreinte du code.** SHA-256 d'une étiquette fixe, d'un sel aléatoire de 16 octets propre à la demande et du code ; comparaison en temps constant (`MessageDigest.isEqual`). Le code n'est jamais stocké, ni journalisé, ni renvoyé. Un hachage lent ou à clé n'est pas retenu : un code de 6 chiffres n'a qu'un million de valeurs, retrouvables en un instant par quiconque lirait la table, quel que soit le hachage ; la protection vient de sa durée de vie de 5 minutes, de son usage unique et de la limite d'essais. Un HMAC à clé secrète protégerait en plus contre la lecture de la table, au prix d'un secret de production à gérer : à décider avec l'agent `conformite`.

**Concurrence.** Demandes et vérifications d'un même numéro verrouillent la ligne de `otp_phone_states` (créée par `INSERT ... ON CONFLICT DO NOTHING` à la première demande, puis `SELECT ... FOR UPDATE`) et passent l'une après l'autre. La consommation du code est en plus une mise à jour conditionnelle (`consumed_at IS NULL AND superseded_at IS NULL AND expires_at > now`) : de deux vérifications concurrentes du même code, une seule réussit, l'autre reçoit `OTP_EXPIRED`. L'index unique partiel garde un seul code actif même entre demandes concurrentes. Un refus valide la transaction (l'essai erroné et le blocage sont enregistrés) ; un échec de la passerelle SMS l'annule, quelle que soit l'exception levée, contrôlée ou non (`rollbackFor = Exception.class`) : la demande n'est pas enregistrée, la précédente reste active et vérifiable, l'état du numéro (essais, blocage, fin de blocage atteinte) est inchangé, aucune ligne « code émis » n'est journalisée et l'exception remonte à l'appelant (C81, `OtpSmsFailureIntegrationTests`). La demande échouée ne compte donc ni dans la limite par numéro ni pour le délai avant renvoi.

**Journaux.** Jamais le code ni son empreinte ; le numéro n'apparaît que masqué (`+22177*****67`). Chaque blocage est journalisé (`WARN`) avec le numéro masqué et la fin du blocage. `org.hibernate.orm.jdbc.bind` écrirait le numéro en clair : jamais hors du poste local (voir « Module Flotte », « Routes »).

### Paramètres (`fidju.account.otp`)

Valeurs par défaut de l'ADR 0031, contrôlées au démarrage : une valeur hors bornes empêche le démarrage, avec un message qui nomme la propriété.

| Propriété | Défaut | Bornes |
| --- | --- | --- |
| `code-length` | `6` | de 4 à 8 (motif `OtpVerification.code` du contrat) |
| `validity` | `5m` | durée strictement positive |
| `max-failed-attempts` | `5` | au moins 1 |
| `lock-duration` | `15m` | durée strictement positive |
| `max-requests-per-window` | `3` | au moins 1 |
| `request-window` | `1h` (fenêtre glissante) | durée strictement positive |
| `resend-delay` | **aucun** : aucune valeur n'est décidée. Absent, pas de délai minimal entre deux demandes (seule la limite par fenêtre s'applique) et `resendAvailableAt` vaut l'heure de la demande | durée strictement positive si présent |

### Passerelle SMS (`sn.fidju.notification`)

API publique : `SmsGateway.sendLoginCode(recipient, code, language)` et `LoginCode` (le code, dont `toString()` ne montre jamais les chiffres). La passerelle ne reçoit que le code et la langue ; le texte du SMS appartiendra au fournisseur réel, aucun libellé n'étant décidé. Aucun fournisseur réel n'est choisi (L0-H9) : seul le faux fournisseur existe, actif par défaut (`fidju.notification.sms.provider=fake`, `application.yml`) en développement comme en recette. Il n'envoie rien et ne journalise que le numéro masqué et la langue. Toute autre valeur de `fidju.notification.sms.provider` empêche le démarrage tant qu'aucune implémentation réelle n'existe. Le module `notification` ne dépend que de `shared`.

### Reste pour la partie 3

Création du compte Keycloak et émission des jetons à partir de `VerifiedPhoneNumber` ; routes `/api/v1/auth/otp/requests` et `/api/v1/auth/otp/verifications` (traduction de `OtpException` en Problem Details, en-tête `Retry-After`, ajout à `PUBLIC_API_ROUTES` et à `SecurityConfiguration`) ; idempotence de `requestOtp` ; limites par adresse IP et globale ; demande enregistrée sans SMS pour un numéro de chauffeur ou du back-office (ADR 0010) ; temps de réponse indépendant du compte. Avec le faux fournisseur, aucun code n'est visible : la façon de se connecter en développement et en recette reste à décider.

## Module Chauffeurs : prise et fin de service (`sn.fidju.driver`)

L1-DRV-01, partie 1. API publique : l'événement `ShiftOpened` (`shiftId`, `driverId`, `vehicleId`, `plannedShiftId`, `offSchedule`, `occurredAt`), publié à l'ouverture (`docs/conception/evenements-modules.md`, 3.3) ; `ShiftQueries.findShift(shiftId)` et le type `ShiftPeriod` (chauffeur, véhicule, heures de réception du début et de la fin), lus par le module Suivi pour rattacher les positions (L1-TRK-01) ; `ShiftQueries.lockOpenShiftOfDriver(driverId)` et le type `OpenShift`, pour la course hélée du module Courses (L1-RID-03, voir plus bas) ; implémentation de la SPI `VehicleShiftGuard` du module Flotte. Le reste (entités, dépôts, services, contrôleur, idempotence) est en visibilité package. Dépendances déclarées : `shared` et `fleet` (API publique seulement).

- **Chauffeur** : le `sub` du jeton (identifiant du compte Keycloak, ADR 0015), qui doit être un UUID ; sinon `403 FORBIDDEN`, sans rien écrire ni recopier le `sub`.
- **Ouverture** (`openShift`), contrôles dans cet ordre : véhicule verrouillé par `FleetService.lockVehicle` (inconnu : `404 RESOURCE_NOT_FOUND`) ; service ouvert du chauffeur (`409 SHIFT_ALREADY_OPEN`) ; service ouvert sur le véhicule (`409 VEHICLE_IN_SHIFT`) ; véhicule non `ACTIVE` (`409 VEHICLE_NOT_AVAILABLE`) ; kilométrage inférieur au dernier kilométrage connu (`422 ODOMETER_INVALID`). Insertion par `INSERT ... ON CONFLICT DO NOTHING` : une ouverture concurrente (autre clé) tranchée par les index uniques partiels reçoit `SHIFT_ALREADY_OPEN` ou `VEHICLE_IN_SHIFT` sans erreur SQL.
- **Dernier kilométrage connu** : les relevés de kilométrage du module Flotte (L1-FLT-02) n'existent pas encore. Le service prend le plus grand de `Vehicle.odometerKm` (kilométrage tenu par la flotte) et du dernier relevé de service du véhicule (kilométrage de fin du dernier service ouvert sur ce véhicule, par heure d'ouverture). Le kilométrage du véhicule n'est pas mis à jour par le service : ce sera le rôle des relevés de L1-FLT-02.
- **Fermeture** (`closeShift`) : service verrouillé ; inconnu ou d'un autre chauffeur, `404 RESOURCE_NOT_FOUND` (règle du contrat sur les ressources d'autrui) ; déjà fermé, `409 NO_OPEN_SHIFT` ; fin inférieure au début, `422 ODOMETER_INVALID`. Réponse `ShiftSummary` avec compteurs et montants à zéro (modules `ride` et `payment` absents) et `cashHandoverId` `null`.
- **Pas encore** : création de la remise de caisse à la fermeture (ADR 0012, L1-DRV-02) ; refus `409 RIDE_IN_PROGRESS` (module `ride`) ; planning (`plannedShiftId` toujours `null`, `offSchedule` toujours `false`, L1-DRV-04) ; disponibilité du chauffeur (`AVAILABLE`, `OFF_DUTY`) ; fermeture automatique ou par le gestionnaire (ADR 0021) ; `403 ACCOUNT_DISABLED`.
- **Heures** : `startedAt` et `endedAt` sont les heures de réception du serveur (ADR 0015, point 6) ; `occurredAt`, s'il est envoyé, est conservé à part (`start_occurred_at`, `end_occurred_at`), tronqué à la milliseconde. Une date sans fuseau est refusée (`400 VALIDATION_ERROR`). La fin n'est jamais antérieure au début, même si l'horloge du serveur recule.
- **Journal** : chaque ouverture et fermeture est journalisée avec les identifiants du service, du chauffeur (`sub`) et du véhicule ; jamais un nom, un matricule ni un numéro.

### Routes (tag `driver` du contrat)

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `POST /api/v1/driver/shifts` | `openShift` (`Idempotency-Key` obligatoire) | `DRIVER` | 201 `Shift` |
| `GET /api/v1/driver/shifts/current` | `getCurrentShift` | `DRIVER` | 200 `Shift`, 204 sans service ouvert |
| `POST /api/v1/driver/shifts/{shiftId}/close` | `closeShift` (`Idempotency-Key` obligatoire) | `DRIVER` | 200 `ShiftSummary` |
| `GET /api/v1/shifts` | `listShifts` (filtres `status`, `driverId`, `vehicleId`, `from` inclus, `to` exclu sur l'heure d'ouverture ; heure d'ouverture décroissante) | `OPERATOR`, `FLEET_MANAGER`, `ADMIN` | 200 `ShiftPage` |

- **Erreurs** : Problem Details avec le `code` du contrat (`DriverProblemHandler`, et `ShiftIdempotency` pour les refus métier d'`openShift` et de `closeShift`). `VALIDATION_ERROR` porte le champ dans `errors[0].field` (`vehicleId`, `startOdometerKm`, `endOdometerKm`, `occurredAt`, `limit`, `cursor`, `status`, `driverId`, `vehicleId`, `from`, `to`, `Idempotency-Key`). Identifiant de chemin qui n'est pas un UUID : `404 RESOURCE_NOT_FOUND`.
- **Pagination** : par clé, comme les autres listes ; `cursor` opaque (Base64 URL de l'heure d'ouverture et de l'identifiant du dernier service de la page).
- **Idempotence** (`ShiftIdempotency`, section « Idempotence » du contrat) : aucun mécanisme commun n'existe encore dans `sn.fidju.shared` ; celui-ci est propre au module. La clé est rattachée au `sub` de l'appelant. Dans une transaction : verrou consultatif PostgreSQL (`pg_try_advisory_xact_lock`) sur (appelant, clé), déjà tenu → `409 IDEMPOTENCY_REQUEST_IN_PROGRESS` ; réponse mémorisée avec la même empreinte (opération et corps) → même code, même corps et `Idempotent-Replayed: true`, sans retraitement ; autre empreinte → `422 IDEMPOTENCY_KEY_REUSED`. Sinon l'opération est traitée et sa réponse, succès ou erreur métier 4xx, est mémorisée dans la même transaction que ses écritures (table `driver_idempotent_requests`). Les erreurs 5xx ne sont pas mémorisées. `Idempotency-Key` absent : `400 IDEMPOTENCY_KEY_MISSING` ; pas un UUID : `400 VALIDATION_ERROR`. Un corps invalide reçoit `400 VALIDATION_ERROR` sans être mémorisé. Aucune purge : la durée de conservation des clés reste une question ouverte du contrat.
- **Contrôle des rôles** : par `@PreAuthorize` sur chaque route, comme `/api/**`. Le corps est donc lu avant le contrôle du rôle : un rôle refusé qui envoie un corps illisible reçoit `400`, pas `403`. Un refus au filtre, comme pour la flotte (C57), demanderait de modifier `sn.fidju.account.security`.
- **API publique pour les autres modules** : `ShiftQueries.lockOpenShiftOfDriver(driverId)` renvoie le service ouvert du chauffeur (`OpenShift` : service, chauffeur, véhicule, heure de réception et heure sur l'appareil de l'ouverture), verrouillé jusqu'à la fin de la transaction de l'appelant par le même verrou que `closeShift` ; utilisée par le module `ride` pour la course hélée.

### Planning des services (L1-DRV-04, partie 1, issue #147)

Créneaux planifiés par le gestionnaire de flotte ou l'administrateur, et planning du chauffeur connecté. Interne au module (`evenements-modules.md`, 3.3) : aucune nouvelle API publique. Le véhicule est lu et verrouillé par l'API publique du module Flotte (`FleetService.lockVehicle`, `getVehicle`).

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `GET /api/v1/planned-shifts` | `listPlannedShifts` (filtres `driverId`, `vehicleId`, `status`, `from`, `to` ; début croissant) | `FLEET_MANAGER`, `ADMIN` | 200 `PlannedShiftPage` |
| `POST /api/v1/planned-shifts` | `createPlannedShift` (`Idempotency-Key` facultatif) | `FLEET_MANAGER`, `ADMIN` | 201 `PlannedShift` |
| `GET /api/v1/planned-shifts/{plannedShiftId}` | `getPlannedShift` | `FLEET_MANAGER`, `ADMIN` | 200 `PlannedShift` |
| `PATCH /api/v1/planned-shifts/{plannedShiftId}` | `updatePlannedShift` (champs présents seulement ; `Idempotency-Key` facultatif) | `FLEET_MANAGER`, `ADMIN` | 200 `PlannedShift` |
| `POST /api/v1/planned-shifts/{plannedShiftId}/cancel` | `cancelPlannedShift` (`Idempotency-Key` facultatif) | `FLEET_MANAGER`, `ADMIN` | 200 `PlannedShift` |
| `GET /api/v1/driver/planned-shifts` | `listMyPlannedShifts` (`from`, `to` ; sans `from`, à partir de l'heure courante ; sans les créneaux annulés) | `DRIVER` | 200 `PlannedShiftPage` |

- **Création**, contrôles dans cet ordre : champs obligatoires et fin strictement après le début (`400 VALIDATION_ERROR` avec le champ) ; note de 500 caractères au plus ; véhicule inconnu (`404 RESOURCE_NOT_FOUND`) ; véhicule `RETIRED` (`409 VEHICLE_NOT_AVAILABLE`) ; chevauchement avec un créneau actif du chauffeur, puis du véhicule (`409 PLANNED_SHIFT_CONFLICT`, message qui nomme le chauffeur ou le véhicule). Un véhicule en `MAINTENANCE`, un créneau hors des heures d'ouverture ou un créneau dans le passé ne sont **pas** refusés : le contrat ne le prévoit pas (questions ouvertes de L1-DRV-04).
- **Créneau actif** : statut enregistré `PLANNED` (y compris passé, exposé `MISSED`) ou `STARTED`. Périodes en intervalles `[début, fin[` : deux créneaux qui se suivent ne se chevauchent pas ; un créneau annulé ne bloque plus rien.
- **Concurrence** : une contrainte d'exclusion PostgreSQL demanderait l'extension `btree_gist`, que seule l'initialisation de la base peut créer (`infra/postgres/initdb/100-fidju.sh`, jamais une migration). Le cœur prend donc, dans la transaction de l'écriture et avant la recherche des chevauchements, un verrou consultatif de transaction par chauffeur et par véhicule concernés (`PlannedShiftLocks`, `pg_advisory_xact_lock`, clés dans l'ordre croissant pour éviter tout interblocage) ; la ligne du véhicule est aussi verrouillée par `FleetService.lockVehicle`. Deux écritures sur le même chauffeur ou le même véhicule passent l'une après l'autre, la seconde voyant le créneau de la première.
- **Modification** : créneau verrouillé (`SELECT ... FOR UPDATE`) ; inconnu `404` ; annulé ou rattaché à un service `409 PLANNED_SHIFT_NOT_EDITABLE` ; période résultante contrôlée (`400` sur le champ envoyé) ; nouveau véhicule inconnu `404` ou `RETIRED` `409 VEHICLE_NOT_AVAILABLE` ; chevauchements comme à la création, le créneau lui-même exclu. `note: null` efface la note ; les autres champs n'admettent pas `null`. Une modification qui ne change rien n'écrit rien. Un créneau passé sans service (`MISSED`) reste modifiable : le contrat ne le refuse pas.
- **Annulation** : le créneau passe `CANCELLED` ; déjà annulé ou rattaché à un service, `409 PLANNED_SHIFT_NOT_EDITABLE`.
- **Statut** : `MISSED` n'est pas enregistré ; il est calculé à la lecture pour un créneau `PLANNED` dont la fin est atteinte. Filtre `status=PLANNED` : créneaux `PLANNED` pas encore finis ; `status=MISSED` : créneaux `PLANNED` finis.
- **Période des listes** (`from` inclus, `to` exclu) : un créneau est retenu s'il recoupe `[from, to[` (il finit après `from` et commence avant `to`), si bien que le créneau en cours reste dans le planning du chauffeur.
- **Journal** (critère « qui, quand, avant, après ») : table `planned_shift_changes`, une ligne par création, modification ou annulation, écrite dans la même transaction que l'action : compte et rôle de l'auteur, heure du serveur, état avant (absent pour une création) et après (chauffeur, véhicule, début, fin, statut enregistré, service rattaché, note). Le journal applicatif ne donne que des identifiants (créneau, auteur, chauffeur, véhicule), jamais la note.
- **Idempotence** : `Idempotency-Key` facultatif sur les trois écritures ; présent, même mécanisme que `openShift` (`ShiftIdempotency`, réponse et refus métier mémorisés, `Idempotent-Replayed: true`, `IDEMPOTENCY_KEY_REUSED`), l'empreinte reprenant l'identifiant du créneau et les champs envoyés.
- **Pas encore** : nom du chauffeur (`driverName`) et de l'auteur (`createdBy.displayName`), toujours `null` tant que le module `account` n'expose pas les comptes ; refus d'un chauffeur désactivé (`409 DRIVER_NOT_AVAILABLE`) et `404` d'un chauffeur inconnu, pour la même raison ; rattachement d'un service à un créneau (`STARTED`, `plannedShiftId` et `offSchedule` du service) et alerte de prise de service hors planning (partie 2, tolérance à fixer) ; information du chauffeur quand son planning change.

## Module Courses (`sn.fidju.ride`)

L1-RID-03, partie 1 (course hélée) et L1-RID-02, partie 2 (course saisie par l'opérateur, liste des courses). API publique : l'événement `RideStatusChanged` (`rideId`, `version`, `revision`, `origin`, `fromStatus`, `toStatus`, `actor` (compte et rôle, nul pour le système), `passengerId`, `driverId`, `vehicleId`, `shiftId`, `occurredAt`), publié à chaque transition, création comprise (`docs/conception/evenements-modules.md`, 3.6), sans aucune position ni donnée personnelle ; ses types `RideStatus` et `RideOrigin`. Le reste est en visibilité package. Dépendances déclarées : `shared`, `account` (rôles), `driver` (`ShiftQueries`), `fleet` (résumé du véhicule), `pricing` (`FareService.currentFare()`, `PriceEstimates.check`) et `tracking` (`ServiceZones`).

- **Course hélée** (`createHailedRide`), contrôles dans cet ordre : service ouvert du chauffeur, verrouillé (aucun : `409 NO_OPEN_SHIFT`) ; course active du chauffeur (`409 RIDE_IN_PROGRESS`) ; arrivée donnée hors zone de service (`422 OUTSIDE_SERVICE_AREA`, même règle que `setRideDropoff`). La course naît `EN_COURSE`, origine `HELEE`, sur le véhicule et le service du chauffeur (un `vehicleId` envoyé par le client est ignoré) ; prix annoncé = tarif en vigueur lu dans `pricing` à la création (ADR 0007), réduction 0, montant dû = prix annoncé ; `version` et `revision` à 1 ; mode de paiement `CASH` (voir `RideRules.HAILED_PAYMENT_METHOD`). Une ligne `ride_events` (rang 1, de « aucun statut » à `EN_COURSE`, auteur le chauffeur) et `RideStatusChanged` dans la même transaction.
- **Course saisie par l'opérateur** (`createOperatorRide`), contrôles dans cet ordre : corps (`400 VALIDATION_ERROR` sur le champ : `priceEstimateId`, `customerPhone` au format `+221` suivi de 9 chiffres, `pickup` et `dropoff` obligatoires ; nom 100 caractères, langue `fr` ou `wo`, indication 500 caractères) ; mode `ORANGE_MONEY` (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`, lot 2) ; estimation contrôlée par `PriceEstimates.check`, qui verrouille en partage la version du tarif en vigueur (inconnue ou demandée par un autre compte : `404 RESOURCE_NOT_FOUND` ; expirée ou antérieure à un changement de tarif : `422 ESTIMATE_EXPIRED` ; demandée pour un autre numéro de client : `404 RESOURCE_NOT_FOUND`) ; départ ou arrivée hors zone de service (`422 OUTSIDE_SERVICE_AREA`). La course naît `DEMANDEE`, origine `OPERATEUR`, sans chauffeur ; prix annoncé, réduction et montant dû et version du tarif repris de l'estimation ; mode de paiement `CASH` s'il est absent (`RideRules.OPERATOR_DEFAULT_PAYMENT_METHOD`) ; puis elle passe aussitôt à `RECHERCHE`, action du système. Deux lignes `ride_events` (rang 1, création par l'opérateur ; rang 2, `DEMANDEE` → `RECHERCHE` par `SYSTEM`) et deux `RideStatusChanged`, dans la même transaction ; `version` et `revision` à 2. L'attribution (L1-DSP-01) et les SMS au client (L1-NOT-01) ne sont pas réalisés : la course reste en `RECHERCHE`. L'indication pour le chauffeur (`note`) est conservée mais n'a pas de champ dans `Ride`.
- **Heures** : `createdAt` et `startedAt` sont l'heure de réception du serveur (ADR 0015, point 6) ; `occurredAt` (heure du geste sur la tablette) n'est qu'une information : seul son format est contrôlé (date-time avec fuseau, sinon `400 VALIDATION_ERROR`) ; il est conservé tel quel, tronqué à la milliseconde, sur l'événement de course (`ride_events.occurred_at`) et dans `RideStatusChanged`, sans jamais provoquer de refus, même s'il est dans le futur ou avant le début du service : un refus serait définitif pour la file locale et ferait perdre la course.
- **Consultation** (`getRide`) : le chauffeur ne voit que ses courses ; `OPERATOR`, `FLEET_MANAGER` et `SUPPORT` voient toutes les courses ; le passager ne voit que les siennes (aucune pour l'instant : aucune course n'est liée à un compte passager). Course inconnue, d'autrui ou identifiant mal formé : la même réponse `404 RESOURCE_NOT_FOUND`.
- **Liste** (`listRides`) : tri par création décroissante puis identifiant décroissant, curseur opaque (`RideCursor`), `limit` de 1 à 100 (20 par défaut). Filtres `status` (plusieurs), `origin`, `driverId`, `vehicleId`, `shiftId`, `customerPhone` (back-office seulement, sinon `400 VALIDATION_ERROR`), `from` inclus et `to` exclu sur l'heure de création. Périmètre : toutes les courses pour `OPERATOR`, `FLEET_MANAGER` et `SUPPORT` ; les siennes pour `DRIVER` ; page vide pour `PASSENGER` tant qu'aucune course n'est liée à un compte passager. L'accès du support est journalisé (compte, nombre et identifiants des courses servies, présence d'un filtre par numéro, jamais le numéro).
- **Client** (`passenger` d'une course saisie par l'opérateur) : `id` nul, nom et numéro saisis ; le numéro n'est donné au chauffeur qu'en `ACCEPTEE` et `SUR_PLACE` (ADR 0019, qui prime sur `PassengerSummary` du contrat, encore « jusqu'à `TERMINEE` », à aligner par l'architecte), toujours au back-office. `customerLanguage` : langue des SMS saisie.
- **Champs encore nuls** dans `Ride` : `driver` (le prénom exigé par `DriverSummary` n'a pas encore de source ; la note du chauffeur, ADR 0033, n'est donc jamais servie), code promotionnel, paiement, temps d'arrivée, annulation et horodatages des étapes non réalisées.
- **Idempotence** (`RideIdempotency`) : même mécanisme que `ShiftIdempotency`, table `ride_idempotent_requests` ; clé obligatoire sur `createHailedRide`, facultative sur `createOperatorRide` (sans clé, rien n'est mémorisé et un renvoi crée une autre course). La réponse mémorisée contient la course, donc son départ et son arrivée, et pour une course saisie par l'opérateur le numéro et le nom du client ; aucune purge (durée de conservation des clés : question ouverte du contrat).
- **Positions et données personnelles** : jamais journalisées ; les `toString()` des objets qui portent un point, un libellé de lieu, un numéro, un nom ou une indication sont masqués.
- **Pas encore** : `createPassengerRide` (L1-RID-01), `setRideDropoff`, `completeRide`, attribution, SMS au client, messages WebSocket (`RIDE_STATUS_CHANGED` sur `/topic/fleet/rides`), disponibilité du chauffeur (`DriverAvailability.markOnRide`), refus de `closeShift` pendant une course, codes promotionnels.

### Routes (tag `ride` du contrat)

| Route | Opération | Rôles (`x-roles`) | Succès |
| --- | --- | --- | --- |
| `POST /api/v1/driver/hailed-rides` | `createHailedRide` (`Idempotency-Key` obligatoire) | `DRIVER` | 201 `Ride` |
| `POST /api/v1/operator/rides` | `createOperatorRide` (`Idempotency-Key` facultatif) | `OPERATOR` | 201 `Ride` |
| `GET /api/v1/rides` | `listRides` | `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` | 200 `RidePage` |
| `GET /api/v1/rides/{rideId}` | `getRide` | `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` | 200 `Ride` |

Les rôles sont vérifiés par le filtre de sécurité, avant toute lecture de la requête, puis par `@PreAuthorize`. `TABLET` et `ADMIN` n'ont accès à aucune de ces routes.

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
| `/api/v1/vehicles/**`, `/api/v1/tablets/**` | jeton valide et l'un des rôles `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`, vérifié par le filtre (C57) ; chaque route précise ensuite ses rôles |
| `/api/v1/admin/pricing/**` | jeton valide et rôle `ADMIN`, vérifié par le filtre |
| `/api/v1/pricing/estimates/**` | jeton valide et l'un des rôles `PASSENGER`, `OPERATOR`, `DRIVER`, vérifié par le filtre (comme C57) : les autres rôles reçoivent `403` avant toute lecture de l'en-tête `Idempotency-Key` ou du corps |
| `/api/v1/zones/**` | jeton valide ; en `GET`, l'un des rôles `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` (pas `TABLET`) ; avec toute autre méthode (`HEAD` et `OPTIONS` compris), `FLEET_MANAGER` ou `ADMIN` ; vérifié par le filtre, avant toute lecture de la requête (même principe que C57) |
| `/api/v1/tracking/positions/**` | jeton valide et rôle `DRIVER`, vérifié par le filtre avant toute lecture de la requête ; `TABLET`, prévu par le contrat, n'est pas encore réalisé |
| `/api/v1/driver/hailed-rides/**` | jeton valide et rôle `DRIVER`, vérifié par le filtre |
| `/api/v1/operator/rides/**` | jeton valide et rôle `OPERATOR`, vérifié par le filtre |
| `GET /api/v1/rides`, `GET /api/v1/rides/{rideId}` | jeton valide et l'un des rôles `PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` (ni `ADMIN` ni `TABLET`), vérifié par le filtre |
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
| 403 | `FORBIDDEN` | jeton valide mais rôle non autorisé pour la route (ou retiré parce que non autorisé pour son client) ; aussi, sur `updateFare`, administrateur dont le `sub` n'est pas un UUID (C79) |

### Variables d'environnement

| Variable | Défaut | Rôle |
| --- | --- | --- |
| `FIDJU_OIDC_ISSUER_URI` | **aucun**, sauf en profil `dev` : `http://localhost:8180/realms/fidju` (royaume de développement, `application-dev.yml`) | émetteur attendu (`iss`). Vide : le cœur démarre, ses sondes répondent, mais tous les jetons sont refusés (avertissement au démarrage). Hors du profil `dev`, une valeur non vide doit être une adresse `https://` : sinon le démarrage échoue avec un message qui nomme la variable. Recette : `https://<domaine>/auth/realms/fidju` |
| `FIDJU_OIDC_JWK_SET_URI` | vide : `<émetteur>/protocol/openid-connect/certs` | adresse des clés publiques, à régler quand le cœur joint Keycloak par une adresse interne (recette : `http://keycloak:8080/auth/realms/fidju/protocol/openid-connect/certs`). Une adresse interne en `http://` reste admise dans tous les profils |
| `FIDJU_OIDC_AUDIENCE` | `fidju-backend` | audience attendue (`aud`). Vide : tous les jetons sont refusés |
| `SPRING_PROFILES_ACTIVE` | aucun | `dev` sur le poste du développeur, `recette` en recette |
| `SPRING_DATASOURCE_URL` | **aucun**, sauf en profil `dev` : `jdbc:postgresql://localhost:${FIDJU_POSTGRES_PORT}/fidju` | adresse JDBC de la base `fidju`, aussi utilisée par Flyway. Recette : `jdbc:postgresql://postgres:5432/fidju` |
| `FIDJU_POSTGRES_PORT` | `5432` | profil `dev` seulement : port publié par le service `postgres` de `infra/docker-compose.yml` |
| `SPRING_DATASOURCE_USERNAME` | **aucun**, sauf en profil `dev` : `fidju_app` | rôle d'exécution |
| `SPRING_DATASOURCE_PASSWORD` | **aucun**, sauf en profil `dev` : `dev-fidju-app` | **secret hors développement** : en recette, fichier `spring.datasource.password` (configtree), jamais une variable |
| `SPRING_FLYWAY_USER` | **aucun**, sauf en profil `dev` : `fidju_migration` | rôle des migrations ; absent, Flyway prend le rôle d'exécution, qui ne peut rien créer, et le démarrage échoue |
| `SPRING_FLYWAY_PASSWORD` | **aucun**, sauf en profil `dev` : `dev-fidju-migration` | **secret hors développement** : en recette, fichier `spring.flyway.password` (configtree) |
| `SPRING_CONFIG_IMPORT` | aucun | recette : `optional:configtree:/run/secrets/` (mots de passe en secrets Docker) |
| `FIDJU_PRICING_ESTIMATE_VALIDITY` | **aucun**, sauf en profil `dev` : `10m` (valeur d'essai) | durée de validité d'une estimation du prix (`fidju.pricing.estimate-validity`) ; absente, toute estimation échoue (voir « Estimation du prix ») ; valeur à fixer par le product owner |
| `FIDJU_TRACKING_MAX_BATCH_SIZE` | **aucun**, sauf en profil `dev` : `100` (valeur d'essai) | nombre maximal de points par lot de positions (`maxBatchSize`), entier d'au moins 1 ; absent, tout envoi de positions échoue en erreur serveur. Valeur à fixer par le product owner |

Les seuls secrets sont les mots de passe de la base hors développement ; ils ne sont jamais écrits dans le dépôt. Le fichier `backend/.env.example` reste à créer (voir la pull request) : il reprendra ce tableau avec les valeurs de développement publiques.

## Tests

Les tests qui démarrent le cœur demandent Docker : une base PostgreSQL 17 avec TimescaleDB et PostGIS (`timescale/timescaledb-ha:pg17.11-ts2.30.2`, la même image que `infra/docker-compose.yml`) est démarrée une fois par Testcontainers pour toute l'exécution (`sn.fidju.TestDatabase`). Les extensions `timescaledb` et `postgis` y sont créées par le superutilisateur, comme le fait `infra/postgres/initdb/100-fidju.sh`. Le script réel des rôles (`infra/recette/postgres/roles-coeur.sh`) y est joué, puis Flyway migre sous `fidju_migration` et le cœur tourne sous `fidju_app`, comme en recette : un droit manquant fait échouer les tests. Tout test qui démarre le cœur importe `sn.fidju.TestDatabaseConfiguration` (`@Import`) ; `@ServiceConnection` n'est pas utilisé, car il connecterait le cœur sous le superutilisateur du conteneur.

| Test | Vérifie |
| --- | --- |
| `FidjuApplicationTests` | le contexte Spring démarre sur la base de test : migrations appliquées, schéma validé par Hibernate |
| `shared.IdGeneratorTests` | UUID version 7, variante RFC, heure de création incluse, strictement croissants (même dans une milliseconde), uniques entre fils d'exécution |
| `fleet.FleetEntitiesTests`, `fleet.FleetServiceTests` | règles de saisie (bornes du contrat, caractères de contrôle refusés), modification partielle, association et dissociation, double association refusée (tablette déjà associée, véhicule qui a déjà une tablette), service ouvert, traduction des violations d'unicité concurrentes ; sans base |
| `fleet.FleetSchemaIntegrationTests` | migration V1 appliquée par `fidju_migration`, droits de `fidju_app` (données oui, schéma non, historique Flyway fermé au premier démarrage et après un déploiement), contraintes de la base en SQL : unicités, statuts, bornes, double association refusée, cohérence de la date d'association, clé étrangère, absence de valeur d'identifiant par défaut |
| `fleet.FleetRepositoryIntegrationTests` | dépôts sur la vraie base : aller-retour des champs (plans d'entretien compris, champs absents conservés), recherches, filtres et tris, lecture verrouillée, noms des contraintes violées |
| `fleet.FleetCursorTests` | curseurs de pagination (aller-retour, curseur d'une autre liste, illisible, trop long, identifiant non canonique) et taille de page ; sans base |
| `fleet.FleetApiIntegrationTests` | les dix routes du tag `fleet` sur la vraie base, avec des jetons signés localement : 401 sans jeton sur chaque route, chaque route essayée avec les sept rôles (403 `FORBIDDEN` hors `x-roles`) ; véhicule (immatriculation, modèle, capacité, statut) et tablette (IMEI, SIM, véhicule associé) ; une tablette associée à un seul véhicule à la fois (`409 TABLET_ALREADY_ASSOCIATED`) ; doublons (`409`), service ouvert (`409 VEHICLE_IN_SHIFT`), validations (`400` avec le champ), inconnus (`404`), tri, filtres et pagination ; `PASSENGER`, `DRIVER` et `TABLET` refusés en 403 par le filtre même avec un corps illisible ou un identifiant non UUID ; identifiants (`id`, `vehicleId`, `tabletId`) imposés dans un corps de création ignorés ; journal des écritures avec le `sub` du compte et les noms des champs modifiés ; IMEI et SIM absents des journaux (y compris `org.springframework.web` en `DEBUG`) et des réponses d'erreur |
| `fleet.FleetServiceIntegrationTests` | service sur la vraie base : les 3 tricycles et leurs tablettes, doublons refusés, une tablette par véhicule et un véhicule par tablette, réassociation, associations concurrentes au même véhicule (une seule passe), service ouvert |
| `fleet.MaintenanceDueRulesTests`, `fleet.MaintenancePlanEntityTests`, `shared.BusinessZoneTests` | calcul de l'échéance : kilomètres restants, `UPCOMING`, `DUE_SOON`, `OVERDUE` et `INACTIVE` aux bornes (seuil atteint, préavis nul ou absent, veille et jour de l'échéance, changement de mois et d'année), les deux échéances ensemble, minuit à Dakar, fuseau métier qui n'est pas UTC ; saisie d'un plan (bornes, caractères de contrôle, au moins une échéance, aucune valeur par défaut), modification partielle, effacement par `null`, désactivation ; curseur et ordre de la liste ; sans base |
| `fleet.MaintenancePlanSchemaIntegrationTests` | migration V7 par `fidju_migration`, droits de `fidju_app`, types (`bigint`, `date`, `timestamptz`), aucune valeur par défaut, contraintes en SQL (au moins une échéance, bornes, nature non vide, véhicule existant, véhicule avec plans non supprimable) |
| `fleet.MaintenancePlanApiIntegrationTests` | les quatre routes des plans d'entretien sur la vraie base, horloge réglable : 401 sans jeton, chaque route essayée avec les sept rôles (403 hors `FLEET_MANAGER` et `ADMIN`), refus au filtre même avec un corps illisible ; création par kilométrage, par date, ou les deux ; sans échéance (`400`), véhicule inconnu (`404`), véhicule `RETIRED` (`409 VEHICLE_NOT_AVAILABLE`), validations avec le champ ; identifiants imposés ignorés ; état d'après le kilométrage du véhicule et d'après le jour à Dakar (23 h 59 min 59,999 s puis minuit) ; modification partielle, effacement, dernière échéance non effaçable, désactivation (`INACTIVE`) et réactivation ; tri, pagination et filtres ; journal avec le `sub` et les noms des champs |
| `pricing.FareRulesTests`, `pricing.FareCursorTests`, `pricing.FareEntityTests` | prix entier d'au moins 1 (décimal, texte, booléen, trop grand refusés), taille de page, curseur (aller-retour, illisible, d'une autre liste, trop long, identifiant non canonique), date d'effet suivante strictement croissante, clôture, montants en `long`, version sans administrateur refusée, `effective_until` seule colonne modifiable de l'entité ; sans base |
| `pricing.PricingSchemaIntegrationTests` | migration V3 appliquée par `fidju_migration`, droits de `fidju_app` sur `fares` (`SELECT`, `INSERT`, `UPDATE` de `effective_until` seulement ; ni `DELETE` ni `TRUNCATE` ; schéma non), droits réduits de nouveau après un déploiement (`roles-coeur.sh` rejoué puis Flyway), fonction du déclencheur dans `fidju` avec `search_path` figé ; sous `fidju_app` : verrou et clôture de la version en vigueur possibles, suppression et réécriture du prix, de la date ou de l'auteur refusées par les droits, réouverture et nouvelle clôture d'une version close refusées par le déclencheur ; sous `fidju_migration` (propriétaire) : suppression, vidage et réécriture refusés par le déclencheur ; tarif initial de 500 XOF par `SYSTEM`, colonnes `bigint` et `timestamptz` sans type flottant, contraintes en SQL : un seul tarif en vigueur, prix d'au moins 1, devise `XOF`, fin de validité après la date d'effet, auteur (dont `ADMIN` sans compte refusé), absence de valeur d'identifiant par défaut. La remise à zéro entre deux tests (`resetToInitialFare`) passe par `fidju_migration`, dans une seule transaction qui désactive le déclencheur, remet le tarif initial seul en vigueur et le réactive (`ALTER TABLE` est transactionnel : aucune autre session ne voit la table sans déclencheur) |
| `pricing.FareServiceIntegrationTests` | API publique `currentFare()`, chaîne des versions sans trou ni chevauchement, six modifications concurrentes : toutes passées, une seule version en vigueur ; auteur non identifié (aucun jeton, `sub` qui n'est pas un UUID) refusé sans écriture |
| `pricing.PricingApiIntegrationTests` | les trois routes du tarif (l'estimation est éprouvée par `EstimateApiIntegrationTests`) : 401 sans jeton, chaque route essayée avec les sept rôles (403 `FORBIDDEN` hors `x-roles`), refus au filtre des rôles autres qu'`ADMIN` sur `/api/v1/admin/pricing/**` même avec un corps illisible, y compris `/api/v1/admin/pricing` sans suffixe, `/api/v1/admin/pricing/fare/` avec barre finale, `HEAD` et `OPTIONS` (R87) ; tarif initial de 500 en entier JSON ; modification par `ADMIN` (nouvelle version en vigueur, ancienne close à sa date d'effet, historique ordonné, auteur), même prix sans nouvelle version, renvoi sans doublon ; `ADMIN` dont le `sub` n'est pas un UUID refusé en 403 sans nouvelle version, `sub` absent de la réponse et des journaux (C79) ; validations (`priceXof`, `limit`, `cursor`, `Idempotency-Key`) ; journal avec le `sub` et les montants seulement |
| `pricing.EstimateRulesTests`, `pricing.PricingPropertiesTests` | points (présence, bornes, `NaN`), rôle de l'auteur et ordre entre plusieurs rôles, numéro du client (format, conservé pour l'opérateur seulement), code promotionnel (1 à 30 caractères comptés en caractères, refusé au chauffeur, numéro obligatoire pour l'opérateur), empreinte d'idempotence, expiration à la milliseconde ; contrôle d'une estimation : valide, inconnue, d'un autre compte, expirée à la borne, tarif modifié, numéro différent ou absent, estimation sans numéro ; messages sans valeur reçue ; durée de validité sans valeur par défaut, vide = absente, nulle ou négative refusée ; sans base |
| `pricing.EstimateApiIntegrationTests` | `createPriceEstimate` sur la vraie base avec PostGIS : 401 sans jeton, sept rôles essayés (201 pour `PASSENGER`, `OPERATOR`, `DRIVER`, 403 sinon, au filtre même sans clé ou avec un corps illisible), `sub` non UUID refusé sans trace ; estimation par chaque rôle (champs du schéma `PriceEstimate`, montants en entiers JSON, ligne écrite : tarif, auteur, rôle, points en SRID 4326, validité de 10 minutes) ; tarif modifié suivi ; numéro conservé pour l'opérateur seulement ; départ, arrivée ou les deux hors zone, aucune zone de service (zone interdite seule) : `422 OUTSIDE_SERVICE_AREA` sans écriture ; `PROMO_CODE_INVALID` ; code sans numéro pour l'opérateur et code du chauffeur : `400` ; validations avec le champ ; idempotence : clé absente ou invalide, rejeu identique avec `Idempotent-Replayed` sans doublon, autre corps (`IDEMPOTENCY_KEY_REUSED`), refus métier mémorisé et rejoué, clé propre à chaque appelant, rejeu pendant le traitement ; ni point, ni numéro, ni code dans les journaux |
| `pricing.PriceEstimatesIntegrationTests` | API publique `PriceEstimates.check` : valide (prix, réduction, montant dû, points), inconnue, d'un autre compte, expirée, tarif modifié (et prix inchangé sans effet), numéro de l'opérateur, estimation sans numéro, aucune écriture ; une modification du tarif attend la fin de la transaction qui contrôle une estimation ; migration V8 par `fidju_migration`, types (`bigint`, `geography`, `timestamptz`), aucune valeur par défaut, droits de `fidju_app` (ni `UPDATE` ni `TRUNCATE`), contraintes en SQL (numéro hors opérateur ou mal formé, rôle, validité, montants, tarif inconnu) |
| `tracking.ZoneGeometryTests`, `tracking.ZoneRulesAndCursorTests`, `shared.GeoPointTests` | polygone : forme du schéma (`400` avec le champ : objet, `Polygon`, anneaux d'au moins 4 positions, positions de deux nombres) contrôlée sur tous les anneaux avant la géométrie (`422` : coordonnées hors bornes, inversion lat/lng, anneau non fermé), trou accepté, membres inconnus retirés, messages sans coordonnée ; nom (espaces, 100 caractères, caractères de contrôle), type, taille de page, curseur (aller-retour, longueur fixe, ancien format avec le nom, curseur forgé, d'une autre liste, identifiant non canonique, trop long) ; bornes et masquage de `GeoPoint` ; sans base. Polygones de test fictifs (carrés arbitraires autour du point 0, 0) |
| `tracking.ZoneApiIntegrationTests` | les quatre routes des zones sur la vraie base avec PostGIS : 401 sans jeton, chaque route essayée avec les sept rôles (403 `FORBIDDEN` hors `x-roles`, zone inchangée) ; refus au filtre des rôles sans droit d'écriture (corps illisible, identifiant non UUID, `DELETE`, `HEAD` et `OPTIONS`, R87) et de `TABLET` en lecture ; `HEAD` et `OPTIONS` acceptés pour `FLEET_MANAGER` et `ADMIN` ; écriture par un `sub` qui n'est pas un UUID refusée en 403 sans écriture ni trace du `sub` (C79) ; création (`SERVICE`, `FORBIDDEN` avec trou), polygone stocké en `POLYGON` SRID 4326 ; validations `400` avec le champ, `422 ZONE_GEOMETRY_INVALID` (anneau non fermé, hors bornes, nœud papillon, anneau dégénéré, trou hors de l'enveloppe) ; `404` ; tri par nom, filtre par type, pagination ; curseur d'au plus 512 caractères et page suivante servie après une zone de 100 « 🚕 », curseur d'une zone inconnue ou supprimée et de l'ancien format refusés ; modification du nom et du polygone, type inchangé même s'il est envoyé, zone inchangée après une modification refusée ; journal avec le `sub`, sans nom ni coordonnée |
| `tracking.ServiceZonesIntegrationTests` | écriture sans jeton ou avec un `sub` qui n'est pas un UUID refusée par le service, sans écriture ; `isInServiceArea` : sans zone `SERVICE`, tout point hors zone (avertissement journalisé) ; point dedans, dehors, sur le bord, dans un trou ; zone `FORBIDDEN` sans effet ; plusieurs zones `SERVICE` réunies ; polygone modifié pris en compte aussitôt ; point jamais journalisé. Contraintes V6 en SQL sous `fidju_app` : polygone invalide, type inconnu, nom vide, géométrie autre qu'un polygone refusés ; aucune zone insérée par la migration |
| `tracking.PositionRulesTests`, `tracking.TrackingPropertiesTests`, `driver.ShiftQueriesTests` | taille de lot (égale acceptée, au-delà refusée), contrôle d'un point et ordre des motifs (`INVALID_POINT`, `SOURCE_NOT_ALLOWED`, `TIMESTAMP_IN_FUTURE`, `OUTSIDE_SHIFT_PERIOD`), bornes du schéma, bornes de la période comprises, service ouvert sans fin ; forme du lot (`shiftId`, `points`), rang des points, troncature à la milliseconde ; empreinte d'idempotence sensible à chaque champ ; aucune coordonnée dans les `toString()` ; `fidju.tracking.max-batch-size` sans valeur par défaut, vide = non configurée, inférieure à 1 ou non entière refusée ; période d'un service ouvert et fermé ; sans base |
| `tracking.PositionSchemaIntegrationTests` | migration V9 par `fidju_migration`, `vehicle_positions` hypertable sur `recorded_at`, types (`geography(Point,4326)`, `timestamptz`, `uuid`), aucune valeur par défaut ; droits de `fidju_app` (`SELECT`, `INSERT`, `DELETE` ; ni `UPDATE` ni `TRUNCATE`), réduits de nouveau après un déploiement, sur l'hypertable et sur chacun de ses morceaux (UPDATE direct sur un morceau refusé) ; en SQL : clé naturelle unique, source, catégorie et service, bornes, véhicule et service connus ; une réponse mémorisée par appelant et par clé |
| `tracking.PositionApiIntegrationTests` | `submitPositions` sur la vraie base avec TimescaleDB et PostGIS, journaux en `DEBUG` : 401 sans jeton, les sept rôles essayés (seul `DRIVER` passe, `TABLET` refusé en 403 même avec un corps illisible), `sub` non UUID refusé sans trace ; enregistrement en service (véhicule, source, service, point SRID 4326, vitesse, cap, précision, heure tronquée) ; doublons comptés sans erreur (autre lot, même lot, microsecondes) ; service fermé : bornes acceptées, avant et après rejetés ; point futur, `GPS_DEVICE`, hors bornes, incomplet ou `null` rejetés un à un ; service inconnu ou d'un autre chauffeur (404) ; forme du lot et champs mal typés (400 avec le champ, valeur non recopiée) ; lot trop grand (422 mémorisé et rejoué) ; idempotence : clé absente ou invalide, rejeu sans retraitement, même clé et autre corps, clé propre à chaque appelant, rejeu pendant le traitement ; aucune coordonnée dans les journaux ni les réponses ; aucun événement du domaine publié |
| `tracking.PositionWithoutBatchSizeIntegrationTests` | sans `fidju.tracking.max-batch-size` : le cœur démarre, l'envoi échoue en erreur serveur sans écrire ni mémoriser |
| `shared.PhoneNumberTests`, `notification.SmsGatewayTests` | format du numéro et masquage, langues du contrat ; `LoginCode` ne montre jamais le code ; le faux fournisseur ne journalise que le numéro masqué ; sans base |
| `account.OtpCodesTests`, `account.OtpPropertiesTests`, `account.OtpRequestEntityTests` | génération (longueur, chiffres, zéros de tête), sel, empreinte et comparaison, arrondi du temps avant réessai ; paramètres par défaut = ADR 0031, bornes contrôlées ; `consumed_at` et `superseded_at` seules colonnes modifiables de l'entité ; sans base |
| `account.OtpSchemaIntegrationTests` | migration V4 : un seul code actif par numéro, formats et longueurs, fin de demande unique, état unique par numéro, identifiants sans valeur par défaut ; droits de `fidju_app` sur `otp_requests` (`SELECT`, `INSERT`, `DELETE`, `UPDATE` de `consumed_at` et `superseded_at` seulement ; réécriture de toute autre colonne et `TRUNCATE` refusés), réduits de nouveau après un déploiement (`roles-coeur.sh` rejoué puis Flyway) ; droits complets sur `otp_phone_states` |
| `account.OtpServiceIntegrationTests` | service sur la vraie base, horloge réglable, faux fournisseur qui garde les codes : code jamais stocké en clair, succès et rejeu, code faux compté, blocage au 5e essai et `OTP_LOCKED` avec le bon code, demande refusée pendant le blocage sans SMS, fin du blocage et compteur remis à zéro, nouvelle demande sans remise à zéro, demande remplacée ou d'un autre numéro, expiration, 4e demande dans l'heure, vérifications et demandes concurrentes, saisies invalides, messages d'erreur sans code ni numéro |
| `account.OtpConfiguredParametersIntegrationTests` | code de 8 chiffres et délai avant renvoi paramétrés ; journaux en `DEBUG` (SQL d'Hibernate compris) capturés sur tout le parcours : ni code, ni numéro complet |
| `account.OtpSmsFailureIntegrationTests` | échec de la passerelle SMS (C81), exception non contrôlée puis contrôlée non déclarée : l'exception remonte, aucune nouvelle ligne, demande précédente ni remplacée ni modifiée et toujours vérifiable avec son code, ligne de `otp_phone_states` identique (essais, blocage, date de mise à jour), y compris quand la demande levait un blocage échu ; aucune ligne « code émis » ; premier envoi d'un numéro en échec : aucune ligne, nouvelle demande possible aussitôt ; journaux en `DEBUG` sans code (ni le non envoyé, ni le précédent) ni numéro complet |
| `driver.ShiftRulesTests`, `driver.ShiftCursorAndEntityTests` | kilométrage obligatoire et positif, véhicule `ACTIVE` seul disponible, dernier kilométrage connu (flotte ou dernier service), début et fin égaux admis et inférieurs refusés, taille de page, troncature à la milliseconde, statuts HTTP des codes ; curseur (aller-retour, illisible, d'une autre liste, trop long, identifiant non canonique) ; fermeture (une seule fois, jamais sous le début, fin jamais avant le début) ; clé du verrou et empreinte ; sans base |
| `driver.DriverSchemaIntegrationTests` | migration V5 par `fidju_migration`, droits de `fidju_app`, types (`uuid`, `timestamptz`, `bigint`), identifiant sans valeur par défaut ; en SQL : un seul service ouvert par chauffeur et par véhicule, plusieurs services fermés possibles, statut, kilométrages, cohérence de la fermeture, fin avant le début refusée, véhicule connu ; une réponse mémorisée par appelant et par clé, statut et empreinte contrôlés |
| `driver.ShiftApiIntegrationTests` | les quatre routes sur la vraie base, avec des jetons signés localement : 401 sans jeton, chaque route essayée avec les sept rôles (403 hors `x-roles`), `sub` non UUID refusé ; ouverture (champs du schéma `Shift`, heure de l'appareil conservée, événement `ShiftOpened` publié une fois), service ouvert retrouvé (200) ou absent (204) ; `SHIFT_ALREADY_OPEN`, `VEHICLE_IN_SHIFT`, `VEHICLE_NOT_AVAILABLE` (`MAINTENANCE`, `RETIRED`), `404` véhicule inconnu, `ODOMETER_INVALID` sous le kilométrage du véhicule et sous la fin du dernier service ; fermeture (récapitulatif à zéro, `cashHandoverId` nul), service d'un autre chauffeur ou inconnu (404), déjà fermé (`NO_OPEN_SHIFT`), fin sous le début (`ODOMETER_INVALID`) ; passage en `MAINTENANCE` refusé pendant le service et accepté après (SPI `VehicleShiftGuard`) ; idempotence : clé absente ou invalide, rejeu identique avec `Idempotent-Replayed` sans doublon ni second événement, erreur métier mémorisée et rejouée, même clé avec un autre corps ou une autre opération (`IDEMPOTENCY_KEY_REUSED`), clé propre à chaque appelant, rejeu pendant le traitement (`IDEMPOTENCY_REQUEST_IN_PROGRESS`), deux ouvertures concurrentes du même chauffeur (une seule passe) ; liste triée, filtrée et paginée, paramètres invalides ; validations avec le champ en cause |
| `driver.PlannedShiftRulesTests` | champs obligatoires, fin strictement après le début, note de 500 caractères comptés en points de code, véhicule `RETIRED` seul refusé (`MAINTENANCE` admis), créneau modifiable seulement `PLANNED`, statut `MISSED` calculé à la fin atteinte, messages des chevauchements, rôle de l'auteur d'après le jeton, curseur (aller-retour, illisible, d'une autre liste, trop long, non canonique), clés des verrous, entité (création, report, annulation, invariants) ; sans base |
| `driver.PlannedShiftSchemaIntegrationTests` | migration V12 par `fidju_migration`, types (`uuid`, `timestamptz`, `jsonb`), aucune valeur par défaut, droits de `fidju_app` ; journal en ajout seul (`UPDATE` et `TRUNCATE` refusés), réduit de nouveau après un déploiement ; en SQL : fin après le début, statuts enregistrés, service rattaché si et seulement si `STARTED`, véhicule connu, rôle de l'auteur, état avant absent pour une création seulement, action connue, créneau du journal connu |
| `driver.PlannedShiftApiIntegrationTests` | les six routes sur la vraie base, horloge réglable, jetons signés localement : 401 sans jeton, chaque route essayée avec les sept rôles (403 hors `x-roles`, rien d'écrit), `sub` non UUID refusé sans écriture ; création (champs du schéma `PlannedShift`, troncature à la milliseconde, auteur et rôle, ligne en base) par le gestionnaire et par l'administrateur ; validations avec le champ en cause ; véhicule inconnu (404), `RETIRED` (409), `MAINTENANCE` admis ; chevauchement du chauffeur et du véhicule refusé avec un message (recouvrement partiel, inclus, englobant), créneaux consécutifs et chevauchement d'un créneau annulé admis ; créations concurrentes du même chauffeur (verrou tenu par une autre session, une seule passe) et du même véhicule ; modification (tous les champs, champs présents seulement, note effacée, aucune écriture sans changement, déplacement dans sa propre période, chevauchement refusé, créneau ou véhicule inconnu, véhicule `RETIRED`, créneau annulé ou commencé non modifiable, créneau passé `MISSED` modifiable) ; annulation (statut, deuxième annulation, créneau inconnu, créneau commencé) ; journal : qui, quand, avant, après pour chaque action ; journal applicatif sans la note ; idempotence (rejeu de la création, du refus, de la modification et de l'annulation, clé réutilisée, clé non UUID) ; liste triée, paginée, filtrée par chauffeur, véhicule, statut (`PLANNED`, `MISSED`, `CANCELLED`, `STARTED`) et période ; paramètres invalides ; planning du chauffeur (ses créneaux seulement, créneau en cours compris, sans les annulés, période, pagination) |
| `HealthEndpointTests` | la route de santé et les deux sondes répondent `UP` sur un vrai port HTTP ; `/actuator/env` n'est pas exposé (401 sans jeton) |
| `account.security.ApiSecurityTests` | émetteur fixé par une propriété de test à une adresse `https://` fictive, jamais contactée ; jetons signés localement par une clé RSA de test, contrôles réels du cœur : 401 `UNAUTHENTICATED` (jeton absent, mal formé, expiré, sans `exp`, mal signé, autre émetteur, autre audience, jeton d'identité, `azp` absent ou inconnu, `fidju-dev-cli` hors `dev`) ; 200 avec le bon rôle et le bon client ; 403 `FORBIDDEN` (mauvais rôle, `ADMIN` par `fidju-driver-app`, rôles hors contrat seulement) ; santé publique ; autres routes fermées ; aucune session ; jeton absent des réponses et des journaux |
| `account.security.DevProfileSecurityTests` | profil `dev` : jeton du royaume local en `http://` accepté, `fidju-dev-cli` accepté, rôles hors contrat toujours ignorés, portée des autres clients inchangée ; `fidju-dev-cli` avec `TABLET` seul refusé en 403 sur l'administration du tarif (R87) |
| `account.security.DefaultProfileWithoutIssuerTests` | profil par défaut sans émetteur : aucun émetteur par défaut, le cœur démarre, les sondes répondent, tout jeton est refusé (401) |
| `account.security.IssuerConfigurationTests` | hors du profil `dev`, émetteur vide ou en `https://` admis, toute autre valeur refusée ; profil par défaut avec un émetteur `http://` : le démarrage échoue ; émetteur `https://` et clés à une adresse interne `http://` : le cœur démarre |
| `account.security.RecetteProfileSecurityTests` | profil `recette` sans émetteur : le cœur démarre, les sondes répondent, tout jeton est refusé ; `fidju-dev-cli` inconnu |
| `account.security.ClientRolePolicyTests`, `KeycloakRoleConverterTests` | table client → rôles, motif des tablettes, filtrage des rôles |
| `ApiRoutesDeclareRolesTests` | toute méthode de contrôleur sous `/api/` porte `@PreAuthorize` (méthode ou classe), hors liste blanche des routes publiques (vide) ; la règle elle-même est éprouvée sur des classes de test non enregistrées |
| `ModularityTests` | `ApplicationModules.of(FidjuApplication.class).verify()` passe ; les dix modules du domaine et le paquet partagé sont détectés |

## Modules (`sn.fidju`)

Chaque module est un sous-paquet direct de `sn.fidju`, annoté `@ApplicationModule` dans son `package-info.java`.

| Module | Rôle |
| --- | --- |
| `shared` | Paquet technique partagé, module ouvert : `IdGenerator` (UUID v7), horloge `Clock` en UTC, fuseau métier `BusinessZone` (propriété `fidju.business-zone`, `Africa/Dakar` dans `application.yml` ; date du jour par `today(clock)`, ADR 0015 point 5), `PhoneNumber`, `Language`, `GeoPoint`. Aucune règle métier |
| `account` | Comptes, connexion par SMS, rôles |
| `pricing` | Tarif unique de la course et son historique, estimation du prix (`PriceEstimates`) ; plus tard codes promotionnels ; dépend de `shared` et de `tracking` (API publique `ServiceZones`) |
| `ride` | Courses, cycle de statuts, journal des événements de course ; pour l'instant course hélée, course saisie par l'opérateur, consultation et liste ; dépend de `account`, `driver`, `fleet`, `pricing` et `tracking` (API publique) et de `shared` |
| `dispatch` | Recherche et proposition aux chauffeurs, bascule opérateur |
| `tracking` | Zones de service et interdites (`ServiceZones`) ; positions GPS en service (réception, stockage) ; plus tard positions hors service, dernière position, purge, alertes de géofence, tablette silencieuse ; dépend de `driver` (API publique `ShiftQueries`) et de `shared` |
| `payment` | Espèces, Wave, Orange Money, webhooks |
| `driver` | Services, pointage, planning des services, remises de caisse ; dépend de `fleet` (API publique) et de `shared` |
| `fleet` | Véhicules, tablettes, plans d'entretien ; ne dépend que de `shared` |
| `safety` | Bouton d'alerte, notation, signalements |
| `notification` | Push FCM, SMS, gabarits FR et WO ; ne dépend que de `shared` |

## Ce qui viendra avec les premières stories du lot 1

Ces dépendances, prévues au dossier de conception, arrivent avec la première story qui en a besoin :

- WebSocket STOMP sous `/ws` ;
- `backend/.env.example` pour les variables d'environnement (vérification des jetons, base, puis intégrations).

## Intégration continue

Le workflow `.github/workflows/backend.yml` tourne sur chaque pull request qui touche `backend/**` ou ce workflow, et sur `main` : JDK 21 Temurin, cache des dépendances Maven, puis `./mvnw verify`. Les rapports de tests sont conservés 14 jours comme artefact du job.

Règles du module : voir `CLAUDE.md` à la racine et `.claude/agents/backend.md`.
