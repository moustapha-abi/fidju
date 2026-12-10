#!/usr/bin/env bash
# Connexion de bout en bout à la console d'administration Keycloak par le tunnel SSH.
#
# Usage (mot de passe sur l'entrée standard, jamais en argument) :
#   printf '%s' "$MOT_DE_PASSE" | infra/recette/verifier-admin.sh http://localhost:8180/auth <compte>
#
# Rejoue ce que fait le navigateur avec la console :
#   1. la page de la console déclare l'adresse du tunnel pour son client OIDC (serverBaseUrl) ;
#   2. la découverte OIDC du royaume master, lue par le tunnel, annonce l'émetteur du tunnel ;
#   3. flux par code d'autorisation avec PKCE du client security-admin-console : page de
#      connexion, envoi du formulaire, code, échange contre un jeton ;
#   4. appel de l'API d'administration avec ce jeton : royaume fidju, clients fidju-tablette-*
#      (infra/scripts/controler-clients-tablette.sh), réglages du royaume master.
# Sert en CI (compte d'amorçage) et sur le serveur, au besoin. Outils : curl, jq, openssl.
set -uo pipefail
# shellcheck source=SCRIPTDIR/../scripts/controler-clients-tablette.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")/../scripts" && pwd)/controler-clients-tablette.sh"

base="${1:-}"
compte="${2:-}"
if [[ ! "$base" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+/auth$ ]] || [ -z "$compte" ]; then
  echo "usage : printf '%s' \"\$MOT_DE_PASSE\" | $0 http://localhost:8180/auth <compte>" >&2
  exit 2
fi
mot_de_passe="$(cat)"
[ -n "$mot_de_passe" ] || {
  echo "mot de passe attendu sur l'entrée standard" >&2
  exit 2
}

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() {
  printf '  [ÉCHEC]  %s\n' "$*"
  echecs=$((echecs + 1))
}
dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT
http() { curl --silent --show-error --max-time 20 --noproxy '*' --cookie-jar "$dossier/cookies" --cookie "$dossier/cookies" "$@"; }

printf "Console d'administration par %s\n" "$base"
console="$base/admin/master/console/"

# Le royaume master est réglé par keycloak/demarrer.sh peu après que Keycloak est prêt : attente
# jusqu'à FIDJU_VERIFIER_DELAI secondes (120 par défaut).
fin=$((SECONDS + ${FIDJU_VERIFIER_DELAI:-120}))
until [ "$(http "$base/realms/master/.well-known/openid-configuration" | jq -r '.issuer // empty' 2>/dev/null)" = "$base/realms/master" ]; do
  [ "$SECONDS" -lt "$fin" ] || break
  sleep 3
done

page="$(http "$console")"
serveur="$(grep -o '"serverBaseUrl": *"[^"]*"' <<<"$page" | sed 's/.*"\([^"]*\)"$/\1/')"
if [ "$serveur" = "$base" ]; then
  ok "client OIDC de la console : $serveur"
else
  ko "client OIDC de la console sur ${serveur:-?} au lieu de $base"
fi

emetteur="$(http "$base/realms/master/.well-known/openid-configuration" | jq -r '.issuer // empty' 2>/dev/null)"
if [ "$emetteur" = "$base/realms/master" ]; then
  ok "royaume master : émetteur $emetteur"
else
  ko "royaume master : émetteur ${emetteur:-?} au lieu de $base/realms/master"
fi

# Flux de la console : code d'autorisation avec PKCE (S256).
verificateur="$(openssl rand -hex 32)"
defi="$(printf '%s' "$verificateur" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')"
etat="$(openssl rand -hex 8)"
connexion="$(http --get "$base/realms/master/protocol/openid-connect/auth" \
  --data-urlencode client_id=security-admin-console \
  --data-urlencode "redirect_uri=$console" \
  --data-urlencode response_type=code --data-urlencode scope=openid \
  --data-urlencode "state=$etat" \
  --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
