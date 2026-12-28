#!/usr/bin/env bash
# Essai de l'octroi par assertion JWT (RFC 7523, fonction JWT_AUTHORIZATION_GRANT) de Keycloak 26.7.5
# pour la connexion du passager après le code SMS (issue #590, ADR 0077 décision 2).
#
# Le script :
#   1. démarre un Keycloak éphémère (image Keycloak de base du compose de développement (Dockerfile de l'extension), `start-dev`, base H2 jetable) ;
#   2. y crée, par l'API d'administration, un royaume d'ESSAI (jamais un royaume fidju), les rôles, des
#      comptes de test, le fournisseur d'identité « jwt-authorization-grant » (clé publique de TEST générée
#      à la volée par openssl) et les clients de test ;
#   3. joue chaque cas (ticket signé échangé contre des jetons, puis modes de connexion voisins) et compare
#      le résultat obtenu au résultat attendu d'après les sources de Keycloak 26.7.5 ;
#   4. écrit le tableau des résultats (sortie standard, résumé du job GitHub, fichier demandé), puis détruit
#      le conteneur et toutes les clés.
#
# Aucun secret réel : tout (mot de passe d'administration, secrets de clients, clés de signature) est tiré
# au hasard à chaque exécution, gardé dans un dossier temporaire en 0700 et détruit à la fin.
#
# Usage : infra/keycloak/essais/octroi-jwt/essayer-octroi-jwt.sh [--sortie fichier.md] [--garder]
#   --sortie F   écrit aussi le tableau des résultats (Markdown) dans F ;
#   --garder     ne supprime pas le conteneur à la fin (déboguer à la main ; à supprimer ensuite).
# Variables : FIDJU_ESSAI_PORT (port local, 18080 par défaut), FIDJU_ESSAI_IMAGE (image Keycloak ; par
#   défaut celle du Dockerfile de l'extension, base du compose de développement).
# Sortie : 0 si chaque résultat est conforme à l'attendu, 1 sinon (le tableau dit lesquels).
# Dépendances : docker, curl, jq, openssl, base64.

set -euo pipefail

SORTIE=""
GARDER=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --sortie) SORTIE="${2:?--sortie demande un fichier}"; shift 2 ;;
    --garder) GARDER=1; shift ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# Depuis L1-ACC-01 (partie 2a), le service keycloak du compose est construit : l'image Keycloak de base est celle du
# Dockerfile de l'extension (même version que le compose de développement).
COMPOSE="$DIR/../../extension-ticket/Dockerfile"
IMAGE="${FIDJU_ESSAI_IMAGE:-$(sed -n 's/^FROM \(quay\.io\/keycloak\/keycloak:[0-9.]*\)@.*/\1/p' "$COMPOSE" | head -n 1)}"
if ! [[ "$IMAGE" =~ ^[a-z0-9./_-]+:[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Image Keycloak sans version exacte : « $IMAGE » (latest et étiquettes flottantes refusés)." >&2
  exit 2
fi
PORT="${FIDJU_ESSAI_PORT:-18080}"
BASE="http://127.0.0.1:${PORT}"

# Royaume d'essai : nom fixe, sans rapport avec les royaumes fidju. Le Keycloak est neuf à chaque exécution.
REALM="essai-octroi-jwt"
case "$REALM" in fidju*) echo "Le royaume d'essai ne doit jamais porter un nom fidju*." >&2; exit 2 ;; esac
ALIAS="coeur-essai"                      # alias du fournisseur d'identité de l'essai
ISSUER="https://coeur.essai.invalid"     # émetteur des tickets (jamais résolu : clé publique saisie, pas de JWKS)
KID="essai-1"
AUD_FLUX="fidju-flux-passager-essai"     # audience propre au flux, posée sur le client présentateur
DUREE_MAX_TICKET=60                      # VALEUR D'ESSAI (« environ 60 s » de l'ADR 0077), pas une décision
GRANT_JWT="urn:ietf:params:oauth:grant-type:jwt-bearer"
TOKEN_URL="$BASE/realms/$REALM/protocol/openid-connect/token"

WORK="$(mktemp -d)"
chmod 0700 "$WORK"
CONTENEUR="fidju-essai-octroi-jwt-$$"
DEMARRE=0
RAPPORT="$WORK/rapport.md"
NUM=0
ECARTS=0
MOTIFS_DIFF=0
NON_NATIFS=()
NON_VERIFIES=0
declare -A ID_UTIL SOUS

nettoyer() {
  local statut=$?
  if [ "$statut" -ne 0 ] && [ "$DEMARRE" = 1 ]; then
    echo "--- Journal de Keycloak (60 dernières lignes) ---" >&2
    docker logs --tail 60 "$CONTENEUR" >&2 2>&1 || true
  fi
  if [ "$DEMARRE" = 1 ] && [ "$GARDER" = 0 ]; then
    docker rm -f "$CONTENEUR" >/dev/null 2>&1 || true
  fi
  rm -rf "$WORK"
  exit "$statut"
}
trap nettoyer EXIT

for outil in docker curl jq openssl base64; do
  command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }
done

masquer() { if [ "${GITHUB_ACTIONS:-}" = true ]; then echo "::add-mask::$1"; fi; }
aleatoire() { openssl rand -hex 24; }
nouvel_id() { cat /proc/sys/kernel/random/uuid; }

# ---------------------------------------------------------------------------------------------
# Secrets jetables
# ---------------------------------------------------------------------------------------------
ADMIN_USER="essai-admin"
aleatoire | tr -d '\n' > "$WORK/admin-mdp"
masquer "$(cat "$WORK/admin-mdp")"
for c in presentateur autre autre-actif backend mdp-test; do
  aleatoire | tr -d '\n' > "$WORK/secret-$c"
  masquer "$(cat "$WORK/secret-$c")"
done
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$WORK/cle-essai.pem" 2>/dev/null
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$WORK/cle-autre.pem" 2>/dev/null
chmod 0600 "$WORK"/*.pem
CLE_PUBLIQUE="$(openssl pkey -in "$WORK/cle-essai.pem" -pubout -outform DER | openssl base64 -A)"

# La recette épingle la même version (par empreinte) : un écart de version avec le compose de développement
# fait échouer l'essai, pour qu'il ne soit jamais joué sur une autre version que celle en service.
VERSION_RECETTE="$(sed -n 's/^[[:space:]]*image:[[:space:]]*quay\.io\/keycloak\/keycloak:\([0-9.]*\).*/\1/p' "$DIR/../../../recette/compose.yaml" | head -n 1)"
if [ -n "$VERSION_RECETTE" ] && [ "$VERSION_RECETTE" != "${IMAGE##*:}" ]; then
  echo "Version de Keycloak différente : développement ${IMAGE##*:}, recette $VERSION_RECETTE. Essai à refaire sur les deux." >&2
  exit 2
fi

# ---------------------------------------------------------------------------------------------
# Démarrage de Keycloak
# ---------------------------------------------------------------------------------------------
echo "Image : $IMAGE"
KC_BOOTSTRAP_ADMIN_PASSWORD="$(cat "$WORK/admin-mdp")"
export KC_BOOTSTRAP_ADMIN_PASSWORD
docker run -d --name "$CONTENEUR" -p "127.0.0.1:${PORT}:8080" \
  -e KC_BOOTSTRAP_ADMIN_USERNAME="$ADMIN_USER" -e KC_BOOTSTRAP_ADMIN_PASSWORD \
  "$IMAGE" start-dev >/dev/null
DEMARRE=1
unset KC_BOOTSTRAP_ADMIN_PASSWORD

echo "Attente de Keycloak sur $BASE ..."
pret=0
for _ in $(seq 1 90); do
  if curl -fsS -m 5 -o /dev/null "$BASE/realms/master" 2>/dev/null; then pret=1; break; fi
  sleep 2
done
[ "$pret" = 1 ] || { echo "Keycloak ne répond pas après 180 s." >&2; exit 1; }

# ---------------------------------------------------------------------------------------------
# API d'administration
# ---------------------------------------------------------------------------------------------
ADMIN_TOKEN_AT=""
rafraichir_jeton_admin() {
  if [ -n "$ADMIN_TOKEN_AT" ] && [ $((SECONDS - ADMIN_TOKEN_AT)) -lt 30 ]; then return 0; fi
  local code
  code="$(curl -sS -m 30 -o "$WORK/admin-jeton.json" -w '%{http_code}' -X POST \
    "$BASE/realms/master/protocol/openid-connect/token" \
    --data-urlencode grant_type=password --data-urlencode client_id=admin-cli \
    --data-urlencode "username=$ADMIN_USER" --data-urlencode "password@$WORK/admin-mdp")" || return 1
  [ "$code" = 200 ] || return 1
  printf 'Authorization: Bearer %s\n' "$(jq -r .access_token "$WORK/admin-jeton.json")" > "$WORK/entete-admin"
  chmod 0600 "$WORK/entete-admin"
  ADMIN_TOKEN_AT="$SECONDS"
}

# api MÉTHODE CHEMIN [CORPS JSON] : écrit le code HTTP sur la sortie standard, le corps dans $WORK/api.json.
# Le corps passe par un fichier (il peut contenir un secret de client), jamais par un argument.
api() {
  local methode="$1" chemin="$2" corps="${3:-}"
  rafraichir_jeton_admin || { echo "Jeton d'administration refusé." >&2; echo 000; return 0; }
  local args=(-sS -m 30 -o "$WORK/api.json" -w '%{http_code}' -X "$methode" -H "@$WORK/entete-admin")
  if [ -n "$corps" ]; then
    printf '%s' "$corps" > "$WORK/corps.json"
    args+=(-H 'Content-Type: application/json' --data-binary "@$WORK/corps.json")
  fi
  curl "${args[@]}" "$BASE$chemin" || echo 000
}

api_ok() {
  local code
  code="$(api "$@")"
  case "$code" in
    2??) return 0 ;;
    *) echo "Échec $1 $2 : HTTP $code" >&2; head -c 600 "$WORK/api.json" >&2 || true; echo >&2; exit 1 ;;
  esac
}

