#!/usr/bin/env bash
# Essai de l'extension « ticket passager » (L1-ACC-01, issue #669, ADR 0077 et 0086).
#
# Démarre un Keycloak éphémère avec l'extension, crée un royaume d'ESSAI (jamais un royaume fidju) avec
# des clés jetables, puis joue chaque critère de l'issue et chaque garde-fou. Un écart fait échouer le
# script (code 1) ; le tableau des résultats dit lequel.
#
# Deux façons de fournir Keycloak :
#   --image NOM                        image construite par infra/keycloak/extension-ticket/Dockerfile (CI) ;
#   --distribution DIR --jar FICHIER   distribution Keycloak décompressée et jar de l'extension (poste local, sans Docker).
#
# Usage : essayer-ticket.sh (--image NOM | --distribution DIR --jar FICHIER) [--sortie fichier.md] [--journal fichier.log] [--garder]
#   --sortie F   écrit aussi le tableau des résultats (Markdown) dans F ;
#   --journal F  copie le journal de Keycloak dans F (ne contient que des données fictives) ;
#   --garder     garde le conteneur à la fin (image seulement ; à supprimer ensuite).
# Variable : FIDJU_ESSAI_PORT (port local, 18081 par défaut).
#
# Aucun secret réel : mots de passe, secrets et clés de signature sont tirés au hasard à chaque
# exécution, gardés dans un dossier temporaire en 0700 et détruits à la fin. Identifiants et numéros sont fictifs.
# Dépendances : curl, jq, openssl, perl ; docker (--image) ou java 21 (--distribution).

set -euo pipefail

IMAGE=""
DIST=""
JAR=""
SORTIE=""
JOURNAL_SORTIE=""
GARDER=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --image) IMAGE="${2:?--image demande le nom de l image}"; shift 2 ;;
    --distribution) DIST="${2:?--distribution demande un dossier}"; shift 2 ;;
    --jar) JAR="${2:?--jar demande un fichier}"; shift 2 ;;
    --sortie) SORTIE="${2:?--sortie demande un fichier}"; shift 2 ;;
    --journal) JOURNAL_SORTIE="${2:?--journal demande un fichier}"; shift 2 ;;
    --garder) GARDER=1; shift ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done
if { [ -n "$IMAGE" ] && [ -n "$DIST" ]; } || { [ -z "$IMAGE" ] && [ -z "$DIST" ]; }; then
  echo "Donner soit --image, soit --distribution avec --jar." >&2; exit 2
fi
if [ -n "$DIST" ] && { [ ! -x "$DIST/bin/kc.sh" ] || [ ! -f "${JAR:-/inexistant}" ]; }; then
  echo "--distribution doit pointer une distribution Keycloak (bin/kc.sh) et --jar le jar de l'extension." >&2; exit 2
fi

PORT="${FIDJU_ESSAI_PORT:-18081}"
BASE="http://127.0.0.1:${PORT}"
REALM="essai-ticket-passager"            # royaume d'essai : jamais fidju*
case "$REALM" in fidju*) echo "Le royaume d'essai ne doit jamais porter un nom fidju*." >&2; exit 2 ;; esac
CLIENT="fidju-passenger-app"
ISSUER="https://coeur.essai.invalid"     # émetteur fictif, jamais résolu
AUD="fidju-flux-passager-essai"          # audience propre au flux, fictive
PROVIDER="fidju-passenger-ticket"
FLOW="ticket-passager-essai"
TOKEN_URL="$BASE/realms/$REALM/protocol/openid-connect/token"

WORK="$(mktemp -d)"
chmod 0700 "$WORK"
CONTENEUR="fidju-essai-ticket-$$"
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
  if [ "$GARDER" = 0 ]; then
    if [ -n "$IMAGE" ]; then docker rm -f "$CONTENEUR" >/dev/null 2>&1 || true; fi
    arreter_local
  fi
  rm -rf "$WORK"
  exit "$statut"
}
trap nettoyer EXIT

for outil in curl jq openssl perl; do
  command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }
done
if [ -n "$IMAGE" ]; then command -v docker >/dev/null || { echo "Outil manquant : docker" >&2; exit 2; }; fi

