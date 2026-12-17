#!/bin/bash
# Démarrage de Keycloak en recette (service `keycloak` de infra/recette/compose.yaml).
#
# 1. Keycloak ne lit pas ses mots de passe dans des fichiers : ce script les lit dans les secrets
#    Docker (/run/secrets), les exporte pour le seul processus Keycloak, puis le lance en mode
#    production. Ils n'apparaissent ni dans compose.yaml, ni dans .env, ni dans `docker inspect`.
# 2. Compte de service d'administration temporaire, propre à ce démarrage : avant le lancement du
#    serveur, `kc.sh bootstrap-admin service` crée dans le royaume master un client
#    `fidju-demarrage-<aléa>`, avec un secret tiré au hasard, gardé dans la mémoire de ce script,
#    jamais passé en argument. Le fichier de configuration de kcadm (jeton, et secret pour se
#    réauthentifier) est écrit dans /dev/shm, en mémoire, et supprimé à la fin, même en cas
#    d'interruption (trap) ; une suppression du client impossible donne une ligne ATTENTION, qui
#    fait échouer le déploiement. Il s'authentifie par son secret
#    (client_credentials), sans passer par les flux de connexion qui exigent l'OTP : les réglages
#    ci-dessous se rejouent donc à chaque démarrage, sur une base neuve comme sur une base dont le
#    royaume master exige déjà le double facteur et dont le compte d'amorçage a été supprimé.
#    Il est supprimé à la fin des réglages ; un client laissé par un démarrage interrompu est
#    supprimé au démarrage suivant. Sur une base vide, la même commande crée aussi le royaume
#    master et le compte d'amorçage (KC_BOOTSTRAP_ADMIN_*), comme le faisait le serveur.
# 3. --import-realm : le royaume `fidju` (keycloak/realm-fidju-recette.json) est importé s'il
#    n'existe pas encore dans la base ; un royaume existant n'est jamais écrasé.
# 4. Royaume master (administration), réglé une fois Keycloak prêt :
#    a. double facteur (OTP) exigé par le flux de connexion, pour tout compte (C38, ADR 0020 par
#       analogie) : copies des flux « browser » et « direct grant » où l'OTP est une étape
#       requise, sans condition. Un compte sans OTP doit l'enrôler à sa première connexion par la
#       console ; la connexion directe par mot de passe (admin-cli) exige le code ;
#    b. blocage temporaire et progressif après 5 échecs de connexion ;
#    c. URL frontale sur l'adresse du tunnel SSH (KC_HOSTNAME_ADMIN). Keycloak 26 initialise le
#       client OIDC de la console avec l'URL frontale du royaume master (`serverBaseUrl`), et non
#       avec KC_HOSTNAME_ADMIN : sans ce réglage, la connexion passerait par
#       https://<domaine>/auth/realms/master, que le frontal refuse. L'attribut `frontendUrl` du
#       royaume l'emporte sur KC_HOSTNAME pour ce royaume seul (HostnameV2Provider).
#    L'URL frontale est posée en dernier : un royaume master qui l'annonce a reçu tous les
#    réglages, et les démarrages suivants n'y touchent plus. Le royaume fidju garde l'adresse
#    publique.
# 5. Royaume fidju, réglé à chaque démarrage, de façon idempotente, avant le royaume master
#    (L1-ACC-02, ADR 0020, #50, #51) :
#    a. royaume : sessions de 30 minutes sans activité et de 10 heures au plus (C62, C69),
#       politique de mot de passe (C73), profil utilisateur modifiable par l'administrateur seul,
#       adresse électronique facultative, attributs non déclarés refusés (C72) ; rôle par défaut
#       `default-roles-fidju` vidé (offline_access, uma_authorization et rôles de la console de
#       compte, ajoutés d'office par Keycloak à l'import ; C20, C21) ;
#    b. rôle technique `fidju-double-facteur`, contenu dans les quatre rôles du back-office
#       (OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN) : il porte la condition du second facteur. Une
#       condition de flux ne porte que sur un rôle, et ses conditions s'additionnent (ET) : ce
#       rôle contenu dans les quatre en fait une seule. Keycloak étend la portée d'un client aux
#       rôles contenus : il figure donc dans `realm_access.roles` des jetons du back-office. Le
#       cœur ne retient que les sept rôles du contrat (KeycloakRoleConverter) et l'ignore ;
#    c. double facteur exigé par le flux de connexion pour tout compte qui porte un rôle du
#       back-office, quel que soit le client (ADR 0020) : copies des flux « browser » et « direct
#       grant », où le sous-flux du second facteur a pour seule condition « Condition - user
#       role » sur ce rôle technique ; la condition « user configured » y est désactivée, et
#       l'OTP y est une étape requise. Un compte du back-office sans OTP doit l'enrôler à sa
#       première connexion ; un chauffeur (DRIVER, ADR 0010) n'a pas d'OTP. L'action requise
#       « Delete Credential » (delete_credential) est désactivée : personne ne retire son OTP
#       depuis une application (C74) ;
#    d. client public `fidju-backoffice` : code d'autorisation avec PKCE S256 seulement, adresses
#       exactes de retour et de déconnexion (https://<domaine>/, C75) et origine dérivées de
#       FIDJU_DOMAIN, audience `fidju-backend`, portée limitée
#       aux quatre rôles du back-office, sessions de 30 minutes sans activité et de 10 heures au
#       plus (C62, décision du product owner). Le flux et le rôle technique sont en place avant que le
#       client existe : aucune connexion au back-office n'est possible sans le second facteur.
#    e. thème de connexion `fidju` (keycloak/themes/fidju, issue #294, ADR 0055 décision 3) et en-têtes
#       de sécurité des pages du royaume, dont la politique CSP (conformité, PR #402, point B2) :
#       sous-ressources (scripts, styles, polices, images) limitées à /auth/resources/ de l'origine
#       publique, `form-action` borné à /auth/realms/fidju/ et au schéma privé de l'app chauffeur
#       (Android n'appelle pas shouldOverrideUrlLoading pour l'envoi d'un formulaire, et Chrome
#       applique form-action à la redirection qui suit : sans le schéma privé, le retour vers l'app
#       est refusé), `object-src 'none'`, `base-uri 'self'`, aucun cadre ni cadre parent. Le thème
#       n'a aucun script ni style en ligne : il tient sous cette politique ;
#    f. connexion du passager par ticket (L1-ACC-01, issue #669 partie 2b, ADR 0077 et 0086), sur le royaume
#       déjà en service comme sur un royaume neuf, sans réimport ; rejouée à chaque démarrage :
#       - `offline_access` retiré de tous les clients sauf `fidju-passenger-app` (dont `admin-cli` : aucun
#         jeton long par ce client) et des portées facultatives par défaut du royaume ; fait EN PREMIER,
#         avant tout autre réglage, pour fermer au plus tôt la fenêtre du premier import ;
#       - sessions hors ligne de 30 jours d'inactivité et 90 jours au plus, jeton de renouvellement à usage
#         unique, journal des connexions 90 jours en base et sans écouteur jboss-logging : adresse IP et
#         identifiant ne vont plus au journal du conteneur, que Docker ne purge pas par âge ;
#       - prénom et nom facultatifs (un passager n'en a pas ; Keycloak ne sait pas les exiger selon le rôle) ;
#       - flux `fidju-ticket-passager` (une exécution de l'authentificateur `fidju-passenger-ticket`),
#         client `fidju-passenger-app` (public, `fullScopeAllowed` faux, rôles PASSENGER et offline_access
#         seulement, aucune autre voie que la connexion directe liée à ce flux) ;
#       - clés publiques du ticket lues dans le secret `passenger_ticket_public_keys`. Fichier vide ou absent :
#         aucune clé n'est posée, l'extension refuse tout ticket, le démarrage réussit (ligne d'information, pas
#         ATTENTION). Une clé posée plus tard par generer-cle-ticket.sh est prise au démarrage suivant.
#    g. client confidentiel `fidju-backend` du cœur (C22, #52, #702), selon le secret posé par un humain dans le
#       fichier `fidju_backend_client_secret` (docs/backlog/actions/recette-secret-coeur-keycloak.md) :
#       - secret ABSENT (fichier absent, vide ou de blancs : jamais posé) : aucun client actif. Client
#         inexistant : rien n'est créé ; client existant : désactivé et son secret remplacé par un aléa. Le cœur
#         garde le faux annuaire des comptes (coeur/demarrer.sh). Ligne `client fidju-backend : secret absent` ;
#       - secret FERMÉ (le fichier contient exactement la valeur réservée FERME, écrite par
#         generer-secret-coeur.sh --fermer) : même fermeture du client, mais le cœur RESTE en mode Keycloak : le
#         faux annuaire répondrait « réussi » au retrait d'un rôle que Keycloak garde ; chaque appel d'administration
#         échoue donc visiblement. La valeur réservée n'est jamais le secret d'un client (le client fermé reçoit
#         un aléa, et un secret posé compte au moins 32 caractères). Ligne `client fidju-backend : fermé` ;
#       - la fermeture (absent, fermé, illisible, non lisible) est faite EN TÊTE de regler_fidju, avant tout autre
#         réglage : un échec plus loin ne laisse pas un client ouvert ;
#       - secret POSÉ : client créé ou remis à l'état voulu à chaque démarrage, avec ce secret : confidentiel,
#         compte de service seul (ni code, ni connexion directe, ni implicite, ni appareil, ni CIBA, ni échange
#         de jetons), jeton de 300 secondes, `fullScopeAllowed` faux, aucun mappeur, aucune portée facultative
#         (ni `offline_access`), aucune portée de rôle de royaume, et les seuls rôles attribués `manage-users` et
#         `view-users` du client `realm-management` (view-users inclut query-users et query-groups : ce sont les
#         rôles effectifs du jeton) : ceux que le cœur emploie (KeycloakHttpAdmin), jamais
#         `realm-admin` ni `impersonation`. Le compte de service ne garde aucun autre rôle ni groupe : un droit
#         ajouté à la main est retiré au démarrage suivant. Le client est écrit DÉSACTIVÉ, réglé, ses droits sont
#         RELUS et comparés à la liste voulue, et il n'est activé qu'à la fin : tout échec le laisse désactivé.
#         Ligne `client fidju-backend : réglé`. Secret illisible (autre chose que lettres, chiffres, _ et -, 32 à
#         128 caractères, sans retour à la ligne) ou fichier non lisible : client désactivé, ligne ATTENTION
#         distincte, le déploiement échoue.
#       Le secret n'est jamais passé en argument d'une commande (visible dans `ps`) ni écrit au journal : il
#       voyage dans le corps JSON lu par kcadm sur son entrée standard.
#    Une ligne `[fidju-keycloak] réglages terminés` marque la fin ; `deployer.sh` l'attend.
#
# Variables d'essai hors conteneur (valeurs par défaut : celles de l'image) : KC_HOME,
# FIDJU_SECRETS_MOUNT, KC_HTTP_PORT.
set -euo pipefail

