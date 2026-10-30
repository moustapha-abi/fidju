#!/usr/bin/env bash
# Connexion au back-office de bout en bout sur la pile de recette de la CI (L1-ACC-02, ADR 0020).
# CI SEULEMENT : crée des comptes d'essai dans le royaume fidju. Jamais contre la recette en ligne.
#
# Usage (secret du compte de service d'essai sur l'entrée standard, jamais en argument) :
#   printf '%s' "$SECRET" | infra/scripts/essayer-connexion-backoffice.sh <action> \
#     https://localhost http://localhost:8180/auth <client de service> [--insecure]
#
# Le compte de service d'essai (royaume master) est créé par la CI avec `kc.sh bootstrap-admin
# service`, comme dans la procédure de reprise de infra/recette/README.md.
#
# Actions :
#   defaire   ramène le royaume fidju à son état d'avant les réglages de keycloak/demarrer.sh,
#             comme sur le serveur de recette avant cette version : client fidju-backoffice,
#             flux avec double facteur et rôle technique supprimés, rôle par défaut tel que
#             l'import le laisse ; compte d'amorçage `amorce` supprimé (comme après l'étape 7 de
#             la fiche de déploiement). Le redémarrage de Keycloak qui suit doit tout remettre.
#   verifier  contrôle par l'API d'administration les réglages du royaume fidju, puis rejoue la
#             connexion du back-office par le frontal, comme le navigateur :
#               - compte ADMIN et FLEET_MANAGER sans OTP : mot de passe, enrôlement OTP imposé,
#                 code, jeton (émetteur public, audience fidju-backend, azp fidju-backoffice,
#                 rôles du back-office seulement), accepté par le cœur ; une seconde connexion
#                 demande le code ; déconnexion avec retour vers le site ;
#               - compte DRIVER : aucun OTP demandé, jeton sans rôle, refusé par le cœur (403).
#             Les comptes d'essai sont supprimés à la fin.
# Outils : curl, jq, openssl, python3.
set -uo pipefail

action="${1:-}"
base="${2:-}"
admin="${3:-}"
client_service="${4:-}"
insecure=()
case "${5:-}" in
  '') ;;
  --insecure) insecure=(--insecure) ;;
  *)
    echo "option inconnue : $5" >&2
    exit 2
    ;;
