#!/usr/bin/env bash
# Essai de la connexion du passager sur le VRAI royaume de développement (L1-ACC-01, issue #669, partie 2a ;
# ADR 0077 et 0086). Rejouable en CI et sur un poste.
#
# Démarre un Keycloak éphémère (base H2 jetable) exactement comme le service `keycloak` de
# infra/docker-compose.yml : image de l'extension, même script de démarrage (keycloak/demarrer-dev.sh), même
# royaume importé (keycloak/realm-fidju.json, jamais une copie), même émetteur et même audience du ticket
# (lus dans .env.example). Seuls les secrets sont jetables et tirés au hasard. Puis il rejoue les critères
# de la connexion du passager et vérifie que les connexions du chauffeur et du back-office n'ont pas bougé.
# Un écart fait échouer le script (code 1) ; le tableau des résultats dit lequel.
#
# Trois démarrages : (1) variable de la clé publique ABSENTE ; (2) variable VIDE, comme dans .env.example ;
# (3) clé présente, générée par infra/scripts/generer-cle-ticket.sh lui-même (la clé privée qu'il écrit signe
# les tickets de l'essai). Les deux premiers prouvent que Keycloak démarre et que rien n'est accepté sans clé.
#
# Usage : essayer-connexion-passager.sh (--image NOM | --distribution DIR --jar FICHIER) [--sortie F.md] [--journal F.log]
#   --image NOM                       image construite par infra/docker-compose.yml (docker compose build keycloak) ;
#   --distribution DIR --jar FICHIER  distribution Keycloak décompressée et jar de l'extension (poste sans Docker) ;
#   --sortie F    écrit aussi le tableau des résultats (Markdown) dans F ;
#   --journal F   copie le journal de Keycloak du démarrage avec clé dans F (données fictives seulement).
# Variable : FIDJU_ESSAI_PORT (port local, 18082 par défaut).
#
# Aucun secret réel : mots de passe, secrets des clients et clés sont tirés au hasard à chaque exécution, gardés dans
# un dossier temporaire en 0700, détruits à la fin. Identifiants et numéros de téléphone sont fictifs.
# Dépendances : curl, jq, openssl, perl ; docker (--image) ou java 21 (--distribution).
# La fabrication de ticket est celle de l'essai de l'extension (bibliothèque ticket-lib.sh), pas une copie.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INFRA_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_DIR="$(cd "$INFRA_DIR/.." && pwd)"
REALM_FILE="$INFRA_DIR/keycloak/realm-fidju.json"
ENV_EXAMPLE="$INFRA_DIR/.env.example"
THEME_DIR="$INFRA_DIR/recette/keycloak/themes/fidju"
START_SCRIPT="$INFRA_DIR/keycloak/demarrer-dev.sh"
CORE_YML="$REPO_DIR/backend/src/main/resources/application.yml"

IMAGE=""
DIST=""
JAR=""
SORTIE=""
JOURNAL_SORTIE=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --image) IMAGE="${2:?--image demande le nom de l image}"; shift 2 ;;
    --distribution) DIST="${2:?--distribution demande un dossier}"; shift 2 ;;
    --jar) JAR="${2:?--jar demande un fichier}"; shift 2 ;;
    --sortie) SORTIE="${2:?--sortie demande un fichier}"; shift 2 ;;
    --journal) JOURNAL_SORTIE="${2:?--journal demande un fichier}"; shift 2 ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done
if { [ -n "$IMAGE" ] && [ -n "$DIST" ]; } || { [ -z "$IMAGE" ] && [ -z "$DIST" ]; }; then
  echo "Donner soit --image, soit --distribution avec --jar." >&2; exit 2
fi
if [ -n "$DIST" ] && { [ ! -x "$DIST/bin/kc.sh" ] || [ ! -f "${JAR:-/inexistant}" ]; }; then
  echo "--distribution doit pointer une distribution Keycloak (bin/kc.sh) et --jar le jar de l'extension." >&2; exit 2
fi
for outil in curl jq openssl perl; do
  command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }
done
if [ -n "$IMAGE" ]; then command -v docker >/dev/null || { echo "Outil manquant : docker" >&2; exit 2; }; fi

PORT="${FIDJU_ESSAI_PORT:-18082}"
BASE="http://127.0.0.1:${PORT}"
REALM="fidju"
CLIENT="fidju-passenger-app"
TOKEN_URL="$BASE/realms/$REALM/protocol/openid-connect/token"
AUTH_URL="$BASE/realms/$REALM/protocol/openid-connect/auth"

WORK="$(mktemp -d)"
chmod 0700 "$WORK"
CONTENEUR="fidju-essai-passager-$$"
KC_PID=""
DEMARRE=0
NUM=0
ECARTS=0
RAPPORT="$WORK/rapport.md"
: > "$WORK/tickets.txt"   # tous les tickets fabriqués (pour la recherche dans les journaux)
: > "$WORK/jetons.txt"    # tous les jetons reçus
declare -A ID_UTIL

nettoyer() {
  local statut=$?
  if [ "$statut" -ne 0 ] && [ "$DEMARRE" = 1 ]; then
    echo "--- Journal de Keycloak (80 dernières lignes) ---" >&2
    journal | tail -n 80 >&2 || true
  fi
  arreter
  rm -rf "$WORK"
  exit "$statut"
}
trap nettoyer EXIT

masquer() { if [ "${GITHUB_ACTIONS:-}" = true ]; then echo "::add-mask::$1"; fi; }
aleatoire() { openssl rand -hex 24; }
valeur_env() { sed -n "s/^$1=//p" "$ENV_EXAMPLE" | head -n 1; }

# Fabrication de tickets, clés et outils JWT : la bibliothèque de l'essai de l'extension, une seule copie.
ISSUER="$(valeur_env FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER)"   # iss et aud : ceux de .env.example,
AUD="$(valeur_env FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE)"    # lus par Keycloak (import) et par le cœur
# shellcheck source-path=SCRIPTDIR/../keycloak/extension-ticket/essai source=ticket-lib.sh
. "$INFRA_DIR/keycloak/extension-ticket/essai/ticket-lib.sh"
if [ -z "$ISSUER" ] || [ -z "$AUD" ]; then
  echo "Émetteur ou audience du ticket absents de .env.example." >&2; exit 2
fi

# ---------------------------------------------------------------------------------------------
# Secrets jetables et clés
# ---------------------------------------------------------------------------------------------
ADMIN_USER="essai-admin"
for f in admin-mdp mdp-tests secret-backend secret-tablette-1 secret-tablette-2 secret-tablette-3; do
  aleatoire | tr -d '\n' > "$WORK/$f"; masquer "$(cat "$WORK/$f")"