masquer() { if [ "${GITHUB_ACTIONS:-}" = true ]; then echo "::add-mask::$1"; fi; }
aleatoire() { openssl rand -hex 24; }
nouvel_id() { cat /proc/sys/kernel/random/uuid; }
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
b64url_decode() {
  local s="${1//-/+}"; s="${s//_//}"
  while [ $(( ${#s} % 4 )) -ne 0 ]; do s="${s}="; done
  printf '%s' "$s" | openssl base64 -d -A 2>/dev/null
}
maintenant() { date +%s; }

# ---------------------------------------------------------------------------------------------
# Secrets jetables et clés
# ---------------------------------------------------------------------------------------------
ADMIN_USER="essai-admin"
aleatoire | tr -d '\n' > "$WORK/admin-mdp"; masquer "$(cat "$WORK/admin-mdp")"
aleatoire | tr -d '\n' > "$WORK/mdp-passager"; masquer "$(cat "$WORK/mdp-passager")"
aleatoire | tr -d '\n' > "$WORK/mdp-temoin"; masquer "$(cat "$WORK/mdp-temoin")"
aleatoire | tr -d '\n' > "$WORK/mdp-force-brute"; masquer "$(cat "$WORK/mdp-force-brute")"

nouvelle_cle_ec() { openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$WORK/$1.pem" 2>/dev/null; openssl pkey -in "$WORK/$1.pem" -pubout -out "$WORK/$1.pub.pem"; chmod 0600 "$WORK/$1.pem"; }
nouvelle_cle_ec cle-a
nouvelle_cle_ec cle-b
nouvelle_cle_ec cle-autre
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$WORK/cle-rsa.pem" 2>/dev/null

spki_b64() { openssl pkey -pubin -in "$WORK/$1.pub.pem" -outform DER | openssl base64 -A; }
# Empreinte RFC 7638 calculée ici, à part du code Java : SHA-256 de {"crv","kty","x","y"}.
kid_de() {
  local xy x y
  xy="$(openssl pkey -pubin -in "$WORK/$1.pub.pem" -outform DER | tail -c 64 | openssl base64 -A)"
  x="$(printf '%s' "$xy" | openssl base64 -d -A | head -c 32 | b64url)"
  y="$(printf '%s' "$xy" | openssl base64 -d -A | tail -c 32 | b64url)"
  printf '{"crv":"P-256","kty":"EC","x":"%s","y":"%s"}' "$x" "$y" | openssl dgst -sha256 -binary | b64url
}
KID_A="$(kid_de cle-a)"; KID_B="$(kid_de cle-b)"; KID_AUTRE="$(kid_de cle-autre)"

# ---------------------------------------------------------------------------------------------
# Démarrage, arrêt, journal de Keycloak (image ou distribution locale)
# ---------------------------------------------------------------------------------------------
lancer_local() {
  (cd "$WORK/kc" && KC_BOOTSTRAP_ADMIN_USERNAME="$ADMIN_USER" KC_BOOTSTRAP_ADMIN_PASSWORD="$(cat "$WORK/admin-mdp")" \
    exec bin/kc.sh start-dev --http-host=127.0.0.1 --http-port="$PORT" >>"$WORK/kc.log" 2>&1) &
  KC_PID=$!
}
arreter_local() {
  if [ -n "$KC_PID" ] && kill -0 "$KC_PID" 2>/dev/null; then
    kill "$KC_PID" 2>/dev/null || true
    for _ in $(seq 1 60); do kill -0 "$KC_PID" 2>/dev/null || break; sleep 1; done
    kill -9 "$KC_PID" 2>/dev/null || true
    wait "$KC_PID" 2>/dev/null || true
  fi
  KC_PID=""
}
journal() {
  if [ -n "$IMAGE" ]; then docker logs "$CONTENEUR" 2>&1; else cat "$WORK/kc.log"; fi
}
attendre_keycloak() {
  local pret=0
  for _ in $(seq 1 120); do
    if curl -fsS -m 5 -o /dev/null "$BASE/realms/master" 2>/dev/null; then pret=1; break; fi
    sleep 2
  done
  [ "$pret" = 1 ] || { echo "Keycloak ne répond pas après 240 s." >&2; exit 1; }
}
demarrer() {
  if [ -n "$IMAGE" ]; then
    docker run -d --name "$CONTENEUR" -p "127.0.0.1:${PORT}:8080" \
      -e KC_BOOTSTRAP_ADMIN_USERNAME="$ADMIN_USER" -e KC_BOOTSTRAP_ADMIN_PASSWORD="$(cat "$WORK/admin-mdp")" \
      "$IMAGE" start-dev >/dev/null
  else
    mkdir -p "$WORK/kc"
    cp -a "$DIST/." "$WORK/kc/"
    cp "$JAR" "$WORK/kc/providers/"
    lancer_local
  fi
  DEMARRE=1
  attendre_keycloak
}
redemarrer() {
  if [ -n "$IMAGE" ]; then
    docker restart "$CONTENEUR" >/dev/null
  else
    arreter_local
    lancer_local
  fi
  # Attendre que Keycloak ait vraiment redémarré : le royaume d'essai doit répondre de nouveau.
  sleep 3
  attendre_keycloak
  ADMIN_TOKEN_AT=""
}

# ---------------------------------------------------------------------------------------------
# API d'administration
# ---------------------------------------------------------------------------------------------
ADMIN_TOKEN=""
ADMIN_TOKEN_AT=""
jeton_admin() {
  local maintenant_s; maintenant_s="$(maintenant)"
  if [ -n "$ADMIN_TOKEN_AT" ] && [ $(( maintenant_s - ADMIN_TOKEN_AT )) -lt 30 ]; then return; fi
  ADMIN_TOKEN="$(curl -fsS -m 20 "$BASE/realms/master/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=admin-cli -d "username=$ADMIN_USER" \
    --data-urlencode "password=$(cat "$WORK/admin-mdp")" | jq -r .access_token)"
  ADMIN_TOKEN_AT="$maintenant_s"
}
# api METHODE CHEMIN [JSON] : écrit le corps dans $WORK/api.json, renvoie le code HTTP sur la sortie standard.
api() {
  local methode="$1" chemin="$2" corps="${3:-}"
  jeton_admin
  local args=(-sS -m 30 -o "$WORK/api.json" -D "$WORK/api.entetes" -w '%{http_code}' -X "$methode"
    -H "Authorization: Bearer $ADMIN_TOKEN" "$BASE/admin/realms$chemin")
  if [ -n "$corps" ]; then args+=(-H 'Content-Type: application/json' --data "$corps"); fi
  curl "${args[@]}"
}
api_ok() { # api qui doit réussir (2xx)
  local code; code="$(api "$@")"
  case "$code" in 2*) ;; *) echo "Échec de l'API d'administration ($1 $2) : HTTP $code $(head -c 300 "$WORK/api.json")" >&2; exit 1 ;; esac
}
id_cree() { sed -n 's/^[Ll]ocation: .*\/\([^/[:space:]]*\)[[:space:]]*$/\1/p' "$WORK/api.entetes" | tail -n 1 | tr -d '\r'; }

# ---------------------------------------------------------------------------------------------
# Jetons : appels au point de jeton du royaume d'essai
# ---------------------------------------------------------------------------------------------
HTTP=""
CORPS=""
jeton() { # jeton ARGS_CURL... (formulaire déjà fourni en --data-urlencode)
  HTTP="$(curl -sS -m 30 -o "$WORK/rep.json" -w '%{http_code}' "$TOKEN_URL" "$@")"
  CORPS="$(cat "$WORK/rep.json")"
  # Garder chaque jeton reçu pour la recherche dans les journaux.
  jq -r '[.access_token, .refresh_token, .id_token] | .[] | select(. != null)' "$WORK/rep.json" >> "$WORK/jetons.txt" 2>/dev/null || true
}
presenter() { # presenter TICKET [scope] : flux du client de l'app passager
  local args=(-d grant_type=password -d "client_id=$CLIENT" --data-urlencode "fidju_ticket=$1")
  if [ -n "${2:-}" ]; then args+=(--data-urlencode "scope=$2"); fi
  jeton "${args[@]}"
}
# Résumé normalisé de la dernière réponse : « 200 jetons » ou « 400 <error> <error_description> ».
resume() {
  if [ "$HTTP" = 200 ] && [ "$(printf '%s' "$CORPS" | jq -r '(.access_token != null) and (.refresh_token != null)')" = true ]; then
    echo "200 jetons"
  else
    echo "$HTTP $(printf '%s' "$CORPS" | jq -r '[.error // "-", .error_description // "-"] | join(" ")' 2>/dev/null || echo illisible)"
  fi
}
# Résumé court : code HTTP et champ « error » (le texte libre de Keycloak n'est pas un contrat).
resume_court() { echo "$HTTP $(printf '%s' "$CORPS" | jq -r '.error // "-"' 2>/dev/null || echo illisible)"; }
champ_jwt() { b64url_decode "$(printf '%s' "$1" | cut -d. -f2)" | jq -r "$2"; }

# ---------------------------------------------------------------------------------------------
# Fabrication de tickets ES256 (openssl) : filtres jq sur les revendications et sur l'en-tête
# ---------------------------------------------------------------------------------------------
sig_der_vers_brute() { # DER (entrée) -> R||S sur 64 octets (sortie), format JWS
  local ints r s
  mapfile -t ints < <(openssl asn1parse -inform DER | sed -n 's/.*INTEGER *:\([0-9A-Fa-f]*\)$/\1/p')
  r="${ints[0]}"; s="${ints[1]}"
  while [ "${#r}" -gt 64 ]; do r="${r:2}"; done
  while [ "${#s}" -gt 64 ]; do s="${s:2}"; done
  printf '%064s%064s' "$r" "$s" | tr ' ' 0 | perl -pe '$_=pack("H*",$_)'
}
# fabriquer CLE KID SUB [FILTRE_REVENDICATIONS [FILTRE_ENTETE]] : écrit le ticket sur la sortie standard.
fabriquer() {
  local cle="$1" kid="$2" sub="$3" fc="${4:-.}" fh="${5:-.}" iat claims entete entree ticket
  iat="$(maintenant)"
  claims="$(jq -nc --arg iss "$ISSUER" --arg aud "$AUD" --arg sub "$sub" --arg jti "$(nouvel_id)" --argjson iat "$iat" \
    '{iss:$iss,aud:$aud,sub:$sub,iat:$iat,exp:($iat+60),jti:$jti}' | jq -c "$fc")"
  entete="$(jq -nc --arg kid "$kid" '{alg:"ES256",kid:$kid,typ:"JWT"}' | jq -c "$fh")"
  entree="$(printf '%s' "$entete" | b64url).$(printf '%s' "$claims" | b64url)"
  ticket="$entree.$(printf '%s' "$entree" | openssl dgst -sha256 -sign "$WORK/$cle.pem" | sig_der_vers_brute | b64url)"
  printf '%s\n' "$ticket" >> "$WORK/tickets.txt"
  printf '%s' "$ticket"
}
# Ticket nominal signé par la clé A pour l'utilisateur donné (id Keycloak).
ticket_a() { fabriquer cle-a "$KID_A" "$1" "${2:-.}" "${3:-.}"; }
# Ticket sans signature valide : en-tête et revendications, signature fournie.
ticket_brut() { # ticket_brut ENTETE_JSON REVENDICATIONS_JSON SIGNATURE_B64URL
  local t; t="$(printf '%s' "$1" | b64url).$(printf '%s' "$2" | b64url).$3"
  printf '%s\n' "$t" >> "$WORK/tickets.txt"; printf '%s' "$t"
}
claims_json() { jq -nc --arg iss "$ISSUER" --arg aud "$AUD" --arg sub "$1" --arg jti "$(nouvel_id)" --argjson iat "$(maintenant)" \
  '{iss:$iss,aud:$aud,sub:$sub,iat:$iat,exp:($iat+60),jti:$jti}'; }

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
# Dernier événement de l'extension dans le journal : « motif » (error=) et ligne entière.
dernier_evenement() { journal | grep -F 'error="fidju_' | tail -n 1; }
motif_de() { printf '%s' "$1" | sed -n 's/.*error="\([^"]*\)".*/\1/p'; }
# Constat : résultat noté sans attendu (information pour la suite du chantier), jamais un écart.
constat() { # constat "libellé" "observé"
  NUM=$((NUM + 1))
  printf '%3d. %-8s %s | observé : %s\n' "$NUM" "constat" "$1" "$2"
  printf '| %d | %s | (information) | %s | constat |\n' "$NUM" "$1" "$2" >> "$RAPPORT"
}
section() { printf '\n== %s ==\n' "$1"; printf '| | **%s** | | | |\n' "$1" >> "$RAPPORT"; }
REFUS="400 invalid_grant fidju_ticket_refused"
NON_PASSAGER="400 invalid_grant fidju_account_not_passenger"
DESACTIVE="400 invalid_grant fidju_account_disabled"
ACTION="400 invalid_grant fidju_account_action_required"

# ---------------------------------------------------------------------------------------------
# Démarrage
# ---------------------------------------------------------------------------------------------
echo "Mode : ${IMAGE:+image $IMAGE}${DIST:+distribution $DIST}"
demarrer
echo "Keycloak prêt sur $BASE"
{
  echo "# Essai de l'extension ticket passager (Keycloak ${IMAGE:-distribution locale})"
  echo
  echo "| N° | Cas | Attendu | Obtenu | Statut |"
  echo "| --- | --- | --- | --- | --- |"
} > "$RAPPORT"

# Contrôle préalable : l'extension est bien chargée.
api_ok GET /master/authentication/authenticator-providers
if ! jq -e --arg id "$PROVIDER" 'map(select(.id == $id)) | length == 1' "$WORK/api.json" >/dev/null; then
  echo "L'authentificateur $PROVIDER n'est pas chargé par Keycloak : extension absente du dossier providers ?" >&2; exit 1
fi

# ---------------------------------------------------------------------------------------------
# Royaume d'essai (calqué sur realm-fidju.json : jeton de renouvellement à usage unique, force brute, pas de
# rôles par défaut, offline_access hors des clients sauf celui de l'app passager)
# ---------------------------------------------------------------------------------------------
api_ok POST "" "$(jq -nc --arg r "$REALM" '{realm:$r,enabled:true,sslRequired:"none",registrationAllowed:false,
  bruteForceProtected:true,permanentLockout:false,failureFactor:5,accessTokenLifespan:300,
  revokeRefreshToken:true,refreshTokenMaxReuse:0,ssoSessionIdleTimeout:2592000,ssoSessionMaxLifespan:7776000,
  offlineSessionIdleTimeout:2592000,offlineSessionMaxLifespanEnabled:true,offlineSessionMaxLifespan:7776000}')"
api_ok GET "/$REALM/users/profile"
api_ok PUT "/$REALM/users/profile" "$(jq -c '.unmanagedAttributePolicy = "ENABLED"' "$WORK/api.json")"
for r in PASSENGER DRIVER OPERATOR ADMIN PAX_PLUS; do api_ok POST "/$REALM/roles" "$(jq -nc --arg n "$r" '{name:$n}')"; done
api_ok POST "/$REALM/roles/PAX_PLUS/composites" "$(api_ok GET "/$REALM/roles/DRIVER"; jq -c '[.]' "$WORK/api.json")"
# Rôle par défaut vide : on retire offline_access et uma_authorization (C20), comme realm-fidju.json.
DEFAUT="default-roles-$REALM"
api_ok GET "/$REALM/roles/$DEFAUT/composites"
api_ok DELETE "/$REALM/roles/$DEFAUT/composites" "$(jq -c '.' "$WORK/api.json")"
api_ok GET "/$REALM/roles/$DEFAUT/composites"
cas "Rôle par défaut du royaume d'essai vide" "0" "$(jq 'length' "$WORK/api.json")"

# Client de ressources avec un rôle de client.
api_ok POST "/$REALM/clients" "$(jq -nc '{clientId:"ressource-essai",publicClient:false,bearerOnly:true}')"
RESSOURCE_ID="$(id_cree)"
api_ok POST "/$REALM/clients/$RESSOURCE_ID/roles" "$(jq -nc '{name:"lecteur"}')"

# Flux dédié : un seul authentificateur, le nôtre.
api_ok POST "/$REALM/authentication/flows" "$(jq -nc --arg a "$FLOW" '{alias:$a,providerId:"basic-flow",topLevel:true,builtIn:false,description:"Essai"}')"
api_ok POST "/$REALM/authentication/flows/$FLOW/executions/execution" "$(jq -nc --arg p "$PROVIDER" '{provider:$p}')"
api_ok GET "/$REALM/authentication/flows/$FLOW/executions"
EXEC_ID="$(jq -r '.[0].id' "$WORK/api.json")"
api_ok PUT "/$REALM/authentication/flows/$FLOW/executions" "$(jq -c '.[0] | .requirement = "REQUIRED"' "$WORK/api.json")"
api_ok GET "/$REALM/authentication/flows"
FLOW_ID="$(jq -r --arg a "$FLOW" '.[] | select(.alias == $a) | .id' "$WORK/api.json")"

config_flux() { # config_flux "clé1##clé2" : (re)pose la configuration de l'authentificateur
  local corps
  corps="$(jq -nc --arg a "config-essai" --arg iss "$ISSUER" --arg aud "$AUD" --arg c "$CLIENT" --arg k "$1" \
    '{alias:$a,config:{issuer:$iss,audience:$aud,client_id:$c,public_keys:$k}}')"
  if [ -z "${CONFIG_ID:-}" ]; then
    api_ok POST "/$REALM/authentication/executions/$EXEC_ID/config" "$corps"
    CONFIG_ID="$(id_cree)"
  else
    api_ok PUT "/$REALM/authentication/config/$CONFIG_ID" "$(printf '%s' "$corps" | jq -c --arg id "$CONFIG_ID" '. + {id:$id}')"
  fi
}
CONFIG_ID=""
SPKI_A="$(spki_b64 cle-a)"; SPKI_B="$(spki_b64 cle-b)"
config_flux "$SPKI_A##$SPKI_B"

SCOPES_BASE='["acr","basic","profile","roles","web-origins"]'
# Client de l'app passager : public, connexion directe liée au flux dédié, offline_access seulement ici.
api_ok POST "/$REALM/clients" "$(jq -nc --arg c "$CLIENT" --arg f "$FLOW_ID" --argjson s "$SCOPES_BASE" \
  '{clientId:$c,publicClient:true,standardFlowEnabled:false,implicitFlowEnabled:false,directAccessGrantsEnabled:true,
    serviceAccountsEnabled:false,fullScopeAllowed:false,defaultClientScopes:$s,optionalClientScopes:["offline_access"],
    authenticationFlowBindingOverrides:{direct_grant:$f}}')"
