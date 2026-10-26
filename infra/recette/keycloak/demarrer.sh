#!/bin/bash
# Démarrage de Keycloak en recette (service `keycloak` de infra/recette/compose.yaml).
#
# 1. Keycloak ne lit pas ses mots de passe dans des fichiers : ce script les lit dans les secrets
#    Docker (/run/secrets), les exporte pour le seul processus Keycloak, puis le lance en mode
#    production. Ils n'apparaissent ni dans compose.yaml, ni dans .env, ni dans `docker inspect`.
# 2. --import-realm : le royaume `fidju` (keycloak/realm-fidju-recette.json) est importé s'il
#    n'existe pas encore dans la base ; un royaume existant n'est jamais écrasé.
# 3. Royaume master (administration), réglé une fois Keycloak prêt, avec le compte d'amorçage :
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
#    Ces réglages sont enregistrés en base. L'URL frontale est posée en dernier : un royaume
#    master qui l'annonce a reçu tous les réglages, et les démarrages suivants n'y touchent plus
#    (le compte d'amorçage aura été supprimé). Le royaume fidju garde l'adresse publique.
#
# Variables d'essai hors conteneur (valeurs par défaut : celles de l'image) : KC_HOME,
# FIDJU_SECRETS_MOUNT, KC_HTTP_PORT.
set -euo pipefail

kc_home="${KC_HOME:-/opt/keycloak}"
secrets_mount="${FIDJU_SECRETS_MOUNT:-/run/secrets}"
url_interne="http://localhost:${KC_HTTP_PORT:-8080}${KC_HTTP_RELATIVE_PATH:-}"
url_admin="${KC_HOSTNAME_ADMIN:?KC_HOSTNAME_ADMIN manquant}"
readonly flux_navigateur=fidju-navigateur-otp
readonly flux_direct=fidju-direct-otp

lire_secret() {
  local fichier="$secrets_mount/$1"
  if [ ! -s "$fichier" ]; then
    echo "Secret manquant ou vide : $fichier (voir infra/scripts/preparer-deploiement.sh)." >&2
    return 1
  fi
  printf '%s' "$(<"$fichier")"
}

journal() { printf '[fidju-keycloak] %s\n' "$*"; }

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

# Copie le flux $1 sous le nom $2 (s'il n'existe pas), puis y rend l'OTP obligatoire : sous-flux
# conditionnel et OTP en « REQUIRED », conditions désactivées, autres seconds facteurs
# (WebAuthn, codes de secours) laissés désactivés.
flux_otp_exige() {
  local source="$1" copie="$2" executions id exigence fournisseur priorite cible
  if ! kc get authentication/flows -r master --fields alias --format csv --noquotes | grep -qx "$copie"; then
    kc create "authentication/flows/${source// /%20}/copy" -r master -s "newName=$copie" >/dev/null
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

kc() { "$kc_home/bin/kcadm.sh" "$@" --config "$cfg"; }

regler_master() {
  local i
  for i in $(seq 1 180); do
    if (pret) 2>/dev/null; then break; fi
    [ "$i" -lt 180 ] || { journal "Keycloak non prêt après 15 minutes : royaume master non réglé."; return 0; }
    sleep 5
  done
  if [ "$( (emetteur_master) 2>/dev/null)" = "$url_admin/realms/master" ]; then
    journal "royaume master déjà réglé (OTP exigé, blocage après échecs, adresse du tunnel)."
    return 0
  fi
  cfg="$(mktemp)"
  # Mot de passe par variable d'environnement de kcadm, jamais sur la ligne de commande.
  if KC_CLI_PASSWORD="$KC_BOOTSTRAP_ADMIN_PASSWORD" "$kc_home/bin/kcadm.sh" config credentials \
    --config "$cfg" --server "$url_interne" --realm master \
    --user "${KC_BOOTSTRAP_ADMIN_USERNAME:?}" >/dev/null 2>&1 &&
    flux_otp_exige browser "$flux_navigateur" 2>/dev/null &&
    flux_otp_exige "direct grant" "$flux_direct" 2>/dev/null &&
    kc update realms/master -s "browserFlow=$flux_navigateur" -s "directGrantFlow=$flux_direct" \
      -s bruteForceProtected=true -s permanentLockout=false -s failureFactor=5 >/dev/null 2>&1 &&
    kc update realms/master -s "attributes.frontendUrl=$url_admin" >/dev/null 2>&1; then
    journal "royaume master réglé : OTP exigé par le flux, blocage après 5 échecs, adresse du tunnel ($url_admin)."
  else
    journal "ATTENTION : réglage du royaume master incomplet (compte d'amorçage absent ?). Voir infra/recette/README.md."
  fi
  rm -f "$cfg"
}

KC_DB_PASSWORD="$(lire_secret keycloak_db_password)"
KC_BOOTSTRAP_ADMIN_PASSWORD="$(lire_secret keycloak_admin_password)"
export KC_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD

cfg=""
regler_master &

exec "$kc_home/bin/kc.sh" start --import-realm