done
# Paire de DÉVELOPPEMENT produite par le script de génération du dépôt (clé privée : fichier, clé publique : variable).
"$SCRIPT_DIR/generer-cle-ticket.sh" --dossier "$WORK/cle-generee" --env "$WORK/env-genere" >/dev/null
cp "$WORK/cle-generee/cle-privee.pem" "$WORK/cle-dev.pem"
openssl pkey -in "$WORK/cle-dev.pem" -pubout -out "$WORK/cle-dev.pub.pem"
PUBLIQUE="$(sed -n 's/^FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS=//p' "$WORK/env-genere")"
nouvelle_cle_ec cle-autre
KID_DEV="$(kid_de cle-dev)"
KID_AUTRE="$(kid_de cle-autre)"
# La clé privée n'est jamais affichée, pas même pour la masquer : `::add-mask::` ne prend que la première ligne.

# ---------------------------------------------------------------------------------------------
# Démarrage, arrêt, journal de Keycloak : comme le service du compose (même script, mêmes variables)
# ---------------------------------------------------------------------------------------------
demarrer() { # demarrer [avec-cle-absente | avec-cle-vide | avec-cle]
  local mode="$1"
  local env_kc=(
    "KC_BOOTSTRAP_ADMIN_USERNAME=$ADMIN_USER" "KC_BOOTSTRAP_ADMIN_PASSWORD=$(cat "$WORK/admin-mdp")"
    "FIDJU_KC_BACKEND_CLIENT_SECRET=$(cat "$WORK/secret-backend")"
    "FIDJU_KC_TABLET_1_SECRET=$(cat "$WORK/secret-tablette-1")"
    "FIDJU_KC_TABLET_2_SECRET=$(cat "$WORK/secret-tablette-2")"
    "FIDJU_KC_TABLET_3_SECRET=$(cat "$WORK/secret-tablette-3")"
    "FIDJU_KC_TEST_USERS_PASSWORD=$(cat "$WORK/mdp-tests")"
    "FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER=$ISSUER" "FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE=$AUD")
  case "$mode" in
    avec-cle-absente) ;;
    avec-cle-vide) env_kc+=("FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS=") ;;
    avec-cle) env_kc+=("FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS=$PUBLIQUE") ;;
    *) echo "mode inconnu : $mode" >&2; exit 2 ;;
  esac
  if [ -n "$IMAGE" ]; then
    local args=(run -d --name "$CONTENEUR" -p "127.0.0.1:${PORT}:8080")
    local v
    for v in "${env_kc[@]}"; do args+=(-e "$v"); done
    args+=(-v "$REALM_FILE:/opt/keycloak/data/import/realm-fidju.json:ro" -v "$THEME_DIR:/opt/keycloak/themes/fidju:ro"
      -v "$START_SCRIPT:/opt/fidju/demarrer-dev.sh:ro" --entrypoint /bin/bash "$IMAGE" /opt/fidju/demarrer-dev.sh start-dev --import-realm)
    docker "${args[@]}" >/dev/null
  else
    rm -rf "$WORK/kc"; mkdir -p "$WORK/kc"
    cp -a "$DIST/." "$WORK/kc/"
    cp "$JAR" "$WORK/kc/providers/"
    mkdir -p "$WORK/kc/data/import" "$WORK/kc/themes"
    cp "$REALM_FILE" "$WORK/kc/data/import/realm-fidju.json"
    cp -R "$THEME_DIR" "$WORK/kc/themes/fidju"
    : > "$WORK/kc.log"
    rm -f "$WORK/repere"   # le repère d'un démarrage précédent ne doit pas être pris pour celui-ci
    (cd "$WORK/kc" && exec env "${env_kc[@]}" FIDJU_KC_HOME="$WORK/kc" FIDJU_KC_URL="$BASE" FIDJU_KC_REPERE="$WORK/repere" \
      bash "$START_SCRIPT" start-dev --http-host=127.0.0.1 --http-port="$PORT" --import-realm >>"$WORK/kc.log" 2>&1) &
    KC_PID=$!
  fi
  DEMARRE=1
  ADMIN_TOKEN_AT=""
  # « Sain » pour le compose = repère posé par demarrer-dev.sh : rôle par défaut vidé, flux du passager présent.
  local pret=0
  for _ in $(seq 1 120); do
    if repere_present; then pret=1; break; fi
    sleep 2
  done
  [ "$pret" = 1 ] || { echo "Keycloak pas sain après 240 s (repère de demarrer-dev.sh absent)." >&2; exit 1; }
  # Les tickets sont refusés pendant les 5 premières secondes du serveur (extension : tolérance au redémarrage).
  sleep 8
}
repere_present() {
  if [ -n "$IMAGE" ]; then docker exec "$CONTENEUR" test -f /tmp/fidju-reglages-ok 2>/dev/null
  else [ -f "$WORK/repere" ]; fi
}
arreter() {
  if [ -n "$IMAGE" ]; then docker rm -f "$CONTENEUR" >/dev/null 2>&1 || true; fi
  if [ -n "$KC_PID" ] && kill -0 "$KC_PID" 2>/dev/null; then
    kill "$KC_PID" 2>/dev/null || true
    for _ in $(seq 1 60); do kill -0 "$KC_PID" 2>/dev/null || break; sleep 1; done
    kill -9 "$KC_PID" 2>/dev/null || true
    wait "$KC_PID" 2>/dev/null || true
  fi
  KC_PID=""
  DEMARRE=0
}
journal() {
  if [ -n "$IMAGE" ]; then docker logs "$CONTENEUR" 2>&1; else cat "$WORK/kc.log"; fi
}