kc_home="${KC_HOME:-/opt/keycloak}"
secrets_mount="${FIDJU_SECRETS_MOUNT:-/run/secrets}"
url_interne="http://localhost:${KC_HTTP_PORT:-8080}${KC_HTTP_RELATIVE_PATH:-}"
url_admin="${KC_HOSTNAME_ADMIN:?KC_HOSTNAME_ADMIN manquant}"
domaine="${FIDJU_DOMAIN:?FIDJU_DOMAIN manquant}"
readonly flux_navigateur=fidju-navigateur-otp
readonly flux_direct=fidju-direct-otp
readonly fidju_flux_navigateur=fidju-navigateur-otp-back-office
readonly fidju_flux_direct=fidju-direct-otp-back-office
readonly role_double_facteur=fidju-double-facteur
readonly roles_back_office=(OPERATOR FLEET_MANAGER SUPPORT ADMIN)
readonly client_back_office=fidju-backoffice
readonly prefixe_temporaire=fidju-demarrage-
# Durées de session du back-office, en secondes (C62 et C69, revues des PR #99 et #101 ; décision
# écrite du product owner, PR #101) : 30 minutes sans activité, 10 heures au plus. Réglées sur le
# client ET sur le royaume : Keycloak borne les valeurs d'un client par celles du royaume
# (ssoSessionIdleTimeout, ssoSessionMaxLifespan). Quand le royaume passera à 12 heures pour la
# tablette (ADR 0021), le client du back-office gardera ses 10 heures.
readonly session_back_office_inactivite=1800
readonly session_back_office_maximum=36000
readonly session_royaume_inactivite=1800
readonly session_royaume_maximum=36000
# Client du cœur (C22, #52, #702) : le secret est le fichier fidju_backend_client_secret des secrets Docker. Les
# deux rôles sont ceux que le cœur emploie (KeycloakHttpAdmin) : manage-users (création, modification, rôles,
# désactivation, suppression, sessions) et view-users (recherche par nom, lecture d'un compte et des rôles
# attribuables). Aucun autre : ni view-realm, ni realm-admin, ni impersonation.
readonly client_coeur=fidju-backend
readonly client_gestion=realm-management
readonly roles_gestion_comptes=(manage-users view-users)
readonly secret_coeur_fichier=fidju_backend_client_secret
readonly secret_coeur_ferme=FERME
# Schéma privé de retour de l'app chauffeur (adresse exacte posée par infra/scripts/enroler-tablette.sh).
readonly schema_retour_chauffeur='sn.fidju.chauffeur:'
readonly theme_connexion=fidju
# Politique de mot de passe du royaume fidju (C73).
readonly politique_mot_de_passe='length(12) and notUsername and notEmail and passwordHistory(3)'
# Connexion du passager par ticket (L1-ACC-01, ADR 0077 et 0086). Session « hors ligne » du seul client
# fidju-passenger-app : 30 jours sans l'ouvrir, 90 jours au plus ; journal des connexions en base : 90 jours.
readonly client_passager=fidju-passenger-app
readonly flux_passager=fidju-ticket-passager
readonly authentificateur_passager=fidju-passenger-ticket
readonly roles_passager=(PASSENGER offline_access)
readonly passager_inactivite=2592000
readonly passager_maximum=7776000
readonly journal_connexions_duree=7776000
# Émetteur et audience du ticket (texte simple : ils entrent dans du JSON) ; mêmes valeurs que le cœur.
emetteur_ticket="${FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:?FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER manquant}"
audience_ticket="${FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:?FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE manquant}"
readonly emetteur_ticket audience_ticket
if [[ ! "$emetteur_ticket" =~ ^[A-Za-z0-9._:/-]+$ || ! "$audience_ticket" =~ ^[A-Za-z0-9._:/-]+$ ]]; then
  echo "Émetteur ou audience du ticket invalide (lettres, chiffres et . _ : / - seulement)." >&2
  exit 1
fi

# Nom de site seul (ex. recette.fidju.sn, localhost en CI) : il entre dans du JSON ci-dessous.
if [[ ! "$domaine" =~ ^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$ ]]; then
  echo "FIDJU_DOMAIN invalide : $domaine (nom de site attendu, sans https://)." >&2
  exit 1
fi
readonly url_publique="https://$domaine"

lire_secret() {
  local fichier="$secrets_mount/$1"
  if [ ! -s "$fichier" ]; then
    echo "Secret manquant ou vide : $fichier (voir infra/scripts/preparer-deploiement.sh)." >&2
    return 1
  fi
  printf '%s' "$(<"$fichier")"
}

journal() { printf '[fidju-keycloak] %s\n' "$*"; }

# Aléa en hexadécimal (l'image n'a pas openssl).
alea() { head -c "$1" /dev/urandom | od -An -vtx1 | tr -d ' \n'; }

# Prêt quand le port de gestion répond 200 sur /health/ready.
pret() {
  exec 3<>/dev/tcp/127.0.0.1/9000 || return 1
  printf 'GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
  head -n 1 <&3 | grep -q ' 200 '
}