# Portée limitée : le jeton ne porte que PASSENGER et offline_access, même si le compte reçoit d'autres rôles plus tard.
api_ok GET "/$REALM/clients?clientId=$CLIENT"
CLIENT_UUID="$(jq -r '.[0].id' "$WORK/api.json")"
api_ok GET "/$REALM/roles/PASSENGER"; R1="$(jq -c . "$WORK/api.json")"
api_ok GET "/$REALM/roles/offline_access"; R2="$(jq -c . "$WORK/api.json")"
api_ok POST "/$REALM/clients/$CLIENT_UUID/scope-mappings/realm" "[$R1,$R2]"
# Un autre client public lié PAR ERREUR au même flux : le flux doit refuser tout client autre que celui configuré.
api_ok POST "/$REALM/clients" "$(jq -nc --arg f "$FLOW_ID" --argjson s "$SCOPES_BASE" \
  '{clientId:"autre-client-meme-flux",publicClient:true,standardFlowEnabled:false,directAccessGrantsEnabled:true,
    defaultClientScopes:$s,optionalClientScopes:[],authenticationFlowBindingOverrides:{direct_grant:$f}}')"
# Un client public ordinaire avec le flux de mots de passe de Keycloak (cas témoin, force brute).
api_ok POST "/$REALM/clients" "$(jq -nc --argjson s "$SCOPES_BASE" \
  '{clientId:"client-mdp-ordinaire",publicClient:true,standardFlowEnabled:false,directAccessGrantsEnabled:true,
    defaultClientScopes:$s,optionalClientScopes:[]}')"