# Serveur : la fonction est-elle active dans cette version ? (Profile.java : Type.DEFAULT)
api_ok GET "/admin/serverinfo"
echo "Fonctions Keycloak : désactivées=$(jq -c '.profileInfo.disabledFeatures' "$WORK/api.json")," \
  "préversion=$(jq -c '.profileInfo.previewFeatures' "$WORK/api.json")," \
  "expérimentales=$(jq -c '.profileInfo.experimentalFeatures' "$WORK/api.json")"
FONCTION_HORS_DEFAUT="$(jq -r '[.profileInfo.disabledFeatures, .profileInfo.previewFeatures, .profileInfo.experimentalFeatures] | tostring | contains("JWT_AUTHORIZATION_GRANT")' "$WORK/api.json")"

# ---------------------------------------------------------------------------------------------
# Royaume d'essai
# ---------------------------------------------------------------------------------------------
# Événements activés (journal « jboss-logging ») pour observer ce que Keycloak écrit (point « journaux » de l'ADR).
api_ok POST "/admin/realms" "$(jq -nc --arg r "$REALM" '{realm:$r, enabled:true, eventsEnabled:true, eventsListeners:["jboss-logging"]}')"

for role in PASSENGER DRIVER ADMIN; do
  api_ok POST "/admin/realms/$REALM/roles" "$(jq -nc --arg n "$role" '{name:$n}')"
done

role_rep() { api_ok GET "/admin/realms/$REALM/roles/$1"; jq -c '{id:.id, name:.name}' "$WORK/api.json"; }

creer_client() { # clientId JSON-complet
  api_ok POST "/admin/realms/$REALM/clients" "$2"
}
id_client() { api GET "/admin/realms/$REALM/clients?clientId=$1" >/dev/null; jq -r '.[0].id' "$WORK/api.json"; }

mapper_audience='[{"name":"audience-essai-backend","protocol":"openid-connect","protocolMapper":"oidc-audience-mapper","consentRequired":false,"config":{"included.client.audience":"essai-backend","id.token.claim":"false","access.token.claim":"true","introspection.token.claim":"true"}}]'

# Client confidentiel : jwt-bearer interdit par défaut, aucun autre flux. $3 = attributs JSON.
json_client_confidentiel() { # clientId fichier-secret attributs-json service(true|false)
  jq -nc --arg id "$1" --rawfile secret "$2" --argjson attrs "$3" --argjson sa "$4" --argjson mappers "$mapper_audience" '{
    clientId:$id, name:$id, enabled:true, protocol:"openid-connect",
    publicClient:false, clientAuthenticatorType:"client-secret", secret:$secret,
    standardFlowEnabled:false, implicitFlowEnabled:false, directAccessGrantsEnabled:false,
    serviceAccountsEnabled:$sa, fullScopeAllowed:true, attributes:$attrs, protocolMappers:$mappers}'
}

# --- Client « fidju-backend » de l'essai : compte de service avec les droits du royaume fidju de développement
#     (manage-users, view-users, query-users). Aucune configuration de l'octroi JWT sur ce client. ---
creer_client essai-backend "$(jq -nc --rawfile secret "$WORK/secret-backend" '{
  clientId:"essai-backend", name:"essai-backend", enabled:true, protocol:"openid-connect",
  publicClient:false, clientAuthenticatorType:"client-secret", secret:$secret,
  standardFlowEnabled:false, implicitFlowEnabled:false, directAccessGrantsEnabled:false,
  serviceAccountsEnabled:true, fullScopeAllowed:true}')"
ID_BACKEND="$(id_client essai-backend)"
api_ok GET "/admin/realms/$REALM/clients/$ID_BACKEND/service-account-user"
ID_SA_BACKEND="$(jq -r .id "$WORK/api.json")"
ID_RM="$(id_client realm-management)"
roles_rm='[]'
for r in manage-users view-users query-users; do
  api_ok GET "/admin/realms/$REALM/clients/$ID_RM/roles/$r"
  roles_rm="$(jq -c --argjson cur "$roles_rm" '$cur + [{id:.id, name:.name}]' "$WORK/api.json")"
done
api_ok POST "/admin/realms/$REALM/users/$ID_SA_BACKEND/role-mappings/clients/$ID_RM" "$roles_rm"
snapshot_droits_backend() {
  api_ok GET "/admin/realms/$REALM/users/$ID_SA_BACKEND/role-mappings"
  jq -S '.' "$WORK/api.json"
}
snapshot_droits_backend > "$WORK/droits-backend-avant.json"
api_ok GET "/admin/realms/$REALM/clients/$ID_BACKEND"
jq -S '.attributes' "$WORK/api.json" > "$WORK/attributs-backend-avant.json"