# ---------------------------------------------------------------------------------------------
# API d'administration et appels au point de jeton du royaume fidju
# ---------------------------------------------------------------------------------------------
ADMIN_TOKEN=""
ADMIN_TOKEN_AT=""
jeton_admin() {
  local maintenant_s; maintenant_s="$(maintenant)"
  if [ -n "$ADMIN_TOKEN_AT" ] && [ $(( maintenant_s - ADMIN_TOKEN_AT )) -lt 30 ]; then return; fi
  ADMIN_TOKEN="$(curl -fsS -m 20 "$BASE/realms/master/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=admin-cli -d "username=$ADMIN_USER" \
    --data-urlencode "password@$WORK/admin-mdp" | jq -r .access_token)"
  ADMIN_TOKEN_AT="$maintenant_s"
}
api() { # api METHODE CHEMIN [JSON] : corps dans $WORK/api.json, code HTTP sur la sortie standard
  local methode="$1" chemin="$2" corps="${3:-}"
  jeton_admin
  local args=(-sS -m 30 -o "$WORK/api.json" -D "$WORK/api.entetes" -w '%{http_code}' -X "$methode"
    -H "Authorization: Bearer $ADMIN_TOKEN" "$BASE/admin/realms$chemin")
  if [ -n "$corps" ]; then args+=(-H 'Content-Type: application/json' --data "$corps"); fi
  curl "${args[@]}"
}
api_ok() {
  local code; code="$(api "$@")"
  case "$code" in 2*) ;; *) echo "Échec de l'API d'administration ($1 $2) : HTTP $code $(head -c 300 "$WORK/api.json")" >&2; exit 1 ;; esac
}
id_cree() { sed -n 's/^[Ll]ocation: .*\/\([^/[:space:]]*\)[[:space:]]*$/\1/p' "$WORK/api.entetes" | tail -n 1 | tr -d '\r'; }
id_utilisateur() { api_ok GET "/$REALM/users?username=$1&exact=true"; jq -r '.[0].id // empty' "$WORK/api.json"; }
id_client() { api_ok GET "/$REALM/clients?clientId=$1"; jq -r '.[0].id // empty' "$WORK/api.json"; }

HTTP=""
CORPS=""
jeton() { # jeton ARGS_CURL... : formulaire au point de jeton ; chaque jeton reçu est gardé pour la recherche dans les journaux
  HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' "$TOKEN_URL" "$@")"
  CORPS="$(cat "$WORK/rep.json")"
  jq -r '[.access_token, .refresh_token, .id_token] | .[] | select(. != null)' "$WORK/rep.json" >> "$WORK/jetons.txt" 2>/dev/null || true
}
presenter() { # presenter TICKET [scope] [client] : le flux du ticket
  local args=(-d grant_type=password -d "client_id=${3:-$CLIENT}" --data-urlencode "fidju_ticket=$1")
  if [ -n "${2:-}" ]; then args+=(--data-urlencode "scope=$2"); fi
  jeton "${args[@]}"
}
resume() { # « 200 jetons » ou « CODE error error_description »
  if [ "$HTTP" = 200 ] && [ "$(printf '%s' "$CORPS" | jq -r '(.access_token != null) and (.refresh_token != null)')" = true ]; then
    echo "200 jetons"
  else
    echo "$HTTP $(printf '%s' "$CORPS" | jq -r '[.error // "-", .error_description // "-"] | join(" ")' 2>/dev/null || echo illisible)"
  fi
}
resume_court() { echo "$HTTP $(printf '%s' "$CORPS" | jq -r '.error // "-"' 2>/dev/null || echo illisible)"; }
# Refus sans jeton : code 4xx et aucun jeton dans la réponse.
refuse_sans_jeton() { if [[ "$HTTP" == 4* ]] && ! grep -q 'access_token' <<<"$CORPS"; then echo refusé; else echo "HTTP $HTTP $(printf '%s' "$CORPS" | head -c 120)"; fi; }
# Rôles de royaume du jeton d'accès, triés, sans default-roles-fidju (rôle vide du royaume, que Keycloak ajoute aux jetons des clients à portée complète).
roles_de() { champ_jwt "$1" '(.realm_access.roles // []) | map(select(. != "default-roles-fidju")) | sort | join(",")'; }

# ---------------------------------------------------------------------------------------------
# Résultats
# ---------------------------------------------------------------------------------------------
cas() { # cas "libellé" "attendu" "obtenu"
  NUM=$((NUM + 1))
  local statut="conforme"
  if [ "$2" != "$3" ]; then statut="ÉCART"; ECARTS=$((ECARTS + 1)); fi
  printf '%3d. %-8s %s | attendu : %s | obtenu : %s\n' "$NUM" "$statut" "$1" "$2" "$3"
  printf '| %d | %s | %s | %s | %s |\n' "$NUM" "$1" "$2" "$3" "$statut" >> "$RAPPORT"
}
constat() {
  NUM=$((NUM + 1))
  printf '%3d. %-8s %s | observé : %s\n' "$NUM" "constat" "$1" "$2"
  printf '| %d | %s | (information) | %s | constat |\n' "$NUM" "$1" "$2" >> "$RAPPORT"
}
section() { printf '\n== %s ==\n' "$1"; printf '| | **%s** | | | |\n' "$1" >> "$RAPPORT"; }
REFUS="400 invalid_grant fidju_ticket_refused"
NON_PASSAGER="400 invalid_grant fidju_account_not_passenger"
{
  echo "# Essai de la connexion du passager sur le royaume de développement (Keycloak ${IMAGE:-distribution locale})"
  echo
  echo "| N° | Cas | Attendu | Obtenu | Statut |"
  echo "| --- | --- | --- | --- | --- |"
} > "$RAPPORT"

# ---------------------------------------------------------------------------------------------
# Réglages communs au cœur : mêmes noms de variables, mêmes valeurs des deux côtés (critère 7)
# ---------------------------------------------------------------------------------------------
section "Émetteur et audience du ticket : mêmes réglages côté Keycloak et côté cœur"
# shellcheck disable=SC2016  # les ${…} sont le texte attendu du fichier du royaume, pas une expansion
cas "Royaume : iss lu dans FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER, aud dans FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE, client = fidju-passenger-app" \
  '${FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:} ${FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:} fidju-passenger-app' \
  "$(jq -r '.authenticatorConfig[] | select(.alias == "fidju-ticket-passager") | .config | "\(.issuer) \(.audience) \(.client_id)"' "$REALM_FILE")"
cas "Cœur (application.yml) : fidju.account.passenger-ticket.issuer et .audience lus dans les MÊMES variables" "2" \
  "$(grep -c -E '^[[:space:]]+(issuer: \$\{FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:\}|audience: \$\{FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:\})[[:space:]]*$' "$CORE_YML")"
cas ".env.example : émetteur et audience définis, non vides, différents" "oui" \
  "$([ -n "$ISSUER" ] && [ -n "$AUD" ] && [ "$ISSUER" != "$AUD" ] && echo oui || echo non)"
cas ".env.example : clé publique du ticket VIDE (fermé par défaut, aucune clé dans le dépôt)" "vide" \
  "$([ -z "$(valeur_env FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS)" ] && echo vide || echo renseignée)"