# URL frontale actuelle du royaume master, lue dans sa découverte OIDC (sans authentification).
emetteur_master() {
  exec 4<>/dev/tcp/127.0.0.1/"${KC_HTTP_PORT:-8080}" || return 1
  # HTTP/1.0 : réponse d'un seul tenant, sans découpage en morceaux (chunked).
  printf 'GET %s/realms/master/.well-known/openid-configuration HTTP/1.0\r\nHost: localhost\r\n\r\n' \
    "${KC_HTTP_RELATIVE_PATH:-}" >&4
  grep -o '"issuer":"[^"]*"' <&4 | sed 's/^"issuer":"//; s/"$//'
}

kc() { "$kc_home/bin/kcadm.sh" "$@" --config "$cfg"; }

# Alias de flux dans une adresse de l'API d'administration (espaces seulement).
chemin() { printf '%s' "${1// /%20}"; }

# Copie le flux $1 sous le nom $2 (s'il n'existe pas), puis y rend l'OTP obligatoire : sous-flux
# conditionnel et OTP en « REQUIRED », conditions désactivées, autres seconds facteurs
# (WebAuthn, codes de secours) laissés désactivés. Royaume master.
flux_otp_exige() {
  local source="$1" copie="$2" executions id exigence fournisseur priorite cible
  if ! kc get authentication/flows -r master --fields alias --format csv --noquotes | grep -qx "$copie"; then
    kc create "authentication/flows/$(chemin "$source")/copy" -r master -s "newName=$copie" >/dev/null
  fi
  executions="$(kc get "authentication/flows/$copie/executions" -r master \
    --fields id,requirement,providerId,priority --format csv --noquotes)"
  # La priorité est renvoyée telle quelle : sans elle, Keycloak la remet à 0 et l'étape passe
  # avant la saisie du mot de passe (« requires user to be set »).
  while IFS=, read -r id exigence fournisseur priorite; do
    case "$exigence:$fournisseur" in
      CONDITIONAL:*) cible=REQUIRED ;;
      *:conditional-*) cible=DISABLED ;;
      *:auth-otp-form | *:direct-grant-validate-otp) cible=REQUIRED ;;
      *) continue ;;
    esac
    [ "$exigence" = "$cible" ] && continue
    kc update "authentication/flows/$copie/executions" -r master \
      -b "{\"id\":\"$id\",\"requirement\":\"$cible\",\"priority\":${priorite:-0}}" >/dev/null
  done <<<"$executions"
}

regler_master() {
  if [ "$( (emetteur_master) 2>/dev/null)" = "$url_admin/realms/master" ]; then
    journal "royaume master déjà réglé (OTP exigé, blocage après échecs, adresse du tunnel)."
    return 0
  fi
  flux_otp_exige browser "$flux_navigateur" 2>/dev/null &&
    flux_otp_exige "direct grant" "$flux_direct" 2>/dev/null &&
    kc update realms/master -s "browserFlow=$flux_navigateur" -s "directGrantFlow=$flux_direct" \
      -s bruteForceProtected=true -s permanentLockout=false -s failureFactor=5 >/dev/null 2>&1 &&
    kc update realms/master -s "attributes.frontendUrl=$url_admin" >/dev/null 2>&1 || return 1
  journal "royaume master réglé : OTP exigé par le flux, blocage après 5 échecs, adresse du tunnel ($url_admin)."
}

# --- Royaume fidju ---------------------------------------------------------------------------

# Politique CSP des pages du royaume fidju (#294). Mêmes valeurs que infra/recette/verifier.sh, qui les
# contrôle sur le serveur. Sources limitées aux chemins de Keycloak : le thème n'a besoin de rien d'autre.
#   - img-src admet data: pour le code QR de l'enrôlement OTP du back-office (image en ligne) ;
#   - form-action : pages de connexion et d'action sous /auth/realms/fidju/, plus le schéma privé de
#     l'app (retour du code d'autorisation). Le chemin d'une source n'est pas contrôlé à la suite d'une
#     redirection : le retour vers le back-office (https://<domaine>/) reste admis par l'origine.
csp_connexion() {
  local ressources="$url_publique/auth/resources/" royaume="$url_publique/auth/realms/fidju/"
  printf "default-src 'none'; script-src %s; style-src %s; font-src %s; img-src %s data:; connect-src 'self'; form-action %s %s; base-uri 'self'; object-src 'none'; frame-src 'none'; frame-ancestors 'none'" \
    "$ressources" "$ressources" "$ressources" "$ressources" "$royaume" "$schema_retour_chauffeur"
}

# a. Royaume : sessions, politique de mot de passe, profil utilisateur, thème et en-têtes de sécurité
# des pages. Les en-têtes que Keycloak pose par défaut sont redits, pour qu'un changement fait dans
# la console soit défait au démarrage suivant.
fidju_royaume() {
  kc update realms/fidju -s "ssoSessionIdleTimeout=$session_royaume_inactivite" \
    -s "ssoSessionMaxLifespan=$session_royaume_maximum" -s "passwordPolicy=$politique_mot_de_passe" \
    -s "loginTheme=$theme_connexion" \
    -s "offlineSessionIdleTimeout=$passager_inactivite" -s offlineSessionMaxLifespanEnabled=true \
    -s "offlineSessionMaxLifespan=$passager_maximum" -s revokeRefreshToken=true -s refreshTokenMaxReuse=0 \
    -s eventsEnabled=true -s "eventsExpiration=$journal_connexions_duree" -s 'eventsListeners=[]' \
    -s adminEventsEnabled=true -s adminEventsDetailsEnabled=true -s "attributes.adminEventsExpiration=$journal_connexions_duree" \
    -s "browserSecurityHeaders.contentSecurityPolicy=$(csp_connexion)" \
    -s "browserSecurityHeaders.contentSecurityPolicyReportOnly=" \
    -s "browserSecurityHeaders.xContentTypeOptions=nosniff" \
    -s "browserSecurityHeaders.xRobotsTag=none" \
    -s "browserSecurityHeaders.xFrameOptions=DENY" \
    -s "browserSecurityHeaders.xXSSProtection=1; mode=block" \
    -s "browserSecurityHeaders.strictTransportSecurity=max-age=31536000; includeSubDomains" \
    -s "browserSecurityHeaders.referrerPolicy=no-referrer" >/dev/null
}

# Profil utilisateur (C72, C21) : nom d'utilisateur, prénom, nom et adresse modifiables par
# l'administrateur seul ; prénom et nom FACULTATIFS (le passager n'en donne pas : le cœur crée son compte
# sans nom, et Keycloak exigeait les deux à toute création par l'API d'administration). Keycloak ne sait
# pas exiger un champ selon le rôle du compte créé : le personnel n'est donc plus tenu de les avoir par
# Keycloak, la règle passe à la procédure de création des comptes. Adresse électronique facultative ; aucun
# attribut non déclaré (unmanagedAttributePolicy absent : attributs non déclarés refusés). Remplacé en entier.
fidju_profil() {
  kc update users/profile -r fidju -f - >/dev/null <<'JSON'
{
  "attributes": [
    {
      "name": "username", "displayName": "${username}", "multivalued": false,
      "validations": {"length": {"min": 3, "max": 255}, "username-prohibited-characters": {}, "up-username-not-idn-homograph": {}},
      "permissions": {"view": ["admin", "user"], "edit": ["admin"]}
    },
    {
      "name": "email", "displayName": "${email}", "multivalued": false,
      "validations": {"email": {}, "length": {"max": 255}},
      "permissions": {"view": ["admin", "user"], "edit": ["admin"]}
    },
    {
      "name": "firstName", "displayName": "${firstName}", "multivalued": false,
      "validations": {"length": {"max": 255}, "person-name-prohibited-characters": {}},
      "permissions": {"view": ["admin", "user"], "edit": ["admin"]}
    },
    {
      "name": "lastName", "displayName": "${lastName}", "multivalued": false,
      "validations": {"length": {"max": 255}, "person-name-prohibited-characters": {}},
      "permissions": {"view": ["admin", "user"], "edit": ["admin"]}
    }
  ],
  "groups": [
    {"name": "user-metadata", "displayHeader": "User metadata", "displayDescription": "Attributes, which refer to user metadata"}
  ]
}
JSON
}

