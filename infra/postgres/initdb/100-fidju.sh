#!/bin/bash
# Initialisation de la base de développement FIDJU.
#
# Exécuté une seule fois par l'image PostgreSQL, au premier démarrage sur un volume vide,
# après les scripts de l'image (000_* : extension timescaledb dans `template1` et dans `fidju`).
#
# - Rôle applicatif `fidju`, propriétaire de la base `fidju`, sans privilège de superutilisateur.
# - Extensions `postgis` et `timescaledb` créées dans `fidju` : elles exigent un superutilisateur,
#   le rôle applicatif ne peut pas les créer lui-même. Les migrations Flyway du cœur peuvent
#   garder un `CREATE EXTENSION IF NOT EXISTS`, sans effet ici.
# - Rôle et base `keycloak`, séparés des données métier. La base part de `template0`, pour ne pas
#   hériter des extensions TimescaleDB installées dans `template1`.
#
# Les mots de passe arrivent par l'environnement (`.env.example`, surchargé par `.env`) et passent
# à psql comme variables, jamais dans le texte SQL.
set -euo pipefail

: "${POSTGRES_DB:?POSTGRES_DB manquant}"
: "${FIDJU_DB_PASSWORD:?FIDJU_DB_PASSWORD manquant (voir infra/.env.example)}"
: "${KC_DB_PASSWORD:?KC_DB_PASSWORD manquant (voir infra/.env.example)}"

psql_admin=(psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --no-password --no-psqlrc)

"${psql_admin[@]}" --dbname postgres \
  --set app_password="${FIDJU_DB_PASSWORD}" \
  --set kc_password="${KC_DB_PASSWORD}" \
  --set app_db="${POSTGRES_DB}" <<'EOSQL'
CREATE ROLE fidju LOGIN PASSWORD :'app_password';
ALTER DATABASE :"app_db" OWNER TO fidju;

CREATE ROLE keycloak LOGIN PASSWORD :'kc_password';
CREATE DATABASE keycloak OWNER keycloak TEMPLATE template0 ENCODING 'UTF8';
-- Seul son propriétaire se connecte à la base keycloak (le rôle fidju n'y a pas accès).
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
EOSQL

"${psql_admin[@]}" --dbname "${POSTGRES_DB}" --set app_db="${POSTGRES_DB}" <<'EOSQL'
CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS postgis;
-- Le schéma public appartient au propriétaire de la base (PostgreSQL 15 et plus) : le rôle
-- applicatif y crée ses tables. Les autres rôles (dont keycloak) ne peuvent pas s'y connecter.
REVOKE ALL ON DATABASE :"app_db" FROM PUBLIC;
EOSQL

echo "FIDJU : rôles fidju et keycloak, base keycloak, extensions postgis et timescaledb prêts."
