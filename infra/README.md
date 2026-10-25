# Infrastructure FIDJU

Environnement de développement (docker compose), CI GitHub Actions, déploiement vers les instances OVHcloud (Europe), sauvegardes et supervision.

Règles : voir `CLAUDE.md` à la racine et `.claude/agents/devops.md`. Aucun secret dans ce dossier : uniquement des fichiers `.env.example`.

Ce dossier contient pour l'instant l'environnement de développement (story L0-03). Le back-end s'y ajoutera avec son squelette (story L0-04) ; la recette, les sauvegardes et la supervision viendront avec leurs stories.

> **Configuration de développement, à ne pas reprendre en recette ni en production.** Le `docker-compose.yml`, le royaume `keycloak/realm-fidju.json` et `.env.example` sont réglés pour un poste de développeur : Keycloak en mode `start-dev` sans TLS, valeurs publiques chargées d'office, comptes et clients de test (dont `fidju-dev-cli`), rôles non restreints par client, double facteur facultatif, journaux Keycloak désactivés. Ce qui doit changer avant la recette est listé dans le tableau « Risque de reprise en recette ou en production » de la revue de conformité, `docs/conformite/revue-pr-48-environnement-dev.md`. La recette aura son propre royaume, dans un fichier distinct.

## Recette

La pile de recette et sa mise en ligne automatique sur https://recette.fidju.sn sont dans `infra/recette/` (issue #74). Documentation : `infra/recette/README.md`. Gestes du product owner : `docs/backlog/actions/recette-deploiement.md`.

| Élément | Fichier |
| --- | --- |
| Pile : frontal Caddy (HTTPS automatique), back-office, cœur, Keycloak sous `/auth`, PostgreSQL, OSRM | `infra/recette/compose.yaml`, variables dans `infra/recette/.env.example` (aucune valeur) |
| Royaume Keycloak de recette, distinct de celui du développement, et son contrôle en CI | `infra/recette/keycloak/realm-fidju-recette.json`, `infra/scripts/controler-royaume-recette.sh` |
| Images du cœur et du back-office | `infra/recette/images/` |
| Mise en ligne : construction, publication sur GHCR, déploiement par SSH, contrôle | `.github/workflows/recette.yml`, `infra/recette/deployer.sh`, `infra/recette/verifier.sh` |
| Compte `deploy`, dossier de la pile, secrets générés sur le serveur | `infra/scripts/preparer-deploiement.sh` |
| Épinglage des images par empreinte | `infra/scripts/epingler-images.sh` |

Rien de la pile de développement ne s'y reprend tel quel : mode de production de Keycloak, variables obligatoires sans valeur par défaut, mots de passe en secrets Docker, images épinglées par empreinte, seuls les ports 80 et 443 ouverts. La CI (`.github/workflows/infra.yml`, job « Pile de recette ») construit les deux images et démarre la pile, sans OSRM, à chaque pull request qui touche `infra/`.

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
| `keycloak` | `quay.io/keycloak/keycloak:26.7.5` | http://localhost:8180 (console : `/admin`) | `http://keycloak:8080` |
| `osrm-download` | `curlimages/curl:8.22.0` | service ponctuel | |
| `osrm-prepare` | `ghcr.io/project-osrm/osrm-backend:v6.0.0` | service ponctuel | |
| `osrm` | `ghcr.io/project-osrm/osrm-backend:v6.0.0` | http://localhost:5000 | `http://osrm:5000` |

### PostgreSQL

| Base | Rôle | Mot de passe (variable) | Usage |
| --- | --- | --- | --- |
| `fidju` | `fidju` | `FIDJU_DB_PASSWORD` | Données métier, rôle applicatif du cœur, propriétaire de la base, sans privilège de superutilisateur |
| `keycloak` | `keycloak` | `KC_DB_PASSWORD` | Données de Keycloak, séparées des données métier |
| toutes | `postgres` | `POSTGRES_PASSWORD` | Superutilisateur, administration seulement |

Chaîne de connexion du cœur : `jdbc:postgresql://postgres:5432/fidju` (depuis un conteneur) ou `jdbc:postgresql://localhost:5432/fidju` (depuis le poste).

Les extensions `postgis` et `timescaledb` sont créées dans `fidju` par le script `postgres/initdb/100-fidju.sh`, au premier démarrage sur un volume vide : elles exigent un superutilisateur, que le rôle applicatif n'est pas. Le schéma (tables, hypertables, index) reste l'affaire des migrations Flyway du cœur ; un `CREATE EXTENSION IF NOT EXISTS` dans une migration est sans effet ici.

### Keycloak

Le royaume `fidju` est importé au démarrage depuis `keycloak/realm-fidju.json`. Les secrets et mots de passe du fichier sont des renvois `${…}` aux variables de `.env.example` : le fichier du royaume ne contient aucune valeur.

L'import n'a lieu que si le royaume n'existe pas encore dans la base `keycloak`. Après une modification de `realm-fidju.json`, réinitialiser Keycloak (voir [Réinitialiser](#réinitialiser)).

Pour le cœur :