esac
if [[ ! "$action" =~ ^(defaire|verifier)$ ]] || [[ ! "$base" =~ ^https://[a-z0-9.-]+$ ]] ||
  [[ ! "$admin" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+/auth$ ]] || [ -z "$client_service" ]; then
  echo "usage : printf '%s' \"\$SECRET\" | $0 defaire|verifier https://<domaine> http://localhost:8180/auth <client> [--insecure]" >&2
  exit 2
fi
secret="$(cat)"
[ -n "$secret" ] || {
  echo "secret du compte de service attendu sur l'entrée standard" >&2
  exit 2
}
hote="${base#https://}"
roles_back_office='["ADMIN","FLEET_MANAGER","OPERATOR","SUPPORT"]'

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() {
  printf '  [ÉCHEC]  %s\n' "$*"
  echecs=$((echecs + 1))
}
dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT

# --- API d'administration (adresse du tunnel) ------------------------------------------------
jeton_admin="$(curl --silent --show-error --max-time 20 --noproxy '*' \
  "$admin/realms/master/protocol/openid-connect/token" --data grant_type=client_credentials \
  --data-urlencode "client_id=$client_service" --data-urlencode "client_secret=$secret" |
  jq -r '.access_token // empty')"
[ -n "$jeton_admin" ] || {
  echo "jeton du compte de service $client_service refusé" >&2
  exit 1
}
api() { # méthode chemin [corps JSON]
  local corps=()
  [ -z "${3:-}" ] || corps=(--header 'Content-Type: application/json' --data "$3")
  curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" \
    --header "Authorization: Bearer $jeton_admin" "${corps[@]}" "$admin/admin/realms/$2"
}
id_client() { api GET "fidju/clients?clientId=$1" | jq -r '.[0].id // empty'; }

if [ "$action" = defaire ]; then
  printf 'Royaume fidju ramené à son état importé, compte amorce supprimé\n'
  id="$(id_client fidju-backoffice)"
  [ -z "$id" ] || api DELETE "fidju/clients/$id"
  api PUT fidju '{"browserFlow":"browser","directGrantFlow":"direct grant"}'
  for flux in fidju-navigateur-otp-back-office fidju-direct-otp-back-office; do
    fid="$(api GET fidju/authentication/flows | jq -r --arg a "$flux" '.[] | select(.alias == $a) | .id')"
    [ -z "$fid" ] || api DELETE "fidju/authentication/flows/$fid"
  done
  api DELETE fidju/roles/fidju-double-facteur
  # Rôle par défaut tel que l'import le laisse (Keycloak 26.7.5) : offline_access,
  # uma_authorization, et les rôles view-profile et manage-account du client account.
  api POST fidju/roles/default-roles-fidju/composites \
    "$(api GET fidju/roles/offline_access | jq -c '[., input]' - <(api GET fidju/roles/uma_authorization))"
  compte="$(id_client account)"
  api POST fidju/roles/default-roles-fidju/composites \
    "$(api GET "fidju/clients/$compte/roles/view-profile" |
      jq -c '[., input]' - <(api GET "fidju/clients/$compte/roles/manage-account"))"
  amorce="$(api GET 'master/users?username=amorce&exact=true' | jq -r '.[0].id // empty')"
  [ -z "$amorce" ] || api DELETE "master/users/$amorce"
  etat="$(api GET fidju | jq -r '.browserFlow')"
  if [ -z "$(id_client fidju-backoffice)" ] && [ "$etat" = browser ] &&
    [ -z "$(api GET 'master/users?username=amorce&exact=true' | jq -r '.[0].id // empty')" ]; then
    ok "royaume fidju sans client ni double facteur, compte amorce supprimé"
    exit 0
  fi
  ko "état d'avant les réglages non obtenu"
  exit 1
fi

# --- verifier : réglages par l'API d'administration ------------------------------------------
printf 'Royaume fidju : réglages du back-office (API d administration par %s)\n' "$admin"
id="$(id_client fidju-backoffice)"
client="$(api GET "fidju/clients/$id")"
if jq -e --arg b "$base" '.publicClient == true and .standardFlowEnabled == true
    and .implicitFlowEnabled == false and .directAccessGrantsEnabled == false
    and .serviceAccountsEnabled == false and .fullScopeAllowed == false
    and .attributes["pkce.code.challenge.method"] == "S256"
    and .redirectUris == [$b + "/*"] and .webOrigins == [$b]
    and .attributes["post.logout.redirect.uris"] == $b + "/*"
    and (.authenticationFlowBindingOverrides // {}) == {}
    and (.protocolMappers | length) == 1
    and ([.protocolMappers[] | select(.protocolMapper == "oidc-audience-mapper")
          | .config["included.custom.audience"]] == ["fidju-backend"])' <<<"$client" >/dev/null 2>&1; then
  ok "client fidju-backoffice : public, code + PKCE S256 seuls, retour $base/*, origine $base, audience fidju-backend seule, flux du royaume"
else
  ko "client fidju-backoffice absent ou mal réglé"
fi
if [ "$(api GET "fidju/clients/$id/scope-mappings/realm" | jq -c '[.[].name] | sort')" = "$roles_back_office" ]; then
  ok "client fidju-backoffice : portée limitée aux quatre rôles du back-office"
else
  ko "client fidju-backoffice : portée de rôles inattendue"
fi
# Portées de client : ni email (C67), ni portée facultative.
if [ "$(api GET "fidju/clients/$id/default-client-scopes" | jq -c '[.[].name] | sort')" = '["acr","basic","profile","roles","web-origins"]' ] &&
  [ "$(api GET "fidju/clients/$id/optional-client-scopes" | jq 'length')" = 0 ]; then
  ok "client fidju-backoffice : portées acr, basic, profile, roles, web-origins ; ni email, ni portée facultative"
else
  ko "client fidju-backoffice : portées de client inattendues"
fi
# Durées de session (C62, décision du product owner, PR #101) : 30 minutes sans activité,
# 10 heures au plus, réglées sur le client, sans dépasser celles du royaume (qui les bornent).
if jq -e '.attributes["client.session.idle.timeout"] == "1800" and .attributes["client.session.max.lifespan"] == "36000"' \
  <<<"$client" >/dev/null 2>&1 &&
  api GET fidju | jq -e '.ssoSessionIdleTimeout >= 1800 and .ssoSessionMaxLifespan >= 36000' >/dev/null 2>&1; then
  ok "client fidju-backoffice : sessions de 1800 s sans activité et de 36000 s au plus (royaume au moins égal)"
else
  ko "client fidju-backoffice : durées de session différentes de 1800 s et 36000 s, ou bornées plus bas par le royaume"
fi
if [ "$(api GET fidju/roles/default-roles-fidju/composites | jq 'length')" = 0 ]; then
  ok "rôle par défaut default-roles-fidju vide"
else
  ko "rôle par défaut default-roles-fidju non vide"
fi
porteurs="$(for r in ADMIN FLEET_MANAGER OPERATOR SUPPORT DRIVER PASSENGER TABLET; do
  api GET "fidju/roles/$r/composites" | jq -r --arg r "$r" 'if any(.[]; .name == "fidju-double-facteur") then $r else empty end'
done | jq -R . | jq -sc 'sort')"
if [ "$porteurs" = "$roles_back_office" ]; then
  ok "rôle technique fidju-double-facteur contenu dans les seuls rôles du back-office"