# Un client avec compte de service (pour le cas « compte de service »).
api_ok POST "/$REALM/clients" "$(jq -nc '{clientId:"compte-service-essai",publicClient:false,serviceAccountsEnabled:true,
  standardFlowEnabled:false,directAccessGrantsEnabled:false}')"
SVC_CLIENT_ID="$(id_cree)"

creer_groupe() { # creer_groupe NOM [PARENT_ID] -> id
  if [ -n "${2:-}" ]; then api_ok POST "/$REALM/groups/$2/children" "$(jq -nc --arg n "$1" '{name:$n}')"
  else api_ok POST "/$REALM/groups" "$(jq -nc --arg n "$1" '{name:$n}')"; fi
  id_cree
}
donner_role_groupe() { api_ok GET "/$REALM/roles/$2"; api_ok POST "/$REALM/groups/$1/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"; }
donner_role() { # donner_role ID_UTIL NOM_ROLE
  api_ok GET "/$REALM/roles/$2"; api_ok POST "/$REALM/users/$1/role-mappings/realm" "$(jq -c '[.]' "$WORK/api.json")"
}
creer_util() { # creer_util CLE NUMERO ACTIF [MDP_FICHIER] [ACTIONS_JSON] ; le nom d'utilisateur est opaque (ADR 0086), le numéro fictif est un attribut
  local corps nom
  nom="u-$(openssl rand -hex 8)"; NOMS+=("$nom")
  corps="$(jq -nc --arg u "$nom" --arg tel "$2" --argjson en "$3" --arg e "$(nouvel_id)@essai.invalid" --argjson act "${5:-[]}" \
    '{username:$u,enabled:$en,email:$e,emailVerified:true,firstName:"Essai",lastName:"Fictif",requiredActions:$act,attributes:{phoneNumber:[$tel]}}')"
  if [ -n "${4:-}" ]; then
    corps="$(printf '%s' "$corps" | jq -c --arg p "$(cat "$WORK/$4")" '. + {credentials:[{type:"password",value:$p,temporary:false}]}')"
  fi
  api_ok POST "/$REALM/users" "$corps"
  ID_UTIL["$1"]="$(id_cree)"
}
# Comptes : nom d'utilisateur opaque (ADR 0086) et numéro fictif en attribut. Les noms et les numéros sont
# cherchés ensuite dans le journal.
NOMS=()
creer_passager() { # creer_passager CLE NUMERO ACTIF [MDP] [ACTIONS] ; PASSENGER + offline_access
  creer_util "$1" "$2" "$3" "${4:-}" "${5:-[]}"
  donner_role "${ID_UTIL[$1]}" PASSENGER
  donner_role "${ID_UTIL[$1]}" offline_access
}
# Numéros fictifs +221770000001 à +221770000013, un par compte (nom d'utilisateur et chaîne à chercher dans les journaux).
numero() { printf '+22177%07d' "$1"; }
NUMEROS=(); for i in $(seq 1 19); do NUMEROS+=("$(numero "$i")"); done

creer_passager actif "$(numero 1)" true mdp-passager
creer_util sans_offline "$(numero 2)" true; donner_role "${ID_UTIL[sans_offline]}" PASSENGER
creer_passager desactive "$(numero 3)" false
creer_passager action "$(numero 4)" true "" '["UPDATE_PASSWORD"]'
creer_passager chauffeur "$(numero 5)" true;  donner_role "${ID_UTIL[chauffeur]}" DRIVER
creer_passager composite "$(numero 6)" true;  donner_role "${ID_UTIL[composite]}" PAX_PLUS
creer_passager role_client "$(numero 7)" true
api_ok GET "/$REALM/clients/$RESSOURCE_ID/roles/lecteur"
api_ok POST "/$REALM/users/${ID_UTIL[role_client]}/role-mappings/clients/$RESSOURCE_ID" "$(jq -c '[.]' "$WORK/api.json")"
creer_passager par_groupe "$(numero 8)" true
G_PERSONNEL="$(creer_groupe personnel-essai)"; donner_role_groupe "$G_PERSONNEL" DRIVER
api_ok PUT "/$REALM/users/${ID_UTIL[par_groupe]}/groups/$G_PERSONNEL"
creer_passager par_groupe_parent "$(numero 9)" true
G_PARENT="$(creer_groupe direction-essai)"; donner_role_groupe "$G_PARENT" ADMIN
G_ENFANT="$(creer_groupe equipe-essai "$G_PARENT")"
api_ok PUT "/$REALM/users/${ID_UTIL[par_groupe_parent]}/groups/$G_ENFANT"
creer_util role_seulement_groupe "$(numero 10)" true
G_PAX="$(creer_groupe passagers-essai)"; donner_role_groupe "$G_PAX" PASSENGER
api_ok PUT "/$REALM/users/${ID_UTIL[role_seulement_groupe]}/groups/$G_PAX"
creer_util personnel "$(numero 11)" true; donner_role "${ID_UTIL[personnel]}" ADMIN
creer_util personnel_desactive "$(numero 12)" false; donner_role "${ID_UTIL[personnel_desactive]}" ADMIN
creer_passager passager_admin_desactive "$(numero 13)" false; donner_role "${ID_UTIL[passager_admin_desactive]}" ADMIN
creer_passager revoc_desactivation "$(numero 16)" true
creer_passager revoc_deconnexion "$(numero 17)" true
creer_passager revoc_suppression "$(numero 18)" true
creer_passager promu "$(numero 19)" true
creer_util temoin "$(numero 14)" true mdp-temoin
NOM_TEMOIN="${NOMS[-1]}"
creer_util force_brute "$(numero 15)" true mdp-force-brute
NOM_FORCE_BRUTE="${NOMS[-1]}"
api_ok GET "/$REALM/clients/$SVC_CLIENT_ID/service-account-user"
ID_UTIL[service]="$(jq -r .id "$WORK/api.json")"; donner_role "${ID_UTIL[service]}" PASSENGER

