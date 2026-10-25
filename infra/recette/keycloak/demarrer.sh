#!/bin/bash
# Démarrage de Keycloak en recette (service `keycloak` de infra/recette/compose.yaml).
#
# Keycloak ne lit pas ses mots de passe dans des fichiers : ce script les lit dans les secrets
# Docker (/run/secrets), les exporte pour le seul processus Keycloak, puis le lance en mode
# production. Ils n'apparaissent ni dans compose.yaml, ni dans .env, ni dans `docker inspect`.
#
# --import-realm : le royaume `fidju` (keycloak/realm-fidju-recette.json) est importé s'il
# n'existe pas encore dans la base ; un royaume existant n'est jamais écrasé.
set -euo pipefail

lire_secret() {
  local fichier="/run/secrets/$1"
  if [ ! -s "$fichier" ]; then
    echo "Secret manquant ou vide : $fichier (voir infra/scripts/preparer-deploiement.sh)." >&2
    return 1
  fi
  printf '%s' "$(<"$fichier")"
}

KC_DB_PASSWORD="$(lire_secret keycloak_db_password)"
KC_BOOTSTRAP_ADMIN_PASSWORD="$(lire_secret keycloak_admin_password)"
export KC_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD

exec /opt/keycloak/bin/kc.sh start --import-realm