# Rôle par défaut vide : aucun rôle n'est donné d'office à un compte (C20, C21).
fidju_role_par_defaut() {
  local composites nom role_client conteneur
  composites="$(kc get roles/default-roles-fidju/composites -r fidju \
    --fields name,clientRole,containerId --format csv --noquotes)" || return 1
  while IFS=, read -r nom role_client conteneur; do
    [ -n "$nom" ] || continue
    if [ "$role_client" = true ]; then
      kc remove-roles -r fidju --rname default-roles-fidju --cid "$conteneur" --rolename "$nom" >/dev/null || return 1
    else
      kc remove-roles -r fidju --rname default-roles-fidju --rolename "$nom" >/dev/null || return 1
    fi
  done <<<"$composites"
}

# b. Rôle technique du second facteur, contenu dans chaque rôle du back-office.
fidju_role_double_facteur() {
  local role
  if ! kc get roles -r fidju --fields name --format csv --noquotes | grep -qx "$role_double_facteur"; then
    kc create roles -r fidju -s "name=$role_double_facteur" \
      -s 'description=Technique (ADR 0020) : contenu dans OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN, il déclenche le double facteur du flux de connexion. Jamais attribué directement ; ignoré par le cœur.' \
      >/dev/null || return 1
  fi
  for role in "${roles_back_office[@]}"; do
    if ! kc get "roles/$role/composites/realm" -r fidju --fields name --format csv --noquotes |
      grep -qx "$role_double_facteur"; then
      kc add-roles -r fidju --rname "$role" --rolename "$role_double_facteur" >/dev/null || return 1
    fi
  done
}

# Met l'étape $2 (id) du flux $1 à l'exigence $3, en gardant sa priorité $4.
exigence() {
  kc update "authentication/flows/$(chemin "$1")/executions" -r fidju \
    -b "{\"id\":\"$2\",\"requirement\":\"$3\",\"priority\":${4:-0}}" >/dev/null
}

# c. Copie le flux $1 sous le nom $2 (s'il n'existe pas), puis règle son sous-flux du second
#    facteur (celui qui contient l'étape OTP) : seule condition, le rôle technique ; OTP requis ;
#    autres conditions et autres seconds facteurs désactivés.
fidju_flux_otp() {
  local source="$1" copie="$2" lignes id exig fournisseur priorite niveau sous_flux_ok nom
  local -a parents=()
  local sous_flux="" ids_role=() id_role="" config
  if ! kc get authentication/flows -r fidju --fields alias --format csv --noquotes | grep -qx "$copie"; then
    kc create "authentication/flows/$(chemin "$source")/copy" -r fidju -s "newName=$copie" >/dev/null || return 1
  fi
  # Sous-flux parent de l'étape OTP : dernier sous-flux vu au niveau précédent.
  lignes="$(kc get "authentication/flows/$(chemin "$copie")/executions" -r fidju \
    --fields level,authenticationFlow,providerId,displayName --format csv --noquotes)" || return 1
  while IFS=, read -r niveau sous_flux_ok fournisseur nom; do
    if [ "$sous_flux_ok" = true ]; then
      parents[niveau]="$nom"
    elif [ "$fournisseur" = auth-otp-form ] || [ "$fournisseur" = direct-grant-validate-otp ]; then
      sous_flux="${parents[niveau - 1]:-}"
    fi
  done <<<"$lignes"
  [ -n "$sous_flux" ] || {
    journal "flux $copie : sous-flux du second facteur introuvable."
    return 1
  }
  lignes="$(kc get "authentication/flows/$(chemin "$sous_flux")/executions" -r fidju \
    --fields id,requirement,providerId,priority --format csv --noquotes)" || return 1
  while IFS=, read -r id exig fournisseur priorite; do
    case "$fournisseur" in
      conditional-user-role) ids_role+=("$id") ;;
      auth-otp-form | direct-grant-validate-otp)
        [ "$exig" = REQUIRED ] || exigence "$copie" "$id" REQUIRED "$priorite" || return 1 ;;
      *)
        [ "$exig" = DISABLED ] || exigence "$copie" "$id" DISABLED "$priorite" || return 1 ;;
    esac
  done <<<"$lignes"
  # Condition sur le rôle technique : une seule, créée si besoin, puis requise et configurée.
  if [ "${#ids_role[@]}" -eq 0 ]; then
    id_role="$(kc create "authentication/flows/$(chemin "$sous_flux")/executions/execution" -r fidju \
      -s provider=conditional-user-role -i)" || return 1
  else
    id_role="${ids_role[0]}"
    for id in "${ids_role[@]:1}"; do
      kc delete "authentication/executions/$id" -r fidju >/dev/null || return 1
    done
  fi
  while IFS=, read -r id exig priorite config; do
    [ "$id" = "$id_role" ] || continue
    [ "$exig" = REQUIRED ] || exigence "$copie" "$id" REQUIRED "$priorite" || return 1
    local corps="{\"alias\":\"$copie-role\",\"config\":{\"condUserRole\":\"$role_double_facteur\",\"negate\":\"false\"}}"
    if [ -n "$config" ]; then
      kc update "authentication/config/$config" -r fidju -b "${corps%\}},\"id\":\"$config\"}" >/dev/null || return 1
    else
      kc create "authentication/executions/$id/config" -r fidju -b "$corps" >/dev/null || return 1
    fi
  done < <(kc get "authentication/flows/$(chemin "$sous_flux")/executions" -r fidju \
    --fields id,requirement,priority,authenticationConfig --format csv --noquotes)
}

fidju_flux() {
  fidju_flux_otp browser "$fidju_flux_navigateur" &&
    fidju_flux_otp "direct grant" "$fidju_flux_direct" &&
    kc update realms/fidju -s "browserFlow=$fidju_flux_navigateur" -s "directGrantFlow=$fidju_flux_direct" >/dev/null &&
    kc update authentication/required-actions/CONFIGURE_TOTP -r fidju -s enabled=true >/dev/null &&
    kc update authentication/required-actions/delete_credential -r fidju -s enabled=false >/dev/null
}

# d. Client du back-office : créé s'il manque, sinon remis à l'état voulu.
client_back_office_json() {
  cat <<JSON
{
  "clientId": "$client_back_office",
  "name": "Back-office",
  "description": "Back-office Angular : code d'autorisation avec PKCE S256, double facteur exigé (ADR 0020). Réglé par infra/recette/keycloak/demarrer.sh à chaque démarrage : un changement fait dans la console est défait au déploiement suivant.",
  "enabled": true,
  "protocol": "openid-connect",
  "publicClient": true,
  "bearerOnly": false,
  "consentRequired": false,
  "standardFlowEnabled": true,
  "implicitFlowEnabled": false,
  "directAccessGrantsEnabled": false,
  "serviceAccountsEnabled": false,
  "authorizationServicesEnabled": false,
  "frontchannelLogout": true,
  "fullScopeAllowed": false,
  "authenticationFlowBindingOverrides": {"browser": "", "direct_grant": ""},
  "rootUrl": "$url_publique",
  "baseUrl": "/",
  "redirectUris": ["$url_publique/"],
  "webOrigins": ["$url_publique"],
  "attributes": {
    "pkce.code.challenge.method": "S256",
    "post.logout.redirect.uris": "$url_publique/",
    "oauth2.device.authorization.grant.enabled": "false",
    "oidc.ciba.grant.enabled": "false",
    "standard.token.exchange.enabled": "false",
    "client.session.idle.timeout": "$session_back_office_inactivite",
    "client.session.max.lifespan": "$session_back_office_maximum"
  },
  "defaultClientScopes": ["acr", "basic", "profile", "roles", "web-origins"],
  "optionalClientScopes": []
}
JSON
}