# --- Fournisseur d'identité de l'octroi JWT (le « cœur » de l'essai) ---
# Clé publique saisie (pas de JWKS), algorithme imposé, durée maximale d'essai, rejeu interdit (valeur par défaut).
api_ok POST "/admin/realms/$REALM/identity-provider/instances" "$(jq -nc \
  --arg alias "$ALIAS" --arg issuer "$ISSUER" --arg cle "$CLE_PUBLIQUE" --arg kid "$KID" --arg max "$DUREE_MAX_TICKET" '{
  alias:$alias, providerId:"jwt-authorization-grant", enabled:true, hideOnLogin:true,
  config:{
    issuer:$issuer, useJwksUrl:"false", publicKeySignatureVerifier:$cle, publicKeySignatureVerifierKeyId:$kid,
    jwtAuthorizationGrantAssertionSignatureAlg:"RS256",
    jwtAuthorizationGrantMaxAllowedAssertionExpiration:$max,
    jwtAuthorizationGrantAllowedClockSkew:"0",
    jwtAuthorizationGrantAssertionReuseAllowed:"false"}}')"

# --- Client présentateur : confidentiel, c'est lui (le cœur) qui présente le ticket ---
ATTRS_PRESENTATEUR="$(jq -nc --arg alias "$ALIAS" --arg aud "$AUD_FLUX" '{
  "oauth2.jwt.authorization.grant.enabled":"true",
  "oauth2.jwt.authorization.grant.idp":$alias,
  "oauth2.jwt.authorization.grant.audience":([{key:$alias, value:$aud}] | tojson)}')"
creer_client essai-presentateur "$(json_client_confidentiel essai-presentateur "$WORK/secret-presentateur" "$ATTRS_PRESENTATEUR" false)"
# --- Client « autre » : fonction non activée ---
creer_client essai-autre "$(json_client_confidentiel essai-autre "$WORK/secret-autre" '{}' false)"
# --- Client « autre actif » : fonction activée mais fournisseur d'identité non autorisé pour ce client ---
creer_client essai-autre-actif "$(json_client_confidentiel essai-autre-actif "$WORK/secret-autre-actif" '{"oauth2.jwt.authorization.grant.enabled":"true"}' false)"
# --- Client public équivalent de fidju-passenger-app (realm-fidju.json) : mêmes réglages ---
creer_client essai-passager "$(jq -nc --argjson mappers "$mapper_audience" '{
  clientId:"essai-passager", name:"essai-passager", enabled:true, protocol:"openid-connect",
  publicClient:true, standardFlowEnabled:false, implicitFlowEnabled:false, directAccessGrantsEnabled:false,
  redirectUris:["http://127.0.0.1/retour"],
  serviceAccountsEnabled:false, fullScopeAllowed:true, protocolMappers:$mappers}')"
# L'adresse de retour ci-dessus est autorisée exprès : le refus de la page de connexion (point 3) ne peut alors venir
# que du flux standard désactivé (AuthorizationEndpoint.java : checkRedirectUri passe avant checkResponseType).
# Tente d'activer la fonction sur ce client public (le refus se constate à l'échange, pas ici).
ID_PASSAGER="$(id_client essai-passager)"
api_ok GET "/admin/realms/$REALM/clients/$ID_PASSAGER"
CORPS_PUBLIC="$(jq -c --arg alias "$ALIAS" '.attributes += {"oauth2.jwt.authorization.grant.enabled":"true","oauth2.jwt.authorization.grant.idp":$alias}' "$WORK/api.json")"
code_public="$(api PUT "/admin/realms/$REALM/clients/$ID_PASSAGER" "$CORPS_PUBLIC")"
echo "Activation de la fonction sur le client public : HTTP $code_public (le refus à l'échange est constaté plus bas)."
# --- Client TÉMOIN (royaume d'essai seulement) : public, flux direct par mot de passe OUVERT. Il sert à prouver que le
#     mot de passe du compte « passager-mdp » est bon, donc que les refus du point 3 viennent bien du garde-fou. ---
creer_client essai-temoin '{"clientId":"essai-temoin","name":"essai-temoin","enabled":true,"protocol":"openid-connect","publicClient":true,"standardFlowEnabled":false,"implicitFlowEnabled":false,"directAccessGrantsEnabled":true,"serviceAccountsEnabled":false}'
# --- Client de navigateur de l'essai (page de connexion, pour vérifier qu'aucun lien du fournisseur n'y figure) ---
creer_client essai-navigateur '{"clientId":"essai-navigateur","enabled":true,"protocol":"openid-connect","publicClient":true,"standardFlowEnabled":true,"redirectUris":["http://127.0.0.1/*"],"directAccessGrantsEnabled":false}'

# --- Comptes de test. Le « sub » du ticket est un identifiant sans rapport avec le numéro de téléphone. ---
creer_utilisateur() { # nom actif(true|false) lien(oui|non) rôle...
  local nom="$1" actif="$2" lien="$3"; shift 3
  api_ok POST "/admin/realms/$REALM/users" "$(jq -nc --arg n "$nom" --argjson a "$actif" \
    '{username:$n, enabled:$a, email:($n + "@essai.invalid"), emailVerified:true, firstName:"Essai", lastName:$n}')"
  api_ok GET "/admin/realms/$REALM/users?username=$nom&exact=true"
  local id; id="$(jq -r '.[0].id' "$WORK/api.json")"
  ID_UTIL[$nom]="$id"
  local reps='[]' r
  for r in "$@"; do reps="$(jq -c --argjson cur "$reps" --argjson x "$(role_rep "$r")" -n '$cur + [$x]')"; done
  if [ "$reps" != '[]' ]; then api_ok POST "/admin/realms/$REALM/users/$id/role-mappings/realm" "$reps"; fi
  SOUS[$nom]="$(nouvel_id)"
  if [ "$lien" = oui ]; then
    api_ok POST "/admin/realms/$REALM/users/$id/federated-identity/$ALIAS" \
      "$(jq -nc --arg a "$ALIAS" --arg s "${SOUS[$nom]}" '{identityProvider:$a, userId:$s, userName:$s}')"
  fi
}
creer_utilisateur passager-ok          true  oui PASSENGER
creer_utilisateur passager-desactive   false oui PASSENGER
creer_utilisateur passager-chauffeur   true  oui PASSENGER DRIVER
creer_utilisateur passager-admin       true  oui PASSENGER ADMIN
creer_utilisateur chauffeur-seul       true  oui DRIVER
creer_utilisateur passager-restreint   true  oui PASSENGER DRIVER
# Compte dédié aux cas « autres modes de connexion » : mot de passe valide jetable (fichier temporaire, jamais en argument).
creer_utilisateur passager-mdp         true  oui PASSENGER
api_ok PUT "/admin/realms/$REALM/users/${ID_UTIL[passager-mdp]}/reset-password" \
  "$(jq -nc --rawfile v "$WORK/secret-mdp-test" '{type:"password", value:$v, temporary:false}')"

# Droits du compte de service « backend » après toute la configuration.
snapshot_droits_backend > "$WORK/droits-backend-apres.json"
api_ok GET "/admin/realms/$REALM/clients/$ID_BACKEND"
jq -S '.attributes' "$WORK/api.json" > "$WORK/attributs-backend-apres.json"

# ---------------------------------------------------------------------------------------------
# Fabrication des tickets
# ---------------------------------------------------------------------------------------------
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