# ---------------------------------------------------------------------------------------------
# Sans clé : Keycloak démarre, rien n'est accepté (critère 6)
# ---------------------------------------------------------------------------------------------
for mode in avec-cle-absente avec-cle-vide; do
  section "Sans clé ($mode) : Keycloak démarre normalement, aucun ticket accepté"
  demarrer "$mode"
  cas "Keycloak sain (repère posé), royaume fidju publié" "200" \
    "$(curl -sS -m 10 -o /dev/null -w '%{http_code}' "$BASE/realms/$REALM/.well-known/openid-configuration")"
  UID_SANS="$(id_utilisateur passager-test)"
  presenter "$(fabriquer cle-dev "$KID_DEV" "$UID_SANS")" offline_access
  cas "Ticket valide signé par la clé de développement, aucune clé configurée : refusé" "$REFUS" "$(resume)"
  api_ok GET "/$REALM/authentication/flows/fidju-ticket-passager/executions"
  CFG="$(jq -r '.[0].authenticationConfig' "$WORK/api.json")"
  api_ok GET "/$REALM/authentication/config/$CFG"
  cas "Configuration importée : aucune entrée public_keys (la variable absente ou vide ne laisse ni texte ni valeur littérale)" "0" \
    "$(jq '.config | to_entries | map(select(.key == "public_keys")) | length' "$WORK/api.json")"
  presenter "$(fabriquer cle-autre "$KID_AUTRE" "$UID_SANS")"
  cas "Ticket d'une autre clé, aucune clé configurée : refusé" "$REFUS" "$(resume)"
  arreter
done

# ---------------------------------------------------------------------------------------------
# Avec clé : le royaume de développement tel que l'importe le compose
# ---------------------------------------------------------------------------------------------
demarrer avec-cle
echo "Keycloak prêt sur $BASE"
journal | grep -F '[fidju-keycloak]' > "$WORK/reglages.log" || true

section "Royaume importé : réglages lus par l'API d'administration (critères 2 à 5)"
cas "Script de démarrage : rôle par défaut vidé puis réglages terminés" "oui oui" \
  "$(grep -q 'vidé' "$WORK/reglages.log" && echo oui || echo non) $(grep -q 'réglages terminés' "$WORK/reglages.log" && echo oui || echo non)"
cas "Aucune ligne ATTENTION dans les réglages de démarrage" "0" "$(grep -c 'ATTENTION' "$WORK/reglages.log" || true)"
PAX_UUID="$(id_client "$CLIENT")"
api_ok GET "/$REALM/clients/$PAX_UUID"
cp "$WORK/api.json" "$WORK/client-passager.json"
cas "fidju-passenger-app : fullScopeAllowed false" "false" "$(jq -r .fullScopeAllowed "$WORK/client-passager.json")"
api_ok GET "/$REALM/clients/$PAX_UUID/scope-mappings"
cas "fidju-passenger-app : portée limitée aux rôles de royaume PASSENGER et offline_access, aucun rôle de client" "PASSENGER,offline_access 0" \
  "$(jq -r '[((.realmMappings // []) | map(.name) | sort | join(",")), ((.clientMappings // {}) | length)] | join(" ")' "$WORK/api.json")"
cas "fidju-passenger-app : offline_access en portée facultative, aucun autre mode que la connexion directe" \
  "offline_access true false false false" \
  "$(jq -r '[(.optionalClientScopes | join(",")), .publicClient, .standardFlowEnabled, .implicitFlowEnabled, .serviceAccountsEnabled] | join(" ")' "$WORK/client-passager.json")"
cas "fidju-passenger-app : appareil, CIBA et échange de jeton désactivés" "false false false" \
  "$(jq -r '[.attributes["oauth2.device.authorization.grant.enabled"], .attributes["oidc.ciba.grant.enabled"], .attributes["standard.token.exchange.enabled"]] | join(" ")' "$WORK/client-passager.json")"
FLUX_ID="$(jq -r '.authenticationFlowBindingOverrides.direct_grant // empty' "$WORK/client-passager.json")"
api_ok GET "/$REALM/authentication/flows"
FLUX_ALIAS="$(jq -r --arg i "$FLUX_ID" '.[] | select(.id == $i) | .alias' "$WORK/api.json")"
api_ok GET "/$REALM/authentication/flows/${FLUX_ALIAS:-absent}/executions"
cas "Connexion directe de fidju-passenger-app : remplacée par le flux fidju-ticket-passager, UNE exécution fidju-passenger-ticket, REQUIRED" \
  "fidju-ticket-passager 1 fidju-passenger-ticket REQUIRED" \
  "${FLUX_ALIAS:--} $(jq -r '[length, (.[0].providerId // "-"), (.[0].requirement // "-")] | join(" ")' "$WORK/api.json")"
api_ok GET "/$REALM"
cp "$WORK/api.json" "$WORK/royaume.json"
cas "Le flux direct du royaume n'est pas touché (autres clients : mot de passe de Keycloak)" "direct grant" "$(jq -r .directGrantFlow "$WORK/royaume.json")"
api_ok GET "/$REALM/roles/default-roles-$REALM/composites"
cas "default-roles-fidju vide : ni offline_access, ni uma_authorization, ni rôles account/* (C20, C21)" "0" "$(jq length "$WORK/api.json")"
cas "Rôle par défaut du royaume = default-roles-fidju" "default-roles-fidju" "$(jq -r .defaultRole.name "$WORK/royaume.json")"
cas "Session hors ligne du client : 30 jours d'inactivité, 90 jours au plus (valeurs du client, réglage de plafond actif au royaume)" \
  "2592000 7776000 true" \
  "$(jq -r '[.attributes["client.offline.session.idle.timeout"], .attributes["client.offline.session.max.lifespan"]] | join(" ")' "$WORK/client-passager.json") $(jq -r .offlineSessionMaxLifespanEnabled "$WORK/royaume.json")"
cas "Plafonds de session du back-office inchangés : 30 min d'inactivité, 10 h au plus" "1800 36000" \
  "$(jq -r '[.ssoSessionIdleTimeout, .ssoSessionMaxLifespan] | join(" ")' "$WORK/royaume.json")"
cas "Jeton de renouvellement à usage unique au royaume (revokeRefreshToken, aucune réutilisation)" "true 0" \
  "$(jq -r '[.revokeRefreshToken, .refreshTokenMaxReuse] | join(" ")' "$WORK/royaume.json")"
