#!/bin/bash
# Initialisation de la base de recette FIDJU.
#
# Exécuté une seule fois par l'image PostgreSQL, au premier démarrage sur un volume vide.
#
# - Extensions `postgis` et `timescaledb` dans la base `fidju` (elles exigent un superutilisateur).
# - Rôle et base `keycloak`, séparés des données métier ; seule son propriétaire se connecte à la
#   base `keycloak` (REVOKE ALL ... FROM PUBLIC, R16).
# - Les deux rôles du cœur prévus par R16 (fidju_migration, propriétaire du schéma `fidju` pour
#   les migrations Flyway ; fidju_app, rôle d'exécution limité aux données) ne sont pas créés
#   ici : ce script ne joue qu'une fois. Le service ponctuel `postgres-roles` les crée ou les met
#   à jour à chaque déploiement (postgres/roles-coeur.sh), sur un volume neuf comme existant.
#
# Le mot de passe du rôle `keycloak` est lu dans le secret Docker et passé à psql comme variable,
# jamais dans le texte SQL ni dans l'environnement du conteneur.
set -euo pipefail

: "${POSTGRES_DB:?POSTGRES_DB manquant}"
kc_secret=/run/secrets/keycloak_db_password
if [ ! -s "$kc_secret" ]; then
  echo "Secret manquant ou vide : $kc_secret" >&2
  exit 1
fi

psql_admin=(psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --no-password --no-psqlrc)

"${psql_admin[@]}" --dbname postgres --set kc_password="$(<"$kc_secret")" <<'EOSQL'
CREATE ROLE keycloak LOGIN PASSWORD :'kc_password';
CREATE DATABASE keycloak OWNER keycloak TEMPLATE template0 ENCODING 'UTF8';
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
EOSQL

"${psql_admin[@]}" --dbname "${POSTGRES_DB}" --set app_db="${POSTGRES_DB}" <<'EOSQL'
CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS postgis;
REVOKE ALL ON DATABASE :"app_db" FROM PUBLIC;
EOSQL

echo "FIDJU recette : rôle et base keycloak, extensions postgis et timescaledb prêts."