action="$(grep -o 'action="[^"]*"' <<<"$connexion" | head -n 1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g')"
code=""
if [[ "$action" == "$base/"* ]]; then
  ok "page de connexion servie par le tunnel"
  # Mot de passe seul : le flux doit exiger le double facteur, jamais rendre la main à la console.
  etape="$(http --dump-header "$dossier/entetes" "$action" \
    --data-urlencode "username=$compte" --data-urlencode "password=$mot_de_passe" --data credentialId=)"
  retour="$(sed -n 's/^[Ll]ocation: *//p' "$dossier/entetes" | tr -d '\r')"
  # Action requise (enrôlement OTP) : Keycloak redirige vers la page de l'action.
  if [[ "$retour" == "$base/realms/master/login-actions/"* ]]; then
    etape="$(http "$retour")"
  fi
  if [[ "$retour" == "$console"* ]]; then
    ko "mot de passe seul accepté : le double facteur n'est pas exigé par le flux"
  elif grep -q 'name="totpSecret"' <<<"$etape"; then
    ok "double facteur exigé par le flux : enrôlement OTP demandé"
    # Enrôlement, comme une application d'authentification : TOTP (HMAC-SHA1, 6 chiffres, 30 s,
    # politique par défaut du royaume master) calculé sur le secret proposé par la page.
    secret="$(grep -o 'name="totpSecret"[^>]*' <<<"$etape" | sed -n 's/.*value="\([^"]*\)".*/\1/p')"
    [ -n "$secret" ] || secret="$(grep -o 'value="[^"]*"[^>]*name="totpSecret"' <<<"$etape" | sed 's/^value="\([^"]*\)".*/\1/')"
    action_otp="$(grep -o 'action="[^"]*"' <<<"$etape" | head -n 1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g')"
    otp="$(python3 -I -c '
import hashlib, hmac, struct, sys, time
cle = sys.argv[1].encode()
mac = hmac.new(cle, struct.pack(">Q", int(time.time()) // 30), hashlib.sha1).digest()
o = mac[-1] & 15
print("%06d" % ((struct.unpack(">I", mac[o:o + 4])[0] & 0x7FFFFFFF) % 1000000))
' "$secret")"
    retour="$(http --output /dev/null --write-out '%{redirect_url}' "$action_otp" \
      --data-urlencode "totp=$otp" --data-urlencode "totpSecret=$secret" \
      --data-urlencode userLabel=verification --data mode=)"
  elif grep -q 'name="otp"' <<<"$etape"; then
    ok "double facteur exigé par le flux : code OTP demandé (compte déjà enrôlé)"
    ko "connexion complète impossible ici sans le code du compte : lancer ce contrôle avec un compte non enrôlé"
    retour=""
  else
    ko "connexion refusée ou page inattendue après le mot de passe"
    retour=""
  fi
  code="$(sed -n 's/.*[?&#]code=\([^&]*\).*/\1/p' <<<"$retour")"
  if [ -n "$code" ] && [[ "$retour" == "$console"* ]]; then
    ok "connexion acceptée après le double facteur, retour vers la console"
  elif [ -n "$retour" ]; then
    ko "retour inattendu après le double facteur (${retour%%\?*})"
  fi
else
  ko "formulaire de connexion absent ou hors du tunnel (${action%%\?*})"
fi

jeton=""
if [ -n "$code" ]; then
  jeton="$(http "$base/realms/master/protocol/openid-connect/token" \
    --data grant_type=authorization_code --data client_id=security-admin-console \
    --data-urlencode "code=$code" --data-urlencode "redirect_uri=$console" \
    --data-urlencode "code_verifier=$verificateur" | jq -r '.access_token // empty' 2>/dev/null)"
  if [ -n "$jeton" ]; then ok "jeton de la console obtenu"; else ko "échange du code refusé"; fi
fi

if [ -n "$jeton" ]; then
  royaume="$(http --header "Authorization: Bearer $jeton" "$base/admin/realms/fidju" | jq -r '.realm // empty' 2>/dev/null)"
  if [ "$royaume" = fidju ]; then
    ok "API d'administration : royaume fidju lu"
  else
    ko "API d'administration : lecture du royaume fidju refusée"
  fi

  # Clients de tablette du royaume DÉPLOYÉ (ADR 0055 point 70, issue #523) : aucun public, à connexion
  # directe ou à portée de rôles complète, y compris ceux créés après l'import.
  clients="$(http --header "Authorization: Bearer $jeton" "$base/admin/realms/fidju/$REQUETE_CLIENTS_TABLETTE")"
  if ecarts="$(ecarts_clients_tablette <<<"$clients" 2>/dev/null)"; then
    if [ -z "$ecarts" ]; then
      ok "clients fidju-tablette-* du royaume déployé : ni public, ni connexion directe, portée limitée"
    else
      while IFS= read -r ecart; do ko "$ecart"; done <<<"$ecarts"
    fi
  else
    ko "clients du royaume fidju : liste illisible, clients fidju-tablette-* non contrôlés"
  fi

  # Réglages du royaume master (C38) : blocage après échecs, OTP requis dans les deux flux.
  master="$(http --header "Authorization: Bearer $jeton" "$base/admin/realms/master")"
  if jq -e '.bruteForceProtected == true and .permanentLockout == false and .failureFactor <= 5' <<<"$master" >/dev/null 2>&1; then
    ok "royaume master : blocage temporaire après $(jq -r .failureFactor <<<"$master") échecs"
  else
    ko "royaume master : blocage après échecs absent"
  fi
  for type in browserFlow directGrantFlow; do
    flux="$(jq -r ".$type // empty" <<<"$master")"
    executions="$(http --header "Authorization: Bearer $jeton" \
      "$base/admin/realms/master/authentication/flows/$(jq -rn --arg f "$flux" '$f | @uri')/executions")"
    if jq -e '([.[] | select(.providerId == "auth-otp-form" or .providerId == "direct-grant-validate-otp")
                 | .requirement] == ["REQUIRED"])
              and ([.[] | select(.requirement == "CONDITIONAL")] | length == 0)
              and ([.[] | select((.providerId // "") | startswith("conditional-")) | select(.requirement != "DISABLED")] | length == 0)' \
      <<<"$executions" >/dev/null 2>&1; then
      ok "royaume master : flux $flux ($type), OTP requis sans condition"
    else
      ko "royaume master : flux ${flux:-?} ($type) n'exige pas l'OTP"
    fi
  done
fi

# Connexion directe par mot de passe (admin-cli) sans code : refusée.
direct="$(http "$base/realms/master/protocol/openid-connect/token" --data grant_type=password \
  --data client_id=admin-cli --data-urlencode "username=$compte" --data-urlencode "password=$mot_de_passe" |
  jq -r '.access_token // empty' 2>/dev/null)"
if [ -z "$direct" ]; then
  ok "connexion directe par mot de passe sans OTP : refusée"
else
  ko "connexion directe par mot de passe sans OTP : acceptée"
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Connexion à la console par le tunnel : complète.\n'
