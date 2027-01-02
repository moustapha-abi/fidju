# Infrastructure FIDJU

Environnement de développement (docker compose), CI GitHub Actions, déploiement vers les instances OVHcloud (Europe), sauvegardes et supervision.

Règles : voir `CLAUDE.md` à la racine et `.claude/agents/devops.md`. Aucun secret dans ce dossier : uniquement des fichiers `.env.example`.

Ce dossier contient pour l'instant l'environnement de développement (story L0-03) et le script de préparation du serveur de recette (action L0-H6, voir [Serveur de recette](#serveur-de-recette)). Le back-end s'y ajoutera avec son squelette (story L0-04) ; le déploiement de la recette est livré (voir [Recette](#recette)), les sauvegardes PostgreSQL par pgBackRest sont en cours (L1-OPS-01, voir [Sauvegardes PostgreSQL](#sauvegardes-postgresql-pgbackrest)) et, pour la supervision, seule la collecte des mesures du cœur par Prometheus est posée en recette (`infra/recette/README.md`, « Collecte des mesures ») ; les alertes, Grafana et Loki viendront avec leurs décisions.

> **Configuration de développement, à ne pas reprendre en recette ni en production.** Le `docker-compose.yml`, le royaume `keycloak/realm-fidju.json` et `.env.example` sont réglés pour un poste de développeur : Keycloak en mode `start-dev` sans TLS, valeurs publiques chargées d'office, comptes et clients de test (dont `fidju-dev-cli`), rôles non restreints par client, double facteur facultatif, journaux Keycloak désactivés. Ce qui doit changer avant la recette est listé dans le tableau « Risque de reprise en recette ou en production » de la revue de conformité, `docs/conformite/revue-pr-48-environnement-dev.md`. La recette aura son propre royaume, dans un fichier distinct.

## Recette

La pile de recette et sa mise en ligne automatique sur https://recette.fidju.sn sont dans `infra/recette/` (issue #74). Documentation : `infra/recette/README.md`. Gestes du product owner : `docs/backlog/actions/recette-deploiement.md` (mise en ligne) et `docs/backlog/actions/recette-compte-backoffice.md` (compte du back-office, double facteur).

| Élément | Fichier |
| --- | --- |
| Pile : frontal Caddy (HTTPS automatique), back-office, cœur, Keycloak sous `/auth`, PostgreSQL, OSRM | `infra/recette/compose.yaml`, variables dans `infra/recette/.env.example` (aucune valeur) |
| Royaume Keycloak de recette, distinct de celui du développement, et son contrôle en CI | `infra/recette/keycloak/realm-fidju-recette.json`, `infra/scripts/controler-royaume-recette.sh` |
| Images du cœur et du back-office | `infra/recette/images/` |
| Mise en ligne : construction, publication sur GHCR, déploiement par SSH, contrôle | `.github/workflows/recette.yml`, `infra/recette/deployer.sh`, `infra/recette/verifier.sh` |
| Compte `deploy`, dossier de la pile, secrets générés sur le serveur | `infra/scripts/preparer-deploiement.sh` |
| Épinglage des images par empreinte | `infra/scripts/epingler-images.sh` |
| SMS réels de la recette : identifiants LAfricaMobile, liste fermée et plafond saisis par le titulaire sur le serveur (faux fournisseur tant qu'ils manquent) | `infra/recette/coeur/saisir-sms.sh`, `infra/recette/coeur/demarrer.sh`, fiche `docs/backlog/actions/recette-sms-lafricamobile.md`, essais `infra/scripts/tester-coeur-sms-demarrer.sh` et `infra/scripts/tester-saisir-sms.sh` |

Rien de la pile de développement ne s'y reprend tel quel : mode de production de Keycloak, variables obligatoires sans valeur par défaut, mots de passe en secrets Docker, images épinglées par empreinte, seuls les ports 80 et 443 ouverts. La CI (`.github/workflows/infra.yml`, job « Pile de recette ») construit les deux images et démarre la pile, sans OSRM, à chaque pull request qui touche `infra/`.

## Site public

Le site public https://fidju.sn (story L0-08, ADR 0029) est publié par GitHub Pages depuis `site/`, sans serveur à nous : `.github/workflows/site.yml`. Gestes du product owner (activation de Pages, domaine, DNS, HTTPS) : `docs/backlog/actions/L0-08-domaine-github-pages.md`.

| Élément | Fichier |
| --- | --- |
| Contrôles avant publication : fichiers attendus, liens, CSP exacte, aucune ressource tierce ni redirection, `noindex` lié à la version de travail ; refus de publier une version de travail, crochets du texte compris (`--publication`) | `infra/site/verifier_site.py` |
| Tests de ces contrôles : `python3 -I -m unittest discover -s infra/site -p 'test_*.py'` | `infra/site/test_verifier_site.py` |
| Contrôle en ligne : HTTPS, `/confidentialite` (et pas la version de travail), redirections HTTP et `www`, page 404, aucun cookie | `infra/site/verifier-en-ligne.sh` |

Toute pull request qui modifie `site/confidentialite.html` porte le label `validation-humaine` ; le workflow échoue sinon.

Aperçu local, à la racine du dépôt : `python3 -m http.server --directory site 8000`, puis http://localhost:8000. Ce serveur ne sert ni `/confidentialite` sans `.html` ni la page 404, que GitHub Pages fournit.

## Démarrer l'environnement de développement

Prérequis : Docker Engine 24 ou plus récent, Docker Compose 2.24 ou plus récent (`docker compose version`), environ 4 Go de mémoire libre et 3 Go de disque pour la préparation des données OSRM.

```sh
cd infra
docker compose up
```

Depuis la racine du dépôt, la commande équivalente est `docker compose -f infra/docker-compose.yml up`. Ajouter `-d` pour lancer la pile en arrière-plan.

Aucune configuration préalable : les valeurs de développement sont lues dans `infra/.env.example`. Pour en changer une sur votre poste, recopiez la ligne dans `infra/.env` (ignoré par git) : `.env` est lu après `.env.example` et l'emporte.

**Premier démarrage** : le service `osrm-download` télécharge l'extrait OpenStreetMap Sénégal et Gambie chez Geofabrik (de quelques dizaines à une centaine de Mo), puis `osrm-prepare` calcule les données de routage (quelques minutes). Les deux résultats restent dans le volume `osrm-data` : les démarrages suivants ne refont ce travail que si l'extrait ou le profil a changé. Les services `osrm-download` et `osrm-prepare` s'arrêtent ensuite avec le code 0 : c'est normal.

Pour vérifier que tout répond :

```sh
infra/scripts/check-stack.sh
```

Le script attend que chaque service soit en bonne santé, puis contrôle PostgreSQL, Keycloak et OSRM (voir [Vérification](#vérification)). Il demande `curl`, `jq` et `base64` sur le poste.

## Services

Les ports sont publiés sur `127.0.0.1` seulement. Ils se changent par `FIDJU_POSTGRES_PORT`, `FIDJU_KEYCLOAK_PORT` et `FIDJU_OSRM_PORT` dans `infra/.env`.

| Service | Image (version exacte) | Adresse sur le poste | Adresse entre conteneurs |
| --- | --- | --- | --- |
| `postgres` | `timescale/timescaledb-ha:pg17.11-ts2.30.2` : PostgreSQL 17.11, TimescaleDB 2.30.2, PostGIS 3 | `localhost:5432` | `postgres:5432` |
| `postgres-roles` | même image | service ponctuel : rôles du cœur (voir [PostgreSQL](#postgresql)) | |
| `postgres-depot` | même image | service ponctuel : droits du volume du dépôt de sauvegarde (voir [Sauvegardes PostgreSQL](#sauvegardes-postgresql-pgbackrest)) | |
| `postgres-restauration`, `postgres-reprise` | même image | conteneurs jetables, hors démarrage normal (profils `restauration` et `reprise`) | |
| `keycloak` | `quay.io/keycloak/keycloak:26.7.5` | http://localhost:8180 (console : `/admin`) | `http://keycloak:8080` |
| `osrm-download` | `curlimages/curl:8.22.0` | service ponctuel | |
| `osrm-prepare` | `ghcr.io/project-osrm/osrm-backend:v6.0.0` | service ponctuel | |
| `osrm` | `ghcr.io/project-osrm/osrm-backend:v6.0.0` | http://localhost:5000 | `http://osrm:5000` |

### Sauvegardes PostgreSQL (pgBackRest)

L1-OPS-01, partie 1 (issue #469). La base de développement archive ses WAL en continu vers un dépôt pgBackRest chiffré (`aes-256-cbc`), sur le volume `pgbackrest-repo`. pgBackRest vient de l'image PostgreSQL, dont la version exacte est épinglée ci-dessus : `infra/recette/postgres/sauvegarde.sh version` affiche celle de pgBackRest. Réglages : variables `FIDJU_BACKUP_*` de `infra/recette/postgres/pgbackrest.env.example` (valeurs de développement publiques, dont la durée de conservation obligatoire) ; aucun fichier `pgbackrest.conf`.

```sh
infra/recette/postgres/sauvegarde.sh initialiser   # stanza (déjà créée sur un volume neuf) et contrôle de l'archivage
infra/recette/postgres/sauvegarde.sh complete      # puis differentielle ou incrementale
infra/scripts/tester-restauration-pgbackrest.sh    # test de bout en bout : sauvegardes, instant visé, restauration jetable
```

Le test tourne en CI sur chaque pull request qui touche `infra/` (job « Sauvegarde et restauration pgBackRest »). Principe, restauration à un instant donné, test mensuel et gestes humains : `infra/runbooks/sauvegarde-restauration.md`. Pour la recette : `infra/recette/compose.sauvegarde.yaml`, préparé et non activé.

### PostgreSQL

| Base | Rôle | Mot de passe de développement (variable) | Usage |
| --- | --- | --- | --- |
| `fidju` | `fidju_migration` | `dev-fidju-migration` (`FIDJU_DB_MIGRATION_PASSWORD`) | Migrations Flyway seulement : propriétaire du schéma `fidju`, seul à y créer, modifier ou supprimer des objets |
| `fidju` | `fidju_app` | `dev-fidju-app` (`FIDJU_DB_APP_PASSWORD`) | Exécution du cœur : `SELECT`, `INSERT`, `UPDATE`, `DELETE` sur les tables du schéma `fidju`, séquences ; ni création, ni modification, ni suppression d'objet |
| `keycloak` | `keycloak` | `KC_DB_PASSWORD` | Données de Keycloak, séparées des données métier |
| toutes | `postgres` | `POSTGRES_PASSWORD` | Superutilisateur, administration seulement |

Rôles séparés pour les migrations et pour l'exécution : remarque R16 de la revue de conformité (issue #53), mêmes rôles et même schéma qu'en recette. Les deux mots de passe de développement sont publics ; leurs valeurs par défaut sont dans `docker-compose.yml` (service `postgres-roles`), à changer dans `infra/.env` si besoin.

Réglages du cœur en profil `dev`, depuis le poste :

| Propriété Spring | Valeur |
| --- | --- |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/fidju` (`jdbc:postgresql://postgres:5432/fidju` depuis un conteneur) |
| `spring.datasource.username` / `password` | `fidju_app` / `dev-fidju-app` |
| `spring.flyway.user` / `password` | `fidju_migration` / `dev-fidju-migration` (Flyway reprend l'adresse de `spring.datasource.url`) |
| `spring.flyway.schemas`, `spring.flyway.default-schema` | `fidju` (recommandé) |

Les deux rôles cherchent dans `fidju`, puis `public` (`search_path` réglé par rôle) : les tables du cœur vont dans `fidju`, et les types et fonctions de PostGIS et TimescaleDB, installés dans `public`, se trouvent sans préfixe. Personne ne crée d'objet dans `public`.

Les extensions `postgis` et `timescaledb` sont créées dans `fidju` par le script `postgres/initdb/100-fidju.sh`, au premier démarrage sur un volume vide : elles exigent un superutilisateur, que les rôles du cœur ne sont pas. Le schéma (tables, hypertables, index) reste l'affaire des migrations Flyway du cœur ; un `CREATE EXTENSION IF NOT EXISTS` dans une migration est sans effet ici.

Les rôles, le schéma `fidju` et les droits sont posés par le service ponctuel `postgres-roles`, à chaque `docker compose up`, une fois PostgreSQL en bonne santé. Il lance `recette/postgres/roles-coeur.sh`, le même script qu'en recette, idempotent : rôles créés s'ils manquent, mots de passe remis à jour, droits réappliqués. Les tables que Flyway créera sont ouvertes d'office à `fidju_app` (`ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration`). Un volume créé avant ces rôles est donc mis à niveau au démarrage suivant ; l'ancien rôle `fidju` y reste, inutilisé (`docker compose down -v` repart d'une base neuve).

**Journal du serveur (L1-RID-05).** Le serveur démarre avec `-c log_error_verbosity=terse` (commande du service `postgres`, `docker-compose.yml`, comme en recette), pour le cœur, Flyway et Keycloak : une violation de contrainte de vérification n'écrit plus au journal la ligne `DETAIL: Failing row contains (…)`, qui recopie toutes les valeurs de la ligne refusée (numéro, nom, coordonnées du client). Raison : `docs/conception/anonymisation-courses.md` §2.4. Limite : une valeur écrite en littéral dans l'instruction (protocole simple) reste dans la ligne `STATEMENT` ; le cœur (JDBC) lie ses valeurs en paramètres. Conservation : le journal est celui du conteneur (`docker compose logs postgres`), gardé par le pilote `json-file` du démon Docker de votre poste, sans durée garantie ; `docker compose down` le supprime avec le conteneur. Aucune donnée réelle n'entre en développement. Vérifier : `infra/scripts/verifier-journal-postgres.sh` (aussi lancé par `infra/scripts/check-stack.sh`), qui provoque une violation avec une valeur témoin sur une base jetable et contrôle qu'elle n'est pas au journal. Pour la recette et l'écart sur la durée de 30 jours : `infra/recette/README.md`, « PostgreSQL ».

### Keycloak

Le royaume `fidju` est importé au démarrage depuis `keycloak/realm-fidju.json`. Les secrets et mots de passe du fichier sont des renvois `${…}` aux variables de `.env.example` : le fichier du royaume ne contient aucune valeur.

L'import n'a lieu que si le royaume n'existe pas encore dans la base `keycloak`. Après une modification de `realm-fidju.json`, réinitialiser Keycloak (voir [Réinitialiser](#réinitialiser)).

Pour le cœur :

- Émetteur des jetons : `http://localhost:8180/realms/fidju`, le même que l'appel vienne du poste ou d'un conteneur (`KC_HOSTNAME` fixe, canal interne dynamique).
- Clés de signature, depuis un conteneur : `http://keycloak:8080/realms/fidju/protocol/openid-connect/certs`.
- Rôles : rôles de royaume, dans `realm_access.roles` du jeton d'accès (`PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`, `TABLET`, comme `x-roles` du contrat d'API).
- Audience : les jetons des apps, des tablettes et du client de développement portent l'audience `fidju-backend`, que le cœur peut exiger.
- Keycloak met les noms d'utilisateur en minuscules et les compare sans tenir compte de la casse : le matricule `FDJ-0001` devient l'identifiant `fdj-0001`, et l'un comme l'autre permet de se connecter.
- Jetons de renouvellement : seul `fidju-passenger-app` obtient un jeton hors ligne (`offline_access`, ADR 0077 et 0086) ; ni chauffeur, ni back-office, ni tablette, ni aucun autre client n'en reçoit, et `default-roles-fidju` est vide (pas de rôle `account/*`, pas d'`offline_access`). Rotation active : chaque renouvellement délivre un nouveau jeton, la réutilisation d'un jeton déjà utilisé est refusée (jeton hors ligne compris). Les apps doivent toujours garder le dernier jeton reçu.
- Durées : session du passager 30 jours d'inactivité et 90 jours au plus, portée par la session hors ligne du client `fidju-passenger-app` (`refresh_expires_in` toujours renseigné) ; plafond du back-office inchangé (10 h, 30 min d'inactivité). Journal des connexions de Keycloak gardé 90 jours en base, sans ticket, jeton ni numéro. Le journal d'administration n'est pas réglé (question ouverte pour le product owner).

### Connexion du passager par ticket (L1-ACC-01, partie 2a, développement)

Le service `keycloak` tourne sur l'image construite depuis `keycloak/extension-ticket/` (`fidju-keycloak-ticket:26.7.5`, Keycloak 26.7.5 épinglé). `docker compose up` la construit au premier lancement (ajouter `--build` après une modification de l'extension). Le client `fidju-passenger-app` n'accepte que le flux dédié `fidju-ticket-passager` (une seule exécution obligatoire) : le cœur signe un ticket, Keycloak le vérifie et délivre les jetons. Aucun autre mode (navigateur, appareil, CIBA, mot de passe sans ticket, échange de jeton) n'y est ouvert ; personne ne les utilisait (l'app mobile ne fait que renouveler et se déconnecter).

**Clés : aucune dans le dépôt.** Sans clé publique, Keycloak démarre et aucun ticket n'est accepté. Pour obtenir une connexion passager sur votre poste :

```sh
infra/scripts/generer-cle-ticket.sh          # une fois
docker compose -f infra/docker-compose.yml up -d
```

Le script crée la clé privée EC P-256 `infra/secrets/ticket-passager/cle-privee.pem` (droits 0600, dossier ignoré par git) et écrit la clé publique dans `infra/.env` (`FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS`, ignoré par git). Il affiche ensuite les variables à donner au cœur :

```sh
set -a; . infra/.env.example; . infra/.env; set +a
export FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY="$(cat infra/secrets/ticket-passager/cle-privee.pem)"
export FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=http://localhost:8180
```

`--renouveler` change la paire. La clé publique n'est lue qu'à l'import du royaume : après sa génération ou son renouvellement, réimporter le royaume (voir ci-dessous).

**`iss` et `aud`** : `FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER` (`fidju-coeur-dev`) et `FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE` (`fidju-flux-passager-dev`) sont définies dans `infra/.env.example`. Keycloak les lit à l'import (`realm-fidju.json`) et le cœur sous les mêmes noms (`fidju.account.passenger-ticket.issuer` et `.audience` de `backend/src/main/resources/application.yml`, sans valeur par défaut) : exporter les mêmes valeurs avant de lancer le cœur (commande ci-dessus). Valeurs de développement choisies faute de décision écrite.

**Royaume déjà importé** : Keycloak ne réimporte pas un royaume existant. Après récupération de ces changements, ou après avoir généré la clé, réinitialiser seulement Keycloak (voir [Réinitialiser](#réinitialiser)). Le service `keycloak` applique après l'import des réglages que le fichier ne peut pas porter (rôles par défaut vidés, `offline_access` retiré des autres clients) puis pose un repère ; il n'est « sain » qu'ensuite.

**Essai rejouable sur le vrai royaume** : `infra/scripts/essayer-connexion-passager.sh --image fidju-keycloak-ticket:26.7.5` (ou `--distribution <keycloak-26.7.5> --jar <jar>` sans Docker). Il démarre un Keycloak jetable avec `realm-fidju.json`, trois fois (clé absente, vide, présente), et contrôle : ticket valide et durées, rejeu refusé, refus des autres modes et des comptes non passagers, passager promu `ADMIN` renouvelé sans `ADMIN`, `offline_access` refusé aux autres clients, connexions du back-office, du chauffeur et de la tablette intactes, aucun ticket ni numéro dans les journaux. CI : workflow « Keycloak ticket passager ». Le reste du contrat et ce qui reste à faire en recette : `keycloak/extension-ticket/README.md`.

## Comptes de test

Valeurs de développement uniquement, publiques, sans rapport avec la recette ou la production. Mot de passe commun des comptes utilisateurs : variable `FIDJU_KC_TEST_USERS_PASSWORD` de `infra/.env.example`. Secrets des clients : variables indiquées ci-dessous.

| Rôle | Compte | Connexion prévue | Secret ou mot de passe |
| --- | --- | --- | --- |
| `PASSENGER` | `passager-test` | Ticket signé par le cœur (voir [Connexion du passager par ticket](#connexion-du-passager-par-ticket-l1-acc-01-partie-2a-développement)) ; `offline_access` | `FIDJU_KC_TEST_USERS_PASSWORD`, pour le client `fidju-dev-cli` seulement |
| `DRIVER` | `fdj-0001` (matricule) | App chauffeur, client `fidju-driver-app` | `FIDJU_KC_TEST_USERS_PASSWORD` |
| `OPERATOR` | `operateur-test` | Back-office, client `fidju-backoffice` | `FIDJU_KC_TEST_USERS_PASSWORD` |
| `FLEET_MANAGER` | `gestionnaire-test` | Back-office | `FIDJU_KC_TEST_USERS_PASSWORD` |
| `SUPPORT` | `support-test` | Back-office | `FIDJU_KC_TEST_USERS_PASSWORD` |
| `ADMIN` | `admin-test` | Back-office | `FIDJU_KC_TEST_USERS_PASSWORD` |
| `TABLET` | clients `fidju-tablette-dev-1`, `-2`, `-3` | Client credentials | `FIDJU_KC_TABLET_1_SECRET`, `_2_`, `_3_` |
| (service du cœur) | client `fidju-backend` | Client credentials, droits de gestion des comptes (`manage-users`, `view-users`, `query-users`) | `FIDJU_KC_BACKEND_CLIENT_SECRET` |
| (console Keycloak) | `admin`, royaume `master` | http://localhost:8180/admin | `KC_BOOTSTRAP_ADMIN_PASSWORD` |

### Clients et modes de connexion

| Client | Type | Flux autorisés | Mode de connexion reflété |
| --- | --- | --- | --- |
| `fidju-passenger-app` | public | connexion directe réservée au flux `fidju-ticket-passager` ; renouvellement et déconnexion | Passager par code SMS vérifié par le cœur, qui signe un ticket que Keycloak échange contre les jetons (ADR 0077 et 0086). Portée limitée à `PASSENGER` et `offline_access` (`fullScopeAllowed: false`) ; seul client à obtenir `offline_access`. Ni navigateur, ni appareil, ni CIBA, ni mot de passe sans ticket. |
| `fidju-driver-app` | public | code d'autorisation avec PKCE (S256) obligatoire | Chauffeur par matricule et mot de passe, auprès de Keycloak, sans code SMS (ADR 0010). Adresse de retour `sn.fidju.chauffeur:/*`, à aligner sur l'identifiant de l'app chauffeur. |
| `fidju-backoffice` | public | code d'autorisation avec PKCE (S256) obligatoire | Back-office par mot de passe, double facteur prévu (voir ci-dessous). Adresse de retour `http://localhost:4200/*`. |
| `fidju-tablette-dev-1` à `-3` | confidentiel | code d'autorisation avec PKCE (S256) ; client credentials (développement seulement) | Connexion du chauffeur sur la tablette, par la page de Keycloak (ADR 0055) : adresse de retour exacte `sn.fidju.chauffeur:/retour`, ni connexion directe par mot de passe ni flux implicite, portée limitée au rôle `DRIVER`. Le compte de service (rôle `TABLET`, ADR 0011) reste ouvert en développement pour les essais du cœur ; en recette et en production il est fermé (ADR 0065), voir [Connexion du chauffeur](#connexion-du-chauffeur-thème-fidju). |
| `fidju-backend` | confidentiel | client credentials | Cœur : gestion des comptes Keycloak. En recette, le client est créé seulement quand son secret est posé sur le serveur, avec `manage-users` et `view-users` pour seuls droits attribués (`view-users` inclut `query-users` et `query-groups`) : `infra/recette/README.md`, « Client du cœur ». |
| `fidju-dev-cli` | public | mot de passe (connexion directe) | **Développement uniquement**, ne sera pas repris en recette ni en production : jeton de n'importe quel compte de test en ligne de commande. |

Les clients `fidju-driver-app` et `fidju-backoffice` refusent la connexion directe par mot de passe ; `fidju-passenger-app` la refuse sans ticket valide. Le script de vérification le contrôle.

Obtenir un jeton en ligne de commande :

```sh
# Un compte de test (ici le chauffeur), par le client de développement
curl -s http://localhost:8180/realms/fidju/protocol/openid-connect/token \
  -d grant_type=password -d client_id=fidju-dev-cli \
  -d username=fdj-0001 -d password=dev-fidju-test | jq -r .access_token

# Une tablette (rôle TABLET)
curl -s http://localhost:8180/realms/fidju/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=fidju-tablette-dev-1 \
  -d client_secret=dev-tablette-1-secret | jq -r .access_token
```

### Connexion du chauffeur (thème FIDJU)

La page de connexion que la tablette ouvre dans une vue web intégrée (ADR 0055) est le thème `fidju`, dans `recette/keycloak/themes/fidju/login/`, monté en lecture seule dans Keycloak (développement et recette) et réglé comme thème de connexion du royaume. Il suit la charte (`docs/design/charte.md`) et l'écran de référence de la PR #305 : une colonne en portrait, champs de 64 px, bouton « Se connecter » de 72 px, « Matricule » et « Mot de passe », français seul (ADR 0057, 0058).

- **Aucune ressource externe** : Outfit, feuille de style, script et images sont servis par Keycloak (`/resources/…`).
- **Politique CSP du royaume** (`browserSecurityHeaders`) : `default-src 'none'`, sous-ressources de même origine, aucun script ni style en ligne, `form-action` limité au royaume, au schéma privé `sn.fidju.chauffeur:` et, en développement seulement, au back-office `http://localhost:4200` (autre origine que Keycloak sur 8180). La recette et la production n'ajoutent aucune origine : le back-office y est de même origine que Keycloak. Ce dernier est indispensable : Chrome applique `form-action` à la redirection qui suit l'envoi du formulaire, et refuserait sinon le retour vers l'app (contrôlé par `scripts/verifier-connexion-navigateur.mjs`, avec une contre-épreuve).
- **Échecs sans fuite** : un matricule inconnu, un mot de passe faux, un compte bloqué par Keycloak après trop d'échecs et un compte désactivé donnent la même page, le même texte et le même statut HTTP (200). La page ne dit jamais qu'un matricule existe.
- **« Trop d'essais »** (ADR 0059) : après cinq échecs de suite affichés par la page, les champs et le bouton « Afficher » sont désactivés pendant trois minutes. Le compteur est tenu par la page, sans lien avec l'existence du compte ; le blocage réel reste celui de Keycloak.
- **« Afficher »** : mot de passe masqué par défaut, remasqué après 4 secondes au plus, à la sortie du champ et à l'envoi.
- **Mot de passe initial** : page « Choisissez votre mot de passe » (deux champs, chacun avec « Afficher »), retour vers l'app ensuite.
- **Clients de tablette** : en développement, les trois clients `fidju-tablette-dev-*` du royaume. En recette et en production, un client par tablette créé par un technicien avec `scripts/enroler-tablette.sh` (ADR 0040 : jeton signé ES256, sans secret partagé) :

```sh
# Secret du compte de service d'administration sur l'entrée standard, jamais en argument.
# creer : crée ou remet à l'état voulu ; controler : vérifie sans rien changer ; desactiver : révoque.
# <identifiant> : celui de la fiche du back-office, `fidju-tablette-<UUID>` (ADR 0087) ou l'<UUID> seul ;
# dans les deux cas le client visé est fidju-tablette-<UUID>. Préfixe doublé, préfixe seul, valeur vide,
# majuscule, espace ou retour à la ligne : refusés avant tout appel réseau (code 2).
scripts/enroler-tablette.sh creer <identifiant> --cle-publique cle-pub.pem http://localhost:8180/auth <client de service> < secret
scripts/enroler-tablette.sh controler <identifiant> http://localhost:8180/auth <client de service> < secret
# controler-tous : refuse tout client fidju-tablette-* public, à connexion directe ou à fullScopeAllowed true (#523)
scripts/enroler-tablette.sh controler-tous http://localhost:8180/auth <client de service> < secret
```

Le compte de service des clients de tablette n'est pas activé en recette ni en production (ADR 0065) ; `scripts/controler-royaume-recette.sh` et `scripts/enroler-tablette.sh controler` le vérifient.

Pas à pas d'un téléphone de test en recette (fiche, installation, mise en service, clé, empreinte, essai, fin d'essai) : [`docs/backlog/actions/recette-enrolement-telephone-test.md`](../docs/backlog/actions/recette-enrolement-telephone-test.md). Le format de l'identifiant est essayé sans Keycloak, contre un faux serveur d'administration local, par `scripts/tester-enroler-tablette.sh` (lancé par la CI) ; `scripts/essayer-connexion-chauffeur.sh` rejoue en plus, sur le vrai Keycloak de la CI, un réenrôlement et une désactivation avec la forme préfixée.

Essais, sur une pile démarrée (outils : `curl`, `jq`, `openssl`, `python3` ; `node` 22 et Chrome pour `--navigateur`) :

```sh
printf '%s' "$SECRET_DU_COMPTE_DE_SERVICE" | scripts/essayer-connexion-chauffeur.sh \
  http://localhost:8180 http://localhost:8180 <client de service> --navigateur --captures /tmp/captures
```

`--captures` écrit les captures de la page (connexion, échec, « trop d'essais », mot de passe initial) : ce sont celles à joindre à une revue de `design`. La CI rejoue ces essais sur la pile de recette et publie les captures en artefact.

### Double facteur du back-office

La politique TOTP du royaume est réglée (application d'authentification, 6 chiffres, 30 secondes). En développement, aucun compte n'est obligé de l'enrôler : la connexion au back-office se fait par mot de passe seul.

Pour exiger le double facteur d'un compte (il devra enrôler une application d'authentification à sa prochaine connexion par le navigateur) :

```sh
docker compose exec keycloak /opt/keycloak/bin/kcadm.sh config credentials \
  --server http://localhost:8080 --realm master --user admin --password dev-keycloak-admin
ID=$(docker compose exec keycloak /opt/keycloak/bin/kcadm.sh get users -r fidju \
  -q username=operateur-test --fields id --format csv --noquotes | tr -d '\r')
docker compose exec keycloak /opt/keycloak/bin/kcadm.sh update "users/$ID" -r fidju \
  -s 'requiredActions=["CONFIGURE_TOTP"]'
```

Pour revenir en arrière : même commande avec `-s 'requiredActions=[]'`, puis supprimer l'identifiant OTP du compte dans la console (onglet « Credentials »). Tant qu'une action est en attente, le compte ne peut plus obtenir de jeton par `fidju-dev-cli` (« Account is not fully set up ») et le script de vérification échoue sur ce compte. Le double facteur obligatoire pour tous les comptes du back-office sera réglé dans le royaume de recette.

### Questions ouvertes reprises du contrat

- Mécanisme Keycloak de la connexion passager par code SMS (échange de jeton ou authentificateur dédié) : ADR à venir. Le client `fidju-passenger-app` est prêt pour le renouvellement et la déconnexion. Essai rejouable de la variante RFC 7523 de l'ADR 0077 (issue #590) : `keycloak/essais/octroi-jwt/` (README, script, workflow `.github/workflows/essai-octroi-jwt.yml`).
- Durée maximale et durée d'inactivité de la session de la tablette (ADR 0010) : à régler sur `fidju-driver-app` (attributs `client.session.max.lifespan` et `client.session.idle.timeout`) une fois les valeurs fixées. En attendant, réglages par défaut du royaume.
- Mécanisme d'authentification de la tablette (ADR 0011) : client credentials par tablette en développement.
- Formulaire de connexion de l'app chauffeur : la revue de conformité recommande de garder la page de connexion Keycloak (onglet de navigateur intégré) et de ne pas autoriser la connexion directe par mot de passe sur `fidju-driver-app`. Arbitrage du product owner attendu, avec l'architecte et l'agent mobile, avant tout changement du royaume.

## OSRM

Serveur d'itinéraires et de temps de trajet, utilisé par le dispatch (classement des chauffeurs par temps d'arrivée).

```sh
# Escale vers l'aéroport de Ziguinchor (longitude,latitude)
curl -s 'http://localhost:5000/route/v1/driving/-16.2719,12.5833;-16.2818,12.5556?overview=false' | jq '.routes[0] | {distance, duration}'
```

Le nom de profil dans l'adresse (`driving`) est ignoré par le serveur : les données sont préparées avec le seul profil `osrm/tricycle.lua`.

**Choix du profil** : un tricycle FIDJU est un véhicule à moteur. Il suit les sens uniques et les interdictions faites aux véhicules à moteur, et ne passe ni par les trottoirs, ni par les sentiers, ni par les pistes cyclables. Le profil voiture d'OSRM a déjà ces règles ; les profils vélo et piéton les ignorent et proposeraient des trajets interdits. `tricycle.lua` reprend donc le profil voiture et n'en change que trois points :

1. vitesse plafonnée à 40 km/h sur toutes les voies, même quand OpenStreetMap indique une limitation plus haute, pour des temps d'arrivée réalistes ;
2. pistes (`highway=track`) autorisées à 15 km/h, une partie des rues des quartiers pouvant être cartographiée ainsi (à confirmer par la story L0-06) ;
3. gabarit d'un tricycle (1,5 m de large, 3 m de long, 800 kg en charge) pour les restrictions physiques des voies.

Ces valeurs se discutent avec le product owner après les premiers essais terrain. Toute modification du profil relance la préparation au démarrage suivant.

**Mettre à jour les données OSM** : mettre `FIDJU_OSRM_REFRESH=1` dans `infra/.env`, lancer `docker compose up -d`, attendre la fin de `osrm-prepare`, remettre `FIDJU_OSRM_REFRESH=0`, puis `docker compose restart osrm` (le serveur garde en mémoire les données chargées au démarrage).

**Autre extrait** : `FIDJU_OSRM_EXTRACT_URL` dans `infra/.env`. Le changement d'adresse provoque un nouveau téléchargement.

## Intégration continue : quand tournent les workflows

Minutes GitHub Actions (issue #908) : aucune suite complète n'est relancée à la fusion.

| Workflow | Pull request | Fusion sur `main` | Nuit sur `main` | À la demande |
| --- | --- | --- | --- | --- |
| `backend.yml` | `backend/`, `docs/api/openapi.yaml` | non | 03 h 19 UTC, si `backend/` ou le workflow a changé | oui |
| `mobile.yml` | paquets touchés | non | 02 h 37 UTC, si `mobile/` ou le workflow a changé ; APK de recette | oui (branche : paquets touchés) |
| `mobile-ios.yml` | étiquette `ci-ios` | non | non | oui |
| `recette.yml` | non | oui, si la pile ou une image change | non | oui |
| `alerte-commit-direct-main.yml` | non | oui, toujours | non | non |

« Changé » : depuis le commit de la dernière exécution planifiée réussie (`scripts/main-a-change.sh`, essayé par `scripts/tester-main-a-change.sh`). `apk-recette.yml` publie après une exécution « Mobile » sur `main`, de nuit ou à la demande, qui a compilé des APK.

## Vérification

`infra/scripts/check-stack.sh` contrôle :

- PostgreSQL : extensions `postgis` et `timescaledb` actives dans `fidju` ; service `postgres-roles` terminé avec succès ; `fidju_migration` crée dans le schéma `fidju` une hypertable avec une colonne `geography(Point, 4326)` ; `fidju_app` y insère, modifie, lit (distance calculée) et supprime des lignes, mais ne peut ni créer, ni modifier, ni vider, ni supprimer de table ; la table est enfin supprimée par `fidju_migration` ;
- Keycloak : royaume publié avec le bon émetteur ; un jeton par compte de test, avec son rôle et l'audience `fidju-backend`, avec `offline_access` pour le seul passager et sans rôle `account` ; refus de la portée `offline_access` aux autres clients ; refus du mot de passe sans ticket et de tout ticket tant qu'aucune clé n'est configurée ; rotation des jetons de renouvellement (réutilisation refusée) ; un jeton `TABLET` par tablette ; le compte de service du cœur ; refus de la connexion directe par mot de passe sur les clients du chauffeur et du back-office ;
- OSRM : itinéraire plausible (entre 1 et 15 km) de l'Escale à l'aéroport de Ziguinchor.

La CI (`.github/workflows/infra.yml`) le lance sur chaque pull request qui touche `infra/**` ou ce workflow, après avoir validé `docker compose config` et vérifié que chaque image a une version exacte. Les données de routage sont recalculées à chaque exécution.

**Extrait OSM en CI** (issue #593) : pour que la CI ne dépende pas de la disponibilité de Geofabrik à chaque pull request, l'extrait est gardé dans le cache GitHub Actions (`FIDJU_OSRM_DATA` désigne alors un dossier du poste d'exécution au lieu du volume `osrm-data`). Postes de développement et recette ne changent pas : ils téléchargent comme avant par `osrm/download.sh`.

- Clé de cache `osm-extract-senegal-<année-semaine ISO>`. Le job « Cache de l'extrait OSM » du workflow `Infra` remplit la clé de la semaine le lundi (04:17 UTC) sur `main`, où toutes les pull requests peuvent la lire ; il se lance aussi à la main (Actions, Infra, Run workflow). Une pull request sans cache pour la semaine reprend celui d'une semaine précédente (`restore-keys`) ; sans aucun cache, elle télécharge (trois tentatives, en plus des six de curl) et garde le résultat.
- Un extrait venu du cache n'est jamais cru sur parole (`infra/scripts/cache-osm.sh`, essayé par `infra/scripts/tester-cache-osm.sh`) : adresse d'origine identique à `FIDJU_OSRM_EXTRACT_URL` (donc même zone), somme SHA-256 scellée juste après le téléchargement, en-tête OSM PBF. Si l'un des contrôles échoue, le dossier est vidé et l'extrait est retéléchargé. Le téléchargement lui-même garde la vérification MD5 de Geofabrik de `osrm/download.sh`.
- La pile démarre toujours pour de bon : `osrm-download`, `osrm-prepare` et `osrm` s'exécutent, le contrôle de santé et `check-stack.sh` sont inchangés.
- **Limite** : le premier remplissage d'une clé dépend encore de Geofabrik. S'il échoue, les pull requests vivent sur un cache plus ancien tant qu'il existe (GitHub supprime un cache non lu depuis 7 jours) ; il n'y a pas de miroir de repli pour l'extrait Sénégal et Gambie. Dans ce cas, relancer le job « Cache de l'extrait OSM » quand Geofabrik répond. Un cache de la semaine corrompu mais portant déjà la clé n'est pas remplacé (les caches sont immuables) : le supprimer (`gh cache delete <clé>`, par un humain) ou attendre la semaine suivante ; en attendant, l'extrait est retéléchargé à chaque exécution.
- Licence : l'extrait n'est pas versé au dépôt. Ses données restent © contributeurs d'OpenStreetMap, sous licence ODbL (https://www.openstreetmap.org/copyright).

Le workflow `.github/workflows/e2e.yml` reprend cette pile (PostgreSQL, rôles du cœur, Keycloak, sans OSRM) sur base neuve pour jouer les scénarios de bout en bout de `tests/e2e/` contre le cœur en profil `dev`.

### Secret d'essai de la notification Wave (L1-PAY-02)

Le cœur ne fait pas partie de `docker-compose.yml` : il reçoit `FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET` de l'environnement qui le lance. La pile n'en donne aucune valeur par défaut ; variable vide ou absente, le cœur refuse toute notification (`401`).

- **En CI** (`e2e.yml`) : valeur factice tirée à chaque exécution (`openssl rand -hex 32`), masquée dans les journaux, donnée au cœur et aux scénarios. Aucun secret GitHub, rien de l'environnement `recette`.
- **Sur un poste**, seulement pour signer des notifications d'essai : tirer une valeur, puis l'exporter dans le terminal qui lance le cœur et dans celui qui lance les scénarios. Ne pas l'écrire dans le dépôt.

```sh
export FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET="$(openssl rand -hex 32)"
```

En profil `dev`, le fournisseur Wave est `fake` par défaut : aucune requête ne sort, ce secret ne sert qu'à vérifier les notifications reçues.

## Réinitialiser

```sh
docker compose down        # arrête la pile, garde les données
docker compose down -v     # arrête et efface tout : base, comptes Keycloak, données OSRM
```

Réimporter seulement le royaume Keycloak (après une modification de `realm-fidju.json`), sans toucher aux données métier ni à OSRM :

```sh
docker compose stop keycloak
docker compose exec postgres psql -U postgres -c 'DROP DATABASE keycloak' \
  -c 'CREATE DATABASE keycloak OWNER keycloak TEMPLATE template0' \
  -c 'REVOKE ALL ON DATABASE keycloak FROM PUBLIC'
docker compose up -d keycloak
```

## Serveur de recette

Décision du product owner titulaire du 25 octobre 2026 (action L0-H6, issue #15) : la recette tourne sur une **instance OVHcloud Public Cloud d2-8** à Gravelines (GRA11), Ubuntu 24.04 LTS, créée le 25 octobre 2026, nom prévu `recette.fidju.sn`. Le VPS-2 prévu d'abord était en rupture de stock. La production est prévue sur un VPS-3, commandé avant l'ouverture du pilote ; les sauvegardes de la base iront dans OVHcloud Object Storage, dans une autre région que le serveur. Commande, clé SSH, transmission des accès, DNS et prérequis de la production : `docs/backlog/actions/L0-H6-serveur-ovh.md`.

Rien de ce qui identifie le serveur (adresse IP, accès) n'est écrit dans le dépôt : l'adresse et l'identifiant se transmettent hors dépôt, et aucun mot de passe ne circule.

### Préparer un serveur neuf

`infra/scripts/preparer-serveur.sh` durcit et prépare un Ubuntu 24.04 LTS fraîchement livré. Il se lance une fois, à la main, par la personne d'ABI qui administre le serveur. Il est idempotent : chaque étape contrôle l'état avant d'agir, et le relancer sur un serveur déjà préparé ne change rien. Le même script servira pour la production, lancé par un humain.

```sh
# Depuis le poste de l'administrateur, à la racine du dépôt
scp infra/scripts/preparer-serveur.sh ubuntu@<adresse IPv4>:
ssh ubuntu@<adresse IPv4>

# Sur le serveur
sudo env FIDJU_ADMIN_USER=prenom FIDJU_HOSTNAME=fidju-recette bash preparer-serveur.sh
```

Avant de fermer la session `ubuntu`, ouvrir un second terminal et vérifier `ssh prenom@<adresse IPv4>`. En cas de blocage, la console KVM de l'espace client OVHcloud donne accès au serveur sans SSH.

Contrôle seul, sans rien changer, à relancer à tout moment (code de sortie non nul si un point manque) :

```sh
sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh --verifier
```

`FIDJU_ADMIN_USER` est obligatoire, ici aussi : le contrôle vérifie que ce compte existe, est actif (non expiré, avec un shell de connexion), a des droits `sudo` effectifs et au moins une clé SSH valide. Sans nom donné, il ne pourrait pas voir qu'un compte a disparu : une détection automatique des membres du groupe `sudo` ne trouve plus un compte supprimé ou retiré du groupe. Les autres membres du groupe `sudo` (hors `ubuntu`) sont listés à titre d'information, à contrôler chacun par son nom. Le contrôle crée et supprime un réseau Docker temporaire (voir plus bas) ; il ne modifie rien d'autre.

| Étape | Effet |
| --- | --- |
| Paquets | Liste des paquets à jour, mises à jour en attente appliquées, outils installés (ufw, fail2ban, unattended-upgrades, qemu-guest-agent) |
| Heure | Fuseau `Etc/UTC`, synchronisation NTP ; nom de la machine si `FIDJU_HOSTNAME` est donné |
| Compte nominatif | `FIDJU_ADMIN_USER`, membre de `sudo`, sans mot de passe, clés SSH publiques installées (celles du compte `ubuntu` par défaut, c'est-à-dire la clé ajoutée à la commande) |
| SSH | `/etc/ssh/sshd_config.d/00-fidju.conf` : connexion root refusée, mot de passe et saisie interactive refusés, clé seulement. Appliqué seulement si le compte nominatif a au moins une clé valide, et après `sshd -t`. Ubuntu 24.04 active SSH par socket (`ssh.socket`) : le script crée `/run/sshd`, absent tant que sshd n'a pas tourné, puis recharge `ssh.service` s'il tourne ; sinon sshd lira la nouvelle configuration à la prochaine connexion |
| Pare-feu | ufw : entrées refusées par défaut, sauf 22, 80 et 443 en TCP ; toute autre règle est signalée |
| fail2ban | Prison `sshd` (journal systemd) : 5 échecs en 10 minutes, bannissement d'une heure |
| Mises à jour | unattended-upgrades, correctifs de sécurité d'Ubuntu seulement ; pas de redémarrage automatique par défaut |
| Agent invité QEMU | Installé et démarré si le canal virtio existe : utile à la sauvegarde automatisée d'un VPS, sans effet sur une instance Public Cloud (information seulement dans le contrôle) |
| Docker | Docker Engine, buildx et plugin compose depuis `download.docker.com` (empreinte de la clé du dépôt vérifiée) ; journaux des conteneurs bornés (10 Mo, 5 fichiers) ; ports publiés sur `127.0.0.1` par défaut, sur le bridge par défaut comme sur les réseaux créés ensuite (compose compris) ; configuration du démon validée par `dockerd --validate` avant tout redémarrage |
| Fichier d'échange | `/swapfile` de 2 Go s'il n'existe aucun espace d'échange ; `vm.swappiness = 10` |

| Variable | Défaut | Rôle |
| --- | --- | --- |
| `FIDJU_ADMIN_USER` | obligatoire, y compris avec `--verifier` | Compte nominatif (minuscules, chiffres, tirets). Un compte par administrateur : relancer le script avec un autre nom pour en ajouter un |
| `FIDJU_ADMIN_SSH_PUBKEY` | vide | Clés publiques du compte, une par ligne |
| `FIDJU_ADMIN_SSH_PUBKEY_FILE` | vide | Fichier de clés publiques. Sans l'une ni l'autre, clés du compte qui lance `sudo` |
| `FIDJU_ADMIN_SUDO_NOPASSWD` | `1` | `0` : `sudo` demande le mot de passe du compte, à définir d'abord par `sudo passwd prenom` |
| `FIDJU_HOSTNAME` | vide | Nom de la machine, par exemple `fidju-recette` |
| `FIDJU_SWAP_SIZE` | `2G` | Taille du fichier d'échange créé s'il n'y en a aucun ; `0` pour ne rien créer |
| `FIDJU_APT_UPGRADE` | `1` | `0` : ne pas appliquer les mises à jour en attente |
| `FIDJU_AUTO_REBOOT` | `false` | `true` : redémarrage automatique après une mise à jour qui l'exige, à `FIDJU_AUTO_REBOOT_TIME` (`04:00`, UTC) |
| `FIDJU_DOCKER_VERSION` | vide | Version apt exacte de `docker-ce` (liste : `apt-cache madison docker-ce`), retenue ensuite par `apt-mark hold`. Vide : dernière version stable |

Aucune de ces variables n'est un secret. Le script refuse une clé privée qu'on lui passerait par erreur.

Points d'attention :

- **Docker et le pare-feu.** Un port publié par Docker contourne ufw. Le script règle donc Docker pour publier par défaut sur `127.0.0.1` seulement, avec deux réglages de `/etc/docker/daemon.json`, car un seul ne suffit pas :
  - `"ip": "127.0.0.1"` ne vaut que pour le réseau bridge par défaut (`docker0`) ;
  - `"default-network-opts": {"bridge": {"com.docker.network.bridge.host_binding_ipv4": "127.0.0.1"}}` (Docker Engine 24.0 et plus) vaut pour les réseaux bridge créés ensuite, dont ceux de docker compose.

  Le contrôle `--verifier` mesure le réglage effectif, pas seulement le fichier. Il lit l'adresse de publication du bridge par défaut ; il crée un réseau bridge temporaire, sans conteneur ni image, lit l'adresse que le démon lui a donnée, puis le supprime ; enfin il signale tout réseau bridge existant qui publierait encore sur toutes les adresses.
- **Réseaux créés avant le réglage.** Ils gardent leur ancien comportement : un changement de configuration du démon ne touche pas les réseaux existants. Il faut les recréer : `docker compose down` puis `docker compose up -d` dans le projet concerné (sans `-v`, les volumes restent), ou `docker network rm` pour un réseau créé à la main. Le script et le contrôle listent les réseaux à recréer.
- **Service frontal.** Dans le compose de recette, seul le frontal HTTPS publie vers l'extérieur, et il doit le faire **explicitement sur 0.0.0.0** : `"0.0.0.0:80:80"` et `"0.0.0.0:443:443"`. Écrit `"443:443"`, il n'écouterait que sur `127.0.0.1` et le site serait injoignable. PostgreSQL, Keycloak, OSRM et le cœur ne publient rien vers l'extérieur ; s'ils publient un port pour l'administration, c'est sur `127.0.0.1`, joint par un tunnel SSH.
- **Mises à jour de Docker.** Le dépôt Docker n'est pas dans les origines des mises à jour automatiques : une nouvelle version de Docker s'installe par un geste volontaire (relancer le script, avec `FIDJU_DOCKER_VERSION` pour une version précise).
- **Redémarrage.** Si une mise à jour l'a demandé (`/var/run/reboot-required`), le dernier message du script conseille un redémarrage et liste les paquets concernés : `sudo reboot`, à un moment sans essai en cours, puis `sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh --verifier`.
- **Compte `ubuntu`.** Il reste actif, avec sa clé, pour ne pas fermer l'accès de secours. Une fois l'accès nominatif vérifié par chacun, il peut être fermé : `sudo usermod --expiredate 1 ubuntu` (réouverture : `sudo usermod --expiredate '' ubuntu`).
- **Ce que le script ne fait pas** : déployer la pile de recette, obtenir le certificat HTTPS, configurer pgBackRest ou la supervision. Ces étapes viendront avec leurs stories ; la configuration de développement de ce dossier ne s'y reprend pas telle quelle (voir l'avertissement en tête).

La CI (`.github/workflows/infra.yml`) passe ce script à `shellcheck`, avec les autres scripts de `infra/scripts/`.

## Variables

Variables de la pile de développement : listées et commentées dans `infra/.env.example`, y compris les mots de passe des rôles du cœur (`FIDJU_DB_MIGRATION_PASSWORD`, `FIDJU_DB_APP_PASSWORD`), dont `docker-compose.yml` reprend les mêmes valeurs par défaut. Aucune ne doit recevoir une valeur réelle de recette ou de production : ces valeurs-là vivent hors du dépôt (secrets GitHub, coffre du serveur), et sont ajoutées par un humain.