cas "Journal des connexions Keycloak : en base, 90 jours" "true 7776000" "$(jq -r '[.eventsEnabled, .eventsExpiration] | join(" ")' "$WORK/royaume.json")"

# offline_access : un seul client, un seul type de compte. realm-management (interne, bearer-only) est exclu : Keycloak
# refuse d'en modifier les portées et il ne peut obtenir aucun jeton.
AUTRES_AVEC_OFFLINE=""
api_ok GET "/$REALM/clients?max=100"
mapfile -t AUTRES_CLIENTS < <(jq -r --arg c "$CLIENT" '.[] | select(.clientId != $c and .clientId != "realm-management") | "\(.id) \(.clientId)"' "$WORK/api.json")
cas "Clients du royaume autres que fidju-passenger-app : nombre contrôlé (clients des apps, tablettes, cœur, intégrés de Keycloak)" "12" "${#AUTRES_CLIENTS[@]}"
for ligne in "${AUTRES_CLIENTS[@]}"; do
  api_ok GET "/$REALM/clients/${ligne%% *}/optional-client-scopes"
  if jq -e 'map(.name) | index("offline_access")' "$WORK/api.json" >/dev/null; then AUTRES_AVEC_OFFLINE="$AUTRES_AVEC_OFFLINE ${ligne#* }"; fi
done
cas "Aucun autre client (apps, tablettes, cœur, clients intégrés de Keycloak) n'offre offline_access en portée facultative" "" "${AUTRES_AVEC_OFFLINE# }"
api_ok GET "/$REALM/default-optional-client-scopes"
cas "Portées facultatives par défaut du royaume (clients créés plus tard) : sans offline_access" "0" \
  "$(jq '[.[] | select(.name == "offline_access")] | length' "$WORK/api.json")"
SANS_OFFLINE=""
for compte in fdj-0001 operateur-test gestionnaire-test support-test admin-test service-account-fidju-backend \
  service-account-fidju-tablette-dev-1 service-account-fidju-tablette-dev-2 service-account-fidju-tablette-dev-3; do
  ID_UTIL[$compte]="$(id_utilisateur "$compte")"
  api_ok GET "/$REALM/users/${ID_UTIL[$compte]}/role-mappings/realm/composite"
  if jq -e 'map(.name) | index("offline_access")' "$WORK/api.json" >/dev/null; then SANS_OFFLINE="$SANS_OFFLINE $compte"; fi
done
cas "Chauffeur, back-office et comptes de service : jamais le rôle offline_access (rôles effectifs)" "" "${SANS_OFFLINE# }"
ID_UTIL[passager]="$(id_utilisateur passager-test)"
api_ok GET "/$REALM/users/${ID_UTIL[passager]}/role-mappings/realm/composite"
cas "Compte de test passager : PASSENGER et offline_access (et le rôle par défaut, vide), rôles effectifs" "PASSENGER,default-roles-fidju,offline_access" "$(jq -r 'map(.name) | sort | join(",")' "$WORK/api.json")"

# ---------------------------------------------------------------------------------------------
section "Ticket valide : jetons et session hors ligne (critères 1 et 4)"
U="${ID_UTIL[passager]}"
presenter "$(fabriquer cle-dev "$KID_DEV" "$U")" offline_access
cas "Ticket valide, passager de test, scope offline_access : jetons obtenus" "200 jetons" "$(resume)"
AT="$(printf '%s' "$CORPS" | jq -r .access_token)"; ORT1="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
cas "Durées de la réponse : expires_in et refresh_expires_in entiers non nuls (le cœur refuse une durée absente ou nulle)" "oui" \
  "$(printf '%s' "$CORPS" | jq -r 'if ((.expires_in | type) == "number") and .expires_in > 0 and ((.refresh_expires_in | type) == "number") and .refresh_expires_in > 0 then "oui" else "non \(.expires_in) \(.refresh_expires_in)" end')"
cas "refresh_expires_in = 30 jours (inactivité du client), au plus 90 jours" "2592000" "$(printf '%s' "$CORPS" | jq -r .refresh_expires_in)"
cas "Jeton d'accès : client, audience du cœur, sujet, rôles PASSENGER et offline_access seulement" "$CLIENT fidju-backend $U PASSENGER,offline_access" \
  "$(champ_jwt "$AT" '[.azp, (.aud | if type == "array" then join(",") else . end), .sub] | join(" ")') $(roles_de "$AT")"
cas "Jeton d'accès sans rôle de client (console de compte)" "0" "$(champ_jwt "$AT" '(.resource_access // {}) | length')"
cas "Jeton de renouvellement : session hors ligne" "Offline" "$(champ_jwt "$ORT1" .typ)"
api_ok GET "/$REALM/users/$U/offline-sessions/$PAX_UUID"
cas "Session hors ligne présente côté Keycloak, pour ce client" "1" "$(jq length "$WORK/api.json")"
presenter "$(fabriquer cle-dev "$KID_DEV" "$U")"
cas "Ticket valide sans scope offline_access : session ordinaire, durées non nulles" "200 jetons Refresh oui" \
  "$(resume) $(champ_jwt "$(printf '%s' "$CORPS" | jq -r .refresh_token)" .typ) $(printf '%s' "$CORPS" | jq -r 'if .refresh_expires_in > 0 then "oui" else "non" end')"

section "Jeton de renouvellement à usage unique, session hors ligne comprise (critère 4)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT1"
cas "Renouvellement hors ligne une première fois : jetons, durées non nulles" "200 jetons oui" \
  "$(resume) $(printf '%s' "$CORPS" | jq -r 'if .refresh_expires_in > 0 and .expires_in > 0 then "oui" else "non" end')"
ORT2="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
cas "Le jeton renouvelé reste un jeton hors ligne" "Offline" "$(champ_jwt "$ORT2" .typ)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT1"
cas "Même jeton rejoué : refusé" "400 invalid_grant" "$(resume_court)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT2"
constat "Jeton suivant après le rejeu de l'ancien (Keycloak révoque-t-il la session ?)" "$(resume_court)"

section "Mot de passe et autres modes sur fidju-passenger-app : refusés (critère 2)"
jeton -d grant_type=password -d "client_id=$CLIENT" -d username=passager-test --data-urlencode "password@$WORK/mdp-tests"
cas "Bon identifiant et BON mot de passe du passager de test, sans ticket : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" -d username=passager-test --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
cas "Idem avec scope offline_access : refusé, aucune session hors ligne" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" -d username=fdj-0001 --data-urlencode "password@$WORK/mdp-tests"
cas "Mot de passe valide du chauffeur sur fidju-passenger-app, sans ticket : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" -d username=admin-test --data-urlencode "password@$WORK/mdp-tests"
cas "Mot de passe valide du back-office sur fidju-passenger-app, sans ticket : refusé" "$REFUS" "$(resume)"
CODE_NAV="$(curl -sS -m 30 -o "$WORK/nav.html" -w '%{http_code}' -G "$AUTH_URL" -d "client_id=$CLIENT" -d response_type=code \
  --data-urlencode "redirect_uri=http://localhost:4200/x" -d scope=openid)"
