#!/usr/bin/env bash
# Essai de la connexion du passager sur le VRAI royaume de recette (L1-ACC-01, issue #669, partie 2b ; ADR 0077
# et 0086). Rejouable en CI et sur un poste.
#
# Ce que l'essai exécute : le VRAI script de démarrage de la recette (infra/recette/keycloak/demarrer.sh) et le
# VRAI royaume importé (infra/recette/keycloak/realm-fidju-recette.json), avec les variables de infra/recette/compose.yaml
# (émetteur et audience du ticket lus dans ce fichier). Seuls changent : la base (H2 jetable à la place de
# PostgreSQL), les secrets et clés (jetables, tirés au hasard) et le frontal (remplacé par des en-têtes
# X-Forwarded-*, comme les pose Caddy). Deux lignées :
#   A. ROYAUME NEUF avec la version de la branche : sans clé (démarrage, rejeu), puis clé posée par le vrai script
#      de génération (infra/recette/keycloak/generer-cle-ticket.sh), rejeu avec clé, puis clé retirée ;
#   B. ROYAUME DÉJÀ EN SERVICE : importé et réglé par la version d'origine (commit figé de `main` d'avant l'extension,
#      image Keycloak d'origine, sans extension), avec des données en service (compte du back-office, client de
#      tablette), puis mis à jour par la version de la branche, sans réimport. Rien ne doit
#      être perdu ; sans clé le démarrage réussit et tout ticket est refusé.
# Un écart fait échouer le script (code 1) ; le tableau des résultats dit lequel.
#
# Usage : essayer-connexion-passager-recette.sh --ancienne-pile DIR (--image NOM --image-ancienne NOM |
#           --distribution DIR --jar FICHIER) [--sortie F.md] [--journal F.log]
#   --ancienne-pile DIR   dossier infra/recette de la version d'origine (au moins keycloak/demarrer.sh et
#                         keycloak/realm-fidju-recette.json), ex. : git archive <commit-d-origine> infra/recette | tar -x -C DIR ;
#   --image NOM           image Keycloak de la branche (infra/recette/images/image-keycloak.sh) ;
#   --image-ancienne NOM  image Keycloak d'origine (celle que le commit d'origine nomme dans infra/recette/compose.yaml) ;
#   --distribution DIR --jar FICHIER   poste sans Docker : distribution Keycloak décompressée (même version) et jar
#                         de l'extension ; la même distribution sert aux deux versions (le jar n'est posé que pour la nouvelle) ;
#   --sortie F    écrit aussi le tableau des résultats (Markdown) dans F ;
#   --journal F   copie le journal de Keycloak de tous les démarrages dans F (données fictives seulement).
# Variable : FIDJU_ESSAI_PORT (port local, 18083 par défaut).
# Dépendances : curl, jq, openssl, perl, python3 ; docker (--image) ou java 21 (--distribution).
# Aucun secret réel : tout est jetable, gardé dans un dossier temporaire en 0700, détruit à la fin.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INFRA_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
NOUVELLE_PILE="$INFRA_DIR/recette"

IMAGE="" IMAGE_ANCIENNE="" DIST="" JAR="" ANCIENNE_PILE="" SORTIE="" JOURNAL_SORTIE=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --image) IMAGE="${2:?--image demande un nom}"; shift 2 ;;
    --image-ancienne) IMAGE_ANCIENNE="${2:?--image-ancienne demande un nom}"; shift 2 ;;
    --distribution) DIST="${2:?--distribution demande un dossier}"; shift 2 ;;
    --jar) JAR="${2:?--jar demande un fichier}"; shift 2 ;;
    --ancienne-pile) ANCIENNE_PILE="${2:?--ancienne-pile demande un dossier}"; shift 2 ;;
    --sortie) SORTIE="${2:?--sortie demande un fichier}"; shift 2 ;;
    --journal) JOURNAL_SORTIE="${2:?--journal demande un fichier}"; shift 2 ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done
if [ -n "$IMAGE" ] && [ -n "$IMAGE_ANCIENNE" ] && [ -z "$DIST" ]; then MODE=image
elif [ -n "$DIST" ] && [ -x "$DIST/bin/kc.sh" ] && [ -f "${JAR:-/inexistant}" ] && [ -z "$IMAGE$IMAGE_ANCIENNE" ]; then MODE=dist
else echo "Donner --image et --image-ancienne, ou --distribution (bin/kc.sh) et --jar." >&2; exit 2; fi
for f in keycloak/demarrer.sh keycloak/realm-fidju-recette.json; do
  [ -f "$ANCIENNE_PILE/$f" ] || { echo "--ancienne-pile doit contenir $f (infra/recette de la version d'origine)." >&2; exit 2; }
done
for outil in curl jq openssl perl python3; do command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }; done
[ "$MODE" = dist ] || command -v docker >/dev/null || { echo "Outil manquant : docker" >&2; exit 2; }

PORT="${FIDJU_ESSAI_PORT:-18083}"
BASE="http://127.0.0.1:${PORT}/auth"
REALM=fidju
CLIENT=fidju-passenger-app
TOKEN_URL="$BASE/realms/$REALM/protocol/openid-connect/token"
WORK="$(mktemp -d)"; chmod 0700 "$WORK"
RACINE="$WORK/racine"; SECRETS="$RACINE/secrets"
mkdir -p "$SECRETS"; chmod 0755 "$RACINE" "$SECRETS"
CONTENEUR="fidju-essai-recette-$$"
DEMARRE=0 ETAPE=0 NUM=0 ECARTS=0
RAPPORT="$WORK/rapport.md"
: > "$WORK/tickets.txt"; : > "$WORK/jetons.txt"; : > "$WORK/journal-total.log"

valeur_compose() { sed -n "s/^[[:space:]]*$1:[[:space:]]*//p" "$NOUVELLE_PILE/compose.yaml" | head -n 1; }
ISSUER="$(valeur_compose FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER)"
AUD="$(valeur_compose FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE)"
if [ -z "$ISSUER" ] || [ -z "$AUD" ]; then echo "Émetteur ou audience du ticket absents de infra/recette/compose.yaml." >&2; exit 2; fi
# shellcheck source-path=SCRIPTDIR/../keycloak/extension-ticket/essai source=ticket-lib.sh
. "$INFRA_DIR/keycloak/extension-ticket/essai/ticket-lib.sh"

nettoyer() {
  local statut=$?
  if [ "$statut" -ne 0 ] && [ "$DEMARRE" = 1 ]; then echo "--- Journal de Keycloak (80 dernières lignes) ---" >&2; journal_courant | tail -n 80 >&2 || true; fi
  arreter
  if [ -n "$JOURNAL_SORTIE" ] && [ -s "$WORK/journal-total.log" ]; then cp "$WORK/journal-total.log" "$JOURNAL_SORTIE"; fi
  rm -rf "$WORK"
  exit "$statut"
}
trap nettoyer EXIT
masquer() { if [ "${GITHUB_ACTIONS:-}" = true ]; then echo "::add-mask::$1"; fi; }
aleatoire() { openssl rand -hex 24; }

