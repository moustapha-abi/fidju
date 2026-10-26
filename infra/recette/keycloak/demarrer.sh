#!/bin/bash
# Démarrage de Keycloak en recette (service `keycloak` de infra/recette/compose.yaml).
#
# 1. Keycloak ne lit pas ses mots de passe dans des fichiers : ce script les lit dans les secrets
#    Docker (/run/secrets), les exporte pour le seul processus Keycloak, puis le lance en mode
#    production. Ils n'apparaissent ni dans compose.yaml, ni dans .env, ni dans `docker inspect`.
# 2. --import-realm : le royaume `fidju` (keycloak/realm-fidju-recette.json) est importé s'il
#    n'existe pas encore dans la base ; un royaume existant n'est jamais écrasé.
# 3. Royaume master servi à l'adresse du tunnel SSH. Keycloak 26 initialise le client OIDC de la
#    console d'administration avec l'URL frontale du royaume master (`serverBaseUrl`), et non avec
#    KC_HOSTNAME_ADMIN : sans réglage, la connexion à la console passerait par
#    https://<domaine>/auth/realms/master, que le frontal refuse (404). L'attribut `frontendUrl`
#    du royaume master (HostnameV2Provider : il l'emporte sur KC_HOSTNAME pour ce royaume seul)
#    est donc réglé sur KC_HOSTNAME_ADMIN, une fois Keycloak prêt. Le réglage est enregistré en
#    base : il n'est fait qu'au premier démarrage, avec le compte d'amorçage ; aux démarrages
#    suivants il est contrôlé et laissé tel quel. Le royaume fidju garde l'adresse publique.
#
# Variables d'essai hors conteneur (valeurs par défaut : celles de l'image) : KC_HOME,
# FIDJU_SECRETS_MOUNT, KC_HTTP_PORT.
set -euo pipefail

kc_home="${KC_HOME:-/opt/keycloak}"
secrets_mount="${FIDJU_SECRETS_MOUNT:-/run/secrets}"
url_interne="http://localhost:${KC_HTTP_PORT:-8080}${KC_HTTP_RELATIVE_PATH:-}"
url_admin="${KC_HOSTNAME_ADMIN:?KC_HOSTNAME_ADMIN manquant}"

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

regler_master() {
  local i cfg
  for i in $(seq 1 180); do
    if (pret) 2>/dev/null; then break; fi
    [ "$i" -lt 180 ] || { journal "Keycloak non prêt après 15 minutes : royaume master non réglé."; return 0; }
    sleep 5
  done
  if [ "$( (emetteur_master) 2>/dev/null)" = "$url_admin/realms/master" ]; then
    journal "royaume master déjà servi à l'adresse du tunnel ($url_admin)."
    return 0
  fi
  cfg="$(mktemp)"
  # Mot de passe par variable d'environnement de kcadm, jamais sur la ligne de commande.
  if KC_CLI_PASSWORD="$KC_BOOTSTRAP_ADMIN_PASSWORD" "$kc_home/bin/kcadm.sh" config credentials \
    --config "$cfg" --server "$url_interne" --realm master \
    --user "${KC_BOOTSTRAP_ADMIN_USERNAME:?}" >/dev/null 2>&1 &&
    "$kc_home/bin/kcadm.sh" update realms/master --config "$cfg" \
      -s "attributes.frontendUrl=$url_admin" >/dev/null 2>&1; then
    journal "royaume master servi à l'adresse du tunnel ($url_admin)."
  else
    journal "ATTENTION : royaume master non réglé (compte d'amorçage absent ?). Voir infra/recette/README.md."
  fi
  rm -f "$cfg"
}

KC_DB_PASSWORD="$(lire_secret keycloak_db_password)"
KC_BOOTSTRAP_ADMIN_PASSWORD="$(lire_secret keycloak_admin_password)"
export KC_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD

regler_master &

exec "$kc_home/bin/kc.sh" start --import-realm