cas "Code d'autorisation (navigateur) : ni page de connexion, ni code" "refusé" \
  "$([[ "$CODE_NAV" == 4* ]] && ! grep -q 'kc-form-login' "$WORK/nav.html" && echo refusé || echo "HTTP $CODE_NAV")"
CODE_IMP="$(curl -sS -m 30 -o "$WORK/nav.html" -w '%{http_code}' -G "$AUTH_URL" -d "client_id=$CLIENT" -d response_type=token \
  --data-urlencode "redirect_uri=http://localhost:4200/x" -d scope=openid)"
cas "Flux implicite : ni page de connexion, ni jeton" "refusé" \
  "$([[ "$CODE_IMP" == 4* ]] && ! grep -q 'kc-form-login' "$WORK/nav.html" && echo refusé || echo "HTTP $CODE_IMP")"
HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' -X POST "$BASE/realms/$REALM/protocol/openid-connect/auth/device" -d "client_id=$CLIENT")"
CORPS="$(cat "$WORK/rep.json")"
cas "Flux d'appareil : refusé, aucun code d'appareil" "refusé" "$(refuse_sans_jeton)"
cas "Flux d'appareil : pas de device_code dans la réponse" "0" "$(printf '%s' "$CORPS" | grep -c device_code || true)"
HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' -X POST "$BASE/realms/$REALM/protocol/openid-connect/ext/ciba/auth" \
  -d "client_id=$CLIENT" -d scope=openid -d login_hint=passager-test)"
CORPS="$(cat "$WORK/rep.json")"
cas "CIBA : refusé, aucun auth_req_id" "refusé 0" "$(refuse_sans_jeton) $(printf '%s' "$CORPS" | grep -c auth_req_id || true)"
jeton -d grant_type=client_credentials -d "client_id=$CLIENT"
cas "client_credentials : refusé" "refusé" "$(refuse_sans_jeton)"
jeton -d grant_type=urn:ietf:params:oauth:grant-type:token-exchange -d "client_id=$CLIENT" --data-urlencode "subject_token=$AT" \
  -d subject_token_type=urn:ietf:params:oauth:token-type:access_token
cas "Échange de jeton : refusé" "refusé" "$(refuse_sans_jeton)"

section "Comptes autres que passagers : refusés par le ticket (critère 3)"
for compte in fdj-0001 operateur-test gestionnaire-test support-test admin-test service-account-fidju-backend service-account-fidju-tablette-dev-1; do
  presenter "$(fabriquer cle-dev "$KID_DEV" "${ID_UTIL[$compte]}")" offline_access
  cas "Ticket authentique pour $compte, scope offline_access : refusé (non passager), aucune session hors ligne" "$NON_PASSAGER" "$(resume)"
done

section "Passager promu ADMIN après sa connexion (portée limitée du client)"
NOM_PROMU="u-$(openssl rand -hex 8)"
api_ok POST "/$REALM/users" "$(jq -nc --arg u "$NOM_PROMU" --arg e "$(nouvel_id)@essai.invalid" \
  '{username:$u,enabled:true,email:$e,emailVerified:true,firstName:"Essai",lastName:"Fictif"}')"
ID_UTIL[promu]="$(id_cree)"
for r in PASSENGER offline_access; do
  api_ok GET "/$REALM/roles/$r"; api_ok POST "/$REALM/users/${ID_UTIL[promu]}/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"
done
presenter "$(fabriquer cle-dev "$KID_DEV" "${ID_UTIL[promu]}")" offline_access
cas "Nouveau compte passager (PASSENGER + offline_access, rôle par défaut du royaume) : jetons hors ligne" "200 jetons" "$(resume)"
ORT_PROMU="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
api_ok GET "/$REALM/roles/ADMIN"; api_ok POST "/$REALM/users/${ID_UTIL[promu]}/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT_PROMU"
cas "Passager promu ADMIN, renouvellement hors ligne : renouvelé" "200 jetons" "$(resume)"
cas "Le jeton d'accès renouvelé porte PASSENGER et PAS ADMIN" "PASSENGER,offline_access" "$(roles_de "$(printf '%s' "$CORPS" | jq -r .access_token)")"
presenter "$(fabriquer cle-dev "$KID_DEV" "${ID_UTIL[promu]}")" offline_access
cas "Nouveau ticket pour le passager promu ADMIN : refusé (non passager)" "$NON_PASSAGER" "$(resume)"