# Audience écrite telle quelle (included.custom.audience) : elle ne dépend pas de l'existence du client
# fidju-backend (créé seulement quand son secret est posé, C22, #52, #702), alors que la forme
# « included.client.audience » du développement n'ajoute rien quand le client nommé n'existe pas.
readonly mappeur_audience='"name":"audience-fidju-backend","protocol":"openid-connect","protocolMapper":"oidc-audience-mapper","config":{"included.custom.audience":"fidju-backend","id.token.claim":"false","access.token.claim":"true","introspection.token.claim":"true"}'

# Id interne du client $1 ; vide s'il n'existe pas.
id_client() { kc get clients -r fidju -q "clientId=$1" --fields id --format csv --noquotes; }

# Crée le client $1 (représentation JSON sur l'entrée standard) ou le remet à l'état voulu ; id en sortie.
client_creer_ou_regler() {
  local id corps
  corps="$(cat)"
  id="$(id_client "$1")" || return 1
  if [ -z "$id" ]; then
    printf '%s' "$corps" | kc create clients -r fidju -f - >/dev/null || return 1
    id="$(id_client "$1")" || return 1
  else
    printf '%s' "$corps" | kc update "clients/$id" -r fidju -f - >/dev/null || return 1
  fi
  [ -n "$id" ] || return 1
  printf '%s' "$id"
}

# Portées de client du client $1 (id) : exactement celles de $2 (par défaut) et de $3 (facultatives), noms
# séparés par des espaces et encadrés d'espaces.
portees_exactes() {
  local id="$1" voulues type nom pid lignes
  for type in default optional; do
    if [ "$type" = default ]; then voulues="$2"; else voulues="$3"; fi
    while IFS=, read -r pid nom; do
      [ -n "$pid" ] || continue
      [[ "$voulues" == *" $nom "* ]] || kc delete "clients/$id/$type-client-scopes/$pid" -r fidju >/dev/null || return 1
    done < <(kc get "clients/$id/$type-client-scopes" -r fidju --fields id,name --format csv --noquotes)
    lignes="$(kc get "clients/$id/$type-client-scopes" -r fidju --fields name --format csv --noquotes)" || return 1
    for nom in $voulues; do
      grep -qx "$nom" <<<"$lignes" && continue
      pid="$(kc get client-scopes -r fidju --fields id,name --format csv --noquotes | sed -n "s/^\([^,]*\),$nom\$/\1/p")"
      [ -n "$pid" ] || return 1
      kc update "clients/$id/$type-client-scopes/$pid" -r fidju >/dev/null || return 1
    done
  done
}

# Audience fidju-backend, comme en développement ; aucun autre mappeur sur le client $1 (un mappeur ajouté
# dans la console pourrait écrire des rôles dans le jeton).
mappeur_audience_seul() {
  local id="$1" pid="" mid nom
  while IFS=, read -r mid nom; do
    [ -n "$mid" ] || continue
    if [ "$nom" = audience-fidju-backend ]; then
      pid="$mid"
    else
      kc delete "clients/$id/protocol-mappers/models/$mid" -r fidju >/dev/null || return 1
    fi
  done < <(kc get "clients/$id/protocol-mappers/models" -r fidju --fields id,name --format csv --noquotes)
  if [ -z "$pid" ]; then
    kc create "clients/$id/protocol-mappers/models" -r fidju -b "{$mappeur_audience}" >/dev/null || return 1
  else
    kc update "clients/$id/protocol-mappers/models/$pid" -r fidju -b "{\"id\":\"$pid\",$mappeur_audience}" >/dev/null || return 1
  fi
}

# Portée de rôles du client $1 : les rôles de royaume suivants, et eux seuls (#50).
portee_roles_exacte() {
  local id="$1" role lignes
  shift
  lignes="$(kc get "clients/$id/scope-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  while read -r role; do
    [ -n "$role" ] || continue
    [[ " $* " == *" $role "* ]] && continue
    kc delete "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done <<<"$lignes"
  for role in "$@"; do
    grep -qx "$role" <<<"$lignes" && continue
    kc create "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done
}

fidju_client() {
  local id
  id="$(client_back_office_json | client_creer_ou_regler "$client_back_office")" || return 1
  # Aucune portée facultative.
  portees_exactes "$id" " acr basic profile roles web-origins " " " || return 1
  mappeur_audience_seul "$id" || return 1
  portee_roles_exacte "$id" "${roles_back_office[@]}"
}

# e. Connexion du passager (L1-ACC-01, ADR 0077 et 0086), rejouée à chaque démarrage, sur un royaume neuf comme
#    sur un royaume déjà en service (rien n'est réimporté, aucun compte, clé ni session n'est touché).

# offline_access : portée facultative du SEUL client fidju-passenger-app. Keycloak l'offre d'office aux clients
# qu'il crée (account, account-console, admin-cli, broker, security-admin-console) et à tout client créé ensuite :
# retrait ici, sinon un compte qui porte le rôle (un passager) obtiendrait une session hors ligne par admin-cli et
# son mot de passe. realm-management (interne, jamais de jeton) : Keycloak refuse d'en modifier les portées (403).
fidju_portee_hors_ligne() {
  local id_offline clients ligne portees ret=0
  id_offline="$(kc get client-scopes -r fidju --fields id,name --format csv --noquotes | sed -n 's/^\([^,]*\),offline_access$/\1/p')" || return 1
  [ -n "$id_offline" ] || return 1
  clients="$(kc get clients -r fidju --fields id,clientId --format csv --noquotes)" || return 1
  while IFS= read -r ligne; do
    case "$ligne" in '' | *,"$client_passager" | *,realm-management) continue ;; esac
    portees="$(kc get "clients/${ligne%%,*}/optional-client-scopes" -r fidju --fields id)" || { ret=1; continue; }
    if grep -q "$id_offline" <<<"$portees"; then
      kc delete "clients/${ligne%%,*}/optional-client-scopes/$id_offline" -r fidju >/dev/null || ret=1
    fi
  done <<<"$clients"
  portees="$(kc get default-optional-client-scopes -r fidju --fields id)" || return 1
  if grep -q "$id_offline" <<<"$portees"; then
    kc delete "default-optional-client-scopes/$id_offline" -r fidju >/dev/null || ret=1
  fi
  return "$ret"
}

