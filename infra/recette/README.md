# Recette FIDJU : https://recette.fidju.sn

Pile de recette et sa mise en ligne automatique (issue #74). Serveur : instance OVHcloud Public Cloud d2-8 à Gravelines, Ubuntu 24.04, préparée par `infra/scripts/preparer-serveur.sh` (PR #73, fiche `docs/backlog/actions/L0-H6-serveur-ovh.md`).

Gestes humains (clé de déploiement, secrets GitHub, premier déploiement) : `docs/backlog/actions/recette-deploiement.md`.

**Données fictives uniquement** (R17) : aucune copie de données réelles, ni de production, ne se charge en recette. Les fournisseurs SMS et paiement sont des faux fournisseurs ; aucune clé de fournisseur réel n'est donnée à cette pile.

## Ce qui tourne

| Service | Image | Rôle | Réseau |
| --- | --- | --- | --- |
| `frontal` | `caddy:2.11.7-alpine`, empreinte épinglée | HTTPS, certificat Let's Encrypt automatique, routage | seul à publier : 80 et 443 en TCP |
| `backoffice` | `ghcr.io/moustapha-abi/fidju-backoffice`, par empreinte | fichiers statiques du back-office Angular, servis par Caddy | interne |
| `coeur` | `ghcr.io/moustapha-abi/fidju-coeur`, par empreinte | cœur Spring Boot, profil `recette`, faux fournisseurs | interne |
| `keycloak` | `quay.io/keycloak/keycloak:26.7.5` | identité, mode production, sous `/auth` | interne ; 127.0.0.1:8180 pour l'administration |
| `postgres` | `timescale/timescaledb-ha:pg17.11-ts2.30.2` (même image qu'en développement) | PostgreSQL 17, PostGIS, TimescaleDB | interne, sans accès à Internet |
| `postgres-roles` | même image | service ponctuel : rôles du cœur dans la base, à chaque déploiement (voir « PostgreSQL ») | interne |
| `osrm-download`, `osrm-prepare`, `osrm` | `curlimages/curl:8.22.0`, `ghcr.io/project-osrm/osrm-backend:v6.0.0` | itinéraires, extrait Sénégal et Gambie, profil tricycle : mêmes scripts qu'en développement (`infra/osrm/`) | interne |

| Adresse publique | Service |
| --- | --- |
| `https://recette.fidju.sn/` | back-office |
| `https://recette.fidju.sn/api/…`, `/ws` | cœur (contrat d'API, `/api/v1`) |
| `https://recette.fidju.sn/actuator/health` | santé du cœur (`UP` ou `DOWN`, sans détail) |
| `https://recette.fidju.sn/auth/…` | Keycloak ; émetteur des jetons `https://recette.fidju.sn/auth/realms/fidju` |
| `/auth/admin`, `/auth/realms/master`, `/auth/realms/fidju/account` | **404** : jamais publics |

## Choix

**Caddy plutôt que Traefik.** Caddy obtient et renouvelle le certificat Let's Encrypt sans aucun réglage : le nom du site suffit. Sa configuration tient dans un `Caddyfile` d'une soixantaine de lignes, relisible en pull request. Traefik découvre les services par les étiquettes Docker : il faut lui donner le socket Docker, soit l'équivalent d'un accès root, sur le seul conteneur exposé à Internet. La pile n'a que trois services à desservir, fixes : la découverte automatique n'apporte rien.

**Keycloak sous le chemin `/auth`, et non sur un sous-domaine.** Un seul enregistrement DNS existe (`recette.fidju.sn`) et un seul certificat suffit : aucun geste DNS de plus. Le back-office et Keycloak partagent la même origine, sans réglage CORS pour les appels du back-office au point de jeton. En contrepartie, un défaut de script dans le back-office aurait la même origine que les pages de connexion. Passer sur un sous-domaine (par exemple `auth.recette.fidju.sn`) se ferait plus tard sans toucher aux images : un enregistrement DNS, `KC_HOSTNAME` et le `Caddyfile`. À revoir pour la production avec l'architecte et l'agent `conformite`.

**Console d'administration Keycloak par tunnel SSH seulement.** Le frontal répond 404 sur la console, l'API d'administration et le royaume `master`. Keycloak publie son port sur `127.0.0.1:8180` du serveur. La console se déclare à l'adresse `http://localhost:8180/auth` (`KC_HOSTNAME_ADMIN`).

`KC_HOSTNAME_ADMIN` ne suffit pas à s'y connecter : Keycloak 26.7.5 initialise le client OIDC de la console avec l'URL frontale du royaume `master` (`serverBaseUrl`, issue de `KC_HOSTNAME`). Sans autre réglage, le navigateur partirait vers `https://recette.fidju.sn/auth/realms/master`, que le frontal refuse. `keycloak/demarrer.sh` règle donc l'attribut `frontendUrl` du royaume `master` sur `http://localhost:8180/auth`, une fois Keycloak prêt, avec le compte d'amorçage. Cet attribut l'emporte sur `KC_HOSTNAME` pour ce royaume seul (`HostnameV2Provider`). Le réglage est enregistré en base au premier démarrage ; il reste valable après la suppression du compte d'amorçage. Le royaume `fidju` garde l'adresse publique.

Le royaume `master` n'est servi qu'à l'adresse du tunnel : ses jetons ont pour émetteur `http://localhost:8180/auth/realms/master`, et le frontal ne le sert pas.

**Administration Keycloak : double facteur imposé et blocage après échecs (revue PR #75, C38).** Le tunnel réduit l'exposition sans la supprimer : tout accès SSH au serveur atteint `127.0.0.1:8180`. Au même premier démarrage, `keycloak/demarrer.sh` règle donc aussi le royaume `master` :

- flux `fidju-navigateur-otp` (copie de « browser ») et `fidju-direct-otp` (copie de « direct grant ») : le sous-flux du second facteur passe de « CONDITIONAL » à « REQUIRED », ses conditions sont désactivées, et l'OTP y est requis. Tout compte doit donner son code, et un compte sans OTP doit l'enrôler à sa connexion à la console. Retirer son OTP ne dispense de rien. La connexion directe par mot de passe (`admin-cli`, `kcadm`) exige elle aussi le code. Les priorités des étapes sont conservées : l'OTP reste après le mot de passe ;
- blocage temporaire et progressif après 5 échecs (`bruteForceProtected`, `failureFactor: 5`, pas de blocage définitif).

L'URL frontale est posée en dernier : un royaume `master` qui annonce l'adresse du tunnel a reçu tous ces réglages.

Contrôles :

- `deployer.sh` vérifie à chaque mise en ligne que la découverte OIDC du royaume `master`, lue sur `127.0.0.1:8180`, annonce l'adresse du tunnel ;
- en CI, `verifier-admin.sh` rejoue la connexion complète de la console par cette adresse, avec le compte d'amorçage. Il vérifie que le mot de passe seul ne suffit pas, enrôle un OTP (calcul TOTP), échange le code (flux PKCE du client `security-admin-console`) et obtient un jeton. Il contrôle ensuite par l'API d'administration les deux flux (OTP requis sans condition) et le blocage après échecs, puis vérifie qu'une connexion directe par mot de passe sans code est refusée. Enfin, il lit le royaume `fidju` par l'API d'administration ;
- sur le serveur, ces réglages sont posés une fois, au premier démarrage, puis constatés par une capture faite avec le compte nominatif et jointe à l'issue #74 (fiche de déploiement, étape 7 ; revue PR #75, R44).

Tunnel :

```sh
ssh -L 8180:127.0.0.1:8180 prenom@<adresse>
# puis, sur le poste : http://localhost:8180/auth/admin/
```

**Reprise si le réglage du royaume `master` s'arrête à mi-chemin (revue PR #75, R45).**

Symptôme : le déploiement échoue avec « le royaume master n'annonce pas l'adresse du tunnel », précédé de la ligne `[fidju-keycloak] ATTENTION : réglage du royaume master incomplet`. L'échec est sûr : la console reste inaccessible, rien n'est ouvert.

Le réglage se fait dans cet ordre : copie des deux flux, liaison des flux et blocage après échecs (une seule mise à jour du royaume), URL frontale.

- **Arrêt avant la liaison des flux** : la connexion par mot de passe marche encore, et les copies de flux sont idempotentes. Relancer une fois le workflow « Recette » : le démarrage suivant finit le réglage.
- **Arrêt après la liaison, avant l'URL frontale** (ou compte `amorce` supprimé trop tôt) : `kcadm` exige désormais l'OTP pour se connecter par mot de passe, et la console partirait vers l'adresse publique, fermée. Les démarrages suivants échouent de la même façon. La reprise est manuelle, avec un **compte de service d'amorçage temporaire** : il s'authentifie par le secret de son client (`client_credentials`), sans passer par le flux direct qui exige l'OTP.

Ce que propose Keycloak 26.7.5, vérifié dans ses sources à l'étiquette `26.7.5` (commande `BootstrapAdminService`, guide « Bootstrapping and recovering an admin account ») : `kc.sh bootstrap-admin service --client-id <id> --client-secret:env <VARIABLE> --no-prompt` crée dans le royaume `master` un client de service administrateur, marqué temporaire. Tous les nœuds Keycloak doivent être arrêtés, et la commande doit recevoir les mêmes options que le serveur (base de données). `kcadm.sh config credentials --client <id>` lit le secret dans `KC_CLI_CLIENT_SECRET`. `docker compose run` et `docker compose exec` reprennent la valeur d'une option `-e NOM` dans l'environnement du shell (sources de Docker Compose 5.6.0). **Procédure non rejouée sur une pile** : aucun Docker n'était disponible pour l'essayer à sa rédaction. Sa première utilisation se fait avec l'agent `devops`.

Depuis une session d'administration sur le serveur. Le secret temporaire est généré dans le shell et n'est jamais affiché ni écrit sur le disque :

```sh
sudo -u deploy bash
cd /opt/fidju/infra/recette
KC_REPRISE_SECRET="$(openssl rand -hex 32)"; export KC_REPRISE_SECRET

# 1. Arrêter Keycloak (exigé par bootstrap-admin), puis créer le compte de service temporaire
#    avec la configuration du service (variables, secrets Docker, réseaux), sans port publié.
docker compose stop keycloak
docker compose run --rm --no-deps -e KC_REPRISE_SECRET --entrypoint /bin/bash keycloak -c \
  'KC_DB_PASSWORD="$(</run/secrets/keycloak_db_password)" exec /opt/keycloak/bin/kc.sh bootstrap-admin service --client-id fidju-reprise --client-secret:env KC_REPRISE_SECRET --no-prompt'

# 2. Redémarrer Keycloak et attendre qu'il soit prêt. La ligne ATTENTION revient : c'est attendu.
docker compose up -d keycloak
until [ "$(docker inspect -f '{{.State.Health.Status}}' "$(docker compose ps -q keycloak)")" = healthy ]; do sleep 5; done

# 3. Se connecter avec le compte de service et lire l'état du royaume master.
KC_CLI_CLIENT_SECRET="$KC_REPRISE_SECRET" docker compose exec -T -e KC_CLI_CLIENT_SECRET keycloak \
  /opt/keycloak/bin/kcadm.sh config credentials --config /tmp/fidju-reprise.cfg \
  --server http://localhost:8080/auth --realm master --client fidju-reprise
docker compose exec -T keycloak /opt/keycloak/bin/kcadm.sh get realms/master \
  --config /tmp/fidju-reprise.cfg --fields browserFlow,directGrantFlow,bruteForceProtected,failureFactor
```

Attendu : `"browserFlow" : "fidju-navigateur-otp"`, `"directGrantFlow" : "fidju-direct-otp"`, `"bruteForceProtected" : true`, `"failureFactor" : 5`. **Si une valeur diffère, ne pas aller plus loin** : passer au point 5 et prévenir l'agent `devops`. Sinon :

```sh
# 4. Poser l'URL frontale, dernier réglage.
docker compose exec -T keycloak /opt/keycloak/bin/kcadm.sh update realms/master \
  --config /tmp/fidju-reprise.cfg -s attributes.frontendUrl=http://localhost:8180/auth

# 5. Effacer la configuration de kcadm (jeton) et le secret du shell.
docker compose exec -T keycloak rm -f /tmp/fidju-reprise.cfg
unset KC_REPRISE_SECRET
exit
```

Ensuite : relancer le workflow « Recette », qui doit passer le contrôle de l'adresse du tunnel ; faire l'étape 7 de la fiche de déploiement, capture des réglages comprise (R44) ; puis, connecté avec le compte nominatif, supprimer le client temporaire : royaume **master**, **Clients**, `fidju-reprise`, menu **Action**, **Delete**. Tant qu'il existe, la console affiche un bandeau de compte temporaire.

**Images.** Les images tierces et les images de base des deux images construites sont épinglées par empreinte (`@sha256:`). `infra/scripts/epingler-images.sh` contrôle l'épinglage (CI) et écrit les empreintes manquantes (`--ecrire`) ; une empreinte déjà écrite n'est jamais remplacée sans relecture. Les images du cœur et du back-office sont construites par le workflow « Recette » (`infra/recette/images/`), publiées sur GHCR avec l'étiquette `sha-<commit>`, et le déploiement les désigne par leur empreinte. Les Dockerfiles sont ici, et non dans `backend/` et `backoffice/`, parce qu'ils décrivent l'empaquetage de la recette et non le code des applications.

## Secrets et variables (R14)

- **Mots de passe** : `postgres_password` (superutilisateur), `keycloak_db_password` (rôle `keycloak` de PostgreSQL), `keycloak_admin_password` (compte d'amorçage de Keycloak), `fidju_db_migration_password` et `fidju_db_app_password` (rôles du cœur, voir « PostgreSQL »). Ce sont des fichiers de `/opt/fidju/secrets` sur le serveur (dossier `0700`), générés par `infra/scripts/preparer-deploiement.sh`, montés en secrets Docker sous `/run/secrets`. PostgreSQL les lit par `POSTGRES_PASSWORD_FILE`. Keycloak ne sait pas lire un fichier : `keycloak/demarrer.sh` les lit et les exporte pour le seul processus Keycloak. Aucun n'apparaît dans `compose.yaml`, dans `.env` ni dans `docker inspect`.
- **Variables** : `FIDJU_DOMAIN`, `FIDJU_CORE_IMAGE`, `FIDJU_BACKOFFICE_IMAGE`, `FIDJU_SECRETS_DIR`, `FIDJU_OSRM_EXTRACT_URL`, toutes obligatoires (`${VAR:?}`), listées dans `.env.example`. Sur le serveur, `.env` est écrit par le workflow à chaque déploiement. Il ne sert qu'à l'interpolation de `compose.yaml` : chaque service reçoit ses seules variables, nommées dans son bloc `environment`.
- **Secrets GitHub** : `RECETTE_HOST`, `RECETTE_SSH_KEY`, `RECETTE_KNOWN_HOSTS`, saisis par le product owner (fiche de déploiement). Le jeton GHCR est le jeton éphémère du workflow (`GITHUB_TOKEN`), passé par l'entrée standard et utilisé dans un dossier de configuration Docker temporaire.

## Keycloak (royaume de recette)

Royaume `fidju` importé au premier démarrage depuis `keycloak/realm-fidju-recette.json`, fichier distinct du royaume de développement. `infra/scripts/controler-royaume-recette.sh` le contrôle en CI : HTTPS exigé partout, aucun compte, aucun client `-dev`, aucune connexion directe par mot de passe, rôles restreints par client, journaux activés.

Contenu de cette première version :

- rôles de royaume du contrat (`x-roles`) ; rôle par défaut `default-roles-fidju` déclaré, sans rôle ajouté par le fichier. **Limite de Keycloak, vérifiée sur Keycloak 26.7.5** : à l'import, Keycloak ajoute d'office `offline_access`, `uma_authorization`, `view-profile` et `manage-account` au rôle par défaut, quoi que dise le fichier. C'est sans effet tant que le royaume n'a ni compte ni client. Ces rôles devront être retirés avant le premier compte (C20, C21), par une étape de configuration après l'import ; à prévoir dans la pull request des clients ;
- connexion par adresse électronique refusée (C21), inscription libre et réinitialisation par courriel fermées, blocage progressif après 10 échecs, jetons d'accès de 5 minutes, rotation des jetons de renouvellement ;
- **journaux de connexion et d'administration activés (R18)**, gardés **90 jours** (proposition du registre, T9 : à confirmer par l'agent `conformite` et à porter au registre). Ils sont enregistrés dans la base `keycloak` et consultables dans la console, onglet « Events ».

**Aucun client d'application ni aucun compte.** Personne ne peut encore se connecter au royaume `fidju` de la recette. Les clients (`fidju-backoffice`, `fidju-driver-app`, `fidju-passenger-app`, `fidju-backend`, tablettes) arrivent avec la pull request qui branche le back-office et l'app chauffeur sur la recette. Ils y viendront avec la portée des rôles par client (B10, #50), le double facteur imposé par le flux pour les rôles du back-office (ADR 0020), la durée de session de la tablette (ADR 0021), les adresses de retour exactes (R19) et le secret du cœur (C22, #52). Ces réglages se vérifient contre un client réel : les écrire avant serait du travail spéculatif, sans moyen de les éprouver.

Le royaume n'est importé que s'il n'existe pas. Pour reprendre une nouvelle version du fichier en recette (données fictives), supprimer le royaume depuis la console, puis redéployer.

## PostgreSQL (R16)

- Base `keycloak`, propriété du rôle `keycloak`, fermée aux autres rôles : `REVOKE ALL ON DATABASE keycloak FROM PUBLIC`.
- Base `fidju` avec PostGIS et TimescaleDB, fermée aux autres rôles.
- **Rôles du cœur (R16, story L1-FLT-01)**, dans la base `fidju` :

  | Rôle | Secret Docker | Droits |
  | --- | --- | --- |
  | `fidju_migration` | `fidju_db_migration_password` | propriétaire du schéma `fidju` : migrations Flyway seulement (création, modification, suppression d'objets) |
  | `fidju_app` | `fidju_db_app_password` | exécution du cœur : `SELECT`, `INSERT`, `UPDATE`, `DELETE` sur les tables du schéma `fidju`, `USAGE` et `SELECT` sur ses séquences ; aucun droit de créer, modifier, vider ou supprimer un objet |

  Ni l'un ni l'autre n'est superutilisateur, ni ne crée de base, de rôle ou de schéma, ni de table temporaire. Personne ne crée d'objet dans `public` (`REVOKE CREATE ON SCHEMA public FROM PUBLIC`). Les extensions `postgis` et `timescaledb` restent créées par le superutilisateur, dans `public` ; les deux rôles cherchent dans `fidju`, puis `public` (`search_path` réglé par rôle), et utilisent donc les types PostGIS sans préfixe. Les tables que Flyway créera sont ouvertes d'office à `fidju_app` (`ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration IN SCHEMA fidju`).
- **Création à chaque déploiement.** Le script d'initialisation de l'image ne joue qu'une fois, sur un volume vide, et la recette a déjà son volume. Le service ponctuel `postgres-roles` lance donc `postgres/roles-coeur.sh` à chaque `docker compose up`, une fois `postgres` en bonne santé : rôles créés s'ils manquent, mots de passe remis à jour depuis les secrets, droits réappliqués. Le même script sert sur un volume neuf, et en développement. Il se connecte au superutilisateur par le réseau `donnees`, avec un fichier pgpass temporaire. Les mots de passe sont lus dans les secrets Docker et passés à psql par l'environnement de ce seul processus, lus par `\getenv` : jamais en argument de commande (visible dans `ps`), dans le texte du script ou l'environnement du conteneur. La session coupe la journalisation des instructions (`log_statement`, `log_min_error_statement`, `log_min_duration_statement`) : les `ALTER ROLE … PASSWORD` n'arrivent pas dans les journaux du serveur. Le cœur ne démarre qu'après sa réussite (`depends_on`, `service_completed_successfully`) ; en cas d'échec, `deployer.sh` s'arrête et affiche le journal de `postgres-roles`, qui ne contient aucun mot de passe.
- **Changer un mot de passe des rôles du cœur** : remplacer le fichier dans `/opt/fidju/secrets` (même commande que dans la fiche de déploiement, après `rm` de l'ancien), puis relancer le workflow « Recette » : `postgres-roles` applique le nouveau mot de passe, et le cœur, recréé, le lit.

### Brancher le cœur sur la base (pour l'agent `backend`)

Le service `coeur` reçoit déjà, sans que le cœur actuel s'en serve :

| Réglage | Forme | Valeur |
| --- | --- | --- |
| `SPRING_DATASOURCE_URL` | variable | `jdbc:postgresql://postgres:5432/fidju` (réseau `donnees`) |
| `SPRING_DATASOURCE_USERNAME` | variable | `fidju_app` |
| `SPRING_FLYWAY_USER` | variable | `fidju_migration` |
| `spring.datasource.password` | fichier `/run/secrets/spring.datasource.password` (secret `fidju_db_app_password`) | |
| `spring.flyway.password` | fichier `/run/secrets/spring.flyway.password` (secret `fidju_db_migration_password`) | |
| `SPRING_CONFIG_IMPORT` | variable | `optional:configtree:/run/secrets/` |

Spring Boot lit ces réglages sans code : `configtree` fait de chaque fichier de `/run/secrets` une propriété, nommée comme le fichier (seuls ces deux secrets sont montés dans le cœur). Les mots de passe ne passent donc jamais par une variable d'environnement. Comme `spring.flyway.user` est renseigné, Flyway ouvre sa propre connexion, avec le rôle de migration, à l'adresse de `spring.datasource.url`. Ce que l'agent `backend` ajoute avec la persistance :

- `spring.flyway.schemas: fidju` et `spring.flyway.default-schema: fidju` dans `application.yml` (le schéma existe déjà ; Flyway y range aussi sa table d'historique) ;
- aucun `spring.config.import` dans `application.yml` : la variable `SPRING_CONFIG_IMPORT` le remplacerait ;
- les mêmes propriétés en profil `dev`, avec les valeurs de développement (`infra/README.md`, « PostgreSQL »).

Limite connue : les droits par défaut ouvrent aussi à `fidju_app` la table d'historique de Flyway (`flyway_schema_history`), créée par le rôle de migration dans le même schéma. Le rôle d'exécution pourrait donc la modifier. À trancher avec l'agent `backend` et l'agent `conformite` lors de la partie 2 : retrait explicite de ces droits par une migration, ou table d'historique dans un schéma séparé.

## Mise en ligne

Workflow `.github/workflows/recette.yml`, lancé **automatiquement après chaque fusion sur `main`** (décision du product owner titulaire, 26 octobre 2026, issue #74), et toujours à la main sur `main` (onglet Actions, « Recette », « Run workflow »). Gestes, suspension et coupure : fiche `docs/backlog/actions/recette-deploiement.md`, « Déploiements suivants ».

- **Filtre par chemins** : seule une fusion qui change une image ou la pile redéploie. Image du cœur : `backend/src/`, `backend/pom.xml`, `backend/mvnw`, `backend/.mvn/`, soit ce que copie `images/coeur.Dockerfile`. Image du back-office : `backoffice/`, copié en entier pour `npm run build`. Pile : `infra/recette/` (archive envoyée au serveur, Dockerfiles, `verifier.sh`) et `infra/osrm/` (montés par `compose.yaml`). Enfin le workflow lui-même. En sont exclus les deux `README.md` et les fichiers de test (`backend/src/test/`, `backoffice/**/*.spec.ts`, `backoffice/tsconfig.spec.json`) : l'image du cœur ne garde que le jar, construit depuis `src/main`, et le back-office se construit avec `tsconfig.app.json`, qui exclut les `*.spec.ts` (deux constructions comparées, avec et sans ces fichiers : `dist/` identique). Limite de GitHub : le filtre ne lit que les 300 premiers fichiers modifiés d'une poussée ; une très grosse fusion peut ne pas redéployer, il faut alors lancer le workflow à la main. `infra/scripts/` n'en fait pas partie : aucun de ces scripts n'est lancé par le workflow ni envoyé au serveur. La commande imposée (`fidju-deploiement.sh`) est installée par un humain avec `preparer-deploiement.sh`, et un redéploiement ne la met pas à jour.
- **Un déploiement de `main` à la fois** (`concurrency`, sans annulation de l'exécution en cours) : une bascule n'est jamais coupée à mi-chemin. GitHub ne garde qu'une exécution en attente ; la plus récente remplace celle qui attendait, et c'est elle, qui contient tout `main`, qui passe ensuite.
- Les tests ne sont pas rejoués avant le déploiement : la CI de la pull request doit être verte avant la fusion (règle de fusion, `CLAUDE.md`), et le workflow « Back-end » rejoue `./mvnw verify` sur `main` en parallèle.

1. **Images** (permissions `contents: read`, `packages: write`) : construction et publication sur GHCR, empreintes transmises au job suivant.
2. **Déploiement** (environnement GitHub `recette`, permissions `contents: read`, `packages: read`) :
   - connexion SSH par la clé de déploiement, contrôle strict de la clé du serveur ;
   - opération `recevoir` de la commande imposée : archive de `infra/recette` et `infra/osrm`, avec un `.env` sans secret, contrôlée puis extraite dans `/opt/fidju/infra.nouveau` ;
   - opération `deployer <compte>`, qui lance `deployer.sh` sur le serveur : contrôles, `docker compose pull`, bascule (`infra` devient `infra.precedent`), `docker compose up -d --force-recreate`, attente de la santé de chaque service, nettoyage des images (`nettoyer-images.sh`) ;
   - contrôle du site public par `verifier.sh`.

`--force-recreate` : les fichiers de configuration (Caddyfile, scripts) sont montés depuis le dossier de la version. Recréer chaque conteneur garantit qu'il lit ceux de la version déployée. La recette est indisponible une à deux minutes par déploiement, le temps du démarrage de Keycloak.

**Revenir à la version précédente**, depuis une session d'administration :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra.precedent/recette && docker compose up -d --force-recreate'
```

Aucun téléchargement n'est nécessaire, et c'est voulu : les identifiants GHCR du déploiement sont effacés dès le téléchargement des images, et les paquets GHCR sont privés. Le nettoyage de fin de déploiement (`nettoyer-images.sh`) supprime seulement les images qui ne sont ni utilisées par un conteneur, ni référencées, par empreinte, par la version en service (`/opt/fidju/infra`) ou par la version précédente (`/opt/fidju/infra.precedent`). Si l'une des deux versions ne se lit pas, ou si l'une de ses images n'est pas épinglée par empreinte, il ne supprime rien. Essais sans Docker en CI : `infra/scripts/tester-nettoyer-images.sh` (revue PR #75, fil 4377192699). `docker image prune --all --filter until=…` a été écarté : il supprime toute image sans conteneur, et `until` porte sur la date de construction de l'image, pas sur sa durée d'inutilisation.

Seule la version précédente est gardée. Revenir plus loin demande de remettre la version voulue sur `main` (pull request de retour) : sa fusion la déploie. Un retour à la main ne dure que jusqu'au déploiement suivant ; pour le garder, suspendre le workflow (fiche de déploiement, « Suspendre ou couper les déploiements »).

**Compte `deploy`** (créé par `infra/scripts/preparer-deploiement.sh`) : sans mot de passe, sans sudo, membre du seul groupe `docker`. Le groupe `docker` équivaut à un accès root au serveur. Mesures :

- clé dédiée, seule clé du compte, rangée seulement dans l'environnement GitHub `recette` (branche `main` seulement, règle « Selected branches and tags »), révocable à tout moment (fiche de déploiement, « Changer ou retirer la clé ») ;
- **commande imposée** (revue PR #75, C34) : `command="/usr/local/sbin/fidju-deploiement",restrict ssh-ed25519 …`. Le répartiteur `infra/scripts/fidju-deploiement.sh` (root, `0755`) lit `SSH_ORIGINAL_COMMAND` et n'accepte que deux opérations :
  - `recevoir` : archive de 5 Mo au plus, fichiers et dossiers ordinaires sous `recette/` et `osrm/` seulement, sans lien, chemin absolu ni `..` ;
  - `deployer <compte>` : lance `deployer.sh`, avec un compte GitHub valide.

  Toute autre demande est refusée : shell, `cat`, `docker`, enchaînement, arguments en trop. Chaque appel est inscrit au journal système (`journalctl -t fidju-deploiement`). `infra/scripts/tester-fidju-deploiement.sh` essaie les cas acceptés et refusés en CI ;
- `restrict` : ni redirection de ports (pas de tunnel vers la console Keycloak avec cette clé), ni transfert d'agent, ni terminal.

**Limite.** La commande imposée limite le protocole et journalise chaque appel, mais le porteur de la clé choisit ce qui est déployé, donc il a la main sur le serveur. L'opération `deployer` lance le `deployer.sh` de l'archive déposée juste avant par `recevoir`, avec la même clé ; `compose.yaml` et `.env` (dont `FIDJU_SECRETS_DIR`) viennent de la même archive. Rien, côté serveur, ne prouve que cette archive vient de `main`. Une clé volée suffit donc à envoyer un `deployer.sh` forgé, qui lit `/opt/fidju/secrets`, ou un `compose.yaml` qui monte `/`, puis à le lancer : deux commandes SSH, avec les droits root par le groupe `docker`. Ce que la commande imposée apporte réellement : ni terminal, ni transfert de fichiers, ni commande libre, un protocole étroit, et un journal de chaque appel sur le serveur, qui permet de repérer un usage anormal. Ce modèle ne se reprend pas tel quel en production (revue PR #75, C34 et C39). Depuis le déploiement automatique, la clé sert à chaque fusion sur `main`, sans geste humain : quiconque peut fusionner sur `main` choisit ce qui est déployé, comme quiconque pouvait déjà lancer le workflow à la main.

**Risque accepté pour la recette (décision du product owner titulaire, 26 octobre 2026, option B de C34).** Formulation retenue, telle que la revue de conformité la propose :

> « Une clé de déploiement volée donne la main, avec les droits root, sur le serveur de recette, y compris sur la base Keycloak et les secrets de /opt/fidju/secrets. »

Le répartiteur est gardé pour son journal et son protocole étroit. Ce risque n'est accepté que pour la recette actuelle, qui ne contient ni passager ni chauffeur. Il cesse d'être accepté, et l'option A (ou une solution équivalente) devient obligatoire :

1. avant la production ;
2. avant que la recette reçoive des données réelles : essais sur le terrain avec la tablette et les positions d'un vrai chauffeur, ou comptes de testeurs extérieurs.

Référence : `docs/conformite/revue-pr-75-deploiement-recette.md`, section « Second passage » (C34, C39).

**Option A, à faire avant l'une ou l'autre de ces deux étapes** (revue PR #75, C34) : le workflow n'envoie plus d'archive, il transmet le commit et les empreintes des images ; le répartiteur, propriété de root, récupère `main` depuis GitHub avec un accès en lecture seule propre au serveur, vérifie que le commit appartient à `main`, extrait `infra/recette` et `infra/osrm` de ce commit et lance le `deployer.sh` de cet arbre ; le `.env` est réduit à des valeurs contrôlées (images `ghcr.io/moustapha-abi/…@sha256:…`, dossier des secrets fixé sur le serveur). Elle s'accompagnera de :

- **R43** : borner la taille de l'archive après décompression, et non plus seulement avant (somme des tailles lue dans la liste de l'archive avant l'extraction, ou extraction sous `ulimit -f`). Aujourd'hui, 5 Mo compressés peuvent donner quelques gigaoctets sur le disque de PostgreSQL ; c'est sans objet tant que le porteur de la clé a la main sur le serveur.

## Vérifier

```sh
infra/recette/verifier.sh https://recette.fidju.sn
```

Le script contrôle le back-office, la santé du cœur, l'émetteur Keycloak, la redirection HTTP vers HTTPS et HSTS. Il vérifie aussi que la console d'administration, le royaume `master` et la console de compte répondent 404.

En CI (`.github/workflows/infra.yml`, job « Pile de recette »), sur chaque pull request qui touche `infra/` : shellcheck, contrôle du royaume, essais de la commande imposée de la clé de déploiement, épinglage des images, configuration docker compose (variables obligatoires, seuls 80 et 443 publics), construction des deux images, démarrage de la pile sans OSRM avec `FIDJU_DOMAIN=localhost` (certificat interne de Caddy), puis `verifier.sh` et `verifier-admin.sh` : connexion complète à la console d'administration par `http://localhost:8180/auth`, avec OTP exigé, et réglages du royaume `master` (C38). Enfin, `postgres-roles` doit s'être terminé avec succès, puis il est rejoué sur le volume existant, comme lors d'un redéploiement. Les droits des deux rôles sont éprouvés par le job de développement (`infra/scripts/check-stack.sh`), qui lance le même script.

## Reste à faire

- Clients et comptes du royaume de recette (voir « Keycloak » ci-dessus), avec le retrait de `offline_access` et des rôles de la console de compte du rôle par défaut.
- Limite de débit par adresse IP au frontal (C12, #28) : elle demande le module `caddy-ratelimit`, donc une image Caddy construite par la CI. À faire avec les clients du royaume, quand une page de connexion sera ouverte.
- Sauvegardes pgBackRest et supervision (Prometheus, Grafana, Loki) : stories à venir. Les journaux des conteneurs sont bornés en taille (10 Mo, 5 fichiers par conteneur, `preparer-serveur.sh`), pas encore en durée.
- Option A de C34, avec R43 (voir « Risque accepté pour la recette ») : avant la production, ou avant des données réelles en recette.