section "offline_access refusé à tout autre client et à tout compte non passager (critère 4)"
jeton -d grant_type=password -d client_id=fidju-dev-cli -d username=passager-test --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
cas "fidju-dev-cli, passager de test, scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
jeton -d grant_type=password -d client_id=fidju-dev-cli -d username=fdj-0001 --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
cas "fidju-dev-cli, chauffeur, scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
jeton -d grant_type=password -d client_id=admin-cli -d username=passager-test --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
cas "admin-cli (client intégré de Keycloak, connexion directe), passager de test (porte le rôle offline_access), scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
jeton -d grant_type=client_credentials -d client_id=fidju-backend --data-urlencode "client_secret@$WORK/secret-backend" -d scope=offline_access
cas "fidju-backend (compte de service), scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
jeton -d grant_type=client_credentials -d client_id=fidju-tablette-dev-1 --data-urlencode "client_secret@$WORK/secret-tablette-1" -d scope=offline_access
cas "Tablette (compte de service), scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
demande_offline() { # demande_offline CLIENT REDIRECT : page d'autorisation avec scope offline_access ; Location rendue
  curl -sS -m 30 -o /dev/null -D - -G "$AUTH_URL" -d "client_id=$1" -d response_type=code --data-urlencode "redirect_uri=$2" \
    --data-urlencode "scope=openid offline_access" -d code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM -d code_challenge_method=S256 \
    | sed -n 's/^[Ll]ocation: *//p' | tr -d '\r'
}
cas "Back-office, page d'autorisation avec offline_access : renvoie invalid_scope, pas de page de connexion" "oui" \
  "$([[ "$(demande_offline fidju-backoffice http://localhost:4200/x)" == *error=invalid_scope* ]] && echo oui || echo non)"
cas "App chauffeur, page d'autorisation avec offline_access : renvoie invalid_scope" "oui" \
  "$([[ "$(demande_offline fidju-driver-app sn.fidju.chauffeur:/retour)" == *error=invalid_scope* ]] && echo oui || echo non)"
cas "Tablette, page d'autorisation avec offline_access : renvoie invalid_scope" "oui" \
  "$([[ "$(demande_offline fidju-tablette-dev-1 sn.fidju.chauffeur:/retour)" == *error=invalid_scope* ]] && echo oui || echo non)"
SESSIONS_AUTRES=0
for ligne in "${AUTRES_CLIENTS[@]}"; do
  api_ok GET "/$REALM/clients/${ligne%% *}/offline-session-count"
  SESSIONS_AUTRES=$((SESSIONS_AUTRES + $(jq -r '.count // 0' "$WORK/api.json")))
done
cas "Après tous ces essais : aucune session hors ligne pour un autre client que fidju-passenger-app" "0" "$SESSIONS_AUTRES"

# ---------------------------------------------------------------------------------------------
section "Connexions du back-office et du chauffeur : inchangées (critères 2 à 4)"
connexion_navigateur() { # connexion_navigateur CLIENT REDIRECT UTILISATEUR [FICHIER_SECRET] : code d'autorisation + PKCE, jetons dans CORPS
  local client="$1" redirect="$2" util="$3" secret="${4:-}" verifier challenge jar page action loc code
  jar="$WORK/jar-$NUM-$RANDOM"
  verifier="$(openssl rand 32 | b64url)"
  challenge="$(printf '%s' "$verifier" | openssl dgst -sha256 -binary | b64url)"
  page="$(curl -sS -m 30 -c "$jar" -b "$jar" -G "$AUTH_URL" --data-urlencode "client_id=$client" --data-urlencode "redirect_uri=$redirect" \
    -d response_type=code -d scope=openid --data-urlencode "code_challenge=$challenge" -d code_challenge_method=S256 -d state=essai)"
  action="$(printf '%s' "$page" | perl -0ne 'print $1 if /<form[^>]*\bid="kc-form-login"[^>]*\baction="([^"]+)"/s || /<form[^>]*\baction="([^"]+)"[^>]*\bid="kc-form-login"/s' | sed 's/&amp;/\&/g')"
  if [ -z "$action" ]; then HTTP=0; CORPS='{"error":"pas de page de connexion"}'; return 0; fi
  loc="$(curl -sS -m 30 -c "$jar" -b "$jar" -D - -o /dev/null "$action" --data-urlencode "username=$util" \
    --data-urlencode "password@$WORK/mdp-tests" | sed -n 's/^[Ll]ocation: *//p' | tr -d '\r')"
  code="$(printf '%s' "$loc" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')"
  if [ -z "$code" ]; then HTTP=0; CORPS='{"error":"pas de code"}'; return 0; fi
  local args=(-d grant_type=authorization_code -d "client_id=$client" --data-urlencode "code=$code" --data-urlencode "redirect_uri=$redirect"
    --data-urlencode "code_verifier=$verifier")
  if [ -n "$secret" ]; then args+=(--data-urlencode "client_secret@$secret"); fi
  jeton "${args[@]}"
}
for compte in "operateur-test OPERATOR" "gestionnaire-test FLEET_MANAGER" "support-test SUPPORT" "admin-test ADMIN"; do
  read -r util role <<<"$compte"
  connexion_navigateur fidju-backoffice http://localhost:4200/callback "$util"
  cas "Back-office, $util (code d'autorisation, PKCE) : jetons, rôle $role seul, audience du cœur, aucune session hors ligne" \
    "200 jetons $role Refresh fidju-backend" \
    "$(resume) $(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')") $(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.refresh_token // ""')" .typ) $(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')" '(.aud | if type == "array" then join(",") else . end)')"
done
cas "Back-office : le jeton de renouvellement dure 30 minutes (inactivité du royaume), pas plus" "1800" "$(printf '%s' "$CORPS" | jq -r .refresh_expires_in)"
connexion_navigateur fidju-driver-app sn.fidju.chauffeur:/retour fdj-0001
cas "App chauffeur, fdj-0001 (code d'autorisation, PKCE) : jetons, rôle DRIVER seul, session ordinaire" "200 jetons DRIVER Refresh" \
  "$(resume) $(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')") $(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.refresh_token // ""')" .typ)"
connexion_navigateur fidju-tablette-dev-1 sn.fidju.chauffeur:/retour fdj-0001 "$WORK/secret-tablette-1"
cas "Tablette 1, fdj-0001 (code d'autorisation, PKCE, secret du client) : jetons, rôle DRIVER seul, session ordinaire" "200 jetons DRIVER Refresh" \
  "$(resume) $(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')") $(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.refresh_token // ""')" .typ)"
jeton -d grant_type=client_credentials -d client_id=fidju-tablette-dev-1 --data-urlencode "client_secret@$WORK/secret-tablette-1"
cas "Tablette 1, compte de service (client_credentials) : jetons, rôle TABLET" "200 TABLET" \
  "$(HTTP_OK=$HTTP; echo "$HTTP_OK") $(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')" | tr ',' '\n' | grep -x TABLET || echo -)"
jeton -d grant_type=client_credentials -d client_id=fidju-backend --data-urlencode "client_secret@$WORK/secret-backend"
cas "Cœur, compte de service (client_credentials) : jetons, droit manage-users" "200 oui" \
  "$HTTP $(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')" '(.resource_access["realm-management"].roles // []) | index("manage-users") != null | if . then "oui" else "non" end')"
jeton -d grant_type=password -d client_id=fidju-dev-cli -d username=fdj-0001 --data-urlencode "password@$WORK/mdp-tests"
cas "Client de développement (mot de passe), chauffeur : jetons, rôle DRIVER seul (sans offline_access)" "200 jetons DRIVER" \
  "$(resume) $(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')")"