TOUS_MDP_PASSAGER="$(cat "$WORK/mdp-passager")"
OFFLINE="offline_access"

# ---------------------------------------------------------------------------------------------
section "Critère 1 : ticket valide, compte passager actif"
t="$(ticket_a "${ID_UTIL[actif]}")"; presenter "$t"
cas "Ticket valide, passager actif : jeton d'accès et jeton de renouvellement" "200 jetons" "$(resume)"
AT="$(printf '%s' "$CORPS" | jq -r .access_token)"; RT1="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
cas "Jeton d'accès : sub = compte du ticket, client = fidju-passenger-app, rôle PASSENGER" "${ID_UTIL[actif]} $CLIENT true" \
  "$(champ_jwt "$AT" '[.sub, .azp, (.realm_access.roles | index("PASSENGER") != null)] | join(" ")')"
cas "Jeton de renouvellement de session ordinaire (pas hors ligne)" "Refresh" "$(champ_jwt "$RT1" '.typ')"

section "Jeton de renouvellement : usage unique"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$RT1"
cas "Renouvellement une première fois" "200 jetons" "$(resume)"
RT2="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$RT1"
cas "Renouvellement avec l'ancien jeton : refusé" "400 invalid_grant" "$(resume_court)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$RT2"
cas "Le jeton suivant (reçu au renouvellement) est refusé après le rejeu de l'ancien (session révoquée)" "400 invalid_grant" "$(resume_court)"

section "Session hors ligne (scope offline_access)"
t="$(ticket_a "${ID_UTIL[actif]}")"; presenter "$t" "$OFFLINE"
cas "Passager actif avec le rôle offline_access : jetons obtenus" "200 jetons" "$(resume)"
ORT1="$(printf '%s' "$CORPS" | jq -r .refresh_token)"
cas "Jeton de renouvellement hors ligne" "Offline" "$(champ_jwt "$ORT1" '.typ')"
api_ok GET "/$REALM/users/${ID_UTIL[actif]}/offline-sessions/$(api_ok GET "/$REALM/clients?clientId=$CLIENT"; jq -r '.[0].id' "$WORK/api.json")"
cas "Session hors ligne présente côté Keycloak pour ce client" "1" "$(jq 'length' "$WORK/api.json")"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT1"
cas "Renouvellement hors ligne une première fois" "200 jetons" "$(resume)"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT1"
cas "Renouvellement hors ligne avec l'ancien jeton : refusé" "400 invalid_grant" "$(resume_court)"
t="$(ticket_a "${ID_UTIL[sans_offline]}")"; presenter "$t" "$OFFLINE"
cas "Passager sans le rôle offline_access, scope offline_access : pas de session hors ligne" "400 not_allowed" "$(resume_court)"
t="$(ticket_a "${ID_UTIL[personnel]}")"; presenter "$t" "$OFFLINE"
cas "Compte du personnel, scope offline_access : refusé comme non passager" "$NON_PASSAGER" "$(resume)"
jeton -d grant_type=password -d client_id=client-mdp-ordinaire --data-urlencode "username=${NOMS[0]}" \
  --data-urlencode "password=$TOUS_MDP_PASSAGER" -d "scope=$OFFLINE"
cas "Autre client, mot de passe valide du passager, scope offline_access : refusé (scope absent du client)" "400 invalid_scope" "$(resume_court)"
jeton -d grant_type=password -d client_id=client-mdp-ordinaire --data-urlencode "username=$NOM_TEMOIN" \
  --data-urlencode "password=$(cat "$WORK/mdp-temoin")" -d "scope=$OFFLINE"
cas "Autre client, autre compte (sans rôle hors ligne), scope offline_access : refusé" "400 invalid_scope" "$(resume_court)"

section "Critère 6 : mot de passe valide sans ticket"
jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "username=${NOMS[0]}" --data-urlencode "password=$TOUS_MDP_PASSAGER"
cas "Mot de passe VALIDE sur fidju-passenger-app, sans ticket : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d client_id=client-mdp-ordinaire --data-urlencode "username=${NOMS[0]}" --data-urlencode "password=$TOUS_MDP_PASSAGER"
cas "Cas témoin : même identifiant et même mot de passe sur un client ordinaire : accepté (le mot de passe est bien valide)" "200 jetons" "$(resume)"
t="$(ticket_a "${ID_UTIL[actif]}")"
jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "username=${NOMS[0]}" --data-urlencode "password=mauvais" -d totp=123456 --data-urlencode "fidju_ticket=$t"
cas "Ticket valide accompagné d'identifiant, de mauvais mot de passe et de code : seul le ticket compte" "200 jetons" "$(resume)"
jeton -d grant_type=password -d "client_id=$CLIENT"
cas "Aucun paramètre" "$REFUS" "$(resume)"
presenter ""
cas "Ticket vide" "$REFUS" "$(resume)"
t="$(ticket_a "${ID_UTIL[actif]}")"
jeton -d grant_type=password -d "client_id=$CLIENT" --data-urlencode "fidju_ticket=$t" --data-urlencode "fidju_ticket=$t"
cas "Deux valeurs du paramètre ticket : refusé (ambigu), déjà par Keycloak" "400 invalid_request" "$(resume_court)"
t="$(fabriquer cle-a "$KID_A" "${ID_UTIL[actif]}")"
jeton -d grant_type=password -d "client_id=autre-client-meme-flux" --data-urlencode "fidju_ticket=$t"
cas "Ticket valide présenté par un autre client que celui configuré : refusé" "$REFUS" "$(resume)"
presenter "$t"
cas "Le même ticket, refusé pour le mauvais client, n'a pas été consommé : accepté par le bon client" "200 jetons" "$(resume)"

section "Critère 2 : rôles effectifs"
check_refus() { local lib="$1" attendu="$2" cle="$3"; presenter "$(ticket_a "${ID_UTIL[$cle]}")"; cas "$lib" "$attendu" "$(resume)"; }
check_refus "Passager + rôle DRIVER direct, actif" "$NON_PASSAGER" chauffeur
EV="$(dernier_evenement)"
cas "Événement de refus de compte : motif, identifiant opaque présent, nom et champ username absents" "fidju_account_not_passenger oui non" \
  "$(motif_de "$EV") $([[ "$EV" == *"userId=\"${ID_UTIL[chauffeur]}\""* ]] && echo oui || echo non) $([[ "$EV" == *"username="* || "$EV" == *"${NOMS[4]}"* ]] && echo oui || echo non)"