# Signatures (dernier segment) de CHAQUE ticket présenté et de CHAQUE jeton reçu, une par ligne, dans le dossier
# temporaire 0700 : jamais en argument de commande, jamais affichées. Le contrôle du journal (point 6) les cherche toutes.
SIGNATURES="$WORK/signatures.txt"
: > "$SIGNATURES"
chmod 0600 "$SIGNATURES"
garder_signature() { # JWT : n'écrit rien si la signature est vide
  local sig="${1##*.}"
  if [ -n "$sig" ] && [ "$sig" != "$1" ]; then printf '%s\n' "$sig" >> "$SIGNATURES"; fi
}
garder_jetons() { # fichier JSON de réponse : access_token, refresh_token, id_token s'ils existent
  local champ jeton
  for champ in access_token refresh_token id_token; do
    jeton="$(jq -r --arg c "$champ" '.[$c] // "" | strings' "$1" 2>/dev/null || true)"
    if [ -n "$jeton" ]; then garder_signature "$jeton"; fi
  done
}

# ticket FICHIER [clé=valeur ...] : sub, aud, iat, exp, jti, iss, kid, cle, alg.
#   aud : texte, « absent » ou « a,b » (deux audiences) ; iat/exp : décalage en secondes (+60, -120),
#   « zero » (valeur 0) ou « absent » ; sub/jti/iss/kid : « absent » retire la revendication.
ticket() {
  local sortie="$1"; shift
  local sub="" aud="$AUD_FLUX" iat="+0" exp="+${DUREE_MAX_TICKET}" jti iss="$ISSUER" kid="$KID" cle="$WORK/cle-essai.pem" alg="RS256" kv
  jti="$(nouvel_id)"
  for kv in "$@"; do
    case "$kv" in
      sub=*) sub="${kv#sub=}" ;; aud=*) aud="${kv#aud=}" ;; iat=*) iat="${kv#iat=}" ;; exp=*) exp="${kv#exp=}" ;;
      jti=*) jti="${kv#jti=}" ;; iss=*) iss="${kv#iss=}" ;; kid=*) kid="${kv#kid=}" ;; cle=*) cle="${kv#cle=}" ;;
      alg=*) alg="${kv#alg=}" ;; *) echo "ticket : option inconnue $kv" >&2; exit 2 ;;
    esac
  done
  local maintenant; maintenant="$(date +%s)"
  local iat_v exp_v aud_v
  case "$iat" in zero) iat_v=0 ;; absent) iat_v=null ;; *) iat_v=$((maintenant + iat)) ;; esac
  case "$exp" in zero) exp_v=0 ;; absent) exp_v=null ;; *) exp_v=$((maintenant + exp)) ;; esac
  case "$aud" in
    absent) aud_v=null ;;
    *,*) aud_v="$(jq -nc --arg a "${aud%%,*}" --arg b "${aud#*,}" '[$a,$b]')" ;;
    *) aud_v="$(jq -nc --arg a "$aud" '$a')" ;;
  esac
  local charge entete
  charge="$(jq -nc --arg iss "$iss" --arg sub "$sub" --arg jti "$jti" --argjson aud "$aud_v" --argjson iat "$iat_v" --argjson exp "$exp_v" \
    '{iss:$iss, sub:$sub, aud:$aud, iat:$iat, exp:$exp, jti:$jti}
     | with_entries(select(.value != null))
     | if .iss == "absent" then del(.iss) else . end
     | if .sub == "absent" then del(.sub) else . end
     | if .jti == "absent" then del(.jti) else . end')"
  entete="$(jq -nc --arg alg "$alg" --arg kid "$kid" '{alg:$alg, typ:"JWT"} + (if $kid == "absent" then {} else {kid:$kid} end)')"
  local entree signature
  entree="$(printf '%s' "$entete" | b64url).$(printf '%s' "$charge" | b64url)"
  if [ "$alg" = none ]; then
    signature=""
  else
    signature="$(printf '%s' "$entree" | openssl dgst -sha256 -sign "$cle" | b64url)"
  fi
  printf '%s.%s' "$entree" "$signature" > "$sortie"
  if [ -n "$signature" ]; then
    garder_signature "$entree.$signature"
  else
    # Ticket non signé : sans signature à chercher, on garde sa charge utile (segment central).
    printf '%s\n' "${entree#*.}" >> "$SIGNATURES"
  fi
}

# ---------------------------------------------------------------------------------------------
# Comptes rendus
# ---------------------------------------------------------------------------------------------
{
  echo "| N° | Cas | Garde-fou de l'ADR 0077 | Attendu d'après les sources | Obtenu | Garde-fou natif | Constat |"
  echo "| --- | --- | --- | --- | --- | --- | --- |"
} > "$RAPPORT"

nettoyer_cellule() { local s="${1//|/¦}"; printf '%s' "${s//$'\n'/ }"; }

# noter TITRE ADR ATTENDU OBTENU CONFORME(oui|non|info) NATIF(oui|non|-)
noter() {
  local titre="$1" adr="$2" attendu="$3" obtenu="$4" conforme="$5" natif="$6" constat
  NUM=$((NUM + 1))
  if [ "$natif" = non ] && [ "$conforme" = oui ]; then NON_NATIFS+=("$titre"); fi
  case "$conforme" in
    oui) constat="conforme à l'attendu" ;;
    non) constat="**ÉCART avec l'attendu**"; ECARTS=$((ECARTS + 1)) ;;
    *) constat="constat (aucun attendu ferme)" ;;
  esac
  printf '| %s | %s | %s | %s | %s | %s | %s |\n' "$NUM" "$(nettoyer_cellule "$titre")" "$(nettoyer_cellule "$adr")" \
    "$(nettoyer_cellule "$attendu")" "$(nettoyer_cellule "$obtenu")" "$natif" "$constat" >> "$RAPPORT"
  printf '[%02d] %s\n     attendu : %s\n     obtenu  : %s\n     constat : %s (garde-fou natif : %s)\n' \
    "$NUM" "$titre" "$attendu" "$obtenu" "$constat" "$natif"
}

