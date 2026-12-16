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
#       prénom, nom et adresse électronique facultatifs, attributs non déclarés refusés (C72) ; rôle par défaut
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
#    f. connexion du passager par ticket (L1-ACC-01, issue #669 partie 2b ; ADR 0077 et 0086), avec l'image
#       de l'extension infra/keycloak/extension-ticket (même réglages qu'en développement, voir
#       infra/keycloak/demarrer-dev.sh) : `offline_access` retiré du rôle par défaut et de tous les clients
#       sauf `fidju-passenger-app` (le tout PREMIER réglage du royaume, pour fermer au plus tôt la fenêtre
#       qui suit un import) ; session hors ligne de 30 jours d'inactivité et 90 jours au plus, journal des
#       connexions gardé 90 jours ; flux dédié `fidju-ticket-passager` (le seul authentificateur du ticket) ;
#       client public `fidju-passenger-app` (portée de rôles PASSENGER et offline_access, flux dédié, aucun
#       autre mode de connexion). Les clés publiques du ticket se lisent dans le secret facultatif
#       `passager_ticket_cles_publiques` : absent ou vide, le déploiement réussit et aucun ticket n'est
#       accepté (fermé par défaut). Le plafond de 10 heures du back-office et le royaume master ne bougent pas ;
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
# Schéma privé de retour de l'app chauffeur (adresse exacte posée par infra/scripts/enroler-tablette.sh).
readonly schema_retour_chauffeur='sn.fidju.chauffeur:'
readonly theme_connexion=fidju
# Politique de mot de passe du royaume fidju (C73).
readonly politique_mot_de_passe='length(12) and notUsername and notEmail and passwordHistory(3)'

# Connexion du passager (ADR 0077 et 0086). Durées en secondes : session hors ligne de 30 jours d'inactivité et
# 90 jours au plus (décision 1 de l'ADR 0086), journal des connexions gardé 90 jours (décision 2).
readonly client_passager=fidju-passenger-app
readonly flux_passager=fidju-ticket-passager
readonly authentificateur_passager=fidju-passenger-ticket
readonly roles_passager=(PASSENGER offline_access)
readonly portees_passager=" acr basic email profile roles web-origins "
readonly hors_ligne_inactivite=2592000
readonly hors_ligne_maximum=7776000
readonly connexions_conservation=7776000
readonly secret_cles_ticket=passager_ticket_cles_publiques
# Émetteur (iss) et audience (aud) du ticket : valeurs identiques à celles du cœur (mêmes noms de variables). Vides,
# aucun ticket n'est accepté. Elles entrent dans du JSON ci-dessous : caractères limités.
emetteur_ticket="${FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:-}"
audience_ticket="${FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:-}"

# Nom de site seul (ex. recette.fidju.sn, localhost en CI) : il entre dans du JSON ci-dessous.
if [[ ! "$domaine" =~ ^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$ ]]; then
  echo "FIDJU_DOMAIN invalide : $domaine (nom de site attendu, sans https://)." >&2
  exit 1
fi
readonly url_publique="https://$domaine"
# Valeur invalide : jamais écrite dans le JSON, le flux reste fermé et le réglage du passager est signalé
# (ligne ATTENTION) sans arrêter Keycloak.
reglage_ticket_invalide=0
for valeur in "$emetteur_ticket" "$audience_ticket"; do
  if [[ ! "$valeur" =~ ^[A-Za-z0-9._:/-]{0,200}$ ]]; then
    reglage_ticket_invalide=1
    emetteur_ticket=""
    audience_ticket=""
  fi
done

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
# l'administrateur seul ; prénom, nom et adresse électronique FACULTATIFS (issue #669 partie 2b : un passager
# n'a ni prénom ni nom, et avec un prénom et un nom exigés Keycloak refusait la création du compte et sa
# connexion, « Account is not fully set up ». Keycloak ne sait pas exiger ces champs du seul personnel : le
# personnel et les chauffeurs les ont aussi facultatifs, voir « choix à trancher » de la pull request) ; aucun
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

