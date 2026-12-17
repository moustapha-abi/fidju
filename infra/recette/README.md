# Recette FIDJU : https://recette.fidju.sn

Pile de recette et sa mise en ligne automatique (issue #74). Serveur : instance OVHcloud Public Cloud d2-8 à Gravelines, Ubuntu 24.04, préparée par `infra/scripts/preparer-serveur.sh` (PR #73, fiche `docs/backlog/actions/L0-H6-serveur-ovh.md`).

Gestes humains (clé de déploiement, secrets GitHub, premier déploiement) : `docs/backlog/actions/recette-deploiement.md`.

**Données fictives uniquement** (R17) : aucune copie de données réelles, ni de production, ne se charge en recette. Les fournisseurs SMS et paiement sont des faux fournisseurs ; aucune clé de fournisseur réel n'est donnée à cette pile.

## Ce qui tourne

| Service | Image | Rôle | Réseau |
| --- | --- | --- | --- |
| `frontal` | `caddy:2.11.7-alpine`, empreinte épinglée | HTTPS, certificat Let's Encrypt automatique, routage | seul à publier : 80 et 443 en TCP |
| `backoffice` | `ghcr.io/moustapha-abi/fidju-backoffice`, par empreinte | fichiers statiques du back-office Angular, servis par Caddy | interne |
| `carte` | `ghcr.io/moustapha-abi/fidju-carte`, par empreinte | fond de carte de Ziguinchor (tuiles PMTiles, glyphes), servi par Caddy (voir « Fond de carte ») | interne |
| `coeur` | `ghcr.io/moustapha-abi/fidju-coeur`, par empreinte | cœur Spring Boot, profil `recette`, faux fournisseurs | interne |
| `keycloak` | `ghcr.io/moustapha-abi/fidju-keycloak`, par empreinte (Keycloak 26.7.5 plus l'extension « ticket passager ») | identité, mode production, sous `/auth` | interne ; 127.0.0.1:8180 pour l'administration |
| `postgres` | `timescale/timescaledb-ha:pg17.11-ts2.30.2` (même image qu'en développement) | PostgreSQL 17, PostGIS, TimescaleDB | interne, sans accès à Internet |
| `postgres-roles` | même image | service ponctuel : rôles du cœur dans la base, à chaque déploiement (voir « PostgreSQL ») | interne |
| `osrm-download`, `osrm-prepare`, `osrm` | `curlimages/curl:8.22.0`, `ghcr.io/project-osrm/osrm-backend:v6.0.0` | itinéraires, extrait Sénégal et Gambie, profil tricycle : mêmes scripts qu'en développement (`infra/osrm/`) | interne |

| Adresse publique | Service |
| --- | --- |
| `https://recette.fidju.sn/` | back-office |
| `https://recette.fidju.sn/api/…`, `/ws` | cœur (contrat d'API, `/api/v1`) |
| `https://recette.fidju.sn/actuator/health` | santé du cœur (`UP` ou `DOWN`, sans détail) |
| `https://recette.fidju.sn/carte/…` | fond de carte de Ziguinchor (voir « Fond de carte ») |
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

**Compte de service temporaire, propre à chaque démarrage (L1-ACC-02).** Les réglages des royaumes se font avec l'outil `kcadm`, qui doit s'authentifier. Le compte d'amorçage ne le peut plus après le premier démarrage : la connexion directe par mot de passe exige l'OTP du royaume `master`, et le compte est supprimé à l'étape 7 de la fiche de déploiement. Avant de lancer le serveur, `keycloak/demarrer.sh` crée donc un client de service administrateur `fidju-demarrage-<aléa>` par `kc.sh bootstrap-admin service`, le mécanisme de reprise de Keycloak (voir « Reprise » ci-dessous). Son secret est tiré au hasard dans le conteneur, gardé dans la mémoire du script, passé à Keycloak et à `kcadm` par des variables d'environnement lues par nom : il n'est jamais passé en argument, ni affiché. Le fichier de configuration de `kcadm`, qui garde le jeton d'administration et le secret pour se réauthentifier, est écrit dans `/dev/shm` (en mémoire, jamais sur le disque du serveur) et supprimé à la fin des réglages, même s'ils sont interrompus (C76, revue de la PR #101). Ce client s'authentifie par son secret (`client_credentials`), sans passer par les flux de connexion. Il est supprimé à la fin des réglages ; si la suppression échoue, une ligne `ATTENTION` fait échouer le déploiement (C76), et le démarrage suivant le supprime. Sur une base vide, la même commande crée aussi le royaume `master` et le compte `amorce`, comme le faisait le serveur. Coût : un démarrage de Keycloak sans serveur, une dizaine de secondes, à chaque mise en ligne. Les réglages du royaume `fidju` (« Keycloak » ci-dessous) se rejouent ainsi à chaque démarrage ; ceux du royaume `master`, eux, ne sont posés qu'une fois, comme avant.

Contrôles :

- `deployer.sh` attend la ligne `[fidju-keycloak] réglages terminés` du journal de Keycloak, et échoue sur une ligne `ATTENTION` ;
- `deployer.sh` vérifie à chaque mise en ligne que la découverte OIDC du royaume `master`, lue sur `127.0.0.1:8180`, annonce l'adresse du tunnel ;
- en CI, `verifier-admin.sh` rejoue la connexion complète de la console par cette adresse, avec le compte d'amorçage. Il vérifie que le mot de passe seul ne suffit pas, enrôle un OTP (calcul TOTP), échange le code (flux PKCE du client `security-admin-console`) et obtient un jeton. Il contrôle ensuite par l'API d'administration les deux flux (OTP requis sans condition) et le blocage après échecs, puis vérifie qu'une connexion directe par mot de passe sans code est refusée. Il lit ensuite le royaume `fidju` par l'API d'administration. Contrôle du royaume DÉPLOYÉ (ADR 0055 point 70, issue #523) : tout client `fidju-tablette-*` public, à connexion directe par mot de passe ou à `fullScopeAllowed: true` (ou absent) est refusé, avec le nom du client fautif, y compris un client créé après l'import ou à la main dans la console. La règle vit dans `infra/scripts/controler-clients-tablette.sh` (lisible sur une liste JSON de clients, sans Keycloak ; une réponse vide, non liste ou de 1000 clients ou plus, peut-être tronquée, est refusée ; essais : `infra/scripts/tester-controler-clients-tablette.sh`, lancé par la CI). Elle s'applique là où le royaume déployé est réellement lisible : `infra/scripts/enroler-tablette.sh` (jeton du client de service, utilisable sur le serveur) l'applique à tous les clients de tablette à la fin de `creer` et de `controler`, et à la demande par `controler-tous` ; `essayer-connexion-chauffeur.sh` la rejoue en CI sur le vrai client enrôlé (au moins un client lu, et un client à connexion directe rouverte refusé). Le passage de `verifier-admin.sh`, qui tourne avant tout enrôlement en CI et n'a pas de jeton sur le serveur, ne la complète que sur la pile de CI. Le fichier du royaume reste contrôlé par `controler-royaume-recette.sh` ; 
- sur le serveur, ces réglages sont posés une fois, au premier démarrage, puis constatés par une capture faite avec le compte nominatif et jointe à l'issue #74 (fiche de déploiement, étape 7 ; revue PR #75, R44).

Tunnel :

```sh
ssh -L 8180:127.0.0.1:8180 prenom@<adresse>
# puis, sur le poste : http://localhost:8180/auth/admin/
```

**Reprise si le réglage du royaume `master` s'arrête à mi-chemin (revue PR #75, R45).**

Symptôme : le déploiement échoue avec « le royaume master n'annonce pas l'adresse du tunnel », précédé de la ligne `[fidju-keycloak] ATTENTION : réglage du royaume master incomplet`. L'échec est sûr : la console reste inaccessible, rien n'est ouvert.

Le réglage se fait dans cet ordre : copie des deux flux, liaison des flux et blocage après échecs (une seule mise à jour du royaume), URL frontale.

Depuis le compte de service temporaire de chaque démarrage (ci-dessus), les réglages ne dépendent plus du compte `amorce`, ni de la connexion par mot de passe : **quel que soit le point d'arrêt** (avant ou après la liaison des flux, compte `amorce` supprimé trop tôt), relancer une fois le workflow « Recette ». Le démarrage suivant finit le réglage.

La reprise manuelle ci-dessous ne sert plus que si ce compte temporaire ne peut pas être créé (ligne `[fidju-keycloak] ATTENTION : compte de service temporaire non créé` ou `inutilisable`). Elle utilise le même mécanisme, à la main : un **compte de service d'amorçage temporaire**, qui s'authentifie par le secret de son client (`client_credentials`), sans passer par le flux direct qui exige l'OTP.

Ce que propose Keycloak 26.7.5, vérifié dans ses sources à l'étiquette `26.7.5` (commande `BootstrapAdminService`, guide « Bootstrapping and recovering an admin account ») : `kc.sh bootstrap-admin service --client-id <id> --client-secret:env <VARIABLE> --no-prompt` crée dans le royaume `master` un client de service administrateur, marqué temporaire. Tous les nœuds Keycloak doivent être arrêtés, et la commande doit recevoir les mêmes options que le serveur (base de données). `kcadm.sh config credentials --client <id>` lit le secret dans `KC_CLI_CLIENT_SECRET`. `docker compose run` et `docker compose exec` reprennent la valeur d'une option `-e NOM` dans l'environnement du shell (sources de Docker Compose 5.6.0). La commande refuse de démarrer quand `KC_BOOTSTRAP_ADMIN_USERNAME` (posé par `compose.yaml`) est présent sans mot de passe d'amorçage (« bootstrap-admin-username available only when bootstrap admin password is set », vérifié sur Keycloak 26.7.5) : la commande ci-dessous le retire par `env -u`. **Étapes 1 et 2 rejouées en CI** à chaque pull request qui touche `infra/` (job « Pile de recette », compte `fidju-essai-ci`) ; les étapes 3 à 5 ne le sont pas.

Depuis une session d'administration sur le serveur. Le secret temporaire est généré dans le shell et n'est jamais affiché ni écrit sur le disque :

```sh
sudo -u deploy bash
cd /opt/fidju/infra/recette
KC_REPRISE_SECRET="$(openssl rand -hex 32)"; export KC_REPRISE_SECRET

# 1. Arrêter Keycloak (exigé par bootstrap-admin), puis créer le compte de service temporaire
#    avec la configuration du service (variables, secrets Docker, réseaux), sans port publié.
docker compose stop keycloak
docker compose run --rm --no-deps -e KC_REPRISE_SECRET --entrypoint /bin/bash keycloak -c \
  'KC_DB_PASSWORD="$(</run/secrets/keycloak_db_password)" exec env -u KC_BOOTSTRAP_ADMIN_USERNAME /opt/keycloak/bin/kc.sh bootstrap-admin service --client-id fidju-reprise --client-secret:env KC_REPRISE_SECRET --no-prompt'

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

**Images.** Les images tierces et les images de base des deux images construites sont épinglées par empreinte (`@sha256:`). `infra/scripts/epingler-images.sh` contrôle l'épinglage (CI) et écrit les empreintes manquantes (`--ecrire`) ; une empreinte déjà écrite n'est jamais remplacée sans relecture. Les images du cœur et du back-office sont construites par le workflow « Recette » (`infra/recette/images/`), publiées sur GHCR avec l'étiquette `sha-<commit>`, et le déploiement les désigne par leur empreinte. Dans l'image du back-office, les fichiers à empreinte du build Angular (`-[A-Za-z0-9_-]{8}.js`, `.css`, `.woff`, `.woff2`, R74 de la revue de la PR #99) sont gardés en cache un an ; le reste, dont `index.html`, est revalidé à chaque chargement. Les Dockerfiles sont ici, et non dans `backend/` et `backoffice/`, parce qu'ils décrivent l'empaquetage de la recette et non le code des applications.

## Secrets et variables (R14)

- **Secret du client du cœur** : `fidju_backend_client_secret`, fichier de `/opt/fidju/secrets` créé **vide** par `deployer.sh` s'il manque, rempli par un humain (`keycloak/generer-secret-coeur.sh`), monté dans Keycloak et dans le cœur. Voir « Client du cœur (`fidju-backend`) ».
- **Mots de passe** : `postgres_password` (superutilisateur), `keycloak_db_password` (rôle `keycloak` de PostgreSQL), `keycloak_admin_password` (compte d'amorçage de Keycloak), `fidju_db_migration_password` et `fidju_db_app_password` (rôles du cœur, voir « PostgreSQL »). Ce sont des fichiers de `/opt/fidju/secrets` sur le serveur (dossier `0700`), générés par `infra/scripts/preparer-deploiement.sh`, montés en secrets Docker sous `/run/secrets`. PostgreSQL les lit par `POSTGRES_PASSWORD_FILE`. Keycloak ne sait pas lire un fichier : `keycloak/demarrer.sh` les lit et les exporte pour le seul processus Keycloak. Aucun n'apparaît dans `compose.yaml`, dans `.env` ni dans `docker inspect`.
- **Variables** : `FIDJU_DOMAIN`, `FIDJU_CORE_IMAGE`, `FIDJU_BACKOFFICE_IMAGE`, `FIDJU_CARTE_IMAGE`, `FIDJU_SECRETS_DIR`, `FIDJU_OSRM_EXTRACT_URL`, toutes obligatoires (`${VAR:?}`), listées dans `.env.example`. Sur le serveur, `.env` est écrit par le workflow à chaque déploiement. Il ne sert qu'à l'interpolation de `compose.yaml` : chaque service reçoit ses seules variables, nommées dans son bloc `environment`.
- **Secrets GitHub** : `RECETTE_HOST`, `RECETTE_SSH_KEY`, `RECETTE_KNOWN_HOSTS`, saisis par le product owner (fiche de déploiement). Le jeton GHCR est le jeton éphémère du workflow (`GITHUB_TOKEN`), passé par l'entrée standard et utilisé dans un dossier de configuration Docker temporaire.

## Keycloak (royaume de recette)

Royaume `fidju` importé au premier démarrage depuis `keycloak/realm-fidju-recette.json`, fichier distinct du royaume de développement. `infra/scripts/controler-royaume-recette.sh` le contrôle en CI : HTTPS exigé partout, aucun compte, aucun client `-dev`, aucune connexion directe par mot de passe, rôles restreints par client, journaux activés.

Contenu de cette première version :

- rôles de royaume du contrat (`x-roles`) ; rôle par défaut `default-roles-fidju` déclaré, sans rôle ajouté par le fichier. **Limite de Keycloak, vérifiée sur Keycloak 26.7.5** : à l'import, Keycloak ajoute d'office `offline_access`, `uma_authorization`, `view-profile` et `manage-account` au rôle par défaut, quoi que dise le fichier. `keycloak/demarrer.sh` les retire à chaque démarrage (ci-dessous) ;
- connexion par adresse électronique refusée (C21), inscription libre et réinitialisation par courriel fermées, blocage progressif après 10 échecs, jetons d'accès de 5 minutes, rotation des jetons de renouvellement ;
- **journaux de connexion et d'administration activés (R18)**, gardés **90 jours** (proposition du registre, T9 : à confirmer par l'agent `conformite` et à porter au registre). Ils sont enregistrés dans la base `keycloak` et consultables dans la console, onglet « Events ».

### Connexion au back-office (L1-ACC-02, décision du product owner du 30 octobre 2026)

Le royaume n'est importé que s'il n'existe pas : sur le serveur, il existe déjà, sans client. Ajouter un client au seul fichier ne suffirait donc pas. `keycloak/demarrer.sh` règle le royaume `fidju` **à chaque démarrage**, de façon idempotente, avec le compte de service temporaire (« Choix » ci-dessus). Les réglages s'appliquent de la même façon à un royaume déjà importé et à une base neuve, juste après l'import. Ils sont faits dans cet ordre, pour qu'aucune connexion au back-office ne soit possible sans second facteur, même pendant le premier démarrage :

1. **Rôle par défaut vide** : `default-roles-fidju` ne contient plus rien, ni `offline_access`, ni `uma_authorization`, ni les rôles de la console de compte (C20, C21). Aucun rôle n'est donné d'office à un compte.
2. **Rôle technique `fidju-double-facteur`**, contenu dans `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` et `ADMIN`, et dans eux seuls. Une condition de flux de Keycloak ne porte que sur un rôle, et les conditions d'un sous-flux s'additionnent (ET) : ce rôle contenu dans les quatre en fait une seule condition. On ne l'attribue jamais directement. **Limite** : Keycloak étend la portée d'un client aux rôles contenus dans ceux qu'elle cite. Ce rôle figure donc dans `realm_access.roles` des jetons du back-office. Le cœur ne retient que les sept rôles du contrat (`KeycloakRoleConverter`) et l'ignore, ce que la CI vérifie.
3. **Double facteur exigé par le flux de connexion (ADR 0020, #50)** pour tout compte qui porte un rôle du back-office, quel que soit le client. Les flux `fidju-navigateur-otp-back-office` (copie de « browser ») et `fidju-direct-otp-back-office` (copie de « direct grant ») sont liés au royaume. Leur sous-flux du second facteur a une seule condition, « Condition - user role » sur `fidju-double-facteur`. La condition « user configured » y est désactivée : sans cela, un compte non enrôlé passerait sans code (B10). L'OTP y est une étape requise, et WebAuthn et les codes de secours y restent désactivés. Un compte du back-office sans OTP doit l'enrôler à sa première connexion (action requise `CONFIGURE_TOTP`, activée). Retirer son OTP ne dispense de rien, et la console de compte reste fermée par le frontal (C21). Un chauffeur (`DRIVER`, ADR 0010) n'a pas d'OTP. Politique OTP du fichier : TOTP, HMAC-SHA1, 6 chiffres, 30 s. **Limite** : la condition est lue à la connexion. Une session ouverte sans OTP (par exemple celle d'un chauffeur) qui reçoit ensuite un rôle du back-office reste valable jusqu'à son expiration. Après l'ajout d'un tel rôle à un compte existant, fermer ses sessions : console, **Users**, le compte, onglet **Sessions**, **Sign out**.
4. **Client `fidju-backoffice`** :

   | Réglage | Valeur |
   | --- | --- |
   | Type | public, sans secret (application dans le navigateur) |
   | Flux | code d'autorisation seul, PKCE `S256` obligatoire ; ni implicite, ni connexion directe par mot de passe, ni compte de service, ni appareil, ni CIBA, ni échange de jetons |
   | Adresse de retour | `https://<FIDJU_DOMAIN>/` exactement (C75, revue de la PR #101 ; celle du back-office de la PR #99) |
   | Origine admise (CORS) | `https://<FIDJU_DOMAIN>` |
   | Retour après déconnexion | `https://<FIDJU_DOMAIN>/` exactement (C75) |
   | Audience | `fidju-backend` (mappeur `audience-fidju-backend`, audience écrite telle quelle : elle ne dépend pas de l'existence du client `fidju-backend`, créé seulement quand son secret est posé, voir « Client du cœur ») |
   | Portée de rôles | `fullScopeAllowed: false`, rôles `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN` seuls (#50) |
   | Flux de connexion | ceux du royaume : aucun flux propre au client (`authenticationFlowBindingOverrides` vidé) |
   | Mappeurs | l'audience seule : tout autre mappeur ajouté dans la console est supprimé |
   | Portées de client | `acr`, `basic`, `profile`, `roles`, `web-origins` ; aucune portée facultative, ni `offline_access`, ni `email` (C67, revue de la PR #99). Le back-office demande `openid profile` |
   | Durées de session | **30 minutes sans activité, 10 heures au plus** (C62, revue de la PR #99 ; décision écrite du product owner, PR #101), explicites sur le client (`client.session.idle.timeout` 1800, `client.session.max.lifespan` 36000) **et** sur le royaume (`ssoSessionIdleTimeout` 1800, `ssoSessionMaxLifespan` 36000), en tête de `keycloak/demarrer.sh` (C69, revue de la PR #101) : Keycloak borne les valeurs d'un client par celles du royaume. Quand le royaume passera à 12 heures pour la tablette (ADR 0021), le back-office gardera ses 10 heures. La CI exige ces quatre valeurs et un jeton de renouvellement de 1800 s |
   | Jetons de renouvellement | rotation à chaque usage, sans réutilisation (`revokeRefreshToken`, `refreshTokenMaxReuse: 0`, fichier du royaume) |

   `FIDJU_DOMAIN` arrive à Keycloak par `compose.yaml` (en CI : `localhost`).

**Le script fait foi.** Un changement fait à la main dans la console sur ces réglages est défait au déploiement suivant. Le client n'est pas écrit dans `realm-fidju-recette.json` : ses adresses dépendent du domaine, et deux descriptions du même client finiraient par diverger. Sur une base neuve, le script le crée juste après l'import, comme il le fait sur le serveur.

**Royaume : mots de passe, profil, actions requises** (revue de la PR #101) :

- politique de mot de passe `length(12) and notUsername and notEmail and passwordHistory(3)` (C73) ;
- profil utilisateur remplacé en entier (C72, C21) : nom d'utilisateur, prénom, nom et adresse électronique modifiables par l'administrateur seul ; prénom et nom exigés de l'administrateur à la création, donc jamais demandés à l'utilisateur ; adresse électronique facultative (minimisation ; aucun écran ne la demande, ni au back-office ni sur la tablette) ; attributs non déclarés refusés (`unmanagedAttributePolicy` absent). L'écran « Mettre à jour le profil » (`kc_action=UPDATE_PROFILE`) n'a donc plus rien de modifiable ;
- action requise « Delete Credential » (`delete_credential`, nom vérifié sur Keycloak 26.7.5) désactivée (C74) : personne ne retire son OTP par une action lancée depuis une application.

**Comptes du back-office.** Ils se créent à la main, dans la console d'administration, par le tunnel SSH. Gestes : `docs/backlog/actions/recette-compte-backoffice.md`. Aucun compte n'est écrit dans le dépôt.

**Cœur.** `compose.yaml` donne au service `coeur` l'émetteur public `https://<FIDJU_DOMAIN>/auth/realms/fidju` (celui que Keycloak écrit dans les jetons), l'adresse interne des clés (`http://keycloak:8080/auth/realms/fidju/protocol/openid-connect/certs`, sans repasser par le frontal) et l'audience `fidju-backend`. Le client `fidju-backoffice` et ses quatre rôles figurent déjà dans `backend/src/main/resources/application.yml`.

**Frontal et en-têtes.** Le back-office et Keycloak partagent l'origine `https://<FIDJU_DOMAIN>`. Le flux par redirection passe par `/auth/realms/fidju/protocol/openid-connect/auth`, les pages de connexion et d'enrôlement sous `/auth/realms/fidju/login-actions/`, le point de jeton et la déconnexion sous `/auth/realms/fidju/protocol/openid-connect/`, et les ressources des pages sous `/auth/resources/`. Le frontal ne ferme aucun de ces chemins.

Sur le seul bloc du back-office, jamais sur `/auth/*` où Keycloak pose sa propre politique, le frontal ajoute (C65, revue de la PR #99) :

- `Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'; frame-src 'none'; worker-src 'self'` : les appels au cœur (`/api`) et à Keycloak (`/auth`) restent sur la même origine. Aucun script en ligne : le back-office désactive l'insertion du CSS critique, qui en produisait un ;
- `Permissions-Policy: geolocation=(), camera=(), microphone=()` ;
- `Cross-Origin-Opener-Policy: same-origin`, sans effet sur la connexion par redirection de la page entière.

**Limite à prévoir pour la carte (agent `backoffice`)** : MapLibre GL crée par défaut son fil de calcul depuis une adresse `blob:`, refusée par `worker-src 'self'`, et des tuiles servies par une autre origine seraient refusées par `connect-src` et `img-src`. Il faudra la version de MapLibre prévue pour une CSP stricte (fil de calcul servi par le back-office), et des tuiles servies par la même origine, ou une CSP élargie à leur seule origine. Les tuiles et les glyphes sont désormais servis par la recette elle-même, sous `/carte/` (« Fond de carte » ci-dessous) : la CSP du back-office reste inchangée.

**Journal d'accès du frontal (C61 et C70, revues des PR #99 et #101).** Caddy filtre les paramètres OIDC dans l'adresse demandée (`request>uri`), dans l'en-tête `Referer`, et dans l'en-tête `Location` des réponses (`resp_headers>Location`, redirection de Keycloak vers le back-office après le mot de passe, l'OTP ou par la session ouverte) : `id_token_hint` (jeton d'identité de la déconnexion) est supprimé ; `code`, `state` et `session_state` sont remplacés par `REDACTED`. Le numéro complet du client, paramètre `customerPhone` de `GET /api/v1/rides` (L1-RID-02), est lui aussi remplacé par `REDACTED` dans l'adresse demandée et dans `Referer` (C8, revue du contrat d'API v1 : pas de numéro de téléphone complet dans les journaux). Les en-têtes `Authorization` et `Cookie` étaient déjà masqués par Caddy. En CI, `verifier.sh --journal-compose` le contrôle avec des valeurs repérables, dont une demande `prompt=none` (redirection `error=login_required&state=…`), et `essayer-connexion-backoffice.sh --journal-compose` cherche dans le journal le vrai code obtenu, le jeton d'identité et les jetons d'accès.

`Referrer-Policy: strict-origin-when-cross-origin` et HSTS ne gênent pas les redirections. Contrainte pour l'agent `backoffice` : les pages du back-office sont servies avec `X-Frame-Options: DENY`. La connexion se fait donc par redirection de la page entière (flux par code avec PKCE), sans vérification silencieuse dans un cadre caché (« silent check-sso », iframe de l'état de session) : un tel cadre, servi par le back-office, serait refusé par le navigateur.

**Clients encore à venir** : `fidju-driver-app` (avec la durée de session de la tablette, ADR 0021) et les tablettes, avec les pull requests qui branchent l'app chauffeur et les passagers sur la recette. Le client `fidju-backend` du cœur existe dès que son secret est posé : voir « Client du cœur (`fidju-backend`) ».

Pour reprendre une nouvelle version du fichier du royaume en recette (données fictives), supprimer le royaume depuis la console, puis redéployer. Les comptes créés à la main sont alors perdus.

### Connexion du chauffeur (issue #294, ADR 0055 et 0065)

- **Thème et politique CSP** : `keycloak/themes/fidju/login/` est monté dans Keycloak ; `keycloak/demarrer.sh` règle à chaque démarrage `loginTheme` et `browserSecurityHeaders` du royaume `fidju` (fonction `csp_connexion`). La politique limite les sous-ressources à `https://<domaine>/auth/resources/` et `form-action` au royaume et au schéma privé `sn.fidju.chauffeur:` : sans lui, Chrome refuserait le retour vers l'app après l'envoi du formulaire.
- **Clients de tablette** : un client `fidju-tablette-<identifiant>` par tablette, créé par un technicien avec `infra/scripts/enroler-tablette.sh` (voir `infra/README.md`), qui accepte l'identifiant de la fiche du back-office, `fidju-tablette-<UUID>`, ou l'`<UUID>` seul ; pas à pas : `docs/backlog/actions/recette-enrolement-telephone-test.md` : jeton signé ES256 (ADR 0040), code d'autorisation avec PKCE S256, retour `sn.fidju.chauffeur:/retour` exact, ni connexion directe ni flux implicite, **compte de service non activé** (ADR 0065), portée limitée au rôle `DRIVER`. Le royaume importé ne contient aucun client de tablette.
- **Contrôles** : `infra/scripts/controler-royaume-recette.sh` (fichier du royaume), `verifier.sh` (en-têtes de la page de connexion, thème, ressources) et, en CI seulement, `infra/scripts/essayer-connexion-chauffeur.sh`. Contre le serveur de recette en ligne, seul `verifier.sh` se lance : l'autre crée des comptes d'essai.
- **Reste à vérifier sur le serveur de recette** par un humain, après la mise en ligne : l'en-tête CSP réellement servi (`curl -sI` sur la page de connexion), puis une connexion sur une vraie vue web Android (retour vers l'app, aucun refus de `form-action` dans la console).
- **Durées de session** : celles de l'ADR 0021 ne sont pas réglées ici (le royaume reste plafonné à 10 h).

### Connexion du passager par ticket (L1-ACC-01, issue #669 partie 2b, ADR 0077 et 0086)

Le passager n'a ni mot de passe ni page de connexion : le cœur, après avoir vérifié le code reçu par SMS, présente à Keycloak un ticket signé (ES256, 60 s, usage unique) et reçoit les jetons. L'extension qui le vérifie est dans `infra/keycloak/extension-ticket/`.

- **Image** : `infra/recette/images/image-keycloak.sh` construit l'image (Keycloak 26.7.5 épinglé par empreinte plus le jar, tests de l'extension dans la construction) et la publie sur GHCR, `ghcr.io/<propriétaire>/fidju-keycloak`, avec l'étiquette `source-<empreinte des sources de l'extension>` : mêmes sources, même image, même empreinte. Le workflow « Recette » la lance (comme le cœur, le back-office et la carte), écrit `FIDJU_KEYCLOAK_IMAGE` dans `.env` et `deployer.sh` exige l'empreinte. Un changement de `infra/keycloak/extension-ticket/` déclenche aussi le workflow.
- **Réglages rejoués à chaque démarrage** par `keycloak/demarrer.sh`, sur le royaume déjà en service comme sur un royaume neuf, sans réimport : client `fidju-passenger-app` (public, aucune autre voie que le ticket, `fullScopeAllowed` faux, rôles `PASSENGER` et `offline_access` seulement), flux `fidju-ticket-passager` (une seule exécution de l'authentificateur) lié à la connexion directe du client, session hors ligne de 30 jours d'inactivité et 90 jours au plus, jeton de renouvellement à usage unique, journal des connexions gardé 90 jours en base. Le plafond de 10 h du back-office et les sessions des chauffeurs ne changent pas. `offline_access` est retiré de tous les autres clients (dont `admin-cli`, ce qui ferme la fenêtre du premier import : aucun jeton long par ce client) et des portées facultatives par défaut du royaume ; `PASSENGER` ni `offline_access` ne sont donnés d'office à un compte (rôle par défaut vide).
- **Sans clé publique sur le serveur, le déploiement réussit et tout ticket est refusé.** La clé publique est le fichier `/opt/fidju/secrets/passenger_ticket_public_keys`, monté comme secret Docker. `deployer.sh` le crée **vide** s'il manque ; vide, `demarrer.sh` n'enregistre aucune clé et l'extension refuse tout ticket (fermée par défaut). Le déploiement écrit alors une annotation d'avertissement « Ticket passager : aucune clé acceptée », sans échouer. Un humain génère la paire sur le serveur avec `keycloak/generer-cle-ticket.sh` (fiche `docs/backlog/actions/recette-cle-ticket-passager.md`) : la clé privée reste sur le serveur dans `/opt/fidju/secrets/passenger_ticket_private_key`, la clé publique est écrite dans le fichier ci-dessus, et Keycloak redémarre.
- **Prénom et nom facultatifs** pour tous les comptes : un passager est créé sans nom (sinon Keycloak refuse « Account is not fully set up »). Keycloak ne sait pas rendre un attribut obligatoire selon le rôle du compte visé, donc la règle « prénom et nom obligatoires pour le personnel » ne peut plus être portée par le profil ; elle devient une règle de procédure, à valider (voir les questions de la pull request).
- **Journal du conteneur** : l'écouteur `jboss-logging` est retiré du royaume (`eventsListeners` vide). Il écrivait au journal du conteneur chaque événement de connexion, avec l'adresse IP et l'identifiant, et Docker ne purge pas par âge (10 Mo, 5 fichiers). Les événements restent en base 90 jours, consultables dans la console. Contrepartie : les échecs de connexion ne sont plus lisibles dans `docker logs keycloak` ; à revoir avec Loki.
- **Adresse IP du passager** : Keycloak ne voit que l'adresse du cœur. Le cœur doit envoyer `X-Forwarded-For: <adresse du passager>` sur l'appel au point de jeton ; Keycloak la prend (`KC_PROXY_HEADERS=xforwarded`) comme adresse de l'événement. Cet en-tête est falsifiable tant que `KC_PROXY_TRUSTED_ADDRESSES` n'est pas réglé (plage fixe du réseau `public`) ; partie `backend` et décision à prendre.
- **Pas de limite de débit sur le point de jeton** : elle demande le module `caddy-ratelimit` (voir « Reste à faire », C12, #28) et aucune valeur n'est décidée pour ce point. Les appels du cœur vers Keycloak passent par le réseau interne, sans le frontal.
- **Contrôles** : `infra/scripts/controler-royaume-recette.sh` (fichier du royaume) et, en CI, `infra/scripts/essayer-connexion-passager-recette.sh`, qui lance le VRAI `demarrer.sh` et le VRAI royaume dans deux lignées : royaume neuf avec la version de la branche, et royaume déjà en service par la version de `main` (comptes, session de chauffeur, client de tablette, rôle `OPERATOR`) puis mis à jour sans réimport. Sans clé : démarrage réussi, tout ticket refusé ; deux passages de suite identiques ; avec clé : passager sans nom, session hors ligne, renouvellement à usage unique, refus du mot de passe, du chauffeur et du back-office, double facteur du back-office et clients `fidju-tablette-*` inchangés ; ni ticket, ni jeton, ni numéro dans les journaux.

### Client du cœur (`fidju-backend`) : comptes réels (L1-ACC-02, #702 ; C22, #52)

Le cœur administre les comptes du royaume `fidju` (création, rôles, désactivation, sessions) par l'API d'administration de Keycloak, avec le **compte de service** du client confidentiel `fidju-backend`. Tant que son secret n'est pas posé sur le serveur, le cœur garde le **faux annuaire** en mémoire : un compte créé au back-office n'existe pas dans Keycloak et personne ne peut s'y connecter. Geste du titulaire : `docs/backlog/actions/recette-secret-coeur-keycloak.md`.

**Le secret** est le fichier `/opt/fidju/secrets/fidju_backend_client_secret`, créé **vide** par `deployer.sh` s'il manque (jamais touché s'il existe). Rempli sur le serveur par `keycloak/generer-secret-coeur.sh` : 256 bits tirés par `openssl`, écrits sur place (même inode que le montage), 0444, jamais affichés, jamais passés en argument, jamais copiés ailleurs. Un secret déjà posé n'est jamais remplacé en silence (`--remplacer` pour la rotation, `--fermer` pour l'urgence). Le secret ne sort jamais du serveur : ni lui, ni sa copie ne figurent dans GitHub, le dépôt, un journal ou une conversation.

**Mécanisme : un secret, deux lecteurs, un seul fichier.**

| Lecteur | Ce qu'il fait du fichier |
| --- | --- |
| Keycloak (`keycloak/demarrer.sh`, à **chaque démarrage**) | fichier vide ou absent (secret jamais posé) ou valeur réservée `FERME` (geste d'urgence) : aucun client actif (client inexistant : rien n'est créé ; client existant : désactivé et son secret remplacé par un aléa), fait **en tête** des réglages, avant toute autre étape ; fichier posé : client `fidju-backend` écrit désactivé, réglé, ses droits relus et comparés à la liste voulue, puis activé en dernier ; fichier illisible ou non lisible par Keycloak : client désactivé et ligne `ATTENTION` (distincte pour chaque cas), qui fait échouer le déploiement |
| Cœur (`coeur/demarrer.sh`, à **chaque démarrage du conteneur**) | fichier vide, absent ou fait de blancs (secret **jamais posé**) : `FIDJU_KC_ADMIN_PROVIDER=fake`, comme avant (avertissement du cœur au démarrage) ; fichier posé **ou fermé (`FERME`)** : `FIDJU_KC_ADMIN_PROVIDER=keycloak` et `FIDJU_KC_ADMIN_SERVER_URL=http://keycloak:8080/auth`. Le secret lui-même n'est ni lu ni exporté par ce script : Spring le lit dans le fichier monté sous le nom de sa propriété (`fidju.account.keycloak-admin.client-secret`, `configtree`, même mécanisme que les mots de passe de la base) |

Le choix du fournisseur découle donc de la **présence du secret au démarrage du conteneur**, et non d'une variable écrite par un déploiement : un `docker compose restart coeur`, un `up` fait à la main ou un redémarrage du serveur donnent le même résultat qu'un déploiement. Un fichier posé après le dernier démarrage n'est vu qu'au démarrage suivant du cœur (et de Keycloak) : `generer-secret-coeur.sh` redémarre les deux, Keycloak d'abord.

**Priorité du secret monté.** Le secret monté par `configtree` (importé par `SPRING_CONFIG_IMPORT`, qui vient d'une variable d'environnement : les sources importées passent avant les fichiers `application*.yml`) l'emporte sur `client-secret: ${FIDJU_KC_BACKEND_CLIENT_SECRET:}` de `application.yml` (valeur vide par défaut). La CI le prouve avec le vrai cœur : démarré en mode `keycloak` sans variable `FIDJU_KC_BACKEND_CLIENT_SECRET`, il ne démarre que si le secret monté arrive non vide (sans quoi : « client-secret … est obligatoire avec le fournisseur keycloak »). **Fichier vide** : il arrive au cœur comme un secret vide ; le cœur forcé en mode `keycloak` avec ce fichier refuse de démarrer et nomme la propriété (essayé en CI) ; avec le choix du démarrage, un fichier vide donne le faux annuaire et le cœur démarre. Le fichier ne doit pas se terminer par un retour à la ligne : le cœur le lit tel quel, Keycloak aurait un secret différent. `demarrer.sh` le refuse (« illisible »), comme tout autre caractère que lettres, chiffres, `_` et `-`.

**Ordre de démarrage.** Le cœur n'appelle Keycloak qu'au **premier appel d'administration** (jeton de service demandé à ce moment, oublié sur un `401`) : il peut démarrer avant que `demarrer.sh` ait créé le client, sans mourir. Seul un appel d'administration fait avant la fin des réglages (quelques minutes après un déploiement) échoue, en erreur serveur, et le suivant réussit. Aucune dépendance supplémentaire n'a été ajoutée entre les services.

**Réglages du client**, rejoués à chaque démarrage de Keycloak (un changement fait dans la console est défait au déploiement suivant) :

| Réglage | Valeur |
| --- | --- |
| Type | confidentiel, authentification par secret (`client-secret`) ; secret = le fichier |
| Flux | **compte de service seul** (`client_credentials`) ; ni code d'autorisation, ni implicite, ni connexion directe par mot de passe, ni autorisations fines, ni appareil, ni CIBA, ni échange de jetons ; aucun jeton de renouvellement pour le compte de service ; aucune adresse de retour, aucune origine |
| Portée de rôles | `fullScopeAllowed: false` ; aucun rôle de royaume dans la portée ; rôles `manage-users` et `view-users` de `realm-management` dans la portée, et eux seuls |
| Portées de client | `acr`, `basic`, `roles` (et `service_account` de Keycloak) ; aucune facultative, donc ni `offline_access` ; aucun mappeur sur le client |
| Droits du compte de service | `manage-users` et `view-users` du client `realm-management` attribués, **et rien d'autre** (`view-users` est un rôle composite de Keycloak : le jeton porte donc aussi `query-users` et `query-groups`, quatre rôles effectifs en tout) : aucun rôle de royaume hors le rôle par défaut (vide), donc aucun rôle de l'application (`ADMIN`, `DRIVER`…) ; aucun rôle d'un autre client ; aucun groupe. Un droit ajouté à la main est retiré au démarrage suivant. |
| Jeton | durée de 300 secondes (`access.token.lifespan`), fixée dans le client |
| Sans secret | client inexistant, ou désactivé avec un secret remplacé par un aléa : l'ancien secret ne vaut plus rien, même si quelqu'un réactive le client |

**Pourquoi ces deux droits.** Ce sont ceux que le code du cœur emploie (`KeycloakHttpAdmin`, package `sn.fidju.account`) : `manage-users` pour créer un compte (`POST users`), attribuer et retirer des rôles (`POST` et `DELETE role-mappings/realm`), modifier (`PUT users/{id}`), désactiver, révoquer les sessions (`POST users/{id}/logout`) et supprimer ; `view-users` pour chercher par nom exact (`GET users?exact=true`), lire un compte, ses rôles effectifs et les rôles attribuables (`role-mappings/realm/available`, qui évite `view-realm`). `view-realm`, `realm-admin`, `impersonation`, `manage-clients`, `manage-realm` ne sont pas donnés ; `controler-royaume-recette.sh` refuse leur présence dans le code de `demarrer.sh`. **Limite connue (C22)** : `manage-users` permet d'administrer *tous* les comptes du royaume, y compris leur attribuer le rôle `ADMIN` ou réinitialiser un mot de passe. Le secret vaut donc administration des comptes : c'est pourquoi il ne quitte jamais le serveur. Les permissions fines d'administration de Keycloak 26 (restreindre les rôles attribuables) ne sont pas branchées ici.

**Audience.** Le mappeur `audience-fidju-backend` (audience écrite telle quelle, `included.custom.audience`) des clients `fidju-backoffice` et `fidju-passenger-app` ne dépend pas de l'existence du client `fidju-backend` : la CI le vérifie une fois le client créé (jeton d'exemple du back-office : `aud` contient `fidju-backend`).

**Journal.** Ni le secret ni le jeton ne figurent dans les journaux : `demarrer.sh` envoie le secret dans le corps JSON lu par `kcadm` sur son entrée standard, jamais dans une option (`-s secret=…` le montrerait dans `ps`). La CI relève les lignes de commande des processus de Keycloak pendant la pose du secret, cherche le secret dans tous les journaux, dans la configuration des conteneurs et dans les événements d'administration de Keycloak.

**Déploiement.** `deployer.sh` crée le fichier vide s'il manque, puis, après les réglages de Keycloak, annonce l'état dans le journal du job et dans le résumé de l'exécution (section « Administration des comptes (cœur) ») :

| État | Ce que fait le déploiement |
| --- | --- |
| Secret absent | réussit ; annotation « Cœur : faux annuaire des comptes » ; comportement d'avant |
| Secret posé | demande un **vrai jeton de service** à Keycloak (`verifier-client-coeur.sh`, par la boucle locale du serveur). Accepté : réussit. Refusé (secret différent de celui que Keycloak a retenu, client absent ou désactivé) : **échoue**, avec la cause lisible dans le journal et en annotation |
| Secret fermé (`FERME`) | réussit ; annotation « Cœur : client fidju-backend fermé » ; la preuve de fermeture (jeton refusé) est redemandée, et une fermeture sans effet fait échouer le déploiement |
| Secret illisible ou fichier non lisible | échoue (ligne `ATTENTION` de `demarrer.sh`), client désactivé |

**Rotation et urgence (C22).** Rotation : `generer-secret-coeur.sh --remplacer` (nouveau secret, Keycloak puis cœur redémarrés, ancien secret refusé dès le redémarrage de Keycloak). Secret soupçonné : `generer-secret-coeur.sh --fermer` (le fichier reçoit la valeur réservée `FERME`, le client est désactivé, le cœur **reste en mode Keycloak** et ses appels d'administration échouent : le faux annuaire répondrait « réussi » au retrait d'un rôle `ADMIN` que Keycloak garde ; le script finit par une preuve : jeton refusé, ancien secret refusé), puis le script sans option pour en poser un autre. Les deux gestes, et la pose, sont **rejouables** : après un échec ou une coupure, relancer le script refait les redémarrages et les contrôles. Le faux annuaire ne reste que pour un secret **jamais posé**. La valeur `FERME` ne peut jamais servir de secret : un secret posé compte au moins 32 caractères, et le client fermé reçoit un aléa. Pas à pas : fiche `docs/backlog/actions/recette-secret-coeur-keycloak.md`. Un jeton déjà émis reste valable jusqu'à son expiration (5 minutes).

**Comptes créés avec le faux annuaire.** Voir la fiche (section « Les comptes créés avant ce geste »). Le faux annuaire ne crée rien dans Keycloak : ces comptes n'existent que dans la base du cœur. Rien n'est supprimé automatiquement.

**Contrôles.** `infra/scripts/tester-client-coeur-demarrer.sh` (logique des deux scripts, sans Keycloak, essayé par les jobs « Pile de recette » et « Client du cœur en recette »), `controler-royaume-recette.sh` (aucun client `fidju-backend` ni compte de service dans le fichier du royaume ; valeurs des droits dans `demarrer.sh`) et, en CI seulement, le job « Client du cœur en recette » (`infra/scripts/essayer-client-coeur-recette.sh`, sur le vrai `demarrer.sh`, le vrai Keycloak et le vrai cœur, sans frontal) : démarrage sans secret (rien ne change : faux annuaire, aucun client actif, fichier vide forcé en mode `keycloak` refusé par le cœur) ; pose du secret par le vrai script du serveur ; client exactement réglé ; jeton de service et ses revendications ; suite d'appels du cœur (créer un compte, lui donner `DRIVER`, le chercher, le désactiver, révoquer ses sessions, retirer le rôle, le supprimer) ; **refus** attendus (usurper l'identité d'un compte, créer un client, lire le secret d'un client, modifier un autre client, modifier le royaume, créer un rôle, lire le journal des événements, administrer le royaume `master`, flux mot de passe, `offline_access`, échange de jetons avec usurpation, flux appareil, mauvais secret) ; droits ajoutés à la main (`realm-admin`, rôle `ADMIN`, flux ouverts, mappeur, portée facultative, groupe) retirés au redémarrage ; rotation ; geste d'urgence ; mauvais secret, client absent et secret illisible. **Non essayé en CI** : un appel de bout en bout du cœur par un compte `ADMIN` du back-office (le jeton `ADMIN` exige le code du second facteur) ; la fiche demande donc au titulaire de créer un compte d'essai depuis le back-office et de le voir dans la console.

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
- **Journal du serveur (L1-RID-05, `docs/conception/anonymisation-courses.md` §2.4).** Le serveur est lancé avec `-c log_error_verbosity=terse` (commande du service `postgres`, `compose.yaml`) : réglage du **serveur**, donc valable pour toutes les sessions, cœur, migrations Flyway et Keycloak, sans que chaque client ait à le poser. Raison : par défaut, une violation de contrainte de vérification écrit au journal une ligne `DETAIL: Failing row contains (…)` avec toutes les valeurs de la ligne refusée (numéro, nom, coordonnées du client). En `terse`, les lignes `DETAIL`, `HINT`, `QUERY` et `CONTEXT` disparaissent ; restent le message d'erreur (nom de la contrainte) et le texte de l'instruction. Limite : avec le protocole simple, une valeur écrite en littéral dans l'instruction (`INSERT … VALUES ('…')`) reste dans cette ligne `STATEMENT` ; le cœur (JDBC) et Keycloak lient leurs valeurs en paramètres, qui ne sont décrits que dans `DETAIL`. Une ligne écrite avant ce réglage reste au journal jusqu'à sa rotation. Les autres réglages de la commande (`timescaledb.telemetry_level`, `shared_buffers`) et l'image (TimescaleDB préchargé) sont inchangés. Preuve : `infra/scripts/verifier-journal-postgres.sh` (voir « Vérifier »).
- **Durée du journal du serveur.** Le journal de PostgreSQL va sur la sortie d'erreur du conteneur, reprise par le pilote `json-file` du démon Docker, comme celle de tous les autres conteneurs de la recette : 10 Mo et 5 fichiers par conteneur (`/etc/docker/daemon.json`, posé par `preparer-serveur.sh`), soit au plus 50 Mo de journal PostgreSQL, les lignes les plus anciennes étant écrasées par rotation. **Ce plafond est en taille, pas en durée** : le pilote `json-file` n'expire pas par âge, et rien dans l'existant ne garantit « au plus 30 jours ». Un journal peu bavard garde ses lignes plus de 30 jours ; un journal très bavard les perd plus tôt. Le journal d'un conteneur est supprimé avec le conteneur (recréé quand sa configuration ou son image change). L'alignement sur les 30 jours des journaux techniques reste donc à obtenir par une mesure de durée (collecteur de journaux avec purge à 30 jours, avec la supervision Loki prévue, ou fichier à rotation quotidienne purgé par date) : écart signalé dans la pull request, non masqué.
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

## Fond de carte (L1-TRK-03, partie 2a, issue #111 ; emprise du département : L1-TRK-04, partie 1, issue #164)

Fond de carte vectoriel du département de Ziguinchor, servi par la recette elle-même, à la même origine que le back-office : l'édition de la zone de service (« Tarifs et zones ») puis la flotte en direct (L1-TRK-01) l'utilisent. Aucun navigateur n'appelle de service de carte tiers (registre des traitements, « Cartographie » ; dossier de conception §4 et §7).

### Ce qui est servi

| Adresse | Contenu | Cache |
| --- | --- | --- |
| `/carte/ziguinchor.pmtiles` | tuiles vectorielles (schéma Protomaps v4), zooms 0 à 15, lues par plages (`Range`, réponses 206) | `public, max-age=3600`, ETag |
| `/carte/polices/{fontstack}/{range}.pbf` | glyphes des libellés (quartiers, voies) ; toute pile de polices reçoit le même jeu (police GoNotoKurrent) ; une plage absente du jeu reçoit une plage vide (200) | `public, max-age=604800` |
| `/carte/source.json` | provenance : build, date des données OSM, emprise, nombre de tuiles (présentes et demandées), taille, empreinte SHA-256, attribution | `no-cache` |
| `/carte/LICENCES.txt` | licences et attribution | `no-cache` |
| `/carte/OFL.txt` | texte intégral de la SIL Open Font License 1.1, précédé de l'avis de copyright de la police | `no-cache` |

Tout autre chemin sous `/carte/` répond 404. Pas de sprites (icônes) : les icônes de points d'intérêt du style Protomaps ne s'affichent pas, le reste du fond est complet. À ajouter, auto-hébergées de la même façon, si un écran en a besoin.

Emprise : 12,34 à 12,67 N, −16,56 à −15,87 E, soit le département de Ziguinchor (relation OSM 5568936 : 12,36 à 12,65 N, −16,54 à −15,89 E, environ 70 km d'ouest en est, issue #164) avec une marge de 0,02° (environ 2 km) de chaque côté, comme l'emprise de la ville qu'elle remplace (12,50 à 12,64 N, −16,35 à −16,19 E). Le rectangle exact de la relation (`docs/cartographie/donnees/osm-ziguinchor.json` : 12,36253 à 12,64853 N, −16,53614 à −15,88908 E) tient dans l'emprise avec au moins 0,019° de marge : l'arrondi au centième rogne 0,001° à l'est, ce que la marge absorbe (essai `test_emprise_couvre_la_relation_osm`). La zone de service réellement utilisée reste la commune : l'emprise élargie sert à tracer ou importer une zone jusqu'aux limites du département (L1-TRK-04). Les tuiles des zooms 0 à 10 qui couvrent cette emprise débordent largement (Casamance, Sénégal, Afrique de l'Ouest) : la carte reste lisible en dézoomant. Le fichier garde son nom, `ziguinchor.pmtiles`.

Centre-ville : 12,57 N, −16,27 E (`CENTRE_VILLE`), centre de l'emprise attendue du rapport de couverture OSM (`docs/cartographie/couverture-osm-ziguinchor.md` : 12,52 à 12,62 N, −16,33 à −16,21 E). C'est le centre inscrit dans l'en-tête PMTiles (zoom 13) et la tuile témoin du contrôle de sortie ; le centre de la nouvelle emprise (12,505 N, −16,215 E) tomberait hors de la ville.

**Nombre de tuiles** (`tuiles_emprise`, zooms 0 à 15) : 2 816, contre 331 pour l'emprise de la ville.

| Zoom | 0 à 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 | 15 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Ville (ancienne emprise) | 1 par zoom | 2 | 2 | 2 | 4 | 6 | 20 | 63 | 224 |
| Département | 1 par zoom | 2 | 4 | 6 | 15 | 45 | 144 | 544 | 2 048 (64 × 32) |

**Taille attendue.** Mesure réelle de l'emprise de la ville (build `20261030`, workflow « Recette » du 31 octobre 2026) : 331 tuiles, 2 027 520 octets, soit 6 125 octets par tuile en moyenne. Appliquée aux 2 816 tuiles du département, cette moyenne donne environ 17,2 Mo (2 027 520 × 2 816 / 331). C'est une borne haute plutôt qu'une prévision : la moyenne mesurée comprend les tuiles des petits zooms, les plus lourdes, et des tuiles de ville, denses, alors que les 2 485 tuiles ajoutées sont toutes des zooms 9 à 15 et couvrent surtout la campagne, la mangrove et le fleuve. Les bornes de contrôle restent donc celles d'avant : 20 ko à 40 Mo pour le fichier (plus de deux fois l'estimation haute), 5 000 tuiles au plus (2 816 demandées), 50 Mo téléchargés au plus (tuiles, répertoires et surplus des lectures groupées). Glyphes : environ 4,5 Mo, inchangés. Aucune extraction réelle n'a pu être faite hors CI pour cette pull request : la taille réelle est celle du job « Pile de recette », inscrite dans son résumé (ligne « Taille réelle de ziguinchor.pmtiles », puis `source.json` complet) et dans `/carte/source.json`.

### Production du fond de carte

- **Source des tuiles** : build quotidien Protomaps (`https://build.protomaps.com/<AAAAMMJJ>.pmtiles`), issu d'OpenStreetMap, jour figé dans `carte/extraire.py` (`PROTOMAPS_BUILD`). Seules les tuiles de l'emprise sont lues, par requêtes par plages : quelques mégaoctets téléchargés, pas le planisphère (plus de 100 Go). Chaque réponse doit être une 206 avec un ETag, le même tout du long (sinon le fichier a changé en cours de route), et un `Content-Range` qui commence à l'offset demandé et couvre exactement la longueur demandée : une réponse sans ETag ou une autre plage est refusée.
- **Extraction** : `carte/extraire.py`, même logique que `pmtiles extract --bbox`, écrite avec la bibliothèque PMTiles de Protomaps (paquet Python `pmtiles` 3.8.1, licence BSD-3-Clause, installé avec `--require-hashes` depuis `carte/requirements.txt`). Contrôles de sortie : en-tête PMTiles, emprise, tuiles vectorielles, tuile du centre-ville (`CENTRE_VILLE`) présente au zoom maximal, taille entre 20 ko et 40 Mo. **Lectures groupées** : les tuiles voisines dans la source (rangées par identifiant de tuile, donc en grande partie contiguës pour une même emprise) sont lues en une seule requête par plage, avec au plus 16 Kio hors emprise entre deux tuiles et 4 Mo par lecture, comme `pmtiles extract`. Lue tuile par tuile, l'emprise de la ville prenait 85 s pour 331 tuiles (une requête par tuile) ; les 2 816 tuiles du département auraient pris de l'ordre de 12 minutes, trop près des 15 minutes de l'étape « Obtenir l'image du fond de carte » et des 30 minutes du job « Images » du workflow « Recette ». Essais sans réseau (`carte/test_extraire.py`, source et glyphes factices, emprise du département et marge, centre-ville, nombre de tuiles par zoom, tuiles des confins est et ouest gardées, tuiles hors emprise absentes, contrôles du centre-ville et de la taille, lectures groupées, lecture HTTP par plages en moins de 20 requêtes et fichier identique à l'extraction locale, refus d'une source modifiée, d'une réponse sans ETag et d'une plage décalée ou incomplète, licences et texte de l'OFL joints, reproductibilité octet pour octet), lancés par le workflow « Infra ».
- **Glyphes** : paquet npm `smp-noto-glyphs` 2.0.0 (Digital Democracy, publié avec attestation de provenance), vérifié par son empreinte d'intégrité SHA-512 figée dans `extraire.py`. Il contient les plages PBF de la police GoNotoKurrent (assemblage des Noto Sans), latin, latin étendu, arabe et autres écritures courantes ; ni CJK ni hangul.
- **Image** : `images/image-carte.sh` calcule l'empreinte des sources de la carte (`carte/Caddyfile`, `carte/extraire.py`, `carte/OFL.txt`, `carte/requirements.txt`, `images/carte.Dockerfile`, le script lui-même) et cherche `ghcr.io/<propriétaire>/fidju-carte:source-<empreinte>`. Si elle existe, elle est reprise telle quelle ; sinon, extraction puis construction de `images/carte.Dockerfile` (Caddy, même image de base que le back-office) depuis un dossier qui ne contient que le Caddyfile et les fichiers produits, et publication par le workflow « Recette ». Le déploiement la désigne ensuite par son empreinte (`FIDJU_CARTE_IMAGE`), comme le cœur et le back-office.

**Choix : extraction en CI, image publiée sur GHCR, et non téléchargement sur le serveur.**

- Le dépôt ne contient aucun fichier binaire : la carte est produite à partir du script versionné et de sources figées (build, emprise, versions et empreintes).
- Une même version des sources donne toujours la même image : l'extraction n'est faite qu'une fois, la recette ne change pas de carte à chaque fusion, et la PR qui change la carte (autre build, autre emprise) rejoue l'extraction réelle dans le job « Pile de recette », avant la fusion.
- Le déploiement reste celui d'aujourd'hui : l'image passe par GHCR avec le jeton éphémère du workflow, est épinglée par empreinte, et le retour à la version précédente n'a rien à télécharger (`nettoyer-images.sh` garde les images des deux versions). L'archive de l'opération `recevoir` (5 Mo au plus, `recette/` et `osrm/` seulement, commande imposée installée à la main) n'aurait pas pu porter la carte, et la commande imposée n'a pas à changer.
- Le serveur ne télécharge rien pour la carte, et le service `carte` n'a besoin d'aucun accès à Internet à l'exécution ; aucun déploiement ne dépend de la disponibilité de Protomaps.

**Changer de build.** Protomaps garde tous les builds de la semaine écoulée et le dernier build de chaque version du schéma (`https://docs.protomaps.com/basemaps/downloads`) ; un build plus ancien peut disparaître. L'image déjà publiée ne dépend plus de lui. Une extraction (sources de la carte modifiées, ou image `source-…` supprimée de GHCR) avec un build disparu échoue clairement (« build introuvable ») : choisir un build disponible (`https://maps.protomaps.com/builds`, de préférence le dernier d'une version du schéma, gardé plus longtemps), changer `PROTOMAPS_BUILD` par une pull request, vérifier la taille et l'emprise dans le résumé du job « Pile de recette ». Le build doit rester du schéma v4 tant que le style du back-office suit `@protomaps/basemaps` 5 ; un changement de version majeure du schéma se coordonne avec l'agent `backoffice`.

### Frontal

Bloc `handle /carte/*` du `Caddyfile`, vers le service `carte` (`carte/Caddyfile`) :

- **plages** : `file_server` répond 206 aux requêtes `Range` ; `encode` ne compresse pas `application/vnd.pmtiles` (tuiles déjà compressées en gzip), donc les plages restent exactes ; il compresse les glyphes ;
- **en-têtes** : `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'; sandbox` (ces réponses ne sont que des données), `Cross-Origin-Resource-Policy: same-origin` (lecture refusée aux autres sites), plus ceux de tout le site (HSTS, `nosniff`, `Referrer-Policy`). Pas d'en-tête CORS : seule la même origine lit ces fichiers ;
- **aucun journal d'accès** (`log_skip`) : le déplacement sur la carte produit des dizaines de requêtes, chacune avec l'adresse IP du poste, sans intérêt pour l'exploitation. Le service `carte` n'a pas de journal d'accès non plus.

**CSP du back-office : inchangée.** `connect-src 'self'` couvre la lecture des tuiles et des glyphes (`fetch` sur la même origine, dans la page ou dans le fil de calcul), `worker-src 'self'` le fil de calcul servi par le back-office, `img-src 'self' data:` le canevas. Aucune origine tierce n'est ajoutée.

### Pour l'agent `backoffice`

- **Tuiles** : `pmtiles://` + l'adresse absolue de même origine, soit `` `pmtiles://${location.origin}/carte/ziguinchor.pmtiles` `` (paquet npm `pmtiles`, `maplibregl.addProtocol('pmtiles', new Protocol().tile)`). Source de type `vector`, nom libre (par exemple `protomaps`).
- **Style** : couches du paquet npm `@protomaps/basemaps` 5.x (compatible avec le schéma v4 des builds Protomaps), par exemple `layers('protomaps', namedFlavor('light'), { lang: 'fr' })`, empaquetées dans le back-office. Ne pas renseigner `sprite` (pas d'icônes servies) ; ignorer l'événement `styleimagemissing` ou filtrer les couches d'icônes.
- **Glyphes** : `glyphs: '/carte/polices/{fontstack}/{range}.pbf'` (adresse relative à l'origine, ou `` `${location.origin}/carte/polices/{fontstack}/{range}.pbf` `` si la version de MapLibre exige une adresse absolue). Les noms de polices du style Protomaps (`Noto Sans Regular`, `Noto Sans Medium`, `Noto Sans Italic`) sont tous servis.
- **Fil de calcul** : MapLibre GL en version pour CSP stricte, fil de calcul servi par le back-office (`maplibregl.setWorkerUrl('<chemin servi par le back-office>/maplibre-gl-csp-worker.js')`, feuille `maplibre-gl.css` empaquetée) ; aucune adresse `blob:`, aucun script en ligne, aucune feuille de style ou police chargée ailleurs.
- **Vue** : centre environ 12,57 N, −16,27 E ; `maxBounds` conseillé sur l'emprise du fond de carte (−16,56, 12,34, −15,87, 12,67) ; zoom jusqu'à 18 (au-delà de 15, MapLibre agrandit les tuiles du zoom 15). Le zoom minimal et l'emprise de `MAP_VIEW` sont à ajuster par l'agent `backoffice` pour que le département tienne à 1280 px de large (L1-TRK-04, partie 2).
- **Attribution, obligatoire (ODbL)** : contrôle d'attribution de MapLibre, toujours visible, avec le texte « © les contributeurs d'OpenStreetMap » et un lien vers `https://www.openstreetmap.org/copyright` (simple lien de navigation : aucune ressource chargée). Le texte figure aussi dans `/carte/source.json` (`attribution`).
- **Hors ligne** : la carte n'est servie que par la recette ; aucune adresse de repli vers un service public de tuiles.

### Licences

- **Données** : OpenStreetMap, Open Database License 1.0. Les cartes affichées par le back-office sont une « Produced Work » : l'attribution ci-dessus doit accompagner toute carte affichée ou image extraite. Le fichier `/carte/ziguinchor.pmtiles`, lui, est un extrait de la base OpenStreetMap, **téléchargeable publiquement** (comme tout `/carte/`, sans authentification) : il est mis à disposition sous ODbL 1.0, ce que dit `LICENCES.txt`, avec « © les contributeurs d'OpenStreetMap » et l'adresse de la source (build Protomaps).
- **Glyphes** : police GoNotoKurrent-Regular, assemblage des Noto Sans par le projet go-noto-universal (« Modified Version » au sens de l'OFL), SIL Open Font License 1.1 ; glyphes PBF du paquet `smp-noto-glyphs` 2.0.0, sous licence MIT pour le paquet. `LICENCES.txt` cite les deux et reprend l'avis MIT du paquet (le paquet npm n'a pas de fichier de licence : avis repris du `LICENSE.md` de son dépôt, `digidem/styled-map-package`). Le texte intégral de l'OFL 1.1 est joint (article 2 de l'OFL) : `carte/OFL.txt`, versionné, précédé de l'avis « Copyright The Noto Project Authors (https://github.com/notofonts) », copié tel quel dans l'image et servi sous `/carte/OFL.txt`. Le texte de la licence est repris à l'identique du fichier `LICENSE` du paquet npm `@fontsource/noto-sans` 5.3.0 (empreinte d'intégrité citée dans le fichier) ; `extraire.py` refuse un `OFL.txt` incomplet.
- **Outils** : bibliothèque Python `pmtiles` (BSD-3-Clause), Caddy (Apache 2.0).

## APK de test sous `/apk/` (L1-OPS-02a, partie 2)

Page protégée qui donne aux testeurs un lien fixe par app Android : `https://recette.fidju.sn/apk/` (index), `/apk/fidju-passager-recette.apk` et `/apk/fidju-chauffeur-recette.apk`. Décision du product owner titulaire : ADR 0072, décision 4. Mode d'emploi, gestes humains et limites : `infra/docs/diffusion-apk-recette.md`.

- **Frontal** (`caddy/Caddyfile`) : authentification de base (compte `testeur`), lecture seule (GET et HEAD), aucun listage, type `application/vnd.android.package-archive`, en-têtes de sécurité, journal d'accès sans l'en-tête `Authorization` (masqué par Caddy). L'empreinte bcrypt vient du secret Docker `apk_basic_auth_hash` (fichier `/opt/fidju/secrets/apk_basic_auth_hash`), lue au chargement de la configuration.
- **Fichiers** : `/opt/fidju/apk` du serveur, monté en lecture seule sur `/srv/apk` du frontal. Le sous-dossier `versions/<numéro>-<commit>` contient une version complète ; le lien symbolique `courant` désigne la version en ligne et change par un seul `rename`. Les deux dernières versions sont gardées. `deployer.sh` crée le dossier et un secret verrouillé (`apk/acces-verrouille.hash`, le mot de passe d'origine est détruit) s'ils manquent : tant que rien n'est publié, `/apk/` refuse tout le monde.
- **Publication** : workflow `.github/workflows/apk-recette.yml`, après « Mobile » sur `main`, par l'opération `publier-apk <id>` de la commande imposée (même clé SSH et mêmes secrets `RECETTE_*` que le déploiement). `apk/generer-index.sh` écrit `index.html` et `SHA256SUMS`.
- **Contrôle** : `apk/verifier-apk.sh` (401 sans mot de passe, type, empreintes, plages 206, 405 en écriture, pas de listage, journal), lancé en CI sur la pile de recette avec un mot de passe jetable. Pas de limite de débit par adresse IP sur `/apk/` (même réserve que C12 ci-dessous) : mot de passe long et empreinte bcrypt de coût 10 (le coût 14 sans limite de débit ouvrirait un déni de service facile).

## Mise en ligne

Workflow `.github/workflows/recette.yml`, lancé **automatiquement après chaque fusion sur `main`** (décision du product owner titulaire, 26 octobre 2026, issue #74), et toujours à la main sur `main` (onglet Actions, « Recette », « Run workflow »). Gestes, suspension et coupure : fiche `docs/backlog/actions/recette-deploiement.md`, « Déploiements suivants ».

- **Filtre par chemins** : seule une fusion qui change une image ou la pile redéploie. Image du cœur : `backend/src/`, `backend/pom.xml`, `backend/mvnw`, `backend/.mvn/`, soit ce que copie `images/coeur.Dockerfile`. Image du back-office : `backoffice/`, copié en entier pour `npm run build`. Pile : `infra/recette/` (archive envoyée au serveur, Dockerfiles, `verifier.sh`) et `infra/osrm/` (montés par `compose.yaml`). Enfin le workflow lui-même. En sont exclus les deux `README.md` et les fichiers de test (`backend/src/test/`, `backoffice/**/*.spec.ts`, `backoffice/tsconfig.spec.json`) : l'image du cœur ne garde que le jar, construit depuis `src/main`, et le back-office se construit avec `tsconfig.app.json`, qui exclut les `*.spec.ts` (deux constructions comparées, avec et sans ces fichiers : `dist/` identique). Limite de GitHub : le filtre ne lit que les 300 premiers fichiers modifiés d'une poussée ; une très grosse fusion peut ne pas redéployer, il faut alors lancer le workflow à la main. `infra/scripts/` n'en fait pas partie : aucun de ces scripts n'est lancé par le workflow ni envoyé au serveur. La commande imposée (`fidju-deploiement.sh`) est installée par un humain avec `preparer-deploiement.sh`, et un redéploiement ne la met pas à jour.
- **Un déploiement de `main` à la fois** (`concurrency`, sans annulation de l'exécution en cours) : une bascule n'est jamais coupée à mi-chemin. GitHub ne garde qu'une exécution en attente ; la plus récente remplace celle qui attendait, et c'est elle, qui contient tout `main`, qui passe ensuite.
- Les tests ne sont pas rejoués avant le déploiement : la CI de la pull request doit être verte avant la fusion (règle de fusion, `CLAUDE.md`), et le workflow « Back-end » rejoue `./mvnw verify` sur `main` en parallèle.

1. **Images** (permissions `contents: read`, `packages: write`) : construction et publication sur GHCR, empreintes transmises au job suivant. Image du fond de carte reprise si ses sources n'ont pas changé, sinon extraite, construite et publiée (`images/image-carte.sh`, « Fond de carte »).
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

**Retour vers une version qui ne connaît pas le client `fidju-backend` du cœur** (antérieure à #702) : cette version ne règle ni ne ferme plus le client, et son cœur n'y est plus branché. Le client resterait actif dans Keycloak, avec son secret. Avant un tel retour, fermer : `sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh --fermer` (le client désactivé le reste), ou la fermeture à la main de la fiche `docs/backlog/actions/recette-secret-coeur-keycloak.md`, « Secours par la console ».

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

Le script contrôle le back-office, la santé du cœur, l'émetteur Keycloak, la redirection HTTP vers HTTPS et HSTS. Il vérifie aussi que la console d'administration, le royaume `master` et la console de compte répondent 404. Pour le client `fidju-backoffice`, sans compte ni mot de passe, il vérifie deux choses. La page de connexion du royaume `fidju` est servie pour le flux par code avec PKCE `S256` et l'adresse de retour exacte du site ; l'attente initiale la comprend, puisque `demarrer.sh` crée le client en arrière-plan quelques secondes après que Keycloak répond. Le flux est refusé sans PKCE, avec PKCE « plain », vers une adresse de retour étrangère ou une autre page du site, en flux implicite et en connexion directe par mot de passe. Il contrôle les en-têtes du back-office (CSP, `Permissions-Policy`, `Cross-Origin-Opener-Policy`, C65), et leur absence sur `/auth`. Il contrôle enfin le fond de carte : lecture par plage de `/carte/ziguinchor.pmtiles` (206, en-tête `PMTiles`, sans compression, même avec `Accept-Encoding: gzip, zstd`), type, CSP fermée, `Cross-Origin-Resource-Policy`, ETag et cache ; glyphes servis pour les piles « Noto Sans Regular » et « Medium », plage absente servie vide ; `/carte/`, un fichier inconnu et l'accès direct à la plage vide en 404 ; `source.json` avec l'attribution OpenStreetMap. Il tourne aussi après chaque mise en ligne (workflow « Recette »). Avec `--journal-compose`, là où la pile tourne (en CI), il lit en plus le journal d'accès du frontal : une requête de contrôle porteuse de `code`, `state`, `session_state`, `id_token_hint` et `customerPhone`, dans l'adresse et dans `Referer`, ne doit y laisser aucune de ces valeurs (C61, C8) ; le `state` repérable d'une demande `prompt=none`, renvoyé par Keycloak dans l'en-tête `Location`, non plus (C70) ; aucune requête `/carte/` n'y figure.

**Journal du serveur PostgreSQL (L1-RID-05).** `COMPOSE_FILE=infra/recette/compose.yaml infra/scripts/verifier-journal-postgres.sh`, la pile démarrée : lit `SHOW log_error_verbosity` (doit valoir `terse`), puis, sur une base jetable créée et supprimée par le script, provoque une violation de contrainte de vérification avec une valeur témoin aléatoire (protocole étendu, paramètre lié) et vérifie que le journal du conteneur contient l'erreur mais ni ligne `DETAIL` ni la valeur témoin. Un contrôle positif, la même violation avec `default` posé sur la seule session d'essai, doit au contraire faire apparaître `DETAIL` et son témoin : sans lui, un journal vide passerait pour une preuve. Chaque passage nomme sa contrainte avec un jeton aléatoire : le script se relance sans gêne sur le même conteneur, dont le journal garde les lignes des passages précédents. En CI, il tourne deux fois de suite sur la pile de recette (étape « Vérifier la pile » du job « Pile de recette ») et sur la pile de développement (via `infra/scripts/check-stack.sh`). Sur le serveur de recette, il se lance à la main après un déploiement : le workflow « Recette » ne l'appelle pas.

En CI (`.github/workflows/infra.yml`, job « Pile de recette »), sur chaque pull request qui touche `infra/` : shellcheck, essais de l'extraction du fond de carte (sans réseau), contrôle du royaume, essais de la commande imposée de la clé de déploiement, épinglage des images, configuration docker compose (variables obligatoires, seuls 80 et 443 publics), construction des deux images, image Keycloak de l'extension (reprise de GHCR ou construite), image du fond de carte (reprise depuis GHCR en lecture seule, ou extraction réelle et construction sans publication si ses sources ont changé), démarrage de la pile sans OSRM avec `FIDJU_DOMAIN=localhost` (certificat interne de Caddy), puis, une fois la ligne `réglages terminés` lue au journal de Keycloak (`infra/scripts/attendre-reglages-keycloak.sh`, C68), `verifier.sh` et `verifier-admin.sh` : connexion complète à la console d'administration par `http://localhost:8180/auth`, avec OTP exigé, et réglages du royaume `master` (C38). Enfin, `postgres-roles` doit s'être terminé avec succès, puis il est rejoué sur le volume existant, comme lors d'un redéploiement. Les droits des deux rôles sont éprouvés par le job de développement (`infra/scripts/check-stack.sh`), qui lance le même script.

Connexion au back-office (étape « Connexion au back-office, sur base neuve puis sur royaume déjà importé »). La CI crée d'abord un compte de service d'essai `fidju-essai-ci`, par les étapes 1 et 2 de la procédure de reprise. Keycloak redémarre alors sur la même base, et ses réglages se rejouent. `infra/scripts/essayer-connexion-backoffice.sh verifier` contrôle ensuite deux choses :

- par l'API d'administration : client (public, PKCE `S256`, adresses exactes, audience, portée des quatre rôles, portées de client), sessions de 1800 s et 36000 s sur le client et sur le royaume, politique de mot de passe (et refus d'un mot de passe de 11 caractères), profil utilisateur (et refus d'un attribut non déclaré), `delete_credential` désactivée, rôle par défaut vide, rôle technique contenu dans les seuls rôles du back-office, deux flux liés où l'OTP est requis et où la seule condition active porte sur ce rôle, aucun compte de service temporaire restant ;
- par le frontal, comme le navigateur, avec des comptes d'essai créés puis supprimés. Un compte `ADMIN` et `FLEET_MANAGER` sans OTP voit l'enrôlement imposé après le mot de passe. Après le code, il revient vers le site. Son jeton porte l'émetteur public, l'audience `fidju-backend`, l'`azp` `fidju-backoffice` et ses seuls rôles du back-office ; l'origine du site est admise au point de jeton, et le cœur accepte le jeton (route inconnue : 404 ; sans jeton : 401). La déconnexion revient vers le site. À la connexion suivante, le code est demandé. Un compte `DRIVER` n'a pas d'OTP ; son jeton par ce client ne porte aucun rôle, et le cœur le refuse (403). Les comptes d'essai n'ont pas d'adresse électronique : aucun écran ne la demande. Enfin, ni le code obtenu, ni le jeton d'identité, ni les jetons d'accès ne paraissent au journal du frontal (C70). Aucune valeur secrète ou jetable ne passe en argument d'une commande, où `ps` la montrerait (R79, R87) : le secret du compte de service d'essai et le jeton d'administration, comme les valeurs jetables des comptes d'essai (mot de passe, secret TOTP, codes à 6 chiffres, code d'autorisation, vérificateur PKCE, jetons obtenus), sont écrits par le shell dans des fichiers privés d'un dossier temporaire, lus par curl, python, openssl et `grep -f` ; les corps JSON de l'API d'administration passent à curl par son entrée standard. Restent en argument l'identifiant des comptes d'essai, le paramètre `state`, le défi PKCE et les adresses des formulaires de Keycloak, inutilisables sans les cookies de la session, gardés en fichier. Le secret d'essai est masqué dans le journal du job (R80). En cas d'échec, les lignes en échec deviennent des annotations du job.

Le job « Client du cœur en recette » (client `fidju-backend`, #702) est décrit dans « Client du cœur (`fidju-backend`) ». Plus loin dans le job, après la connexion du chauffeur, la CI prouve que l'appel du cœur au point de jeton par le réseau interne répond par un refus de ticket et non par « HTTPS required », puis lance `essayer-connexion-passager-recette.sh` (voir « Connexion du passager par ticket »).

Puis `essayer-connexion-backoffice.sh defaire` ramène la base à l'état du serveur avant cette version : royaume `fidju` sans client, sans double facteur, avec le rôle par défaut, le profil utilisateur et les actions requises de l'import, sans politique de mot de passe, avec d'autres durées de session ; royaume `master` réglé ; compte `amorce` supprimé. Keycloak redémarre, puis `verifier.sh` et `essayer-connexion-backoffice.sh verifier` sont relancés. Ce script n'est pas envoyé au serveur (`infra/scripts/`) et ne doit jamais viser la recette en ligne : il y créerait des comptes.

## Reste à faire

- Autres clients du royaume de recette (voir « Keycloak » ci-dessus) : app chauffeur, tablettes. Le cœur n'est pas encore branché sur le ticket du passager : `compose.yaml` fixe l'émetteur `fidju-coeur-recette` et l'audience `fidju-keycloak-passager-recette` côté Keycloak, le service `coeur` devra utiliser les mêmes (pull request `backend`).
- **Limite de débit par adresse IP au frontal (C12, #28)** : elle demande le module `caddy-ratelimit`, donc une image Caddy construite par la CI. La page de connexion du back-office n'est protégée que par le blocage progressif de Keycloak (10 échecs, blocage temporaire). Décision écrite du product owner du 30 octobre 2026 (PR #101) : **risque accepté pour la recette seulement**. Il compte aussi les échecs d'OTP ; le blocage d'un compte dont l'identifiant est connu est accepté avec la décision. La limite par adresse IP au frontal, sur `/auth/realms/fidju/login-actions/*` et `/auth/realms/fidju/protocol/openid-connect/token`, est **obligatoire avant la production et avant l'arrivée de comptes extérieurs en recette**. L'issue #28 reste ouverte.
- **Sauvegardes pgBackRest (L1-OPS-01, issue #469, ADR 0074)** : le déploiement charge l'extension `compose.sauvegarde.yaml` (dépôt local, conservation de 28 jours (ADR 0076, décision 4) via `FIDJU_BACKUP_RETENTION_DAYS=28` écrit dans `.env` par le workflow, `archive_timeout=300` soit 5 minutes de perte au plus) **si le secret `pgbackrest_cipher_pass` existe et n'est pas vide** dans `/opt/fidju/secrets` (choix par `choisir-fichiers-compose.sh`). Ce secret est créé par un humain, jamais par un agent : le geste (génération, droits 0444, copie de la phrase hors du serveur) est décrit dans `infra/runbooks/sauvegarde-restauration.md`, section 9. **Sans lui, la recette se déploie comme avant, sans sauvegarde**, et le déploiement l'écrit : ligne « SAUVEGARDE : NON ACTIVÉE » dans le journal du job « Recette », annotation d'avertissement et section « Sauvegardes de la base » du résumé de l'exécution. Avec lui, `deployer.sh` crée la stanza sur la base déjà initialisée (étape 5b, `postgres/sauvegarde.sh initialiser`, sans effet si elle existe, rejouée à chaque déploiement) et contrôle l'archivage ; un échec est annoncé sans arrêter la mise en ligne. Une sauvegarde complète par nuit : minuterie systemd de `sauvegarde/` installée par un humain avec l'heure décidée (`sauvegarde/installer-minuterie.sh HH:MM`, runbook section 6). Premier test de restauration sur le serveur : geste humain, runbook section 8. Les journaux des conteneurs sont bornés en taille (10 Mo, 5 fichiers par conteneur, `preparer-serveur.sh`), pas encore en durée. Le journal du serveur PostgreSQL en fait partie : ses 30 jours (`docs/conception/anonymisation-courses.md` §2.4) ne sont pas encore garantis (voir « PostgreSQL »). Restent à venir : la supervision (Prometheus, Grafana, Loki), dont l'alerte « sauvegarde manquante ».
- Option A de C34, avec R43 (voir « Risque accepté pour la recette ») : avant la production, ou avant des données réelles en recette.
- Fond de carte : sprites auto-hébergés si un écran a besoin des icônes ; mise à jour périodique du build Protomaps (données OSM plus récentes, repères locaux ajoutés à OpenStreetMap), par pull request.