check_refus "Passager + rôle DRIVER porté par un groupe" "$NON_PASSAGER" par_groupe
check_refus "Passager + rôle ADMIN porté par le groupe parent d'un groupe" "$NON_PASSAGER" par_groupe_parent
check_refus "Passager + rôle composite qui contient DRIVER" "$NON_PASSAGER" composite
check_refus "Passager + rôle de client (ressource-essai/lecteur)" "$NON_PASSAGER" role_client
check_refus "Compte du personnel (ADMIN) actif" "$NON_PASSAGER" personnel
check_refus "Compte du personnel (ADMIN) désactivé : même motif que actif" "$NON_PASSAGER" personnel_desactive
check_refus "Passager + ADMIN, désactivé : le contrôle des rôles passe avant le compte désactivé" "$NON_PASSAGER" passager_admin_desactive
check_refus "Compte de service portant PASSENGER" "$NON_PASSAGER" service
check_refus "Rôle PASSENGER porté par un groupe seulement (rôles effectifs)" "200 jetons" role_seulement_groupe
# Rôle par défaut du royaume qui contiendrait autre chose : refusé du fait des rôles développés.
api_ok GET "/$REALM/roles/DRIVER"; DRIVER_REP="$(jq -c '[.]' "$WORK/api.json")"
api_ok POST "/$REALM/roles/$DEFAUT/composites" "$DRIVER_REP"
check_refus "Rôle par défaut contenant DRIVER : refusé" "$NON_PASSAGER" actif
api_ok DELETE "/$REALM/roles/$DEFAUT/composites" "$DRIVER_REP"
api_ok GET "/$REALM/clients/$RESSOURCE_ID/roles/lecteur"; LECTEUR_REP="$(jq -c '[.]' "$WORK/api.json")"
api_ok POST "/$REALM/roles/$DEFAUT/composites" "$LECTEUR_REP"
check_refus "Rôle par défaut contenant un rôle de client : refusé" "$NON_PASSAGER" actif
api_ok DELETE "/$REALM/roles/$DEFAUT/composites" "$LECTEUR_REP"
check_refus "Rôle par défaut de nouveau vide : accepté" "200 jetons" actif

section "Critère 3 : compte désactivé et actions requises"
check_refus "Passager désactivé : motif distinct" "$DESACTIVE" desactive
check_refus "Passager avec une action requise (UPDATE_PASSWORD) : refusé, non contourné" "$ACTION" action
presenter "$(fabriquer cle-autre "$KID_AUTRE" "${ID_UTIL[desactive]}")"
cas "Compte désactivé mais ticket non authentique : motif du ticket, rien sur le compte" "$REFUS" "$(resume)"
presenter "$(ticket_a "$(nouvel_id)")"
cas "Ticket valide pour un compte inconnu" "$REFUS" "$(resume)"
presenter "$(ticket_a "../${ID_UTIL[actif]}")"
cas "Identifiant de compte mal formé" "$REFUS" "$(resume)"

section "Critère 4 : usage unique"
t="$(ticket_a "${ID_UTIL[actif]}")"
presenter "$t"; cas "Premier passage" "200 jetons" "$(resume)"
presenter "$t"; cas "Rejeu du même ticket" "$REFUS" "$(resume)"
cas "Rejeu du même ticket : motif de l'événement" "fidju_ticket_replayed" "$(motif_de "$(dernier_evenement)")"
t="$(ticket_a "${ID_UTIL[actif]}")"
PIDS=()
for i in 1 2 3 4 5 6 7 8; do
  ( curl -sS -m 30 -o "$WORK/course-$i.json" -w '%{http_code}' "$TOKEN_URL" -d grant_type=password -d "client_id=$CLIENT" \
      --data-urlencode "fidju_ticket=$t" > "$WORK/course-$i.code" ) &
  PIDS+=("$!")
done
wait "${PIDS[@]}"   # pas de « wait » nu : il attendrait aussi Keycloak
OK_COURSE=0; REFUS_COURSE=0
for i in 1 2 3 4 5 6 7 8; do
  if [ "$(cat "$WORK/course-$i.code")" = 200 ]; then OK_COURSE=$((OK_COURSE + 1)); jq -r '.access_token, .refresh_token' "$WORK/course-$i.json" >> "$WORK/jetons.txt"
  elif [ "$(jq -r .error_description "$WORK/course-$i.json")" = fidju_ticket_refused ]; then REFUS_COURSE=$((REFUS_COURSE + 1)); fi
done
cas "Huit présentations simultanées du même ticket : une réussite, sept refus" "1 7" "$OK_COURSE $REFUS_COURSE"