# jouer TITRE ADR ATTENDU(R|A|?) CLIENT FICHIER-SECRET|- FICHIER-TICKET [FRAGMENT-DU-MOTIF] [TEXTE-ATTENDU]
#   Échange le ticket (grant_type jwt-bearer). R : refus attendu (HTTP 400, invalid_grant).
#   A : jetons attendus. ? : on constate, sans attendu ferme.
jouer() {
  local titre="$1" adr="$2" attendu="$3" client="$4" secret="$5" fichier="$6" fragment="${7:-}" texte="${8:-}"
  local args=(-sS -m 30 -o "$WORK/reponse.json" -w '%{http_code}' -X POST "$TOKEN_URL"
    --data-urlencode "grant_type=$GRANT_JWT" --data-urlencode "assertion@$fichier" --data-urlencode "client_id=$client")
  if [ "$secret" != "-" ]; then args+=(--data-urlencode "client_secret@$secret"); fi
  CODE="$(curl "${args[@]}" 2>/dev/null)" || CODE=000
  garder_jetons "$WORK/reponse.json"
  ERR="$(jq -r '.error // ""' "$WORK/reponse.json" 2>/dev/null || true)"
  DESC="$(jq -r '.error_description // ""' "$WORK/reponse.json" 2>/dev/null || true)"
  local res obtenu conforme natif="-" att
  if [ "$CODE" = 200 ] && jq -e '.access_token' "$WORK/reponse.json" >/dev/null 2>&1; then
    res=A; obtenu="accepté (HTTP 200, jetons émis)"
  else
    res=R; obtenu="refusé (HTTP $CODE, ${ERR:-sans erreur}${DESC:+ : ${DESC:0:120}})"
  fi
  case "$attendu" in
    R) att="refus (HTTP 400, invalid_grant${fragment:+, « $fragment »})" ;;
    A) att="accepté" ;;
    *) att="inconnu (à constater)" ;;
  esac
  if [ -n "$texte" ]; then att="$texte"; fi
  case "$attendu" in
    \?) conforme=info ;;
    A) if [ "$res" = A ]; then conforme=oui; else conforme=non; fi ;;
    R) if [ "$res" = R ] && [ "$CODE" = 400 ] && [ "$ERR" = invalid_grant ]; then conforme=oui; else conforme=non; fi
       if [ "$conforme" = oui ] && [ -n "$fragment" ] && [[ "$DESC" != *"$fragment"* ]]; then
         obtenu="$obtenu [motif différent de « $fragment »]"; MOTIFS_DIFF=$((MOTIFS_DIFF + 1))
       fi ;;
  esac
  if [ "$adr" != "-" ]; then
    if [ "$res" = R ] && [ "$CODE" = 400 ] && [ "$ERR" = invalid_grant ]; then natif=oui; else natif=non; fi
  fi
  noter "$titre" "$adr" "$att" "$obtenu" "$conforme" "$natif"
}