# ---------------------------------------------------------------------------------------------
section "Durées de session : le réglage du client est bien celui qui borne la session hors ligne"
# Le mécanisme est prouvé en abaissant temporairement les valeurs du client (200 s d'inactivité, 100 s au plus),
# puis en les remettant : les durées réelles de 30 et 90 jours ne s'attendent pas, elles se lisent dans le réglage.
cp "$WORK/client-passager.json" "$WORK/client-reglage.json"
reglage_client() { # reglage_client IDLE MAX
  api_ok PUT "/$REALM/clients/$PAX_UUID" "$(jq -c --arg i "$1" --arg m "$2" \
    '.attributes["client.offline.session.idle.timeout"] = $i | .attributes["client.offline.session.max.lifespan"] = $m' "$WORK/client-passager.json")"
}
reglage_client 200 100
presenter "$(fabriquer cle-dev "$KID_DEV" "$U")" offline_access
cas "Réglage du client abaissé à 100 s au plus : refresh_expires_in suit ce plafond (et non le défaut de 30 jours)" "oui" \
  "$(printf '%s' "$CORPS" | jq -r 'if .refresh_expires_in > 0 and .refresh_expires_in <= 100 then "oui" else "non \(.refresh_expires_in)" end')"
reglage_client 150 7776000
presenter "$(fabriquer cle-dev "$KID_DEV" "$U")" offline_access
cas "Réglage du client abaissé à 150 s d'inactivité : refresh_expires_in suit l'inactivité" "150" "$(printf '%s' "$CORPS" | jq -r .refresh_expires_in)"
reglage_client 2592000 7776000
presenter "$(fabriquer cle-dev "$KID_DEV" "$U")" offline_access
cas "Réglage remis (30 jours, 90 jours) : refresh_expires_in de nouveau 2592000" "2592000" "$(printf '%s' "$CORPS" | jq -r .refresh_expires_in)"
api_ok GET "/$REALM/clients/$PAX_UUID"
cas "Réglage du client relu après remise en état" "2592000 7776000" \
  "$(jq -r '[.attributes["client.offline.session.idle.timeout"], .attributes["client.offline.session.max.lifespan"]] | join(" ")' "$WORK/api.json")"

# ---------------------------------------------------------------------------------------------
section "Journaux : ni ticket, ni jeton, ni numéro (critère 5)"
# Numéros fictifs présentés par erreur au flux du passager (dans un ticket, dans un identifiant de connexion directe).
NUMEROS=(+221770000001 +221770000002 +221770000003)
presenter "$(fabriquer cle-dev "$KID_DEV" "${NUMEROS[0]}")"
cas "Ticket authentique dont le sujet est un numéro de téléphone : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "username=${NUMEROS[1]}" --data-urlencode "password@$WORK/mdp-tests"
cas "Connexion directe avec un numéro comme identifiant, sans ticket : refusé" "$REFUS" "$(resume)"
presenter "$(fabriquer cle-dev "$KID_DEV" "${NUMEROS[2]}" '.iss = "autre"')"
cas "Ticket d'un autre émetteur dont le sujet est un numéro : refusé" "$REFUS" "$(resume)"
NOM_TEMOIN="temoin-$(openssl rand -hex 6)"
jeton -d grant_type=password -d client_id=fidju-dev-cli --data-urlencode "username=$NOM_TEMOIN" -d password=mauvais

journal > "$WORK/journal.txt"
if [ -n "$JOURNAL_SORTIE" ]; then cp "$WORK/journal.txt" "$JOURNAL_SORTIE"; fi
cas "Journal non vide (le contrôle a de quoi chercher)" "oui" "$([ "$(wc -l < "$WORK/journal.txt")" -gt 50 ] && echo oui || echo non)"
cas "Cas témoin : un nom saisi sur un autre client (échec de mot de passe) apparaît bien dans le journal" "oui" \
  "$(grep -qF -- "$NOM_TEMOIN" "$WORK/journal.txt" && echo oui || echo non)"
trouves=0
while IFS= read -r motif; do
  [ -z "$motif" ] && continue
  if grep -qF -- "$motif" "$WORK/journal.txt"; then trouves=$((trouves + 1)); fi
done < <(
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t#*.}"; echo "${t##*.}"; done < "$WORK/tickets.txt"
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t##*.}"; done < "$WORK/jetons.txt"
)
cas "Aucun ticket ni jeton (entier, charge utile ou signature) dans le journal du conteneur" "0" "$trouves"
trouves=0
for n in "${NUMEROS[@]}"; do if grep -qF -- "$n" "$WORK/journal.txt"; then trouves=$((trouves + 1)); fi; done
cas "Aucun numéro présenté au flux du passager dans le journal du conteneur" "0" "$trouves"

# Événements enregistrés en base (journal des connexions, 90 jours) : lus par l'API d'administration.
api_ok GET "/$REALM/events?max=5000"
cp "$WORK/api.json" "$WORK/evenements.json"
cas "Journal des connexions en base : des événements, avec compte et adresse IP" "oui" \
  "$(jq -r '[.[] | select(.type == "LOGIN" and .userId != null and .ipAddress != null)] | if length > 0 then "oui" else "non" end' "$WORK/evenements.json")"
cas "Journal des connexions : les refus du ticket y sont, avec leur seul motif" "oui" \
  "$(jq -r '[.[] | select(.type == "LOGIN_ERROR" and (.error // "" | startswith("fidju_")))] | if length > 0 then "oui" else "non" end' "$WORK/evenements.json")"
trouves=0
while IFS= read -r motif; do
  [ -z "$motif" ] && continue
  if grep -qF -- "$motif" "$WORK/evenements.json"; then trouves=$((trouves + 1)); fi
done < <(
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t#*.}"; echo "${t##*.}"; done < "$WORK/tickets.txt"
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t##*.}"; done < "$WORK/jetons.txt"
  printf '%s\n' "${NUMEROS[@]}"
)
cas "Aucun ticket, jeton ni numéro dans les événements en base (détails compris)" "0" "$trouves"
cas "Détails des événements : aucune valeur en forme de jeton (JWT) et aucune clé de mot de passe, de ticket, de code ou de secret" "0" \
  "$(jq -r '[.[] | (.details // {}) | to_entries[]
    | select((.value | tostring | test("^[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]*$"))
      or (.key | test("^(password|fidju_ticket|ticket|token|access_token|refresh_token|id_token|code|client_secret|totp|otp)$"; "i")))] | length' "$WORK/evenements.json")"

# ---------------------------------------------------------------------------------------------
{
  echo
  echo "Écarts : $ECARTS sur $NUM contrôles."
} >> "$RAPPORT"
echo
echo "Résultat : $ECARTS écart(s) sur $NUM contrôles."
if [ -n "$SORTIE" ]; then cp "$RAPPORT" "$SORTIE"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$RAPPORT" >> "$GITHUB_STEP_SUMMARY"; fi
[ "$ECARTS" -eq 0 ]