section "Critère 5 : ticket expiré, trop long, autre clé, autre algorithme, autre usage"
check_ticket() { # check_ticket LIBELLÉ ATTENDU TICKET
  presenter "$3"; cas "$1" "$2" "$(resume)"
}
U="${ID_UTIL[actif]}"
check_ticket "Ticket expiré (exp il y a 120 s)" "$REFUS" "$(ticket_a "$U" '.iat -= 180 | .exp = .iat + 60')"
check_ticket "Ticket valable 61 s : refusé" "$REFUS" "$(ticket_a "$U" '.exp = .iat + 61')"
check_ticket "Ticket valable 60 s : accepté (borne)" "200 jetons" "$(ticket_a "$U" '.exp = .iat + 60')"
check_ticket "exp = iat : refusé" "$REFUS" "$(ticket_a "$U" '.exp = .iat')"
check_ticket "exp = 0 : refusé" "$REFUS" "$(ticket_a "$U" '.exp = 0')"
check_ticket "exp = 9223372036854775807 : refusé" "$REFUS" "$(ticket_a "$U" '.exp = 9223372036854775807')"
check_ticket "exp décimal : refusé" "$REFUS" "$(ticket_a "$U" '.exp = (.iat + 30.5)')"
check_ticket "iat dans le futur de 30 s : refusé" "$REFUS" "$(ticket_a "$U" '.iat += 30 | .exp += 30')"
check_ticket "iat dans le futur de 2 s (tolérance 5 s) : accepté" "200 jetons" "$(ticket_a "$U" '.iat += 2 | .exp += 2')"
check_ticket "Revendication jti absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.jti)')"
check_ticket "Revendication iss absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.iss)')"
check_ticket "Revendication aud absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.aud)')"
check_ticket "Revendication sub absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.sub)')"
check_ticket "Revendication iat absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.iat)')"
check_ticket "Revendication exp absente : refusé" "$REFUS" "$(ticket_a "$U" 'del(.exp)')"
check_ticket "Émetteur différent : refusé" "$REFUS" "$(ticket_a "$U" '.iss = "https://autre.invalid"')"
check_ticket "Audience destinée à un autre usage : refusé" "$REFUS" "$(ticket_a "$U" '.aud = "fidju-backend"')"
check_ticket "Audience à deux valeurs : refusé" "$REFUS" "$(ticket_a "$U" ".aud = [\"$AUD\",\"fidju-backend\"]")"
check_ticket "Audience en liste d'une valeur : refusé (une chaîne seulement)" "$REFUS" "$(ticket_a "$U" ".aud = [\"$AUD\"]")"
check_ticket "Ticket trop long (revendication de remplissage) : refusé" "$REFUS" "$(ticket_a "$U" ".pad = \"$(head -c 3000 /dev/zero | tr '\0' x)\"")"
check_ticket "Ticket signé par une autre clé ES256 (kid de la clé A) : refusé" "$REFUS" "$(fabriquer cle-autre "$KID_A" "$U")"
check_ticket "Ticket signé par une autre clé ES256 (kid inconnu) : refusé" "$REFUS" "$(fabriquer cle-autre "$KID_AUTRE" "$U")"
check_ticket "kid libre (pas l'empreinte) : refusé" "$REFUS" "$(fabriquer cle-a "cle-1" "$U")"
check_ticket "kid absent : refusé" "$REFUS" "$(ticket_a "$U" . 'del(.kid)')"
check_ticket "alg = none sans signature : refusé" "$REFUS" "$(ticket_brut "$(jq -nc --arg k "$KID_A" '{alg:"none",kid:$k}')" "$(claims_json "$U")" "")"
check_ticket "alg = none avec une signature quelconque : refusé" "$REFUS" "$(ticket_brut "$(jq -nc --arg k "$KID_A" '{alg:"none",kid:$k}')" "$(claims_json "$U")" "AAAA")"
# HS256 : le secret est la clé publique elle-même (attaque de confusion), en PEM puis en DER.
hs256() { # hs256 FORMAT(pem|der)
  local entete claims entree cle_hex
  entete="$(jq -nc --arg k "$KID_A" '{alg:"HS256",kid:$k}')"; claims="$(claims_json "$U")"
  entree="$(printf '%s' "$entete" | b64url).$(printf '%s' "$claims" | b64url)"
  if [ "$1" = pem ]; then cle_hex="$(od -An -tx1 -v "$WORK/cle-a.pub.pem" | tr -d ' \n')"
  else cle_hex="$(openssl pkey -pubin -in "$WORK/cle-a.pub.pem" -outform DER | od -An -tx1 -v | tr -d ' \n')"; fi
  printf '%s.%s' "$entree" "$(printf '%s' "$entree" | openssl dgst -sha256 -mac HMAC -macopt "hexkey:$cle_hex" -binary | b64url)" | tee -a "$WORK/tickets.txt"
  echo >> "$WORK/tickets.txt"
}
check_ticket "alg = HS256 avec la clé publique (PEM) comme secret : refusé" "$REFUS" "$(hs256 pem)"
check_ticket "alg = HS256 avec la clé publique (DER) comme secret : refusé" "$REFUS" "$(hs256 der)"
rs256() {
  local entete claims entree
  entete="$(jq -nc --arg k "$KID_A" '{alg:"RS256",kid:$k}')"; claims="$(claims_json "$U")"
  entree="$(printf '%s' "$entete" | b64url).$(printf '%s' "$claims" | b64url)"
  printf '%s.%s' "$entree" "$(printf '%s' "$entree" | openssl dgst -sha256 -sign "$WORK/cle-rsa.pem" | b64url)" | tee -a "$WORK/tickets.txt"
  echo >> "$WORK/tickets.txt"
}
check_ticket "alg = RS256 signé par une clé RSA : refusé" "$REFUS" "$(rs256)"
check_ticket "alg = ES384 déclaré (signature ES256) : refusé" "$REFUS" "$(ticket_a "$U" . '.alg = "ES384"')"
check_ticket "Ticket mal formé (deux segments) : refusé" "$REFUS" "abc.def"
SIG_T="$(ticket_a "$U")"
SIG_NEW="$(printf '%s' "${SIG_T##*.}" | { read -r x; b64url_decode "$x"; } | perl -0pe 'substr($_,10,1)^="\x01"' | b64url)"
SIG_MOD="${SIG_T%.*}.$SIG_NEW"; printf '%s\n' "$SIG_MOD" >> "$WORK/tickets.txt"
cas "Signature modifiée d'un octet : même longueur (64 octets)" "64 64" "$(b64url_decode "${SIG_T##*.}" | wc -c) $(b64url_decode "$SIG_NEW" | wc -c)"
check_ticket "Signature modifiée d'un octet : refusé" "$REFUS" "$SIG_MOD"
cas "Signature modifiée : motif de l'événement" "fidju_ticket_bad_signature" "$(motif_de "$(dernier_evenement)")"

section "Clés : rotation, retrait, aucune clé"
check_ticket "Deux clés configurées : ticket de la clé A" "200 jetons" "$(fabriquer cle-a "$KID_A" "$U")"
check_ticket "Deux clés configurées : ticket de la clé B" "200 jetons" "$(fabriquer cle-b "$KID_B" "$U")"
config_flux "$SPKI_A"
check_ticket "Clé B retirée : ticket de la clé B refusé" "$REFUS" "$(fabriquer cle-b "$KID_B" "$U")"
check_ticket "Clé B retirée : ticket de la clé A toujours accepté" "200 jetons" "$(fabriquer cle-a "$KID_A" "$U")"
config_flux ""
check_ticket "Aucune clé configurée : ticket de la clé A refusé" "$REFUS" "$(fabriquer cle-a "$KID_A" "$U")"
check_ticket "Aucune clé configurée : ticket de la clé B refusé" "$REFUS" "$(fabriquer cle-b "$KID_B" "$U")"
config_flux "$SPKI_A##pas-une-cle"
check_ticket "Une entrée invalide parmi les clés : tout est refusé (fermé)" "$REFUS" "$(fabriquer cle-a "$KID_A" "$U")"
config_flux "$(openssl pkey -in "$WORK/cle-rsa.pem" -pubout -outform DER | openssl base64 -A)"
check_ticket "Clé RSA configurée au lieu d'une clé EC : tout est refusé" "$REFUS" "$(fabriquer cle-a "$KID_A" "$U")"
config_flux "$SPKI_A##$SPKI_B"
check_ticket "Clés rétablies : accepté" "200 jetons" "$(fabriquer cle-a "$KID_A" "$U")"

section "Force brute des autres clients, intacte"
for i in 1 2 3 4 5 6; do
  jeton -d grant_type=password -d client_id=client-mdp-ordinaire --data-urlencode "username=$NOM_FORCE_BRUTE" --data-urlencode "password=mauvais-$i"
done
jeton -d grant_type=password -d client_id=client-mdp-ordinaire --data-urlencode "username=$NOM_FORCE_BRUTE" --data-urlencode "password=$(cat "$WORK/mdp-force-brute")"
cas "Client ordinaire : après 6 mots de passe faux, le bon mot de passe est refusé" "400 invalid_grant" "$(resume_court)"
api_ok GET "/$REALM/attack-detection/brute-force/users/${ID_UTIL[force_brute]}"
cas "Client ordinaire : Keycloak a bien verrouillé le compte (détection d'attaque)" "true" "$(jq -r '.disabled' "$WORK/api.json")"

# ---------------------------------------------------------------------------------------------
section "Session hors ligne : désactivation, déconnexion, suppression du compte (à confirmer en L1-ACC-03)"
obtenir_hors_ligne() { # obtenir_hors_ligne CLE -> jeton de renouvellement hors ligne dans ORT
  presenter "$(ticket_a "${ID_UTIL[$1]}")" "$OFFLINE"
  ORT="$(printf '%s' "$CORPS" | jq -r '.refresh_token // empty')"
  [ -n "$ORT" ] || { echo "Pas de jeton hors ligne pour $1 : $(resume)" >&2; exit 1; }
}
obtenir_hors_ligne revoc_desactivation
api_ok PUT "/$REALM/users/${ID_UTIL[revoc_desactivation]}" "$(jq -nc '{enabled:false}')"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT"
cas "Compte désactivé : le jeton de renouvellement hors ligne n'est plus accepté" "400 invalid_grant" "$(resume_court)"
obtenir_hors_ligne revoc_deconnexion
LOGOUT_CODE="$(curl -sS -m 30 -o /dev/null -w '%{http_code}' "$BASE/realms/$REALM/protocol/openid-connect/logout" \
  -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT")"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT"
constat "Déconnexion par le point de fin de session (HTTP $LOGOUT_CODE), puis renouvellement hors ligne" "$(resume_court)"
obtenir_hors_ligne revoc_suppression
api_ok DELETE "/$REALM/users/${ID_UTIL[revoc_suppression]}"
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT"
cas "Compte supprimé : le jeton de renouvellement hors ligne n'est plus accepté" "400 invalid_grant" "$(resume_court)"

section "Rôle acquis après la connexion (portée limitée du client)"
obtenir_hors_ligne promu
api_ok GET "/$REALM/roles/ADMIN"; donner_role "${ID_UTIL[promu]}" ADMIN
jeton -d grant_type=refresh_token -d "client_id=$CLIENT" --data-urlencode "refresh_token=$ORT"
cas "Passager promu ADMIN après sa connexion, renouvellement hors ligne : renouvelé" "200 jetons" "$(resume)"
cas "Le jeton d'accès renouvelé porte PASSENGER et pas ADMIN" "oui non" \
  "$(champ_jwt "$(printf '%s' "$CORPS" | jq -r .access_token)" '[(.realm_access.roles | index("PASSENGER") != null), (.realm_access.roles | index("ADMIN") != null)] | map(if . then "oui" else "non" end) | join(" ")')"

# ---------------------------------------------------------------------------------------------
section "Rejeu après redémarrage de Keycloak"
UA="${ID_UTIL[actif]}"; UB="${ID_UTIL[role_seulement_groupe]}"
T_UTILISE="$(ticket_a "$UA")"
T_JAMAIS="$(ticket_a "$UB")"
EXP_UTILISE="$(champ_jwt "$T_UTILISE" .exp)"
presenter "$T_UTILISE"
cas "Avant le redémarrage : ticket présenté une première fois" "200 jetons" "$(resume)"
redemarrer
PRESENTE_A="$(maintenant)"
presenter "$T_UTILISE"
cas "Après le redémarrage : ticket déjà utilisé refusé" "$REFUS" "$(resume)"
cas "Après le redémarrage : motif de l'événement" "fidju_ticket_issued_before_start" "$(motif_de "$(dernier_evenement)")"
cas "Le rejeu a eu lieu pendant la validité du ticket, tolérance comprise (sinon l'essai ne prouve rien)" "oui" \
  "$([ "$PRESENTE_A" -le $(( EXP_UTILISE + 5 )) ] && echo oui || echo "non (rejeu à $PRESENTE_A, exp $EXP_UTILISE)")"
presenter "$T_JAMAIS"
cas "Après le redémarrage : ticket émis avant le démarrage et jamais utilisé, refusé aussi (choix documenté)" "$REFUS" "$(resume)"
# Un ticket émis après le redémarrage fonctionne (le service n'est pas bloqué) : on laisse passer la tolérance de 5 s.
RESULTAT="-"
for _ in $(seq 1 12); do
  presenter "$(ticket_a "$UA")"; RESULTAT="$(resume)"
  [ "$RESULTAT" = "200 jetons" ] && break
  sleep 2
done
cas "Après le redémarrage : un ticket neuf est accepté" "200 jetons" "$RESULTAT"
presenter "$(ticket_a "$UA")"
cas "Après le redémarrage : usage unique toujours appliqué à un ticket neuf (second passage)" "200 jetons" "$(resume)"
T_NEUF="$(ticket_a "$UA")"; presenter "$T_NEUF"; presenter "$T_NEUF"
cas "Après le redémarrage : rejeu d'un ticket neuf refusé" "$REFUS" "$(resume)"

# ---------------------------------------------------------------------------------------------
section "Journaux : ni ticket, ni jeton, ni numéro, ni nom d'utilisateur"
journal > "$WORK/journal.txt"
if [ -n "$JOURNAL_SORTIE" ]; then cp "$WORK/journal.txt" "$JOURNAL_SORTIE"; fi
grep -F 'error="fidju_' "$WORK/journal.txt" > "$WORK/journal-extension.txt" || true
cas "Journal non vide (le contrôle a de quoi chercher)" "oui" "$([ "$(wc -l < "$WORK/journal.txt")" -gt 50 ] && echo oui || echo non)"
cas "Les événements de l'extension (error=\"fidju_...\") sont dans le journal" "oui" "$([ -s "$WORK/journal-extension.txt" ] && echo oui || echo non)"
# Cas témoin du contrôle : un échec de mot de passe sur un client ordinaire écrit le nom d'utilisateur dans
# le journal ; la recherche doit donc pouvoir le trouver (sinon elle ne prouverait rien).
cas "Cas témoin : le nom d'un compte en échec sur un client ordinaire apparaît bien dans le journal" "oui" \
  "$(grep -qF -- "$NOM_FORCE_BRUTE" "$WORK/journal.txt" && echo oui || echo non)"
trouves=0
while IFS= read -r motif; do
  [ -z "$motif" ] && continue
  if grep -qF -- "$motif" "$WORK/journal.txt"; then trouves=$((trouves + 1)); fi
done < <(
  # Tickets (entiers, puis charge utile et signature) et jetons (entiers, puis signature).
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t#*.}"; echo "${t##*.}"; done < "$WORK/tickets.txt"
  while IFS= read -r t; do [ -z "$t" ] && continue; echo "$t"; echo "${t##*.}"; done < "$WORK/jetons.txt"
)
cas "Aucun ticket ni jeton (entier, charge utile ou signature) dans le journal" "0" "$trouves"
trouves=0
for n in "${NUMEROS[@]}"; do if grep -qF -- "$n" "$WORK/journal.txt"; then trouves=$((trouves + 1)); fi; done
cas "Aucun numéro fictif dans tout le journal" "0" "$trouves"
# Noms d'utilisateur : Keycloak les écrit lui-même dans certains de ses événements d'erreur (constaté : scope
# offline_access refusé après l'authentification), d'où le nom opaque de l'ADR 0086. On vérifie donc les
# événements de l'extension, qui n'en portent jamais.
trouves=0
for n in "${NOMS[@]}"; do if grep -qF -- "$n" "$WORK/journal-extension.txt"; then trouves=$((trouves + 1)); fi; done
if grep -q 'username=' "$WORK/journal-extension.txt"; then trouves=$((trouves + 1)); fi
cas "Aucun nom d'utilisateur ni champ username dans les événements de l'extension" "0" "$trouves"
vus=0
for m in fidju_ticket_bad_signature fidju_ticket_replayed fidju_ticket_expired fidju_account_disabled fidju_account_not_passenger; do grep -qF "$m" "$WORK/journal-extension.txt" && vus=$((vus + 1)); done
cas "Les motifs de refus sont dans le journal (bad_signature, replayed, expired, account_disabled, account_not_passenger)" "5" "$vus"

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
