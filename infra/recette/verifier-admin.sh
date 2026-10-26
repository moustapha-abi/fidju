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
#   4. appel de l'API d'administration avec ce jeton.
# Sert en CI (compte d'amorçage) et sur le serveur, au besoin. Outils : curl, jq, openssl.
set -uo pipefail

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
  retour="$(http --output /dev/null --write-out '%{redirect_url}' "$action" \
    --data-urlencode "username=$compte" --data-urlencode "password=$mot_de_passe" --data credentialId=)"
  code="$(sed -n 's/.*[?&#]code=\([^&]*\).*/\1/p' <<<"$retour")"
  if [ -n "$code" ] && [[ "$retour" == "$console"* ]]; then
    ok "connexion acceptée, retour vers la console"
  else
    ko "connexion refusée ou retour inattendu (${retour%%\?*})"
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
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Connexion à la console par le tunnel : complète.\n'