# Audience écrite telle quelle (included.custom.audience) : le royaume de recette n'a pas encore de
# client fidju-backend (C22, #52), et la forme « included.client.audience » du développement
# n'ajoute rien quand le client nommé n'existe pas.
readonly mappeur_audience='"name":"audience-fidju-backend","protocol":"openid-connect","protocolMapper":"oidc-audience-mapper","config":{"included.custom.audience":"fidju-backend","id.token.claim":"false","access.token.claim":"true","introspection.token.claim":"true"}'

fidju_client() {
  local id portees voulues nom pid mid lignes role
  id="$(kc get clients -r fidju -q "clientId=$client_back_office" --fields id --format csv --noquotes)" || return 1
  if [ -z "$id" ]; then
    client_back_office_json | kc create clients -r fidju -f - >/dev/null || return 1
    id="$(kc get clients -r fidju -q "clientId=$client_back_office" --fields id --format csv --noquotes)" || return 1
  else
    client_back_office_json | kc update "clients/$id" -r fidju -f - >/dev/null || return 1
  fi
  [ -n "$id" ] || return 1

  # Portées de client : exactement celles du fichier, aucune portée facultative.
  voulues=" acr basic profile roles web-origins "
  for portees in default optional; do
    while IFS=, read -r pid nom; do
      [ -n "$pid" ] || continue
      if [ "$portees" = optional ] || [[ "$voulues" != *" $nom "* ]]; then
        kc delete "clients/$id/$portees-client-scopes/$pid" -r fidju >/dev/null || return 1
      fi
    done < <(kc get "clients/$id/$portees-client-scopes" -r fidju --fields id,name --format csv --noquotes)
  done
  lignes="$(kc get "clients/$id/default-client-scopes" -r fidju --fields name --format csv --noquotes)" || return 1
  for nom in $voulues; do
    grep -qx "$nom" <<<"$lignes" && continue
    pid="$(kc get client-scopes -r fidju --fields id,name --format csv --noquotes | sed -n "s/^\([^,]*\),$nom\$/\1/p")"
    [ -n "$pid" ] || return 1
    kc update "clients/$id/default-client-scopes/$pid" -r fidju >/dev/null || return 1
  done

  # Audience fidju-backend, comme en développement ; aucun autre mappeur (un mappeur ajouté dans
  # la console pourrait écrire des rôles dans le jeton).
  pid=""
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

  # Portée de rôles : les quatre rôles du back-office, et eux seuls (#50).
  lignes="$(kc get "clients/$id/scope-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  while read -r role; do
    [ -n "$role" ] || continue
    [[ " ${roles_back_office[*]} " == *" $role "* ]] && continue
    kc delete "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done <<<"$lignes"
  for role in "${roles_back_office[@]}"; do
    grep -qx "$role" <<<"$lignes" && continue
    kc create "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done
}

# --- Connexion du passager par ticket (L1-ACC-01, issue #669 partie 2b ; ADR 0077 et 0086) ------------------

