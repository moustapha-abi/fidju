#!/bin/bash
# Initialisation de la base de développement FIDJU.
#
# Exécuté une seule fois par l'image PostgreSQL, au premier démarrage sur un volume vide,
# après les scripts de l'image (000_* : extension timescaledb dans `template1` et dans `fidju`).
#
# - Extensions `postgis` et `timescaledb` créées dans `fidju` : elles exigent un superutilisateur,
#   les rôles du cœur ne peuvent pas les créer eux-mêmes. Les migrations Flyway du cœur peuvent
#   garder un `CREATE EXTENSION IF NOT EXISTS`, sans effet ici.
# - Les rôles du cœur (fidju_migration, fidju_app) et le schéma `fidju` ne sont pas créés ici :
#   le service `postgres-roles` s'en charge à chaque démarrage (recette/postgres/roles-coeur.sh,
#   même script que la recette).
# - Rôle et base `keycloak`, séparés des données métier. La base part de `template0`, pour ne pas
#   hériter des extensions TimescaleDB installées dans `template1`.
#
# Les mots de passe arrivent par l'environnement (`.env.example`, surchargé par `.env`) et passent
# à psql comme variables, jamais dans le texte SQL.
set -euo pipefail

: "${POSTGRES_DB:?POSTGRES_DB manquant}"
: "${KC_DB_PASSWORD:?KC_DB_PASSWORD manquant (voir infra/.env.example)}"

psql_admin=(psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --no-password --no-psqlrc)

"${psql_admin[@]}" --dbname postgres \
  --set kc_password="${KC_DB_PASSWORD}" <<'EOSQL'
CREATE ROLE keycloak LOGIN PASSWORD :'kc_password';
CREATE DATABASE keycloak OWNER keycloak TEMPLATE template0 ENCODING 'UTF8';
-- Seul son propriétaire se connecte à la base keycloak (les rôles du cœur n'y ont pas accès).
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
EOSQL

"${psql_admin[@]}" --dbname "${POSTGRES_DB}" --set app_db="${POSTGRES_DB}" <<'EOSQL'
CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS postgis;
-- Connexion fermée aux autres rôles (dont keycloak) ; roles-coeur.sh l'ouvre aux rôles du cœur.
REVOKE ALL ON DATABASE :"app_db" FROM PUBLIC;
EOSQL

echo "FIDJU : rôle et base keycloak, extensions postgis et timescaledb prêts."