else
  ko "rôle technique fidju-double-facteur : porteurs inattendus ($porteurs)"
fi
royaume="$(api GET fidju)"
for type in browserFlow directGrantFlow; do
  flux="$(jq -r ".$type" <<<"$royaume")"
  executions="$(api GET "fidju/authentication/flows/$(jq -rn --arg f "$flux" '$f | @uri')/executions")"
  # Sous-flux du second facteur : le sous-flux parent de l'étape OTP (liste aplatie, dans l'ordre),
  # puis ses étapes, jusqu'à la première de niveau inférieur.
  sous_flux="$(jq -c '. as $e
    | ([range(0; $e | length) | select($e[.].providerId == "auth-otp-form" or $e[.].providerId == "direct-grant-validate-otp")] | first) as $i
    | $e[$i].level as $n
    | ([range(0; $i) | select($e[.].level == $n - 1)] | last) as $p
    | (([range($p + 1; $e | length) | select($e[.].level < $n)] | first) // ($e | length)) as $f
    | {flux: $e[$p], etapes: [$e[$p + 1:$f][] | select(.level == $n)]}' <<<"$executions" 2>/dev/null)"
  condition="$(jq -r '[.etapes[] | select(.providerId == "conditional-user-role")] | .[0].authenticationConfig // empty' <<<"$sous_flux" 2>/dev/null)"
  config="$( [ -z "$condition" ] || api GET "fidju/authentication/config/$condition")"
  if [[ "$flux" == fidju-* ]] && jq -e '.flux.requirement == "CONDITIONAL"
      and ([.etapes[] | select(.providerId == "auth-otp-form" or .providerId == "direct-grant-validate-otp") | .requirement] == ["REQUIRED"])
      and ([.etapes[] | select((.providerId // "" | startswith("conditional-")) and .requirement != "DISABLED") | [.providerId, .requirement]]
           == [["conditional-user-role", "REQUIRED"]])' <<<"$sous_flux" >/dev/null 2>&1 &&
    jq -e '.config.condUserRole == "fidju-double-facteur" and .config.negate == "false"' <<<"$config" >/dev/null 2>&1; then
    ok "flux $flux ($type) : OTP requis pour les rôles du back-office, seule condition"
  else
    ko "flux ${flux:-?} ($type) n'exige pas l'OTP pour les rôles du back-office"
  fi
done
if [ "$(api GET master/clients | jq '[.[] | select(.clientId | startswith("fidju-demarrage-"))] | length')" = 0 ]; then
  ok "aucun compte de service temporaire de démarrage restant dans le royaume master"
else
  ko "compte de service temporaire de démarrage restant dans le royaume master"
fi

# --- verifier : connexion par le frontal --------------------------------------------------------
pub() { curl --silent --show-error --max-time 20 --noproxy "$hote" "${insecure[@]}" "$@"; }
totp() { # secret, décalage en périodes de 30 s
  python3 -I -c '
import hashlib, hmac, struct, sys, time
cle = sys.argv[1].encode()
mac = hmac.new(cle, struct.pack(">Q", int(time.time()) // 30 + int(sys.argv[2])), hashlib.sha1).digest()
o = mac[-1] & 15
print("%06d" % ((struct.unpack(">I", mac[o:o + 4])[0] & 0x7FFFFFFF) % 1000000))
' "$1" "$2"
}
charge() { # partie centrale d'un JWT, en JSON
  python3 -I -c 'import base64, sys; p = sys.argv[1].split(".")[1]; print(base64.urlsafe_b64decode(p + "=" * (-len(p) % 4)).decode())' "$1"
}
action_de() { grep -o 'action="[^"]*"' <<<"$1" | head -n 1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g'; }

suffixe="$(openssl rand -hex 4)"
mdp="$(openssl rand -hex 16)"
creer_compte() { # nom, rôles (JSON)
  local uid
  api POST fidju/users "$(jq -nc --arg u "$1" --arg p "$mdp" '{username: $u, enabled: true,
    firstName: "Essai", lastName: "CI", email: ($u + "@exemple.invalid"), emailVerified: true,
    credentials: [{type: "password", value: $p, temporary: false}]}')"
  uid="$(api GET "fidju/users?username=$1&exact=true" | jq -r '.[0].id // empty')"
  api POST "fidju/users/$uid/role-mappings/realm" \
    "$(for r in $(jq -r '.[]' <<<"$2"); do api GET "fidju/roles/$r"; done | jq -sc .)"
  printf '%s' "$uid"
}
compte_bo="essai-bo-$suffixe"
compte_ch="essai-ch-$suffixe"
uid_bo="$(creer_compte "$compte_bo" '["ADMIN","FLEET_MANAGER"]')"
uid_ch="$(creer_compte "$compte_ch" '["DRIVER"]')"
if [ -z "$uid_bo" ] || [ -z "$uid_ch" ]; then ko "comptes d'essai non créés"; fi

# Début du flux : page de connexion du client fidju-backoffice, PKCE S256. Variables globales :
# verificateur, page (dernière page reçue), retour (dernière redirection).
debut() { # dossier de cookies
  verificateur="$(openssl rand -hex 32)"
  local defi
  defi="$(printf '%s' "$verificateur" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')"
  rm -f "$dossier/$1"
  page="$(pub --cookie-jar "$dossier/$1" --cookie "$dossier/$1" --get \
    "$base/auth/realms/fidju/protocol/openid-connect/auth" \
    --data-urlencode client_id=fidju-backoffice --data-urlencode "redirect_uri=$base/" \
    --data-urlencode response_type=code --data-urlencode scope=openid \
    --data-urlencode "state=$(openssl rand -hex 8)" \
    --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
}
envoyer() { # dossier de cookies, adresse, champs…
  local jar="$1" adresse="$2"
  shift 2
  page="$(pub --cookie-jar "$dossier/$jar" --cookie "$dossier/$jar" --dump-header "$dossier/entetes" "$adresse" "$@")"
  retour="$(sed -n 's/^[Ll]ocation: *//p' "$dossier/entetes" | tr -d '\r')"
  if [[ "$retour" == "$base/auth/realms/fidju/login-actions/"* ]]; then
    page="$(pub --cookie-jar "$dossier/$jar" --cookie "$dossier/$jar" "$retour")"
    retour=""
  fi
}
mot_de_passe() { # dossier de cookies, compte
  envoyer "$1" "$(action_de "$page")" --data-urlencode "username=$2" --data-urlencode "password=$mdp" --data credentialId=
}
echanger() { # code → réponse du point de jeton (même origine que le back-office)
  pub --dump-header "$dossier/entetes-jeton" "$base/auth/realms/fidju/protocol/openid-connect/token" \
    --header "Origin: $base" --data grant_type=authorization_code --data client_id=fidju-backoffice \
    --data-urlencode "code=$1" --data-urlencode "redirect_uri=$base/" --data-urlencode "code_verifier=$verificateur"
}
code_de() { sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' <<<"$1"; }

printf 'Connexion au back-office par %s\n' "$base"
# 1. Compte du back-office, sans OTP : enrôlement imposé après le mot de passe.
debut bo
mot_de_passe bo "$compte_bo"
secret_otp=""
if [[ "$retour" == "$base/"* ]]; then
  ko "compte ADMIN : mot de passe seul accepté, double facteur non exigé"
elif grep -q 'name="totpSecret"' <<<"$page"; then
  ok "compte ADMIN sans OTP : enrôlement OTP imposé après le mot de passe"
  secret_otp="$(grep -o 'name="totpSecret"[^>]*' <<<"$page" | sed -n 's/.*value="\([^"]*\)".*/\1/p')"
  [ -n "$secret_otp" ] || secret_otp="$(grep -o 'value="[^"]*"[^>]*name="totpSecret"' <<<"$page" | sed 's/^value="\([^"]*\)".*/\1/')"
  envoyer bo "$(action_de "$page")" --data-urlencode "totp=$(totp "$secret_otp" 0)" \
    --data-urlencode "totpSecret=$secret_otp" --data-urlencode userLabel=essai --data mode=
else
  ko "compte ADMIN : page inattendue après le mot de passe"
fi
jeton=""
code="$(code_de "$retour")"
if [ -n "$code" ] && [[ "$retour" == "$base/?"* ]]; then
  ok "compte ADMIN : retour vers $base/ avec un code, après l'OTP"
  reponse="$(echanger "$code")"
  jeton="$(jq -r '.access_token // empty' <<<"$reponse")"
  jeton_id="$(jq -r '.id_token // empty' <<<"$reponse")"
  # Durée du jeton de renouvellement : celle de la session sans activité (C62), au plus 1800 s.
  renouvellement="$(jq -r '.refresh_expires_in // 0' <<<"$reponse")"
  if [ "$renouvellement" -gt 1700 ] && [ "$renouvellement" -le 1800 ]; then
    ok "session du back-office : jeton de renouvellement valable ${renouvellement} s (30 minutes sans activité)"
  else
    ko "session du back-office : jeton de renouvellement valable ${renouvellement} s au lieu de 1800"
  fi
  if grep -qi "^access-control-allow-origin: $base" "$dossier/entetes-jeton"; then
    ok "point de jeton : origine $base admise (web origin du client)"
  else
    ko "point de jeton : origine $base non admise"
  fi
else
  ko "compte ADMIN : pas de retour vers le site après l'OTP (${retour%%\?*})"
fi
if [ -n "$jeton" ]; then
  if charge "$jeton" | jq -e --arg iss "$base/auth/realms/fidju" '
      .iss == $iss and .azp == "fidju-backoffice" and .typ == "Bearer"
      and ((.aud | if type == "array" then . else [.] end) | index("fidju-backend") != null)
      and ([(.realm_access.roles // [])[] | select(. != "fidju-double-facteur")] | sort) == ["ADMIN", "FLEET_MANAGER"]' >/dev/null; then
    # Le rôle technique du double facteur y figure aussi (portée étendue aux rôles contenus) :
    # le cœur l'ignore, ce que montre le contrôle suivant.
    ok "jeton : émetteur $base/auth/realms/fidju, audience fidju-backend, azp fidju-backoffice, rôles ADMIN et FLEET_MANAGER seuls"
  else
    ko "jeton inattendu : $(charge "$jeton" | jq -c '{iss, aud, azp, typ, roles: .realm_access.roles}')"
  fi
  # Le cœur accepte le jeton : authentifié et autorisé, la route d'essai n'existe pas (404).
  c="$(pub --output /dev/null --write-out '%{http_code}' --header "Authorization: Bearer $jeton" "$base/api/v1/essai-jeton")"
  if [ "$c" = 404 ]; then ok "cœur : jeton du back-office accepté (route inconnue : 404)"; else ko "cœur : jeton du back-office refusé ($c)"; fi
  c="$(pub --output /dev/null --write-out '%{http_code}' "$base/api/v1/essai-jeton")"
  if [ "$c" = 401 ]; then ok "cœur : requête sans jeton refusée (401)"; else ko "cœur : requête sans jeton ($c)"; fi
  # Déconnexion : retour vers le site (adresse de retour après déconnexion du client).
  envoyer bo "$base/auth/realms/fidju/protocol/openid-connect/logout" --get \
    --data-urlencode client_id=fidju-backoffice --data-urlencode "id_token_hint=$jeton_id" \
    --data-urlencode "post_logout_redirect_uri=$base/"
  if [[ "$retour" == "$base/"* ]]; then ok "déconnexion : retour vers $base/"; else ko "déconnexion : pas de retour vers le site (${retour:-aucun})"; fi
fi
# 2. Même compte, enrôlé : nouvelle session, le code est demandé après le mot de passe.
if [ -n "$secret_otp" ]; then
  debut bo2
  mot_de_passe bo2 "$compte_bo"
  if grep -q 'name="otp"' <<<"$page" && [[ "$retour" != "$base/"* ]]; then
    ok "compte ADMIN enrôlé : code OTP demandé après le mot de passe"
    envoyer bo2 "$(action_de "$page")" --data-urlencode "otp=$(totp "$secret_otp" 1)" --data credentialId=
    if [ -n "$(code_de "$retour")" ]; then ok "compte ADMIN enrôlé : connexion avec le code"; else ko "compte ADMIN enrôlé : code refusé"; fi
  else
    ko "compte ADMIN enrôlé : code OTP non demandé"
  fi
fi
# 3. Chauffeur : aucun OTP ; ses rôles ne passent pas par le client du back-office.
debut ch
mot_de_passe ch "$compte_ch"
code="$(code_de "$retour")"
if [ -n "$code" ] && [[ "$retour" == "$base/?"* ]]; then
  ok "compte DRIVER : aucun OTP demandé (ADR 0010)"
  jeton="$(echanger "$code" | jq -r '.access_token // empty')"
  if [ -n "$jeton" ] && [ "$(charge "$jeton" | jq -c '.realm_access.roles // []')" = '[]' ]; then
    ok "compte DRIVER : jeton du client fidju-backoffice sans aucun rôle"
  else
    ko "compte DRIVER : jeton absent ou porteur de rôles"
  fi
  c="$(pub --output /dev/null --write-out '%{http_code}' --header "Authorization: Bearer $jeton" "$base/api/v1/essai-jeton")"
  if [ "$c" = 403 ]; then ok "cœur : jeton sans rôle du back-office refusé (403)"; else ko "cœur : jeton sans rôle ($c)"; fi
else
  ko "compte DRIVER : connexion inattendue ($(grep -q 'name="totpSecret"\|name="otp"' <<<"$page" && echo 'OTP demandé' || echo "${retour%%\?*}"))"
fi

for uid in "$uid_bo" "$uid_ch"; do
  [ -z "$uid" ] || api DELETE "fidju/users/$uid"
done

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Connexion au back-office : complète, double facteur exigé pour les rôles du back-office.\n'