# Clés publiques du ticket : fichier du serveur (secret Docker passenger_ticket_public_keys), posé par un humain
# (docs/backlog/actions/recette-cle-ticket-passager.md). Absent ou vide : aucune clé, donc aucun ticket accepté,
# et le déploiement réussit. Entrées séparées par ##. Écrit les clés en sortie ; code 1 si le contenu est illisible.
lire_cles_ticket() {
  local fichier="$secrets_mount/passenger_ticket_public_keys" cles entree='[A-Za-z0-9+/]{40,}={0,2}'
  [ -s "$fichier" ] || return 0
  cles="$(tr -d '[:space:]' <"$fichier")"
  [ -n "$cles" ] || return 0
  [[ "$cles" =~ ^$entree(##$entree)*$ ]] || return 1
  printf '%s' "$cles"
}

# Flux de connexion directe dédié : une seule exécution, l'authentificateur du ticket, requise, et sa
# configuration (émetteur, audience, client, clés). Sans clé, l'extension refuse tout ticket.
fidju_flux_passager() {
  local lignes eid fournisseur ecfg id="" config="" cles corps nb
  lignes="$(kc get authentication/flows -r fidju --fields alias --format csv --noquotes)" || return 1
  if ! grep -qx "$flux_passager" <<<"$lignes"; then
    kc create authentication/flows -r fidju -s "alias=$flux_passager" -s providerId=basic-flow -s topLevel=true -s builtIn=false \
      -s "description=Connexion directe de $client_passager (ADR 0077) : une seule exécution, le ticket signé par le cœur. Aucun identifiant, mot de passe ni code n'est lu." >/dev/null || return 1
  fi
  lignes="$(kc get "authentication/flows/$flux_passager/executions" -r fidju --fields id,providerId,authenticationConfig --format csv --noquotes)" || return 1
  while IFS=, read -r eid fournisseur ecfg; do
    [ -n "$eid" ] || continue
    if [ "$fournisseur" = "$authentificateur_passager" ] && [ -z "$id" ]; then
      id="$eid"
      config="$ecfg"
    else
      kc delete "authentication/executions/$eid" -r fidju >/dev/null || return 1
    fi
  done <<<"$lignes"
  if [ -z "$id" ]; then
    id="$(kc create "authentication/flows/$flux_passager/executions/execution" -r fidju -s "provider=$authentificateur_passager" -i)" || return 1
  fi
  exigence "$flux_passager" "$id" REQUIRED 10 || return 1
  if cles="$(lire_cles_ticket)"; then
    if [ -z "$cles" ]; then
      journal "ticket passager : aucune clé publique posée sur le serveur, aucun ticket n'est accepté."
    else
      nb="$(grep -o '##' <<<"$cles" | wc -l)"
      journal "ticket passager : $((nb + 1)) clé(s) publique(s) réglée(s)."
    fi
  else
    cles=""
    journal "ticket passager : fichier de clés publiques illisible, aucun ticket n'est accepté."
  fi
  corps="\"alias\":\"$flux_passager\",\"config\":{\"issuer\":\"$emetteur_ticket\",\"audience\":\"$audience_ticket\",\"client_id\":\"$client_passager\""
  [ -z "$cles" ] || corps="$corps,\"public_keys\":\"$cles\""
  if [ -n "$config" ]; then
    kc update "authentication/config/$config" -r fidju -b "{\"id\":\"$config\",$corps}}" >/dev/null || return 1
  else
    kc create "authentication/executions/$id/config" -r fidju -b "{$corps}}" >/dev/null || return 1
  fi
}

client_passager_json() { # $1 : id du flux dédié
  cat <<JSON
{
  "clientId": "$client_passager",
  "name": "App passager",
  "description": "App passager : seul mode de connexion, le ticket signé par le cœur (flux $flux_passager, ADR 0077 et 0086). Réglé par demarrer.sh à chaque démarrage : un changement fait dans la console est défait au déploiement suivant.",
  "enabled": true,
  "protocol": "openid-connect",
  "publicClient": true,
  "bearerOnly": false,
  "consentRequired": false,
  "standardFlowEnabled": false,
  "implicitFlowEnabled": false,
  "directAccessGrantsEnabled": true,
  "serviceAccountsEnabled": false,
  "authorizationServicesEnabled": false,
  "frontchannelLogout": false,
  "fullScopeAllowed": false,
  "redirectUris": [],
  "webOrigins": [],
  "authenticationFlowBindingOverrides": {"browser": "", "direct_grant": "$1"},
  "attributes": {
    "client.offline.session.idle.timeout": "$passager_inactivite",
    "client.offline.session.max.lifespan": "$passager_maximum",
    "oauth2.device.authorization.grant.enabled": "false",
    "oidc.ciba.grant.enabled": "false",
    "standard.token.exchange.enabled": "false"
  },
  "defaultClientScopes": ["acr", "basic", "email", "profile", "roles", "web-origins"],
  "optionalClientScopes": ["offline_access"]
}
JSON
}

fidju_passager() {
  local id idflux
  fidju_flux_passager || return 1
  idflux="$(kc get authentication/flows -r fidju --fields id,alias --format csv --noquotes | sed -n "s/^\([^,]*\),$flux_passager\$/\1/p")" || return 1
  [ -n "$idflux" ] || return 1
  id="$(client_passager_json "$idflux" | client_creer_ou_regler "$client_passager")" || return 1
  portees_exactes "$id" " acr basic email profile roles web-origins " " offline_access " || return 1
  mappeur_audience_seul "$id" || return 1
  portee_roles_exacte "$id" "${roles_passager[@]}"
}

# g. Client du cœur (C22, #52, #702). Voir l'en-tête, point g.

# État du secret du client du cœur, lu dans le fichier posé par un humain. Positionne deux variables (pas de
# sous-shell, pour ne rien perdre) :
#   etat_secret_coeur : absent (fichier absent, vide ou de blancs), ferme (valeur réservée, retour à la ligne final
#     compris refusé), pose, illisible (autre chose que 32 à 128 lettres, chiffres, _ ou -, retour à la ligne final
#     compris : le cœur lit le fichier tel quel, un retour à la ligne ferait un secret différent de celui de
#     Keycloak), inaccessible (le fichier existe et ce compte ne peut pas le lire) ;
#   secret_coeur : la valeur, seulement dans l'état pose.
etat_secret_coeur=absent
secret_coeur=""
lire_secret_coeur() {
  local fichier="$secrets_mount/$secret_coeur_fichier" brut=""
  etat_secret_coeur=absent
  secret_coeur=""
  [ -e "$fichier" ] || return 0
  brut="$(cat "$fichier" 2>/dev/null && printf x)" || true
  if [ -z "$brut" ]; then
    etat_secret_coeur=inaccessible
    return 0
  fi
  brut="${brut%x}"
  [ -n "${brut//[[:space:]]/}" ] || return 0
  if [ "$brut" = "$secret_coeur_ferme" ]; then
    etat_secret_coeur=ferme
    return 0
  fi
  if [[ "$brut" =~ ^[A-Za-z0-9_-]{32,128}$ ]]; then
    etat_secret_coeur=pose
    secret_coeur="$brut"
  else
    etat_secret_coeur=illisible
  fi
}

# Désactive le client du cœur et remplace son secret par un aléa. $1 : id du client (vide s'il n'existe pas),
# $2 : motif écrit au journal, $3 : ce que devient le cœur.
client_coeur_desactiver() {
  local id="$1"
  if [ -z "$id" ]; then
    journal "client $client_coeur : $2, client non créé ($3)."
    return 0
  fi
  printf '{"enabled":false,"secret":"%s"}' "$(alea 32)" | kc update "clients/$id" -r fidju -f - >/dev/null || return 1
  journal "client $client_coeur : $2, client désactivé et son secret remplacé ($3)."
}

# Fermeture du client du cœur quand aucun secret exploitable n'est posé. Faite EN TÊTE de regler_fidju : si une
# étape suivante échoue, le client est déjà fermé. Un secret illisible ou un fichier non lisible ferment aussi le
# client ; fidju_coeur échoue ensuite pour que le déploiement le dise.
fidju_coeur_fermer_en_tete() {
  local id
  lire_secret_coeur
  [ "$etat_secret_coeur" != pose ] || return 0
  id="$(id_client "$client_coeur")" || { journal "ATTENTION : client $client_coeur : lecture impossible, fermeture non confirmée."; return 1; }
  case "$etat_secret_coeur" in
    absent) client_coeur_desactiver "$id" "secret absent" "le cœur garde le faux annuaire des comptes" ;;
    ferme) client_coeur_desactiver "$id" "fermé" "le cœur reste en mode Keycloak : chaque administration de compte échoue" ;;
    illisible)
      journal "ATTENTION : client $client_coeur : le fichier $secret_coeur_fichier est illisible (32 à 128 lettres, chiffres, _ ou -, sans retour à la ligne, ou la valeur réservée $secret_coeur_ferme). Client désactivé. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md."
      client_coeur_desactiver "$id" "secret illisible" "le cœur reste en mode Keycloak : chaque administration de compte échoue"
      ;;
    inaccessible)
      journal "ATTENTION : client $client_coeur : le fichier $secret_coeur_fichier existe mais n'est pas lisible par Keycloak (droits du fichier). Client désactivé. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md."
      client_coeur_desactiver "$id" "fichier non lisible" "le cœur ne peut pas non plus le lire"
      ;;
  esac
}