# Retire `offline_access` des clients autres que fidju-passenger-app, de la liste des portées facultatives
# offertes d'office aux nouveaux clients, et vérifie que le rôle par défaut est vide : ni chauffeur, ni
# back-office, ni client créé plus tard ne peut obtenir de session hors ligne (ADR 0086, C20). Rejouable, sans
# effet quand c'est fait. Premier réglage du royaume : à l'import d'un royaume, Keycloak ajoute d'office
# offline_access et uma_authorization au rôle par défaut et offre offline_access à ses clients intégrés
# (account, admin-cli, security-admin-console…) ; la fenêtre ne dure que jusqu'ici.
# realm-management : client interne, réservé aux jetons (bearer-only), dont Keycloak refuse de modifier les portées.
fidju_hors_ligne() {
  local id_offline cid nom portees ret=0
  id_offline="$(kc get client-scopes -r fidju --fields id,name --format csv --noquotes | sed -n 's/^\([^,]*\),offline_access$/\1/p')"
  [ -n "$id_offline" ] || { journal "portée offline_access introuvable."; return 1; }
  portees="$(kc get default-optional-client-scopes -r fidju --fields id --format csv --noquotes)" || return 1
  if grep -qx "$id_offline" <<<"$portees"; then
    kc delete "default-optional-client-scopes/$id_offline" -r fidju >/dev/null || return 1
  fi
  while IFS=, read -r cid nom; do
    case "$nom" in '' | "$client_passager" | realm-management) continue ;; esac
    # Une lecture en échec compte comme un échec : sans elle, rien ne prouve que la portée est retirée.
    portees="$(kc get "clients/$cid/optional-client-scopes" -r fidju --fields id --format csv --noquotes)" || { ret=1; continue; }
    if grep -qx "$id_offline" <<<"$portees"; then
      kc delete "clients/$cid/optional-client-scopes/$id_offline" -r fidju >/dev/null || ret=1
    fi
  done < <(kc get clients -r fidju --fields id,clientId --format csv --noquotes)
  [ "$(kc get roles/default-roles-fidju/composites -r fidju --fields name --format csv --noquotes | grep -c .)" = 0 ] || ret=1
  return "$ret"
}

# Royaume : session hors ligne (ADR 0086, décision 1) et journal des connexions (décision 2). Le journal
# d'administration (adminEvents) n'est pas touché : sa durée reste à décider. Le plafond de 10 heures du
# back-office (ssoSession*, client.session.*) n'est pas touché non plus.
fidju_passager_royaume() {
  kc update realms/fidju -s "offlineSessionIdleTimeout=$hors_ligne_inactivite" \
    -s offlineSessionMaxLifespanEnabled=true -s "offlineSessionMaxLifespan=$hors_ligne_maximum" \
    -s eventsEnabled=true -s "eventsExpiration=$connexions_conservation" >/dev/null
}