- Émetteur des jetons : `http://localhost:8180/realms/fidju`, le même que l'appel vienne du poste ou d'un conteneur (`KC_HOSTNAME` fixe, canal interne dynamique).
- Clés de signature, depuis un conteneur : `http://keycloak:8080/realms/fidju/protocol/openid-connect/certs`.
- Rôles : rôles de royaume, dans `realm_access.roles` du jeton d'accès (`PASSENGER`, `DRIVER`, `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`, `TABLET`, comme `x-roles` du contrat d'API).
- Audience : les jetons des apps, des tablettes et du client de développement portent l'audience `fidju-backend`, que le cœur peut exiger.
- Keycloak met les noms d'utilisateur en minuscules et les compare sans tenir compte de la casse : le matricule `FDJ-0001` devient l'identifiant `fdj-0001`, et l'un comme l'autre permet de se connecter.
- Jetons de renouvellement : aucun jeton hors ligne (le rôle `offline_access` est retiré des rôles par défaut et la portée `offline_access` n'est offerte à aucun client des apps), conformément à l'ADR 0010 : rien ne survit à la déconnexion de la tablette partagée. Rotation active : chaque renouvellement délivre un nouveau jeton de renouvellement, et la réutilisation d'un jeton déjà utilisé est refusée (`revokeRefreshToken`, aucune réutilisation permise). Les apps doivent donc toujours garder le dernier jeton reçu.

## Comptes de test

Valeurs de développement uniquement, publiques, sans rapport avec la recette ou la production. Mot de passe commun des comptes utilisateurs : variable `FIDJU_KC_TEST_USERS_PASSWORD` de `infra/.env.example`. Secrets des clients : variables indiquées ci-dessous.

| Rôle | Compte | Connexion prévue | Secret ou mot de passe |
| --- | --- | --- | --- |
| `PASSENGER` | `passager-test` | Code SMS, par le cœur (non disponible, voir plus bas) | `FIDJU_KC_TEST_USERS_PASSWORD`, pour le client `fidju-dev-cli` seulement |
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
| `fidju-passenger-app` | public | aucun flux de connexion ; renouvellement et déconnexion | Passager par code SMS (contrat d'API, tag `account`). Le cœur vérifie le code puis obtient les jetons du passager auprès de Keycloak. Le mécanisme Keycloak (échange de jeton ou authentificateur dédié) reste à fixer par ADR : **aucun authentificateur SMS n'existe encore dans ce royaume**. En attendant, un développeur obtient un jeton passager par `fidju-dev-cli`. |
| `fidju-driver-app` | public | code d'autorisation avec PKCE (S256) obligatoire | Chauffeur par matricule et mot de passe, auprès de Keycloak, sans code SMS (ADR 0010). Adresse de retour `sn.fidju.chauffeur:/*`, à aligner sur l'identifiant de l'app chauffeur. |
| `fidju-backoffice` | public | code d'autorisation avec PKCE (S256) obligatoire | Back-office par mot de passe, double facteur prévu (voir ci-dessous). Adresse de retour `http://localhost:4200/*`. |
| `fidju-tablette-dev-1` à `-3` | confidentiel | client credentials | Identité propre de chaque tablette, rôle `TABLET` (ADR 0011). En recette et en production, un compte par tablette, provisionné par la gestion des tablettes ; le mécanisme définitif d'authentification de l'appareil reste à acter. |
| `fidju-backend` | confidentiel | client credentials | Cœur : gestion des comptes Keycloak. |
| `fidju-dev-cli` | public | mot de passe (connexion directe) | **Développement uniquement**, ne sera pas repris en recette ni en production : jeton de n'importe quel compte de test en ligne de commande. |

Les clients `fidju-passenger-app`, `fidju-driver-app` et `fidju-backoffice` refusent la connexion directe par mot de passe ; le script de vérification le contrôle.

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

- Mécanisme Keycloak de la connexion passager par code SMS (échange de jeton ou authentificateur dédié) : ADR à venir. Le client `fidju-passenger-app` est prêt pour le renouvellement et la déconnexion.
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

## Vérification

`infra/scripts/check-stack.sh` contrôle :

- PostgreSQL : extensions `postgis` et `timescaledb` actives dans `fidju` ; le rôle `fidju` crée une hypertable avec une colonne `geography(Point, 4326)`, y insère un point et calcule une distance (transaction annulée) ;
- Keycloak : royaume publié avec le bon émetteur ; un jeton par compte de test, avec son rôle et l'audience `fidju-backend`, sans `offline_access` ; refus de la portée `offline_access` ; rotation des jetons de renouvellement (réutilisation refusée) ; un jeton `TABLET` par tablette ; le compte de service du cœur ; refus de la connexion directe par mot de passe sur les clients des apps ;
- OSRM : itinéraire plausible (entre 1 et 15 km) de l'Escale à l'aéroport de Ziguinchor.

La CI (`.github/workflows/infra.yml`) le lance sur chaque pull request qui touche `infra/**` ou ce workflow, après avoir validé `docker compose config` et vérifié que chaque image a une version exacte. En CI, l'extrait OSM est gardé en cache une semaine (`FIDJU_OSRM_DATA` désigne alors un dossier du poste d'exécution au lieu du volume `osrm-data`) ; les données de routage sont recalculées à chaque exécution.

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

## Variables

Toutes listées et commentées dans `infra/.env.example`. Aucune ne doit recevoir une valeur réelle de recette ou de production : ces valeurs-là vivent hors du dépôt (secrets GitHub, coffre du serveur), et sont ajoutées par un humain.