# Client du cœur, créé DÉSACTIVÉ : il n'est activé qu'à la fin du réglage (fidju_coeur).
client_coeur_json() { # $1 : secret
  cat <<JSON
{
  "clientId": "$client_coeur",
  "name": "Cœur FIDJU",
  "description": "Cœur : administration des comptes (manage-users, view-users), compte de service seul. Réglé par demarrer.sh.",
  "enabled": false,
  "protocol": "openid-connect",
  "publicClient": false,
  "clientAuthenticatorType": "client-secret",
  "secret": "$1",
  "bearerOnly": false,
  "consentRequired": false,
  "standardFlowEnabled": false,
  "implicitFlowEnabled": false,
  "directAccessGrantsEnabled": false,
  "serviceAccountsEnabled": true,
  "authorizationServicesEnabled": false,
  "frontchannelLogout": false,
  "fullScopeAllowed": false,
  "authenticationFlowBindingOverrides": {"browser": "", "direct_grant": ""},
  "redirectUris": [],
  "webOrigins": [],
  "attributes": {
    "oauth2.device.authorization.grant.enabled": "false",
    "oidc.ciba.grant.enabled": "false",
    "standard.token.exchange.enabled": "false",
    "client_credentials.use_refresh_token": "false",
    "access.token.lifespan": "300"
  },
  "defaultClientScopes": ["acr", "basic", "roles"],
  "optionalClientScopes": []
}
JSON
}

# Aucun mappeur sur le client $1 (id) : un mappeur ajouté dans la console pourrait écrire des rôles dans le jeton.
aucun_mappeur() {
  local mid lignes
  lignes="$(kc get "clients/$1/protocol-mappers/models" -r fidju --fields id --format csv --noquotes)" || return 1
  while read -r mid; do
    [ -n "$mid" ] || continue
    kc delete "clients/$1/protocol-mappers/models/$mid" -r fidju >/dev/null || return 1
  done <<<"$lignes"
}

# Portée de rôles de client du client $1 (id) : les rôles $3… du client $2 (id), et eux seuls ; aucun rôle des autres clients.
portee_roles_client_exacte() {
  local id="$1" cible="$2" cid nom role lignes clients
  shift 2
  clients="$(kc get clients -r fidju --fields id,clientId --format csv --noquotes)" || return 1
  while IFS=, read -r cid nom; do
    [ -n "$cid" ] || continue
    lignes="$(kc get "clients/$id/scope-mappings/clients/$cid" -r fidju --fields name --format csv --noquotes)" || return 1
    while read -r role; do
      [ -n "$role" ] || continue
      if [ "$cid" = "$cible" ] && [[ " $* " == *" $role "* ]]; then continue; fi
      kc delete "clients/$id/scope-mappings/clients/$cid" -r fidju -b "[$(kc get "clients/$cid/roles/$role" -r fidju)]" >/dev/null || return 1
    done <<<"$lignes"
    [ "$cid" = "$cible" ] || continue
    for role in "$@"; do
      if grep -qx "$role" <<<"$lignes"; then continue; fi
      kc create "clients/$id/scope-mappings/clients/$cid" -r fidju -b "[$(kc get "clients/$cid/roles/$role" -r fidju)]" >/dev/null || return 1
    done
  done <<<"$clients"
}

# Compte de service du client $1 (id) : les rôles $3… du client $2 (id) (realm-management), et eux seuls. Aucun rôle de
# royaume hors rôle par défaut (donc aucun rôle de l'application), aucun rôle d'un autre client, aucun groupe.
compte_service_coeur() {
  local id="$1" cible="$2" uid cid nom role gid lignes clients groupes
  shift 2
  uid="$(kc get "clients/$id/service-account-user" -r fidju --fields id --format csv --noquotes)" || return 1
  [ -n "$uid" ] || return 1
  lignes="$(kc get "users/$uid/role-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  while read -r role; do
    [ -n "$role" ] || continue
    if [ "$role" = default-roles-fidju ]; then continue; fi
    kc remove-roles -r fidju --uid "$uid" --rolename "$role" >/dev/null || return 1
  done <<<"$lignes"
  clients="$(kc get clients -r fidju --fields id,clientId --format csv --noquotes)" || return 1
  while IFS=, read -r cid nom; do
    [ -n "$cid" ] || continue
    lignes="$(kc get "users/$uid/role-mappings/clients/$cid" -r fidju --fields name --format csv --noquotes)" || return 1
    while read -r role; do
      [ -n "$role" ] || continue
      if [ "$cid" = "$cible" ] && [[ " $* " == *" $role "* ]]; then continue; fi
      kc remove-roles -r fidju --uid "$uid" --cid "$cid" --rolename "$role" >/dev/null || return 1
    done <<<"$lignes"
    [ "$cid" = "$cible" ] || continue
    for role in "$@"; do
      if grep -qx "$role" <<<"$lignes"; then continue; fi
      kc add-roles -r fidju --uid "$uid" --cid "$cid" --rolename "$role" >/dev/null || return 1
    done
  done <<<"$clients"
  groupes="$(kc get "users/$uid/groups" -r fidju --fields id --format csv --noquotes)" || return 1
  while read -r gid; do
    [ -n "$gid" ] || continue
    kc delete "users/$uid/groups/$gid" -r fidju >/dev/null || return 1
  done <<<"$groupes"
}

# Noms, un par ligne, triés, sans ligne vide.
noms_tries() { sed '/^$/d' | sort; }

# Relit, sans rien écrire, ce que le client $1 (id) et son compte de service possèdent, et le compare à la liste
# voulue : portées $3 (noms entourés d'espaces), rôles $4… du client $2 (id). Toute lecture en échec ou tout écart
# (dont un realm-admin ajouté pendant le réglage) est un échec. Ce n'est pas une confiance dans les écritures
# précédentes : c'est la dernière chose faite avant d'activer le client.
droits_coeur_relus() {
  local id="$1" cible="$2" voulues="$3" uid cid nom lignes attendu clients nom_portee
  shift 3
  attendu="$(printf '%s\n' "$@" | noms_tries)"
  lignes="$(kc get "clients/$id/default-client-scopes" -r fidju --fields name --format csv --noquotes)" || return 1
  [ "$(noms_tries <<<"$lignes" | tr '\n' ' ')" = "$(tr ' ' '\n' <<<"$voulues" | noms_tries | tr '\n' ' ')" ] || { journal "client $client_coeur : portées par défaut inattendues."; return 1; }
  lignes="$(kc get "clients/$id/optional-client-scopes" -r fidju --fields name --format csv --noquotes)" || return 1
  [ -z "$(noms_tries <<<"$lignes")" ] || { journal "client $client_coeur : portée facultative inattendue."; return 1; }
  lignes="$(kc get "clients/$id/protocol-mappers/models" -r fidju --fields id --format csv --noquotes)" || return 1
  [ -z "$(noms_tries <<<"$lignes")" ] || { journal "client $client_coeur : mappeur inattendu."; return 1; }
  lignes="$(kc get "clients/$id/scope-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  [ -z "$(noms_tries <<<"$lignes")" ] || { journal "client $client_coeur : portée de rôle de royaume inattendue."; return 1; }
  uid="$(kc get "clients/$id/service-account-user" -r fidju --fields id --format csv --noquotes)" || return 1
  [ -n "$uid" ] || return 1
  lignes="$(kc get "users/$uid/role-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  [ "$(noms_tries <<<"$lignes")" = default-roles-fidju ] || { journal "client $client_coeur : rôle de royaume inattendu sur le compte de service."; return 1; }
  lignes="$(kc get "users/$uid/groups" -r fidju --fields id --format csv --noquotes)" || return 1
  [ -z "$(noms_tries <<<"$lignes")" ] || { journal "client $client_coeur : groupe inattendu sur le compte de service."; return 1; }
  clients="$(kc get clients -r fidju --fields id,clientId --format csv --noquotes)" || return 1
  while IFS=, read -r cid nom_portee; do
    [ -n "$cid" ] || continue
    nom="" # rôles de ce client, vides sauf pour realm-management
    lignes="$(kc get "users/$uid/role-mappings/clients/$cid" -r fidju --fields name --format csv --noquotes)" || return 1
    if [ "$cid" = "$cible" ]; then nom="$attendu"; fi
    [ "$(noms_tries <<<"$lignes")" = "$nom" ] || { journal "client $client_coeur : rôles inattendus du compte de service sur le client $nom_portee."; return 1; }
    lignes="$(kc get "clients/$id/scope-mappings/clients/$cid" -r fidju --fields name --format csv --noquotes)" || return 1
    [ "$(noms_tries <<<"$lignes")" = "$nom" ] || { journal "client $client_coeur : portée de rôles inattendue sur le client $nom_portee."; return 1; }
  done <<<"$clients"
}