# Clés publiques du ticket : secret facultatif, une ou plusieurs clés séparées par `##` (rotation). Imprime la valeur
# sans espaces ni retours à la ligne. Fichier absent ou vide : rien (fermé). Contenu qui n'est pas du Base64 : code 1.
cles_ticket() {
  local fichier="$secrets_mount/$secret_cles_ticket" valeur
  [ -s "$fichier" ] || return 0
  valeur="$(tr -d ' \t\r\n' <"$fichier")"
  [[ "$valeur" =~ ^[A-Za-z0-9+/=#]*$ ]] || return 1
  printf '%s' "$valeur"
}

# Flux dédié : une seule exécution, l'authentificateur du ticket, obligatoire, et sa configuration. Tout autre
# élément du flux est supprimé. Aucune clé n'est jamais écrite ici : elle vient du secret facultatif.
fidju_flux_passager() {
  local lignes id fournisseur priorite config id_exec="" id_config="" cles corps ok=0
  if ! cles="$(cles_ticket)"; then
    journal "ATTENTION : $secret_cles_ticket n'est pas une suite de clés en Base64 séparées par ## : aucune clé posée, connexion du passager fermée."
    cles=""
    ok=1
  fi
  if [ "$reglage_ticket_invalide" = 1 ]; then
    journal "ATTENTION : émetteur ou audience du ticket invalide : connexion du passager fermée."
    ok=1
  fi
  lignes="$(kc get authentication/flows -r fidju --fields alias --format csv --noquotes)" || return 1
  if ! grep -qx "$flux_passager" <<<"$lignes"; then
    kc create authentication/flows -r fidju -s "alias=$flux_passager" -s providerId=basic-flow -s topLevel=true \
      -s builtIn=false \
      -s "description=Flux de connexion directe de $client_passager (ADR 0077) : une seule exécution, le ticket signé par le cœur. Aucun identifiant, mot de passe ni code n'est lu. Réglé par infra/recette/keycloak/demarrer.sh." \
      >/dev/null || return 1
  fi
  lignes="$(kc get "authentication/flows/$flux_passager/executions" -r fidju \
    --fields id,providerId,priority,authenticationConfig --format csv --noquotes)" || return 1
  while IFS=, read -r id fournisseur priorite config; do
    [ -n "$id" ] || continue
    if [ "$fournisseur" = "$authentificateur_passager" ] && [ -z "$id_exec" ]; then
      id_exec="$id"
      id_config="$config"
    else
      kc delete "authentication/executions/$id" -r fidju >/dev/null || return 1
    fi
  done <<<"$lignes"
  if [ -z "$id_exec" ]; then
    id_exec="$(kc create "authentication/flows/$flux_passager/executions/execution" -r fidju \
      -s "provider=$authentificateur_passager" -i)" || return 1
    [ -n "$id_exec" ] || return 1
    id_config=""
  fi
  exigence "$flux_passager" "$id_exec" REQUIRED 10 || return 1
  corps="{\"alias\":\"$flux_passager\",\"config\":{\"issuer\":\"$emetteur_ticket\",\"audience\":\"$audience_ticket\",\"client_id\":\"$client_passager\",\"public_keys\":\"$cles\"}}"
  if [ -n "$id_config" ]; then
    kc update "authentication/config/$id_config" -r fidju -b "${corps%\}},\"id\":\"$id_config\"}" >/dev/null || return 1
  else
    kc create "authentication/executions/$id_exec/config" -r fidju -b "$corps" >/dev/null || return 1
  fi
  if [ -n "$cles" ]; then
    journal "connexion du passager : $(awk -F'##' '{print NF}' <<<"$cles") clé(s) publique(s) du ticket posée(s)."
  else
    journal "connexion du passager : aucune clé publique du ticket (secret $secret_cles_ticket absent ou vide) : fermée, aucun ticket accepté."
  fi
  return "$ok"
}

client_passager_json() { # identifiant du flux dédié
  cat <<JSON
{
  "clientId": "$client_passager",
  "name": "App passager",
  "description": "App passager (ADR 0077 et 0086) : ticket du cœur par le flux $flux_passager, session hors ligne 30 et 90 jours. Réglé par demarrer.sh : la console n'y change rien durablement.",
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
  "authenticationFlowBindingOverrides": {"browser": "", "direct_grant": "$1"},
  "redirectUris": [],
  "webOrigins": [],
  "attributes": {
    "client.offline.session.idle.timeout": "$hors_ligne_inactivite",
    "client.offline.session.max.lifespan": "$hors_ligne_maximum",
    "oauth2.device.authorization.grant.enabled": "false",
    "oidc.ciba.grant.enabled": "false",
    "standard.token.exchange.enabled": "false"
  }
}
JSON
}

# Portées d'un client : exactement les portées par défaut $2 et facultatives $3 (listes entourées d'espaces).
portees_exactes() { # identifiant du client, portées par défaut, portées facultatives
  local genre voulues pid nom lignes
  for genre in default optional; do
    [ "$genre" = default ] && voulues="$2" || voulues="$3"
    while IFS=, read -r pid nom; do
      [ -n "$pid" ] || continue
      [[ "$voulues" == *" $nom "* ]] || kc delete "clients/$1/$genre-client-scopes/$pid" -r fidju >/dev/null || return 1
    done < <(kc get "clients/$1/$genre-client-scopes" -r fidju --fields id,name --format csv --noquotes)
    lignes="$(kc get "clients/$1/$genre-client-scopes" -r fidju --fields name --format csv --noquotes)" || return 1
    for nom in $voulues; do
      grep -qx "$nom" <<<"$lignes" && continue
      pid="$(kc get client-scopes -r fidju --fields id,name --format csv --noquotes | sed -n "s/^\([^,]*\),$nom\$/\1/p")"
      [ -n "$pid" ] || return 1
      kc update "clients/$1/$genre-client-scopes/$pid" -r fidju >/dev/null || return 1
    done
  done
}

fidju_client_passager() {
  local id flux nom role mid pid lignes
  flux="$(kc get authentication/flows -r fidju --fields id,alias --format csv --noquotes | sed -n "s/^\([^,]*\),$flux_passager\$/\1/p")"
  [ -n "$flux" ] || return 1
  id="$(kc get clients -r fidju -q "clientId=$client_passager" --fields id --format csv --noquotes)" || return 1
  if [ -z "$id" ]; then
    client_passager_json "$flux" | kc create clients -r fidju -f - >/dev/null || return 1
    id="$(kc get clients -r fidju -q "clientId=$client_passager" --fields id --format csv --noquotes)" || return 1
  else
    client_passager_json "$flux" | kc update "clients/$id" -r fidju -f - >/dev/null || return 1
  fi
  [ -n "$id" ] || return 1
  # `offline_access` : portée facultative de ce seul client ; les autres portées de la liste de développement.
  portees_exactes "$id" "$portees_passager" " offline_access " || return 1

  # Audience fidju-backend, et aucun autre mappeur (un mappeur ajouté pourrait écrire des rôles dans le jeton).
  pid=""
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

  # Portée de rôles : PASSENGER et offline_access, et eux seuls. Sans cette limite, un passager devenu
  # administrateur recevrait ce rôle au renouvellement de sa session hors ligne.
  lignes="$(kc get "clients/$id/scope-mappings/realm" -r fidju --fields name --format csv --noquotes)" || return 1
  while read -r role; do
    [ -n "$role" ] || continue
    [[ " ${roles_passager[*]} " == *" $role "* ]] && continue
    kc delete "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done <<<"$lignes"
  for role in "${roles_passager[@]}"; do
    grep -qx "$role" <<<"$lignes" && continue
    kc create "clients/$id/scope-mappings/realm" -r fidju -b "[$(kc get "roles/$role" -r fidju)]" >/dev/null || return 1
  done
}

regler_fidju() {
  local statut_passager=0
  # Fermer d'abord la fenêtre qui suit l'import : rôle par défaut vide et offline_access retiré des clients.
  fidju_role_par_defaut || { journal "royaume fidju : rôle par défaut non vidé."; return 1; }
  fidju_hors_ligne || { journal "royaume fidju : offline_access non retiré des clients autres que $client_passager."; return 1; }
  fidju_royaume || { journal "royaume fidju : sessions et politique de mot de passe non réglées."; return 1; }
  fidju_profil || { journal "royaume fidju : profil utilisateur non réglé."; return 1; }
  fidju_role_double_facteur || { journal "royaume fidju : rôle technique du double facteur non réglé."; return 1; }
  fidju_flux || { journal "royaume fidju : flux de connexion avec double facteur non réglés."; return 1; }
  fidju_client || { journal "royaume fidju : client $client_back_office non réglé."; return 1; }
  journal "royaume fidju réglé : sessions, mot de passe, thème $theme_connexion et politique CSP, profil, rôle par défaut vide, double facteur exigé pour les rôles du back-office, client $client_back_office ($url_publique/)."
  # Connexion du passager : en dernier, pour qu'une erreur ici ne retarde pas les réglages du back-office, déjà en place.
  fidju_passager_royaume || { journal "royaume fidju : session hors ligne et journal des connexions non réglés."; return 1; }
  # Un réglage invalide (clé mal formée, émetteur ou audience) laisse le flux fermé : le client est réglé quand même.
  fidju_flux_passager || { statut_passager=1; journal "royaume fidju : flux $flux_passager non réglé ou fermé par une valeur invalide."; }
  fidju_client_passager || { statut_passager=1; journal "royaume fidju : client $client_passager non réglé."; }
  [ "$statut_passager" = 0 ] || return 1
  journal "royaume fidju réglé pour le passager : client $client_passager, flux $flux_passager, session hors ligne de 30 jours d'inactivité et 90 jours au plus, journal des connexions de 90 jours."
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