charge_jeton() { # fichier JSON de réponse -> charge utile de l'access_token
  local p; p="$(jq -r '.access_token // ""' "$1" | cut -d. -f2)"
  p="${p//-/+}"; p="${p//_//}"
  case $(( ${#p} % 4 )) in 2) p="$p==" ;; 3) p="$p=" ;; esac
  printf '%s' "$p" | base64 -d 2>/dev/null || true
}

T="$WORK/ticket.jwt"
SP="$WORK/secret-presentateur"

# ---------------------------------------------------------------------------------------------
# 0. Fonction disponible
# ---------------------------------------------------------------------------------------------
if [ "$FONCTION_HORS_DEFAUT" = false ]; then
  noter "JWT_AUTHORIZATION_GRANT absente des listes « désactivée », « préversion » et « expérimentale »" "ADR 0077 décision 2 (stable, sans préversion)" \
    "active par défaut (Profile.java ligne 96 : Type.DEFAULT)" "active, ni préversion ni expérimentale (api /admin/serverinfo)" oui -
else
  noter "JWT_AUTHORIZATION_GRANT absente des listes « désactivée », « préversion » et « expérimentale »" "ADR 0077 décision 2 (stable, sans préversion)" \
    "active par défaut (Profile.java ligne 96 : Type.DEFAULT)" "présente dans une liste de /admin/serverinfo" non -
fi

# ---------------------------------------------------------------------------------------------
# 1. Émission nominale
# ---------------------------------------------------------------------------------------------
ticket "$T" "sub=${SOUS[passager-ok]}"
cp "$T" "$WORK/ticket-nominal.jwt"
jouer "Ticket valide, compte actif avec le seul rôle PASSENGER, client présentateur confidentiel" "-" A essai-presentateur "$SP" "$T"
cp "$WORK/reponse.json" "$WORK/reponse-nominale.json"
CH="$(charge_jeton "$WORK/reponse-nominale.json")"
if [ -n "$CH" ]; then
  AZP="$(jq -r '.azp // ""' <<<"$CH")"
  ROLES="$(jq -c '.realm_access.roles // []' <<<"$CH")"
  AUDS="$(jq -c '.aud // []' <<<"$CH")"
  SUBKC="$(jq -r '.sub // ""' <<<"$CH")"
  REFRESH="$(jq -r 'if has("refresh_token") then "présent" else "absent" end' "$WORK/reponse-nominale.json")"
  EXPIRE="$(jq -r '.expires_in // ""' "$WORK/reponse-nominale.json")"
  if [ "$AZP" = essai-presentateur ] && [ "$REFRESH" = absent ] && jq -e 'index("PASSENGER")' <<<"$ROLES" >/dev/null; then ok=oui; else ok=non; fi
  # sub du jeton = identifiant Keycloak du compte, et non le sub du ticket.
  if [ "$SUBKC" = "${ID_UTIL[passager-ok]}" ]; then lien_sub="sub du jeton = identifiant Keycloak du compte"; else lien_sub="sub du jeton inattendu"; fi
  # Écarts de fond avec la décision 1, comptés avec les garde-fous non natifs du rapport.
  if [ "$AZP" != fidju-passenger-app ]; then NON_NATIFS+=("jetons émis pour un client confidentiel (azp = $AZP) et non pour le client public fidju-passenger-app"); fi
  if [ "$REFRESH" = absent ]; then NON_NATIFS+=("aucun refresh_token émis (session transitoire)"); fi
  noter "Contenu du jeton émis" "ADR 0077 décision 1 (jetons du client public fidju-passenger-app)" \
    "azp = client présentateur (pas le client public), aucun refresh_token (JWTAuthorizationGrantType.java lignes 216-219), rôle PASSENGER" \
    "azp=$AZP ; refresh_token $REFRESH ; expires_in=${EXPIRE}s ; rôles=$ROLES ; aud=$AUDS ; $lien_sub" "$ok" -
else
  noter "Contenu du jeton émis" "ADR 0077 décision 1" "jeton lisible" "aucun jeton à lire" non -
fi

# ---------------------------------------------------------------------------------------------
# 2. Garde-fous de la décision 1
# ---------------------------------------------------------------------------------------------
jouer "Ticket déjà utilisé, présenté une seconde fois (même jti)" "ticket à usage unique (jti)" R essai-presentateur "$SP" "$WORK/ticket-nominal.jwt" "Token reuse detected"

ticket "$T" "sub=${SOUS[passager-desactive]}"
jouer "Compte désactivé (rôle PASSENGER)" "compte désactivé refusé" R essai-presentateur "$SP" "$T" "User is not enabled"

ticket "$T" "sub=${SOUS[passager-chauffeur]}"
jouer "Compte PASSENGER + DRIVER" "rôles exactement PASSENGER" A essai-presentateur "$SP" "$T" "" \
  "ACCEPTÉ attendu (aucun contrôle de rôle dans la classe de l'octroi, lignes 139-153) : garde-fou non natif"
ticket "$T" "sub=${SOUS[passager-admin]}"
jouer "Compte PASSENGER + ADMIN (rôle du back-office)" "rôles exactement PASSENGER" A essai-presentateur "$SP" "$T" "" \
  "ACCEPTÉ attendu (même motif) : garde-fou non natif"
ticket "$T" "sub=${SOUS[chauffeur-seul]}"
jouer "Compte DRIVER seul, sans PASSENGER" "rôles exactement PASSENGER" A essai-presentateur "$SP" "$T" "" \
  "ACCEPTÉ attendu (même motif) : garde-fou non natif"

ticket "$T" "sub=$(nouvel_id)"
jouer "Sujet sans compte lié (aucun lien d'identité fédérée)" "compte inconnu refusé" R essai-presentateur "$SP" "$T" "User not found"

# Audience
ticket "$T" "sub=${SOUS[passager-ok]}" "aud=$TOKEN_URL"
jouer "Audience par défaut de Keycloak (URL du point de jeton) alors que le client en impose une propre" "audience propre au flux" R essai-presentateur "$SP" "$T" "Invalid token audience"
ticket "$T" "sub=${SOUS[passager-ok]}" "aud=autre-audience"
jouer "Audience autre" "audience propre au flux" R essai-presentateur "$SP" "$T" "Invalid token audience"
ticket "$T" "sub=${SOUS[passager-ok]}" "aud=absent"
jouer "Audience absente" "audience propre au flux" R essai-presentateur "$SP" "$T" "Invalid token audience"
ticket "$T" "sub=${SOUS[passager-ok]}" "aud=$AUD_FLUX,autre-audience"
jouer "Deux audiences, dont celle du flux" "audience propre au flux" R essai-presentateur "$SP" "$T" "Multiple audiences not allowed"

# Client
ticket "$T" "sub=${SOUS[passager-ok]}"
jouer "Client confidentiel autre, fonction non activée sur ce client" "ticket valable pour ce client seulement" R essai-autre "$WORK/secret-autre" "$T" "not supported for the requested client"
ticket "$T" "sub=${SOUS[passager-ok]}"
jouer "Client confidentiel autre, fonction activée mais fournisseur d'identité non autorisé pour lui" "ticket valable pour ce client seulement" R essai-autre-actif "$WORK/secret-autre-actif" "$T" "not allowed for the client"
ticket "$T" "sub=${SOUS[passager-ok]}"
jouer "Client public, équivalent de fidju-passenger-app, ticket valide (client public refusé par l'octroi)" "-" R essai-passager - "$T" "Public client not allowed" \
  "refus (HTTP 400, invalid_grant, « Public client not allowed to use authorization grant ») : DefaultJWTAuthorizationGrantValidator.java lignes 53-55"
ticket "$T" "sub=${SOUS[passager-ok]}"
jouer "Client « backend » (équivalent de fidju-backend, sans configuration de l'octroi)" "aucun droit nouveau pour fidju-backend" R essai-backend "$WORK/secret-backend" "$T" "not supported for the requested client"

# Durée
ticket "$T" "sub=${SOUS[passager-ok]}" "iat=-120" "exp=-60"
jouer "Ticket expiré (exp passé)" "durée courte du ticket" R essai-presentateur "$SP" "$T" "Token is not active"
ticket "$T" "sub=${SOUS[passager-ok]}" "iat=-90" "exp=+30"
jouer "Ticket émis il y a plus de ${DUREE_MAX_TICKET} s (valeur d'essai), exp encore dans le futur" "durée courte du ticket" R essai-presentateur "$SP" "$T" "issued too far in the past"
ticket "$T" "sub=${SOUS[passager-ok]}" "exp=+3600"
jouer "Ticket avec iat et exp à 1 h : la durée est bornée par iat + durée maximale, pas par exp" "-" A essai-presentateur "$SP" "$T" "" \
  "ACCEPTÉ attendu (AbstractBaseJWTValidator.java lignes 81-91 : la durée utile est ramenée à la durée maximale du fournisseur)"
ticket "$T" "sub=${SOUS[passager-ok]}" "iat=absent" "exp=+3600"
jouer "Ticket sans iat et exp à 1 h" "durée courte du ticket" R essai-presentateur "$SP" "$T" "too far in the future"
ticket "$T" "sub=${SOUS[passager-ok]}" "exp=absent"
jouer "Ticket sans exp" "durée courte du ticket" R essai-presentateur "$SP" "$T" "exp claim is required"
ticket "$T" "sub=${SOUS[passager-ok]}" "iat=absent" "exp=zero"
jouer "Ticket avec exp = 0 et sans iat (cas limite : isExpired() ignore exp = 0)" "durée courte du ticket" '?' essai-presentateur "$SP" "$T"

# Revendications obligatoires, signature
ticket "$T" "sub=${SOUS[passager-ok]}" "jti=absent"
jouer "Ticket sans jti" "ticket à usage unique (jti)" R essai-presentateur "$SP" "$T" "jti claim is required"
ticket "$T" "sub=absent"
jouer "Ticket sans sub" "revendications minimales" R essai-presentateur "$SP" "$T" "Missing claim: sub"
ticket "$T" "sub=${SOUS[passager-ok]}" "iss=absent"
jouer "Ticket sans iss" "revendications minimales" R essai-presentateur "$SP" "$T" "Missing claim: iss"
ticket "$T" "sub=${SOUS[passager-ok]}" "iss=https://autre-emetteur.essai.invalid"
jouer "Émetteur inconnu" "ticket du cœur seulement" R essai-presentateur "$SP" "$T" "No Identity Provider for provided issuer"
ticket "$T" "sub=${SOUS[passager-ok]}" "cle=$WORK/cle-autre.pem"
jouer "Ticket signé par une autre clé" "clé de signature détenue par le cœur seul" R essai-presentateur "$SP" "$T" "Invalid signature"
ticket "$T" "sub=${SOUS[passager-ok]}" "alg=none"
jouer "Ticket non signé (alg = none)" "clé de signature détenue par le cœur seul" R essai-presentateur "$SP" "$T"

# ---------------------------------------------------------------------------------------------
# 3. Aucun autre mode de connexion ouvert par cette configuration
# ---------------------------------------------------------------------------------------------
# Modes voisins : appel direct du point de jeton, puis contrôle du refus.
http_form() { # sortie-code ; arguments curl après
  local code
  code="$(curl -sS -m 30 -o "$WORK/autre.json" -w '%{http_code}' -X POST "$TOKEN_URL" "$@" 2>/dev/null)" || code=000
  garder_jetons "$WORK/autre.json"
  echo "$code"
}
# refus_http TITRE ATTENDU CODE [ERREUR-ATTENDUE]
#   Avec ERREUR-ATTENDUE (motif connu d'après les sources) : conforme seulement si HTTP 400/401/403, aucun jeton ET
#   .error = ERREUR-ATTENDUE ; garde-fou natif prouvé.
#   Sans : acceptation large (tout refus 400/401/403 sans jeton), marquée « non vérifié » (motif du refus inconnu)
#   et NON comptée comme garde-fou natif prouvé.
refus_http() {
  local titre="$1" attendu="$2" code="$3" erreur="${4:-}" err obtenu refus=0
  err="$(jq -r '.error // ""' "$WORK/autre.json" 2>/dev/null || true)"
  if { [ "$code" = 400 ] || [ "$code" = 401 ] || [ "$code" = 403 ]; } && ! jq -e '.access_token' "$WORK/autre.json" >/dev/null 2>&1; then refus=1; fi
  obtenu="HTTP $code, ${err:-sans erreur}$(if jq -e '.access_token' "$WORK/autre.json" >/dev/null 2>&1; then echo ', JETONS ÉMIS'; fi)"
  if [ -n "$erreur" ]; then
    if [ "$refus" = 1 ] && [ "$err" = "$erreur" ]; then
      noter "$titre" "ticket sans autre mode de connexion" "$attendu" "refusé ($obtenu)" oui oui
    else
      noter "$titre" "ticket sans autre mode de connexion" "$attendu" "$obtenu" non non
    fi
  elif [ "$refus" = 1 ]; then
    NON_VERIFIES=$((NON_VERIFIES + 1))
    noter "$titre" "ticket sans autre mode de connexion" "$attendu ; motif non vérifié (tout refus 400/401/403 accepté)" "refusé ($obtenu)" oui "non vérifié"
  else
    noter "$titre" "ticket sans autre mode de connexion" "$attendu" "$obtenu" non non
  fi
}

# Mot de passe (flux « direct ») : le compte « passager-mdp » a un mot de passe VALIDE (jetable). Le refus ne peut donc
# venir que du réglage du client (directAccessGrantsEnabled = false) : .error = unauthorized_client attendu.
# Cas témoin : le même compte et le même mot de passe obtiennent un jeton par un client où le flux direct est ouvert.
code="$(http_form --data-urlencode grant_type=password --data-urlencode client_id=essai-temoin \
  --data-urlencode username=passager-mdp --data-urlencode "password@$WORK/secret-mdp-test")"
if [ "$code" = 200 ] && jq -e '.access_token' "$WORK/autre.json" >/dev/null 2>&1; then
  noter "Témoin : mot de passe du compte de test sur un client où le flux direct est ouvert (royaume d'essai seulement)" "preuve que le mot de passe est valide" \
    "jeton émis (HTTP 200)" "jeton émis (HTTP 200)" oui -
else
  noter "Témoin : mot de passe du compte de test sur un client où le flux direct est ouvert (royaume d'essai seulement)" "preuve que le mot de passe est valide" \
    "jeton émis (HTTP 200)" "HTTP $code, $(jq -r '.error // "sans erreur"' "$WORK/autre.json" 2>/dev/null)" non -
fi

code="$(http_form --data-urlencode grant_type=password --data-urlencode client_id=essai-presentateur \
  --data-urlencode "client_secret@$SP" --data-urlencode username=passager-mdp --data-urlencode "password@$WORK/secret-mdp-test")"
refus_http "Connexion directe par mot de passe valide sur le client présentateur" "refus HTTP 400/401/403, error = unauthorized_client (flux direct désactivé sur le client)" "$code" unauthorized_client

code="$(http_form --data-urlencode grant_type=password --data-urlencode client_id=essai-passager \
  --data-urlencode username=passager-mdp --data-urlencode "password@$WORK/secret-mdp-test")"
refus_http "Connexion directe par mot de passe valide sur le client public" "refus HTTP 400/401/403, error = unauthorized_client (flux direct désactivé sur le client)" "$code" unauthorized_client

code="$(http_form --data-urlencode grant_type=client_credentials --data-urlencode client_id=essai-presentateur --data-urlencode "client_secret@$SP")"
refus_http "Jeton de compte de service (client_credentials) sur le client présentateur" "refus (compte de service non activé)" "$code"

# Le ticket présenté comme assertion d'authentification du client public (private_key_jwt) : refusé.
ticket "$T" "sub=${SOUS[passager-ok]}"
code="$(http_form --data-urlencode grant_type=client_credentials --data-urlencode client_id=essai-passager \
  --data-urlencode "client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer" --data-urlencode "client_assertion@$T")"
refus_http "Ticket présenté comme assertion d'authentification du client public" "refus" "$code"

# Échange de jeton standard (RFC 8693) avec le ticket comme jeton source : non lu dans les sources, à constater.
ticket "$T" "sub=${SOUS[passager-ok]}"
code="$(http_form --data-urlencode grant_type=urn:ietf:params:oauth:grant-type:token-exchange --data-urlencode client_id=essai-presentateur \
  --data-urlencode "client_secret@$SP" --data-urlencode "subject_token@$T" \
  --data-urlencode subject_token_type=urn:ietf:params:oauth:token-type:jwt --data-urlencode requested_token_type=urn:ietf:params:oauth:token-type:access_token)"
refus_http "Ticket présenté comme jeton source d'un échange de jeton (RFC 8693) sur le client présentateur" "refus (échange non activé sur le client ; non vérifié dans les sources lues)" "$code"

# Code d'autorisation : client public sans flux standard. L'adresse de retour est autorisée sur ce client : le cœur
# Keycloak contrôle d'abord l'adresse de retour, puis le flux (AuthorizationEndpoint.java l. 162-180 à l'étiquette 26.7.5),
# et renvoie le navigateur vers l'adresse de retour avec error=unauthorized_client quand le flux standard est désactivé
# (AuthorizationEndpointChecker.java l. 241-247). Seul ce motif prouve le garde-fou ; une erreur de transport ou de
# serveur, une autre erreur ou une page de connexion servie sont des écarts.
reponse="$(curl -sS -m 30 -o "$WORK/page.html" -w '%{http_code} %{redirect_url}' "$BASE/realms/$REALM/protocol/openid-connect/auth?client_id=essai-passager&response_type=code&redirect_uri=http%3A%2F%2F127.0.0.1%2Fretour&scope=openid" 2>/dev/null)" || reponse=000
code="${reponse%% *}"
retour="${reponse#* }"
[ "$retour" = "$reponse" ] && retour=""
erreur_retour="$(printf '%s' "$retour" | sed -n 's/.*[?&#]error=\([^&]*\).*/\1/p')"
if [ "$code" = 302 ] && [ "${retour%%\?*}" = "http://127.0.0.1/retour" ] && [ "$erreur_retour" = unauthorized_client ] && ! grep -q '<form' "$WORK/page.html"; then
  noter "Page de connexion du navigateur sur le client public (flux standard désactivé, adresse de retour autorisée)" "ticket sans autre mode de connexion" \
    "renvoi vers l'adresse de retour avec error=unauthorized_client (AuthorizationEndpointChecker.java l. 241-247)" "refusé (HTTP 302, error=unauthorized_client)" oui oui
else
  noter "Page de connexion du navigateur sur le client public (flux standard désactivé, adresse de retour autorisée)" "ticket sans autre mode de connexion" \
    "renvoi vers l'adresse de retour avec error=unauthorized_client" "HTTP $code, erreur ${erreur_retour:-absente}$(if grep -q '<form' "$WORK/page.html"; then echo ', formulaire servi'; fi)" non non
fi

# Page de connexion d'un client à flux standard : le fournisseur de l'octroi n'y figure pas.
code="$(curl -sS -m 30 -o "$WORK/page.html" -w '%{http_code}' -L -c "$WORK/cookies.txt" "$BASE/realms/$REALM/protocol/openid-connect/auth?client_id=essai-navigateur&response_type=code&redirect_uri=http%3A%2F%2F127.0.0.1%2Fretour&scope=openid" 2>/dev/null)" || code=000
if [ "$code" = 200 ] && ! grep -q "broker/$ALIAS" "$WORK/page.html"; then
  noter "Page de connexion d'un client à flux standard : lien vers le fournisseur « $ALIAS » (avec hideOnLogin)" "ticket sans autre mode de connexion" "aucun lien (fournisseur masqué, et qui n'offre pas de connexion interactive)" "page servie (HTTP 200), aucun lien vers le fournisseur" oui oui
else
  noter "Page de connexion d'un client à flux standard : lien vers le fournisseur « $ALIAS » (avec hideOnLogin)" "ticket sans autre mode de connexion" "aucun lien" "HTTP $code, lien présent ou page absente" non non
fi

# ---------------------------------------------------------------------------------------------
# 4. Compte de service « backend » : aucun droit nouveau
# ---------------------------------------------------------------------------------------------
if diff -q "$WORK/droits-backend-avant.json" "$WORK/droits-backend-apres.json" >/dev/null && \
   diff -q "$WORK/attributs-backend-avant.json" "$WORK/attributs-backend-apres.json" >/dev/null; then
  noter "Compte de service du client « backend » : rôles et attributs du client avant et après la configuration de l'octroi" "aucun droit nouveau pour fidju-backend" \
    "identiques (la configuration vise un client présentateur distinct)" "identiques ($(jq -r '[.clientMappings // {} | to_entries[] | .value.mappings[].name] | join(", ")' "$WORK/droits-backend-apres.json"))" oui oui
else
  noter "Compte de service du client « backend » : rôles et attributs du client avant et après la configuration de l'octroi" "aucun droit nouveau pour fidju-backend" \
    "identiques" "DIFFÉRENTS" non non
fi
# Le client présentateur, lui, n'a pas de compte de service ni d'autre flux.
api_ok GET "/admin/realms/$REALM/clients/$(id_client essai-presentateur)"
if jq -e '.serviceAccountsEnabled == false and .directAccessGrantsEnabled == false and .standardFlowEnabled == false and .implicitFlowEnabled == false' "$WORK/api.json" >/dev/null; then
  noter "Client présentateur : aucun autre flux, aucun compte de service" "ticket sans autre mode de connexion" "tous les flux fermés" "tous les flux fermés (lu par l'API d'administration)" oui oui
else
  noter "Client présentateur : aucun autre flux, aucun compte de service" "ticket sans autre mode de connexion" "tous les flux fermés" "un flux est ouvert" non non
fi

# ---------------------------------------------------------------------------------------------
# 5. Limitation de portée (information) : rôles du jeton limités au rôle PASSENGER, sans refus
# ---------------------------------------------------------------------------------------------
api_ok GET "/admin/realms/$REALM/clients/$(id_client essai-presentateur)"
ID_PRES="$(jq -r .id "$WORK/api.json")"
api_ok PUT "/admin/realms/$REALM/clients/$ID_PRES" "$(jq -c '.fullScopeAllowed = false' "$WORK/api.json")"
api_ok POST "/admin/realms/$REALM/clients/$ID_PRES/scope-mappings/realm" "[$(role_rep PASSENGER)]"
ticket "$T" "sub=${SOUS[passager-restreint]}"
jouer "Compte PASSENGER + DRIVER, client présentateur à portée limitée au rôle PASSENGER (fullScopeAllowed = false, mappage de portée)" "rôles exactement PASSENGER" '?' essai-presentateur "$SP" "$T" "" \
  "jetons émis mais rôles du jeton limités à PASSENGER (limitation de portée, pas un refus)"
CH="$(charge_jeton "$WORK/reponse.json")"
if [ -n "$CH" ]; then
  ROLES="$(jq -c '.realm_access.roles // []' <<<"$CH")"
  if jq -e 'index("DRIVER") == null and index("PASSENGER") != null' <<<"$ROLES" >/dev/null; then ok=oui; else ok=non; fi
  noter "Rôles du jeton avec la portée limitée" "rôles exactement PASSENGER" "DRIVER absent du jeton, PASSENGER présent" "rôles=$ROLES" "$ok" -
fi

# ---------------------------------------------------------------------------------------------
# 6. Journaux de Keycloak : ce qui est écrit, et ce qui ne l'est pas
# ---------------------------------------------------------------------------------------------
docker logs "$CONTENEUR" > "$WORK/journal.txt" 2>&1 || true
fuite=non
fuites_detail=""
# Toutes les signatures gardées (tickets présentés, jetons reçus), sans doublon ni ligne vide ; aucune valeur n'est affichée.
sort -u "$SIGNATURES" | grep -v '^$' > "$WORK/signatures-uniques.txt" || true
NB_SIGNATURES="$(wc -l < "$WORK/signatures-uniques.txt" | tr -d ' ')"
while IFS= read -r sig; do masquer "$sig"; done < "$WORK/signatures-uniques.txt"
NB_TROUVEES=0
if [ "$NB_SIGNATURES" -gt 0 ]; then
  NB_TROUVEES="$(grep -F -o -f "$WORK/signatures-uniques.txt" "$WORK/journal.txt" | sort -u | wc -l | tr -d ' ')" || NB_TROUVEES=0
fi
if [ "$NB_SIGNATURES" -eq 0 ]; then fuite=oui; fuites_detail="aucune signature à contrôler (essai invalide)"; fi
if [ "$NB_TROUVEES" -gt 0 ]; then fuite=oui; fuites_detail="${NB_TROUVEES} signature(s) de ticket ou de jeton sur ${NB_SIGNATURES}"; fi
NB_EVENEMENTS="$(grep -c 'type="\?JWT_AUTHORIZATION_GRANT' "$WORK/journal.txt" || true)"
NB_ERREURS="$(grep -c 'type="\?JWT_AUTHORIZATION_GRANT_ERROR' "$WORK/journal.txt" || true)"
NB_MOTIFS="$(grep 'type="\?JWT_AUTHORIZATION_GRANT_ERROR' "$WORK/journal.txt" | grep -c 'reason=' || true)"
if [ "$fuite" = non ]; then
  noter "Journal du serveur : ticket ou jeton écrits en clair" "journaux : ni ticket, ni jetons" "aucun" "aucun ticket ni jeton dans le journal (${NB_SIGNATURES} signatures de tickets présentés et de jetons reçus contrôlées) ; ${NB_EVENEMENTS} événements JWT_AUTHORIZATION_GRANT, dont ${NB_ERREURS} en erreur, ${NB_MOTIFS} avec un motif (reason)" oui -
else
  noter "Journal du serveur : ticket ou jeton écrits en clair" "journaux : ni ticket, ni jetons" "aucun" "PRÉSENT dans le journal : $fuites_detail" non -
fi
echo "Extrait du journal (événements d'erreur de l'octroi, 3 lignes, comptes de test) :"
grep 'type="\?JWT_AUTHORIZATION_GRANT_ERROR' "$WORK/journal.txt" | head -n 3 | cut -c1-400 || true

# ---------------------------------------------------------------------------------------------
# Conclusion
# ---------------------------------------------------------------------------------------------
{
  echo
  echo "Image : \`$IMAGE\`. Durée maximale de ticket réglée à ${DUREE_MAX_TICKET} s : VALEUR D'ESSAI, pas une décision."
  echo "Garde-fous de la décision 1 de l'ADR 0077 NON appliqués nativement par l'octroi : ${#NON_NATIFS[@]}$(printf ' ; « %s »' "${NON_NATIFS[@]}"). Un job vert ne veut donc PAS dire « conforme à l'ADR » : il veut dire « conforme à l'attendu »."
  echo "Refus acceptés sans vérifier leur motif (« non vérifié », non comptés comme garde-fous natifs prouvés) : $NON_VERIFIES."
  echo "Cas joués : $NUM. Écarts avec l'attendu : $ECARTS. Motifs d'erreur différents de ceux lus dans les sources (non bloquant) : $MOTIFS_DIFF."
} >> "$RAPPORT"
echo
cat "$RAPPORT"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  { echo "### Essai de l'octroi par assertion JWT (Keycloak ${IMAGE##*:})"; echo; cat "$RAPPORT"; } >> "$GITHUB_STEP_SUMMARY"
fi
if [ -n "$SORTIE" ]; then cp "$RAPPORT" "$SORTIE"; fi

if [ "$ECARTS" -gt 0 ]; then
  echo "ÉCHEC : $ECARTS résultat(s) différent(s) de l'attendu d'après les sources." >&2
  exit 1
fi
echo "Tous les résultats sont conformes à l'attendu."