# Réglage complet du client du cœur quand un secret est posé. Écrit désactivé, relit, puis active.
regler_client_coeur_pose() {
  local id gestion voulues portees
  id="$(client_coeur_json "$secret_coeur" | client_creer_ou_regler "$client_coeur")" || return 1
  portees="$(kc get client-scopes -r fidju --fields name --format csv --noquotes)" || return 1
  voulues=" acr basic roles "
  if grep -qx service_account <<<"$portees"; then voulues=" acr basic roles service_account "; fi
  portees_exactes "$id" "$voulues" " " || return 1
  aucun_mappeur "$id" || return 1
  portee_roles_exacte "$id" || return 1
  gestion="$(id_client "$client_gestion")" || return 1
  [ -n "$gestion" ] || return 1
  portee_roles_client_exacte "$id" "$gestion" "${roles_gestion_comptes[@]}" || return 1
  compte_service_coeur "$id" "$gestion" "${roles_gestion_comptes[@]}" || return 1
  droits_coeur_relus "$id" "$gestion" "$voulues" "${roles_gestion_comptes[@]}" || return 1
  printf '{"enabled":true}' | kc update "clients/$id" -r fidju -f - >/dev/null || return 1
}

fidju_coeur() {
  local id
  lire_secret_coeur
  case "$etat_secret_coeur" in
    absent | ferme) return 0 ;; # déjà fermé en tête de regler_fidju
    illisible | inaccessible) return 1 ;; # fermé et signalé en tête
  esac
  if ! regler_client_coeur_pose; then
    # Quoi qu'il soit arrivé, le client ne reste pas ouvert.
    id="$(id_client "$client_coeur" 2>/dev/null)" || id=""
    if [ -n "$id" ]; then
      client_coeur_desactiver "$id" "réglage incomplet" "le cœur ne peut pas obtenir de jeton" || journal "ATTENTION : client $client_coeur : fermeture après échec impossible."
    fi
    return 1
  fi
  journal "client $client_coeur : réglé (confidentiel, compte de service seul, rôles ${roles_gestion_comptes[0]} et ${roles_gestion_comptes[1]} de $client_gestion, aucun rôle de l'application, droits relus)."
}

regler_fidju() {
  # Avant tout : le client du cœur est fermé s'il n'y a pas de secret exploitable (B2 de la revue de conformité).
  fidju_coeur_fermer_en_tete || { journal "royaume fidju : fermeture du client $client_coeur non confirmée."; return 1; }
  # D'abord ce qui ferme les sessions longues : rôle par défaut vidé, portée offline_access retirée (royaume
  # neuf : le plus tôt possible après le démarrage de Keycloak ; il ne contient alors aucun compte).
  fidju_role_par_defaut || { journal "royaume fidju : rôle par défaut non vidé."; return 1; }
  fidju_portee_hors_ligne || { journal "royaume fidju : portée offline_access non retirée des autres clients."; return 1; }
  fidju_royaume || { journal "royaume fidju : sessions et politique de mot de passe non réglées."; return 1; }
  fidju_profil || { journal "royaume fidju : profil utilisateur non réglé."; return 1; }
  fidju_role_double_facteur || { journal "royaume fidju : rôle technique du double facteur non réglé."; return 1; }
  fidju_flux || { journal "royaume fidju : flux de connexion avec double facteur non réglés."; return 1; }
  fidju_client || { journal "royaume fidju : client $client_back_office non réglé."; return 1; }
  fidju_passager || { journal "royaume fidju : connexion du passager (flux $flux_passager, client $client_passager) non réglée."; return 1; }
  fidju_coeur || { journal "royaume fidju : client $client_coeur du cœur non réglé."; return 1; }
  journal "royaume fidju réglé : sessions, mot de passe, thème $theme_connexion et politique CSP, profil, rôle par défaut vide, double facteur exigé pour les rôles du back-office, client $client_back_office ($url_publique/), connexion du passager par ticket (client $client_passager, session hors ligne 30 et 90 jours, journal des connexions 90 jours)."
}

# Supprime les comptes de service temporaires du royaume master (celui-ci compris, en dernier).
supprimer_temporaires() {
  local id client_id actuel=""
  while IFS=, read -r id client_id; do
    [[ "$client_id" == "$prefixe_temporaire"* ]] || continue
    if [ "$client_id" = "$client_temporaire" ]; then
      actuel="$id"
    else
      kc delete "clients/$id" -r master || return 1
    fi
  done < <(kc get clients -r master --fields id,clientId --format csv --noquotes)
  [ -z "$actuel" ] || kc delete "clients/$actuel" -r master
}

# Jeton du compte de service temporaire. Secret par variable d'environnement de kcadm, jamais sur
# la ligne de commande. À refaire après le réglage de l'URL frontale du royaume master : elle
# change l'émetteur attendu des jetons de ce royaume, et le jeton précédent est refusé (401).
authentifier() {
  KC_CLI_CLIENT_SECRET="$secret_temporaire" "$kc_home/bin/kcadm.sh" config credentials \
    --config "$cfg" --server "$url_interne" --realm master --client "$client_temporaire" >/dev/null 2>&1
}

regler() {
  local i resultat=0
  for i in $(seq 1 180); do
    if (pret) 2>/dev/null; then break; fi
    [ "$i" -lt 180 ] || { journal "ATTENTION : Keycloak non prêt après 15 minutes : royaumes non réglés."; return 0; }
    sleep 5
  done
  # Configuration de kcadm (jeton, secret) en mémoire, supprimée à la sortie de cette fonction,
  # qui tourne dans son propre sous-shell (regler &), même interrompue.
  if ! cfg="$(mktemp -p /dev/shm fidju-kcadm.XXXXXX)"; then
    journal "ATTENTION : /dev/shm indisponible : royaumes non réglés. Voir infra/recette/README.md."
    return 0
  fi
  trap 'rm -f "$cfg" "$cfg".*' EXIT
  if ! authentifier; then
    journal "ATTENTION : compte de service temporaire inutilisable : royaumes non réglés. Voir infra/recette/README.md."
    return 0
  fi
  regler_fidju || {
    journal "ATTENTION : réglage du royaume fidju incomplet. Voir infra/recette/README.md."
    resultat=1
  }
  regler_master || {
    journal "ATTENTION : réglage du royaume master incomplet. Voir infra/recette/README.md."
    resultat=1
  }
  if ! { authentifier && supprimer_temporaires >/dev/null 2>&1; }; then
    journal "ATTENTION : compte de service temporaire $client_temporaire non supprimé (le démarrage suivant le supprimera ; sinon, le supprimer dans la console). Voir infra/recette/README.md."
    resultat=1
  fi
  [ "$resultat" -eq 0 ] && journal "réglages terminés."
  return 0
}

KC_DB_PASSWORD="$(lire_secret keycloak_db_password)"
KC_BOOTSTRAP_ADMIN_PASSWORD="$(lire_secret keycloak_admin_password)"
export KC_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD

client_temporaire="$prefixe_temporaire$(alea 4)"
secret_temporaire="$(alea 32)"
cfg=""
# Secret passé au seul processus de la commande, par une variable lue par nom (--client-secret:env).
if FIDJU_SECRET_DEMARRAGE="$secret_temporaire" "$kc_home/bin/kc.sh" bootstrap-admin service \
  --client-id "$client_temporaire" --client-secret:env FIDJU_SECRET_DEMARRAGE --no-prompt; then
  journal "compte de service temporaire $client_temporaire créé."
  regler &
else
  journal "ATTENTION : compte de service temporaire non créé : royaumes non réglés à ce démarrage."
fi

exec "$kc_home/bin/kc.sh" start --import-realm