for f in mdp-tests secret-essai db-mdp admin-mdp; do aleatoire | tr -d '\n' > "$WORK/$f"; masquer "$(cat "$WORK/$f")"; done
printf '%s' "$(cat "$WORK/db-mdp")" > "$SECRETS/keycloak_db_password"
printf '%s' "$(cat "$WORK/admin-mdp")" > "$SECRETS/keycloak_admin_password"
: > "$SECRETS/passenger_ticket_public_keys"        # comme le crée deployer.sh : vide
chmod 0444 "$SECRETS"/*
nouvelle_cle_ec cle-autre; KID_AUTRE="$(kid_de cle-autre)"
nouvelle_cle_ec cle-tablette

# ---------------------------------------------------------------------------------------------
# Résultats
# ---------------------------------------------------------------------------------------------
cas() { # cas "libellé" "attendu" "obtenu"
  NUM=$((NUM + 1)); local statut="conforme"
  if [ "$2" != "$3" ]; then statut="ÉCART"; ECARTS=$((ECARTS + 1)); fi
  printf '%3d. %-8s %s | attendu : %s | obtenu : %s\n' "$NUM" "$statut" "$1" "$2" "$3"
  printf '| %d | %s | %s | %s | %s |\n' "$NUM" "$1" "$2" "$3" "$statut" >> "$RAPPORT"
}
constat() { NUM=$((NUM + 1)); printf '%3d. %-8s %s | observé : %s\n' "$NUM" constat "$1" "$2"; printf '| %d | %s | (information) | %s | constat |\n' "$NUM" "$1" "$2" >> "$RAPPORT"; }
section() { printf '\n== %s ==\n' "$1"; printf '| | **%s** | | | |\n' "$1" >> "$RAPPORT"; }
{ echo "# Essai de la connexion du passager sur le royaume de recette (mode $MODE)"; echo; echo "| N° | Cas | Attendu | Obtenu | Statut |"; echo "| --- | --- | --- | --- | --- |"; } > "$RAPPORT"

# ---------------------------------------------------------------------------------------------
# Keycloak : même script de démarrage et mêmes variables que le service du compose de recette
# ---------------------------------------------------------------------------------------------
ENV_KC=(KC_DB=dev-file "KC_DB_PASSWORD=" KC_HTTP_ENABLED=true KC_HTTP_RELATIVE_PATH=/auth KC_PROXY_HEADERS=xforwarded
  KC_HOSTNAME=https://localhost/auth FIDJU_DOMAIN=localhost KC_HOSTNAME_ADMIN=http://localhost:8180/auth KC_HEALTH_ENABLED=true
  KC_HTTP_MANAGEMENT_RELATIVE_PATH=/ KC_BOOTSTRAP_ADMIN_USERNAME=amorce
  "FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER=$ISSUER" "FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE=$AUD")
PILE_COURANTE=""   # dossier infra/recette de la version qui tourne
EN_SERVICE=""      # nouvelle | ancienne

preparer_version() { # preparer_version nouvelle|ancienne : fichiers de la version (royaume, thème, jar)
  EN_SERVICE="$1"
  if [ "$1" = nouvelle ]; then PILE_COURANTE="$NOUVELLE_PILE"; else PILE_COURANTE="$ANCIENNE_PILE"; fi
  if [ "$MODE" = dist ]; then
    if [ ! -d "$WORK/kc" ]; then cp -a "$DIST" "$WORK/kc"; mkdir -p "$WORK/kc/data/import" "$WORK/kc/themes"; cp -R "$NOUVELLE_PILE/keycloak/themes/fidju" "$WORK/kc/themes/fidju"; fi
    cp "$PILE_COURANTE/keycloak/realm-fidju-recette.json" "$WORK/kc/data/import/realm-fidju.json"
    if [ "$1" = nouvelle ]; then cp "$JAR" "$WORK/kc/providers/"; else rm -f "$WORK/kc/providers/"*.jar; fi
  fi
}
repartir_a_zero() { arreter; rm -rf "$WORK/h2" "$WORK/kc/data/h2" "$WORK/kc/data/tmp"; mkdir -p "$WORK/h2"; chmod 0777 "$WORK/h2"; }

demarrer() { # demarrer : un démarrage, comme `docker compose up` (conteneur recréé) ; attend « réglages terminés »
  ETAPE=$((ETAPE + 1)); local journal_etape="$WORK/kc-$ETAPE.log"
  local env_kc=("${ENV_KC[@]}")
  if [ "$MODE" = image ]; then
    local image="$IMAGE"; [ "$EN_SERVICE" = nouvelle ] || image="$IMAGE_ANCIENNE"
    CONTENEUR="fidju-essai-recette-$$-$ETAPE"
    local args=(run -d --name "$CONTENEUR" -p "127.0.0.1:${PORT}:8080") v
    for v in "${env_kc[@]}"; do args+=(-e "$v"); done
    docker "${args[@]}" -v "$WORK/h2:/opt/keycloak/data/h2" -v "$PILE_COURANTE/keycloak/demarrer.sh:/opt/fidju/demarrer.sh:ro" \
      -v "$PILE_COURANTE/keycloak/realm-fidju-recette.json:/opt/keycloak/data/import/realm-fidju.json:ro" \
      -v "$NOUVELLE_PILE/keycloak/themes/fidju:/opt/keycloak/themes/fidju:ro" -v "$SECRETS:/run/secrets:ro" \
      --entrypoint /bin/bash "$image" /opt/fidju/demarrer.sh >/dev/null
  else
    : > "$journal_etape"
    (cd "$WORK/kc" && exec env "${env_kc[@]}" KC_HOME="$WORK/kc" FIDJU_SECRETS_MOUNT="$SECRETS" KC_HTTP_PORT="$PORT" KC_HTTP_HOST=127.0.0.1 \
      KC_DB_PASSWORD="$(cat "$WORK/db-mdp")" bash "$PILE_COURANTE/keycloak/demarrer.sh") >>"$journal_etape" 2>&1 &
    :
  fi
  DEMARRE=1
  local i instantane
  for i in $(seq 1 120); do
    instantane="$(journal_courant 2>&1 || true)"
    if grep -qF 'réglages terminés' <<<"$instantane"; then break; fi
    if grep -qF 'ATTENTION' <<<"$instantane"; then echo "Réglages en échec (ligne ATTENTION) :" >&2; grep -F '[fidju-keycloak]' <<<"$instantane" >&2; exit 1; fi
    [ "$i" -lt 120 ] || { echo "Keycloak pas prêt après 10 minutes." >&2; exit 1; }
    sleep 5
  done
  sleep 8   # les tickets sont refusés pendant les 5 premières secondes du serveur (extension : tolérance au redémarrage)
}
journal_courant() { if [ "$MODE" = image ]; then docker logs "$CONTENEUR" 2>&1; else cat "$WORK/kc-$ETAPE.log"; fi; }
arreter() {
  if [ "$MODE" = image ]; then
    # Arrêt propre (SIGTERM, comme `docker compose down`) : un SIGKILL perdrait les dernières écritures de la base H2
    # (délai d'écriture de 0,5 s) ; le journal est lu AVANT la suppression du conteneur, sinon il est perdu.
    docker stop -t 60 "$CONTENEUR" >/dev/null 2>&1 || true
    if [ "$ETAPE" -gt 0 ] && [ "$DEMARRE" = 1 ]; then journal_courant >> "$WORK/journal-total.log" 2>/dev/null || true; fi
    docker rm -f "$CONTENEUR" >/dev/null 2>&1 || true
  fi
  if [ "$MODE" = dist ] && [ -d "$WORK/kc" ]; then
    pkill -f "kc.home.dir=$WORK/kc" 2>/dev/null || true
    local i; for i in $(seq 1 60); do pgrep -f "kc.home.dir=$WORK/kc" >/dev/null 2>&1 || break; sleep 1; done
    pkill -9 -f "kc.home.dir=$WORK/kc" 2>/dev/null || true
  fi
  if [ "$MODE" = dist ] && [ "$ETAPE" -gt 0 ] && [ "$DEMARRE" = 1 ]; then journal_courant >> "$WORK/journal-total.log" 2>/dev/null || true; fi
  DEMARRE=0
}
lignes_reglages() { journal_courant | grep -F '[fidju-keycloak]' || true; }
redemarrer() { arreter; demarrer; }
amorcer_compte_essai() { # compte de service d'administration de l'essai (Keycloak arrêté), comme la CI et infra/recette/README.md
  arreter
  masquer "$(cat "$WORK/secret-essai")"
  if [ "$MODE" = image ]; then
    local image="$IMAGE"; [ "$EN_SERVICE" = nouvelle ] || image="$IMAGE_ANCIENNE"
    docker run --rm -e KC_DB=dev-file -e "KC_DB_PASSWORD=$(cat "$WORK/db-mdp")" -e "FIDJU_ESSAI_SECRET=$(cat "$WORK/secret-essai")" \
      -v "$WORK/h2:/opt/keycloak/data/h2" --entrypoint /opt/keycloak/bin/kc.sh "$image" bootstrap-admin service \
      --client-id fidju-essai-recette --client-secret:env FIDJU_ESSAI_SECRET --no-prompt >/dev/null 2>&1
  else
    (cd "$WORK/kc" && KC_DB=dev-file KC_DB_PASSWORD="$(cat "$WORK/db-mdp")" FIDJU_ESSAI_SECRET="$(cat "$WORK/secret-essai")" \
      bin/kc.sh bootstrap-admin service --client-id fidju-essai-recette --client-secret:env FIDJU_ESSAI_SECRET --no-prompt >/dev/null 2>&1)
  fi
}

# ---------------------------------------------------------------------------------------------
# API d'administration et point de jeton
# ---------------------------------------------------------------------------------------------
ADMIN_TOKEN=""; ADMIN_TOKEN_AT=0
jeton_admin() {
  local t; t="$(maintenant)"
  if [ "$ADMIN_TOKEN_AT" -gt 0 ] && [ $((t - ADMIN_TOKEN_AT)) -lt 30 ]; then return; fi
  ADMIN_TOKEN="$(curl -fsS -m 20 "$BASE/realms/master/protocol/openid-connect/token" -d grant_type=client_credentials \
    -d client_id=fidju-essai-recette --data-urlencode "client_secret@$WORK/secret-essai" | jq -r .access_token)"
  ADMIN_TOKEN_AT="$t"
}
api() { # api METHODE CHEMIN [JSON] : corps dans $WORK/api.json, code HTTP en sortie
  jeton_admin
  local args=(-sS -m 30 -o "$WORK/api.json" -D "$WORK/api.entetes" -w '%{http_code}' -X "$1" -H "Authorization: Bearer $ADMIN_TOKEN" "$BASE/admin/realms$2")
  if [ -n "${3:-}" ]; then args+=(-H 'Content-Type: application/json' --data "$3"); fi
  curl "${args[@]}"
}
api_ok() { local code; code="$(api "$@")"; case "$code" in 2*) ;; *) echo "Échec de l'API d'administration ($1 $2) : HTTP $code $(head -c 300 "$WORK/api.json")" >&2; exit 1 ;; esac; }
lire() { api_ok GET "$1"; cat "$WORK/api.json"; }
id_cree() { sed -n 's/^[Ll]ocation: .*\/\([^/[:space:]]*\)[[:space:]]*$/\1/p' "$WORK/api.entetes" | tail -n 1 | tr -d '\r'; }
id_util() { lire "/$REALM/users?username=$1&exact=true" | jq -r '.[0].id // empty'; }
id_client() { lire "/$REALM/clients?clientId=$1" | jq -r '.[0].id // empty'; }
creer_compte() { # creer_compte NOM ROLE... : compte ACTIF sans prénom ni nom, comme le cœur ; id en sortie
  local nom="$1" r; shift
  api_ok POST "/$REALM/users" "$(jq -nc --arg u "$nom" '{username:$u,enabled:true}')"
  local id; id="$(id_cree)"
  for r in "$@"; do api_ok GET "/$REALM/roles/$r"; api_ok POST "/$REALM/users/$id/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"; done
  printf '%s' "$id"
}
mettre_mdp() { api_ok PUT "/$REALM/users/$1/reset-password" "$(jq -nc --rawfile p "$WORK/mdp-tests" '{type:"password",value:$p,temporary:false}')"; }

HTTP="" CORPS=""
jeton() { # jeton ARGS_CURL... : appel PUBLIC (par le frontal : en-têtes posés par Caddy) ; jetons gardés pour la recherche dans les journaux
  HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' -H 'X-Forwarded-Proto: https' -H "X-Forwarded-For: ${IP_APPEL:-198.51.100.20}" "$TOKEN_URL" "$@")"
  CORPS="$(cat "$WORK/rep.json")"
  jq -r '[.access_token, .refresh_token, .id_token] | .[] | select(. != null)' "$WORK/rep.json" >> "$WORK/jetons.txt" 2>/dev/null || true
}
presenter() { # presenter TICKET [scope] : ticket présenté par le CŒUR, réseau interne : ni frontal ni en-tête de proxy
  local args=(-d grant_type=password -d "client_id=$CLIENT" --data-urlencode "fidju_ticket=$1")
  [ -z "${2:-}" ] || args+=(--data-urlencode "scope=$2")
  HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' "$TOKEN_URL" "${args[@]}")"; CORPS="$(cat "$WORK/rep.json")"
  jq -r '[.access_token, .refresh_token] | .[] | select(. != null)' "$WORK/rep.json" >> "$WORK/jetons.txt" 2>/dev/null || true
}
resume() {
  if [ "$HTTP" = 200 ] && [ "$(printf '%s' "$CORPS" | jq -r '(.access_token != null) and (.refresh_token != null)')" = true ]; then echo "200 jetons"
  else echo "$HTTP $(printf '%s' "$CORPS" | jq -r '[.error // "-", .error_description // "-"] | join(" ")' 2>/dev/null || echo illisible)"; fi
}
resume_court() { echo "$HTTP $(printf '%s' "$CORPS" | jq -r '.error // "-"' 2>/dev/null || echo illisible)"; }
roles_de() { champ_jwt "$1" '(.realm_access.roles // []) | map(select(. != "default-roles-fidju")) | sort | join(",")'; }
# Ce que donne le mot de passe sur admin-cli (voie historique des chauffeurs) : chauffeur = code HTTP et rôles du jeton ;
# compte du back-office sans second facteur = « refusé » si aucun jeton n'est rendu. Comparé avant/après la mise à jour :
# le comportement de Keycloak (dont le code 500 du flux OTP direct pour un compte sans OTP) ne doit pas changer.
profil_admin_cli() { # profil_admin_cli CHAUFFEUR OPERATEUR
  local r bo
  jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$1" --data-urlencode "password@$WORK/mdp-tests"
  r="$HTTP roles=$(roles_de "$(printf '%s' "$CORPS" | jq -r '.access_token // ""')") typ=$(champ_jwt "$(printf '%s' "$CORPS" | jq -r '.refresh_token // ""')" .typ)"
  jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$2" --data-urlencode "password@$WORK/mdp-tests"
  if [ "$HTTP" != 200 ] && ! grep -q access_token <<<"$CORPS"; then bo=refusé; else bo=ACCEPTÉ; fi
  echo "$r bo=$bo"
}
REFUS="400 invalid_grant fidju_ticket_refused"
NON_PASSAGER="400 invalid_grant fidju_account_not_passenger"

# Instantané des réglages qui NE DOIVENT PAS bouger (royaume, flux et rôle du double facteur, client du back-office,
# clients de tablette, comptes), lu par l'API d'administration ; comparé d'une étape à l'autre.
instantane() { # instantane NOM
  local f="$WORK/inst-$1.json" id
  {
    lire "/$REALM" | jq -S '{ssoSessionIdleTimeout, ssoSessionMaxLifespan, accessTokenLifespan, browserFlow, directGrantFlow, passwordPolicy, loginTheme,
      bruteForceProtected, failureFactor, sslRequired, revokeRefreshToken, refreshTokenMaxReuse, adminEventsEnabled, adminEventsExpiration: .attributes.adminEventsExpiration,
      csp: .browserSecurityHeaders.contentSecurityPolicy}' | jq -c '{realm: .}'
    lire "/master" | jq -S '{browserFlow, directGrantFlow, bruteForceProtected, failureFactor, frontendUrl: .attributes.frontendUrl}' | jq -c '{master: .}'
    for c in fidju-backoffice $(lire "/$REALM/clients?max=100" | jq -r '.[] | select(.clientId | startswith("fidju-tablette-")) | .clientId'); do
      id="$(id_client "$c")"; lire "/$REALM/clients/$id" | jq -S 'del(.id)' | jq -c --arg c "$c" '{($c): .}'
      lire "/$REALM/clients/$id/scope-mappings/realm" | jq -c --arg c "$c" '{($c + "-roles"): ([.[].name] | sort)}'
    done
    for fl in fidju-navigateur-otp-back-office fidju-direct-otp-back-office; do
      lire "/$REALM/authentication/flows/$fl/executions" | jq -S -c --arg f "$fl" '{($f): [.[] | {providerId, requirement, priority, level}]}'
    done
    lire "/$REALM/roles/fidju-double-facteur/composites" >/dev/null 2>&1 || true
    for r in OPERATOR FLEET_MANAGER SUPPORT ADMIN; do lire "/$REALM/roles/$r/composites/realm" | jq -c --arg r "$r" '{($r): ([.[].name] | sort)}'; done
    lire "/$REALM/users?max=200" | jq -S -c '{users: ([.[] | {id, username, enabled}] | sort_by(.username))}'
    lire "/$REALM/roles/default-roles-$REALM/composites" | jq -c '{defaultRole: ([.[].name] | sort)}'
  } | jq -s 'add' > "$f"
}
ecart_instantane() { # ecart_instantane A B [sans-comptes] ; en cas d'écart, montre les lignes qui diffèrent (réglages seulement, pas de secret)
  local filtre='.'; [ "${3:-}" != sans-comptes ] || filtre='del(.users)'
  if diff <(jq -S "$filtre" "$WORK/inst-$1.json") <(jq -S "$filtre" "$WORK/inst-$2.json") > "$WORK/diff.txt"; then echo identiques
  else echo différents; { echo "--- différences $1 / $2 ---"; head -n 40 "$WORK/diff.txt"; } >&2; fi
}

# ---------------------------------------------------------------------------------------------
# Réglages de la connexion du passager lus par l'API (royaume réglé par demarrer.sh)
# ---------------------------------------------------------------------------------------------
verifier_reglages() { # verifier_reglages "étiquette" cle-posee(0|1)
  local pax flux fluxalias cfg royaume autres id n offline=""
  pax="$(id_client "$CLIENT")"
  local cl; cl="$(lire "/$REALM/clients/$pax")"
  cas "$1 : client fidju-passenger-app présent, UN seul" "1" "$(lire "/$REALM/clients?clientId=$CLIENT" | jq length)"
  cas "$1 : public, fullScopeAllowed false, ni code d'autorisation ni implicite ni compte de service ni appareil/CIBA/échange" \
    "true false false false false false false false" \
    "$(jq -r '[.publicClient, .fullScopeAllowed, .standardFlowEnabled, .implicitFlowEnabled, .serviceAccountsEnabled,
      (.attributes["oauth2.device.authorization.grant.enabled"] == "true"), (.attributes["oidc.ciba.grant.enabled"] == "true"),
      (.attributes["standard.token.exchange.enabled"] == "true")] | join(" ")' <<<"$cl")"
  cas "$1 : aucune adresse de retour ni origine web, aucun flux de navigateur propre au client" "0 0 vide" \
    "$(jq -r '[(.redirectUris // [] | length), (.webOrigins // [] | length), ((.authenticationFlowBindingOverrides.browser // "") | if . == "" then "vide" else . end)] | join(" ")' <<<"$cl")"
  cas "$1 : portée de rôles = PASSENGER et offline_access seulement, aucun rôle de client" "PASSENGER,offline_access 0" \
    "$(lire "/$REALM/clients/$pax/scope-mappings" | jq -r '[((.realmMappings // []) | map(.name) | sort | join(",")), ((.clientMappings // {}) | length)] | join(" ")')"
  cas "$1 : offline_access seule portée facultative ; portées par défaut acr basic email profile roles web-origins" \
    "offline_access acr,basic,email,profile,roles,web-origins" \
    "$(lire "/$REALM/clients/$pax/optional-client-scopes" | jq -r 'map(.name) | join(",")') $(lire "/$REALM/clients/$pax/default-client-scopes" | jq -r 'map(.name) | sort | join(",")')"
  cas "$1 : session hors ligne du client : 30 jours d'inactivité, 90 jours au plus" "2592000 7776000" \
    "$(jq -r '[.attributes["client.offline.session.idle.timeout"], .attributes["client.offline.session.max.lifespan"]] | join(" ")' <<<"$cl")"
  flux="$(jq -r '.authenticationFlowBindingOverrides.direct_grant // empty' <<<"$cl")"
  fluxalias="$(lire "/$REALM/authentication/flows" | jq -r --arg i "$flux" '.[] | select(.id == $i) | .alias')"
  cas "$1 : connexion directe liée au flux fidju-ticket-passager (un seul flux de ce nom), UNE exécution fidju-passenger-ticket REQUIRED" \
    "fidju-ticket-passager 1 1 fidju-passenger-ticket REQUIRED" \
    "${fluxalias:--} $(lire "/$REALM/authentication/flows" | jq '[.[] | select(.alias == "fidju-ticket-passager")] | length') $(lire "/$REALM/authentication/flows/fidju-ticket-passager/executions" | jq -r '[length, .[0].providerId, .[0].requirement] | join(" ")')"
  cfg="$(lire "/$REALM/authentication/flows/fidju-ticket-passager/executions" | jq -r '.[0].authenticationConfig')"
  cas "$1 : émetteur, audience et client du flux = ceux de compose.yaml et du client" "$ISSUER $AUD $CLIENT" \
    "$(lire "/$REALM/authentication/config/$cfg" | jq -r '.config | [.issuer, .audience, .client_id] | join(" ")')"
  n="$(lire "/$REALM/authentication/config/$cfg" | jq '.config | has("public_keys") | if . then 1 else 0 end')"
  cas "$1 : entrée public_keys du flux (1 = clé posée, 0 = aucune : fermé)" "$2" "$n"
  royaume="$(lire "/$REALM")"
  cas "$1 : session hors ligne 30 jours / 90 jours (plafond actif), jeton de renouvellement à usage unique" "2592000 7776000 true true 0" \
    "$(jq -r '[.offlineSessionIdleTimeout, .offlineSessionMaxLifespan, .offlineSessionMaxLifespanEnabled, .revokeRefreshToken, .refreshTokenMaxReuse] | join(" ")' <<<"$royaume")"
  cas "$1 : plafonds du back-office inchangés : 30 min d'inactivité, 10 h au plus" "1800 36000" "$(jq -r '[.ssoSessionIdleTimeout, .ssoSessionMaxLifespan] | join(" ")' <<<"$royaume")"
  cas "$1 : journal des connexions en base, 90 jours ; AUCUNE copie dans le journal du conteneur (aucun écouteur jboss-logging)" "true 7776000 0" \
    "$(jq -r '[.eventsEnabled, .eventsExpiration, (.eventsListeners | length)] | join(" ")' <<<"$royaume")"
  cas "$1 : rôle par défaut du royaume vide (ni offline_access, ni uma_authorization, ni console de compte)" "0" "$(lire "/$REALM/roles/default-roles-$REALM/composites" | jq length)"
  cas "$1 : profil : prénom et nom facultatifs, modifiables par l'administrateur seul" "null null" \
    "$(lire "/$REALM/users/profile" | jq -r '[.attributes[] | select(.name == "firstName" or .name == "lastName") | .required] | map(tostring) | join(" ")')"
  autres="$(lire "/$REALM/clients?max=100" | jq -r --arg c "$CLIENT" '.[] | select(.clientId != $c and .clientId != "realm-management") | "\(.id) \(.clientId)"')"
  while read -r id nom; do
    [ -n "$id" ] || continue
    if lire "/$REALM/clients/$id/optional-client-scopes" | jq -e 'map(.name) | index("offline_access")' >/dev/null; then offline="$offline $nom"; fi
  done <<<"$autres"
  cas "$1 : aucun autre client (back-office, tablettes, clients intégrés dont admin-cli) n'offre offline_access" "" "${offline# }"
  cas "$1 : portées facultatives par défaut du royaume (clients créés plus tard) sans offline_access" "0" \
    "$(lire "/$REALM/default-optional-client-scopes" | jq '[.[] | select(.name == "offline_access")] | length')"
}

# Parcours du passager : le ticket, la session longue, les refus.
parcours_passager() { # parcours_passager "étiquette" : clé du serveur posée, version de la branche en service
  local pax u u2 at ort1 ort2 pwd_user drv bo adm
  pax="$(id_client "$CLIENT")"
  u="$(creer_compte "$(nouvel_id)" PASSENGER offline_access)"
  presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$u")" offline_access
  cas "$1 : compte SANS prénom ni nom, ticket valide présenté par le cœur (réseau interne), scope offline_access : jetons" "200 jetons" "$(resume)"
  at="$(printf '%s' "$CORPS" | jq -r .access_token)"; ort1="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
  cas "$1 : refresh_expires_in = 30 jours ; jeton hors ligne ; session hors ligne enregistrée" "2592000 Offline 1" \
    "$(printf '%s' "$CORPS" | jq -r .refresh_expires_in) $(champ_jwt "$ort1" .typ) $(lire "/$REALM/users/$u/offline-sessions/$pax" | jq length)"
  cas "$1 : jeton d'accès : client, audience du cœur, rôles PASSENGER et offline_access seulement, aucun rôle de client" \
    "$CLIENT fidju-backend PASSENGER,offline_access 0" \
    "$(champ_jwt "$at" '[.azp, (.aud | if type == "array" then join(",") else . end)] | join(" ")') $(roles_de "$at") $(champ_jwt "$at" '(.resource_access // {}) | length')"
  jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ort1"
  cas "$1 : renouvellement hors ligne par le frontal : jetons, toujours hors ligne" "200 jetons Offline" "$(resume) $(champ_jwt "$(printf '%s' "$CORPS" | jq -r .refresh_token)" .typ)"
  ort2="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
  jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ort1"
  cas "$1 : jeton de renouvellement DÉJÀ utilisé (usage unique, session hors ligne comprise) : refusé" "400 invalid_grant" "$(resume_court)"
  : "$ort2"
  presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$u")"
  cas "$1 : second ticket pour le même compte, sans scope offline_access : session ordinaire" "200 jetons Refresh" "$(resume) $(champ_jwt "$(printf '%s' "$CORPS" | jq -r .refresh_token)" .typ)"
  t="$(fabriquer cle-serveur "$KID_SERVEUR" "$u")"; presenter "$t"; presenter "$t"
  cas "$1 : même ticket présenté deux fois : le second refusé (usage unique)" "$REFUS" "$(resume)"
  presenter "$(fabriquer cle-autre "$KID_AUTRE" "$u")"
  cas "$1 : ticket signé par une autre clé : refusé" "$REFUS" "$(resume)"
  # Adresse du passager : Keycloak ne voit que celle du cœur, sauf si le cœur la transmet (X-Forwarded-For).
  t="$(fabriquer cle-serveur "$KID_SERVEUR" "$u")"
  HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' -H 'X-Forwarded-For: 203.0.113.77' "$TOKEN_URL" -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "fidju_ticket=$t")"; CORPS="$(cat "$WORK/rep.json")"
  jq -r '[.access_token, .refresh_token] | .[] | select(. != null)' "$WORK/rep.json" >> "$WORK/jetons.txt" 2>/dev/null || true
  cas "$1 : ticket présenté avec X-Forwarded-For (adresse du passager) : jetons" "200 jetons" "$(resume)"
  lire "/$REALM/events?type=LOGIN&client=$CLIENT&max=50" > "$WORK/evenements-ip.json"
  cas "$1 : événement de connexion : adresse du passager transmise (203.0.113.77), adresse du cœur sinon" "oui oui" \
    "$(jq -r 'if any(.[]; .ipAddress == "203.0.113.77") then "oui" else "non" end' "$WORK/evenements-ip.json") $(jq -r 'if any(.[]; .ipAddress == "127.0.0.1" or (.ipAddress | startswith("172.")) or (.ipAddress | startswith("10."))) then "oui" else "non" end' "$WORK/evenements-ip.json")"
  # Mot de passe, chauffeur, back-office : refusés sur le client du passager ; le ticket d'un compte du personnel aussi.
  pwd_user="$(creer_compte "$(nouvel_id)" PASSENGER offline_access)"; mettre_mdp "$pwd_user"
  drv="$(creer_compte "chauffeur-$(openssl rand -hex 3)" DRIVER)"; mettre_mdp "$drv"
  bo="$(creer_compte "operateur-$(openssl rand -hex 3)" OPERATOR)"; mettre_mdp "$bo"
  adm="$(creer_compte "admin-$(openssl rand -hex 3)" ADMIN)"; mettre_mdp "$adm"
  local nom_pwd nom_drv nom_bo
  nom_pwd="$(lire "/$REALM/users/$pwd_user" | jq -r .username)"; nom_drv="$(lire "/$REALM/users/$drv" | jq -r .username)"; nom_bo="$(lire "/$REALM/users/$bo" | jq -r .username)"
  for compte in "$nom_pwd:passager" "$nom_drv:chauffeur" "$nom_bo:back-office"; do
    jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "username=${compte%%:*}" --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
    cas "$1 : BON mot de passe du ${compte##*:} sur fidju-passenger-app, sans ticket : refusé" "$REFUS" "$(resume)"
  done
  for compte in "$drv:chauffeur" "$bo:opérateur" "$adm:administrateur"; do
    presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "${compte%%:*}")" offline_access
    cas "$1 : ticket authentique d'un compte ${compte##*:} : refusé (non passager), aucune session hors ligne" "$NON_PASSAGER" "$(resume)"
  done
  u2="$(creer_compte "$(nouvel_id)" PASSENGER offline_access)"
  api_ok PUT "/$REALM/users/$u2" '{"enabled":false}'
  presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$u2")"
  cas "$1 : compte passager désactivé : refus à motif distinct" "400 invalid_grant fidju_account_disabled" "$(resume)"
  # Autres modes de connexion du client : fermés.
  jeton -d grant_type=client_credentials -d "client_id=$CLIENT"
  cas "$1 : client_credentials sur fidju-passenger-app : refusé" "refusé" "$([[ "$HTTP" == 4* ]] && ! grep -q access_token <<<"$CORPS" && echo refusé || echo "HTTP $HTTP")"
  # Une session hors ligne n'existe que pour fidju-passenger-app : admin-cli et le mot de passe d'un compte qui a le rôle.
  jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$nom_pwd" --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
  cas "$1 : admin-cli, compte qui porte le rôle offline_access, scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
  jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$nom_drv" --data-urlencode "password@$WORK/mdp-tests" -d scope=offline_access
  cas "$1 : admin-cli, chauffeur, scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"
  cas "$1 : chauffeur et compte du back-office par mot de passe sur admin-cli : chauffeur en session ordinaire (jeton de renouvellement non hors ligne), compte du back-office refusé sans second facteur" \
    "typ-ordinaire bo=refusé" "$(p="$(profil_admin_cli "$nom_drv" "$nom_bo")"; if [[ "$p" == "200 "*" typ=Refresh bo="* ]]; then echo "typ-ordinaire bo=${p##*bo=}"; else echo "$p"; fi)"
}

# ---------------------------------------------------------------------------------------------
# LIGNÉE A : royaume neuf, version de la branche
# ---------------------------------------------------------------------------------------------
FIDJU_RACINE="$RACINE"; export FIDJU_RACINE
repartir_a_zero; preparer_version nouvelle
section "Lignée A, démarrage 1 : royaume NEUF, sans clé sur le serveur"
demarrer
cas "Démarrage : réglages terminés, aucune ligne ATTENTION" "oui 0" "$(lignes_reglages | grep -qF 'réglages terminés' && echo oui || echo non) $(lignes_reglages | grep -cF ATTENTION || true)"
cas "Démarrage sans clé : le script dit qu'aucun ticket n'est accepté" "1" "$(lignes_reglages | grep -cF "ticket passager : aucune clé publique posée")"
cas "Royaume neuf : aucun compte avant les réglages (l'import ne contient aucun utilisateur)" "0" "$(jq '.users // [] | length' "$NOUVELLE_PILE/keycloak/realm-fidju-recette.json")"
amorcer_compte_essai; demarrer
cas "Redémarrage sur la même base avec le compte d'essai : réglages terminés" "oui" "$(lignes_reglages | grep -qF 'réglages terminés' && echo oui || echo non)"
verifier_reglages "A1 sans clé" 0
instantane a1
U0="$(creer_compte "$(nouvel_id)" PASSENGER offline_access)"
presenter "$(fabriquer cle-autre "$KID_AUTRE" "$U0")"
cas "A1 sans clé : ticket de n'importe quelle clé : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" -d username=inconnu -d password=x
cas "A1 sans clé : mot de passe sans ticket : refusé" "$REFUS" "$(resume)"

section "Lignée A, démarrage 3 : rejeu sans clé"
redemarrer
verifier_reglages "A2 rejeu" 0
instantane a2
cas "Rejeu sans clé : instantané des réglages identique à celui du premier démarrage (rien recréé, rien dupliqué)" "identiques" "$(ecart_instantane a1 a2 sans-comptes)"
cas "Rejeu : aucune ligne ATTENTION" "0" "$(lignes_reglages | grep -cF ATTENTION || true)"

section "Lignée A : clé posée par le VRAI script de génération du serveur"
cas "Script de génération : refus sans le fichier de clé publique (déploiement non fait)" "1" "$( (FIDJU_RACINE="$WORK/vide" bash "$NOUVELLE_PILE/keycloak/generer-cle-ticket.sh" --sans-redemarrage >/dev/null 2>&1; echo $?) )"
bash "$NOUVELLE_PILE/keycloak/generer-cle-ticket.sh" --sans-redemarrage > "$WORK/gen1.log"
cas "Script de génération : clé privée créée en 0444 dans le dossier des secrets, jamais affichée" "oui 0" \
  "$([ "$(stat -c %a "$SECRETS/passenger_ticket_private_key")" = 444 ] && echo oui || echo non) $(grep -c 'PRIVATE KEY' "$WORK/gen1.log" || true)"
cp "$SECRETS/passenger_ticket_private_key" "$WORK/cle-serveur.pem"; chmod 0600 "$WORK/cle-serveur.pem"
openssl pkey -in "$WORK/cle-serveur.pem" -pubout -out "$WORK/cle-serveur.pub.pem"
KID_SERVEUR="$(kid_de cle-serveur)"
cas "Script de génération : kid affiché = empreinte RFC 7638 de la clé publique" "oui" "$(grep -qF -- "$KID_SERVEUR" "$WORK/gen1.log" && echo oui || echo non)"
cas "Script de génération : clé publique écrite, lisible par Keycloak (SPKI Base64, 0444)" "$(spki_b64 cle-serveur) 444" "$(cat "$SECRETS/passenger_ticket_public_keys") $(stat -c %a "$SECRETS/passenger_ticket_public_keys")"
INODE_AVANT="$(stat -c %i "$SECRETS/passenger_ticket_public_keys")"
bash "$NOUVELLE_PILE/keycloak/generer-cle-ticket.sh" --sans-redemarrage > "$WORK/gen2.log"
cas "Script de génération rejoué : clé privée gardée, même clé publique, même fichier (écriture sur place)" "oui oui" \
  "$(grep -qF 'déjà présente' "$WORK/gen2.log" && cmp -s "$WORK/cle-serveur.pem" "$SECRETS/passenger_ticket_private_key" && echo oui || echo non) $([ "$INODE_AVANT" = "$(stat -c %i "$SECRETS/passenger_ticket_public_keys")" ] && echo oui || echo non)"
redemarrer
cas "Démarrage avec clé : le script annonce 1 clé réglée" "1" "$(lignes_reglages | grep -cF 'ticket passager : 1 clé(s) publique(s) réglée(s)')"
verifier_reglages "A3 clé posée" 1
instantane a3
cas "Clé posée : réglages qui ne doivent pas bouger identiques à ceux d'avant la clé" "identiques" "$(ecart_instantane a2 a3 sans-comptes)"
parcours_passager "A3"
redemarrer
instantane a4
cas "Rejeu avec clé : instantané identique" "identiques" "$(ecart_instantane a3 a4 sans-comptes)"
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$(id_util "$(lire "/$REALM/users?max=500" | jq -r '[.[] | select(.enabled == true and (.username | test("^[0-9a-f-]{36}$")))][0].username')")")" offline_access
cas "Rejeu avec clé : un ticket neuf est accepté (la clé survit au redémarrage)" "200 jetons" "$(resume)"

section "Lignée A : clé retirée du serveur"
# Geste de la fiche « en cas de soupçon sur la clé » (docs/backlog/actions/recette-cle-ticket-passager.md), mot pour mot
# sauf le chemin : le fichier est en 0444, vidé sur place (même inode, car monté dans le conteneur).
INODE_AVANT="$(stat -c %i "$SECRETS/passenger_ticket_public_keys")"
bash -c 'f="$1"; chmod u+w "$f" && : > "$f" && chmod 0444 "$f"' _ "$SECRETS/passenger_ticket_public_keys"
cas "Geste de la fiche (soupçon sur la clé) : fichier vidé sur place, même fichier, 0444" "0 oui 444" \
  "$(stat -c %s "$SECRETS/passenger_ticket_public_keys") $([ "$INODE_AVANT" = "$(stat -c %i "$SECRETS/passenger_ticket_public_keys")" ] && echo oui || echo non) $(stat -c %a "$SECRETS/passenger_ticket_public_keys")"
redemarrer
verifier_reglages "A5 clé retirée" 0
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$(id_util "$(lire "/$REALM/users?max=500" | jq -r '[.[] | select(.enabled == true and (.username | test("^[0-9a-f-]{36}$")))][0].username')")")" offline_access
cas "Clé retirée : le ticket autrefois valide est refusé" "$REFUS" "$(resume)"
chmod u+w "$SECRETS/passenger_ticket_public_keys"; printf 'ceci n est pas une cle' > "$SECRETS/passenger_ticket_public_keys"
redemarrer
cas "Fichier de clé illisible : le démarrage RÉUSSIT, le script l'écrit, aucun ticket accepté" "1 0" \
  "$(lignes_reglages | grep -cF 'fichier de clés publiques illisible') $(lignes_reglages | grep -cF ATTENTION || true)"
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$U0")"
cas "Fichier de clé illisible : ticket refusé" "$REFUS" "$(resume)"

# ---------------------------------------------------------------------------------------------
# LIGNÉE B : royaume déjà en service, importé et réglé par la version d'origine
# ---------------------------------------------------------------------------------------------
repartir_a_zero; preparer_version ancienne
chmod u+w "$SECRETS/passenger_ticket_public_keys"; : > "$SECRETS/passenger_ticket_public_keys"
section "Lignée B : royaume importé et réglé par la version d'origine (sans extension)"
demarrer
cas "Version d'origine : réglages terminés (le royaume est « en service »)" "oui" "$(lignes_reglages | grep -qF 'réglages terminés' && echo oui || echo non)"
amorcer_compte_essai; demarrer
cas "Version d'origine : compte sans prénom ni nom refusé par l'API d'administration (profil d'origine)" "400" "$(api POST "/$REALM/users" '{"username":"sans-nom-avant","enabled":true}')"
CHAUFFEUR="chauffeur-$(openssl rand -hex 3)"; OPERATEUR="operateur-$(openssl rand -hex 3)"
api_ok POST "/$REALM/users" "$(jq -nc --arg u "$CHAUFFEUR" '{username:$u,enabled:true,firstName:"Essai",lastName:"Chauffeur"}')"; DRV="$(id_cree)"
api_ok POST "/$REALM/users" "$(jq -nc --arg u "$OPERATEUR" '{username:$u,enabled:true,firstName:"Essai",lastName:"Operateur"}')"; BO="$(id_cree)"
for pair in "$DRV:DRIVER" "$BO:OPERATOR"; do
  api_ok GET "/$REALM/roles/${pair##*:}"; api_ok POST "/$REALM/users/${pair%%:*}/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"; mettre_mdp "${pair%%:*}"
done
printf '%s' "$(cat "$WORK/secret-essai")" | "$SCRIPT_DIR/enroler-tablette.sh" creer "$(nouvel_id)" --cle-publique "$WORK/cle-tablette.pub.pem" "$BASE" fidju-essai-recette >/dev/null
cas "Client de tablette enrôlé par le vrai script (comme en recette)" "1" "$(lire "/$REALM/clients?max=100" | jq '[.[] | select(.clientId | startswith("fidju-tablette-"))] | length')"
jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$CHAUFFEUR" --data-urlencode "password@$WORK/mdp-tests"
cas "Version d'origine : le chauffeur ouvre une session (mot de passe, admin-cli)" "200 jetons" "$(resume)"
RT_CHAUFFEUR="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
PROFIL_AVANT="$(profil_admin_cli "$CHAUFFEUR" "$OPERATEUR")"
constat "Version d'origine : mot de passe sur admin-cli (chauffeur, compte du back-office sans second facteur)" "$PROFIL_AVANT"
instantane b0
cas "Version d'origine : le client fidju-passenger-app n'existe pas" "0" "$(lire "/$REALM/clients?clientId=$CLIENT" | jq length)"

section "Lignée B : mise à jour par la version de la branche, SANS réimport, sans clé"
preparer_version nouvelle
arreter; demarrer
cas "Déploiement sur le royaume en service sans clé : RÉUSSI (réglages terminés, aucune ligne ATTENTION)" "oui 0" \
  "$(lignes_reglages | grep -qF 'réglages terminés' && echo oui || echo non) $(lignes_reglages | grep -cF ATTENTION || true)"
cas "Mise à jour : royaume non réimporté (comptes, clients et clés de signature gardés)" "oui" \
  "$([ "$(id_util "$CHAUFFEUR")" = "$DRV" ] && [ "$(id_util "$OPERATEUR")" = "$BO" ] && echo oui || echo non)"
instantane b1
cas "Mise à jour : comptes, double facteur du back-office, client du back-office, clients de tablette et royaume master INCHANGÉS" "identiques" "$(ecart_instantane b0 b1)"
verifier_reglages "B1 mise à jour sans clé" 0
jeton -d grant_type=refresh_token -d client_id=admin-cli --data-urlencode "refresh_token=$RT_CHAUFFEUR"
cas "Mise à jour : la session ouverte par le chauffeur avant la mise à jour est conservée (renouvellement accepté)" "200 jetons" "$(resume)"
PROFIL_APRES="$(profil_admin_cli "$CHAUFFEUR" "$OPERATEUR")"
cas "Mise à jour : le chauffeur se connecte et le compte du back-office est refusé sans second facteur, EXACTEMENT comme avec la version d'origine" "$PROFIL_AVANT" "$PROFIL_APRES"
cas "Mise à jour : compte du back-office sans second facteur toujours refusé" "bo=refusé" "bo=${PROFIL_APRES##*bo=}"
printf '%s' "$(cat "$WORK/secret-essai")" | "$SCRIPT_DIR/enroler-tablette.sh" controler-tous "$BASE" fidju-essai-recette >/dev/null
cas "Mise à jour : contrôle de tous les clients fidju-tablette-* du royaume déployé (scripts du dépôt)" "0" "$?"
cas "Mise à jour : compte sans prénom ni nom accepté par l'API d'administration (comme le cœur)" "201" "$(api POST "/$REALM/users" '{"username":"sans-nom-apres","enabled":true}')"
presenter "$(fabriquer cle-autre "$KID_AUTRE" "$DRV")"
cas "Mise à jour sans clé : ticket refusé (même authentique pour un chauffeur)" "$REFUS" "$(resume)"

section "Lignée B : clé posée sur le serveur en service"
bash "$NOUVELLE_PILE/keycloak/generer-cle-ticket.sh" --sans-redemarrage >/dev/null
cp "$SECRETS/passenger_ticket_private_key" "$WORK/cle-serveur.pem"; chmod 0600 "$WORK/cle-serveur.pem"
openssl pkey -in "$WORK/cle-serveur.pem" -pubout -out "$WORK/cle-serveur.pub.pem"; KID_SERVEUR="$(kid_de cle-serveur)"
redemarrer
verifier_reglages "B2 clé posée" 1
P="$(creer_compte "$(nouvel_id)" PASSENGER offline_access)"
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$P")" offline_access
cas "Royaume mis à jour, clé posée : ticket valide, compte sans nom : jetons hors ligne" "200 jetons" "$(resume)"
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "$DRV")" offline_access
cas "Royaume mis à jour : ticket authentique du chauffeur : refusé (non passager)" "$NON_PASSAGER" "$(resume)"
jeton -d grant_type=refresh_token -d client_id=admin-cli --data-urlencode "refresh_token=$RT_CHAUFFEUR"
constat "Session du chauffeur après le second redémarrage (jeton de renouvellement d'origine, déjà utilisé une fois : rotation)" "$(resume_court)"
instantane b2
cas "Clé posée : réglages qui ne doivent pas bouger identiques à ceux d'avant la mise à jour" "identiques" "$(ecart_instantane b0 b2 sans-comptes)"

# ---------------------------------------------------------------------------------------------
section "Journaux : ni ticket, ni jeton, ni numéro, ni clé privée"
NUMEROS=(+221770000001 +221770000002)
presenter "$(fabriquer cle-serveur "$KID_SERVEUR" "${NUMEROS[0]}")"
cas "Ticket authentique dont le sujet est un numéro de téléphone : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "username=${NUMEROS[1]}" --data-urlencode "password@$WORK/mdp-tests"
cas "Numéro saisi comme identifiant sur fidju-passenger-app, sans ticket : refusé" "$REFUS" "$(resume)"
TEMOIN="temoin-$(openssl rand -hex 6)"
jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "username=$TEMOIN" -d password=mauvais
arreter
LOG="$WORK/journal-total.log"
cas "Journal non vide (le contrôle a de quoi chercher)" "oui" "$([ "$(wc -l < "$LOG")" -gt 200 ] && echo oui || echo non)"
cas "Un identifiant et une adresse d'un échec de connexion NE SONT PAS copiés dans le journal du conteneur" "0" "$(grep -cF -e "$TEMOIN" -e '198.51.100.20' -e '203.0.113.77' "$LOG" || true)"
demarrer
cas "…mais ils sont dans le journal des connexions en base (90 jours), lu après un nouveau démarrage" "oui" "$(lire "/$REALM/events?max=2000&type=LOGIN_ERROR" | jq -r --arg t "$TEMOIN" 'if any(.[]; .details.username == $t) then "oui" else "non" end')"
# Le démarrage en cours n'est pas encore dans le journal cumulé (ajouté à l'arrêt) : il est joint à une copie.
cp "$LOG" "$WORK/journal-verif.log"; journal_courant >> "$WORK/journal-verif.log" 2>/dev/null || true; LOG="$WORK/journal-verif.log"
trouves=0
while IFS= read -r motif; do [ -n "$motif" ] || continue; if grep -qF -- "$motif" "$LOG"; then trouves=$((trouves + 1)); fi; done < <(
  while IFS= read -r t; do [ -n "$t" ] || continue; echo "$t"; echo "${t#*.}"; echo "${t##*.}"; done < "$WORK/tickets.txt"
  while IFS= read -r t; do [ -n "$t" ] || continue; echo "$t"; echo "${t##*.}"; done < "$WORK/jetons.txt"
  printf '%s\n' "${NUMEROS[@]}" "$(sed '1d;$d' "$WORK/cle-serveur.pem" | tr -d '\n')")
cas "Aucun ticket, jeton, numéro ni clé privée (entiers, charge utile, signature) dans les journaux de tous les démarrages" "0" "$trouves"
lire "/$REALM/events?max=5000" > "$WORK/evenements.json"
trouves=0
while IFS= read -r motif; do [ -n "$motif" ] || continue; if grep -qF -- "$motif" "$WORK/evenements.json"; then trouves=$((trouves + 1)); fi; done < <(
  while IFS= read -r t; do [ -n "$t" ] || continue; echo "$t"; echo "${t#*.}"; echo "${t##*.}"; done < "$WORK/tickets.txt"
  while IFS= read -r t; do [ -n "$t" ] || continue; echo "$t"; echo "${t##*.}"; done < "$WORK/jetons.txt"
  printf '%s\n' "${NUMEROS[@]}")
cas "Aucun ticket, jeton ni numéro dans les événements en base" "0" "$trouves"
arreter

{ echo; echo "Écarts : $ECARTS sur $NUM contrôles."; } >> "$RAPPORT"
echo; echo "Résultat : $ECARTS écart(s) sur $NUM contrôles."
if [ -n "$SORTIE" ]; then cp "$RAPPORT" "$SORTIE"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$RAPPORT" >> "$GITHUB_STEP_SUMMARY"; fi
[ "$ECARTS" -eq 0 ]
