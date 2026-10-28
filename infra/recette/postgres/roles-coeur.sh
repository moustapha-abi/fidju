#!/bin/bash
# Rôles PostgreSQL du cœur dans la base `fidju` (R16, issue #53 ; story L1-FLT-01, issue #85).
#
# Lancé par le service ponctuel `postgres-roles`, à chaque `docker compose up`, une fois PostgreSQL
# en bonne santé : en recette (infra/recette/compose.yaml, donc à chaque déploiement) comme en
# développement (infra/docker-compose.yml). Le même script sert pour un volume neuf et pour un
# volume existant : il est idempotent (rôles créés s'ils manquent, mots de passe remis à jour,
# droits réappliqués).
#
#   fidju_migration  propriétaire du schéma `fidju`, seul à y créer, modifier ou supprimer des
#                    objets : utilisé par les migrations Flyway, et par elles seules ;
#   fidju_app        rôle d'exécution du cœur : SELECT, INSERT, UPDATE, DELETE sur les tables du
#                    schéma, USAGE et SELECT sur ses séquences, aucun droit de créer ou de
#                    supprimer un objet. Les droits sur les tables que Flyway créera plus tard
#                    viennent de `ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration`.
#
# Les extensions `postgis` et `timescaledb` restent créées par le superutilisateur (scripts
# d'initialisation), dans le schéma `public` : les deux rôles cherchent dans `fidju`, puis
# `public` (search_path), pour les types et fonctions PostGIS. Personne ne crée d'objet dans
# `public` (REVOKE CREATE ... FROM PUBLIC).
#
# Mots de passe : lus dans les secrets Docker /run/secrets/<nom> (recette), à défaut dans une
# variable (développement, valeurs publiques). Ils passent à psql par l'environnement de ce seul
# processus (FIDJU_PSQL_MDP_*), lu par `\getenv` (psql 15 ou plus ; l'image fournit psql 17) :
# jamais en argument de commande (visible dans `ps`), jamais dans le texte du script. La session
# coupe la journalisation des instructions (log_statement, log_min_error_statement,
# log_min_duration_statement) : les ALTER ROLE ... PASSWORD n'arrivent pas dans les journaux du
# serveur. Le mot de passe du superutilisateur va dans un fichier pgpass temporaire, effacé à la
# sortie.
#
#   secret Docker               variable de repli (développement)
#   postgres_password           POSTGRES_PASSWORD
#   fidju_db_migration_password FIDJU_DB_MIGRATION_PASSWORD
#   fidju_db_app_password       FIDJU_DB_APP_PASSWORD
#
# Connexion : variables libpq du service (PGHOST, PGUSER, PGDATABASE).
set -euo pipefail

: "${PGHOST:?PGHOST manquant}"
: "${PGUSER:?PGUSER manquant}"
: "${PGDATABASE:?PGDATABASE manquant}"

# Valeur d'un secret : fichier /run/secrets/$1, sinon variable $2. Échec si aucun ou vide.
lire_secret() {
  local fichier="/run/secrets/$1" valeur=""
  if [ -e "$fichier" ]; then
    valeur="$(<"$fichier")"
  elif [ -n "${!2:-}" ]; then
    valeur="${!2}"
  fi
  if [ -z "$valeur" ]; then
    echo "[roles-coeur] secret manquant ou vide : $fichier (ou variable $2)" >&2
    return 1
  fi
  printf '%s' "$valeur"
}

mdp_super="$(lire_secret postgres_password POSTGRES_PASSWORD)"
mdp_migration="$(lire_secret fidju_db_migration_password FIDJU_DB_MIGRATION_PASSWORD)"
mdp_app="$(lire_secret fidju_db_app_password FIDJU_DB_APP_PASSWORD)"

PGPASSFILE="$(mktemp)"
export PGPASSFILE
trap 'rm -f "$PGPASSFILE"' EXIT
# Format pgpass : « \ » et « : » s'échappent par « \ ».
printf '*:*:*:%s:%s\n' "$PGUSER" "$(printf '%s' "$mdp_super" | sed 's/[\\:]/\\&/g')" >"$PGPASSFILE"
chmod 0600 "$PGPASSFILE"
unset mdp_super

# Attente courte : la santé du service postgres est déjà exigée par depends_on.
for _ in $(seq 1 30); do
  pg_isready --quiet && break
  sleep 1
done

# Mots de passe dans l'environnement du seul processus psql, pas dans ses arguments.
FIDJU_PSQL_MDP_MIGRATION="$mdp_migration" FIDJU_PSQL_MDP_APP="$mdp_app" \
  psql --no-psqlrc --quiet -v ON_ERROR_STOP=1 \
  --set app_db="$PGDATABASE" <<'EOSQL'
-- Session en superutilisateur : aucune instruction de ce script dans les journaux du serveur
-- (ni journalisation des instructions, ni texte d'une instruction en erreur, ni durée).
SET log_statement = 'none';
SET log_min_error_statement = 'panic';
SET log_min_duration_statement = -1;
SET client_min_messages = warning;

\getenv mdp_migration FIDJU_PSQL_MDP_MIGRATION
\getenv mdp_app FIDJU_PSQL_MDP_APP
-- Variable absente : arrêt avec erreur (ON_ERROR_STOP), avant toute modification.
\if :{?mdp_migration}
\else
  DO $$ BEGIN RAISE EXCEPTION '[roles-coeur] FIDJU_PSQL_MDP_MIGRATION absent de l''environnement de psql'; END $$;
\endif
\if :{?mdp_app}
\else
  DO $$ BEGIN RAISE EXCEPTION '[roles-coeur] FIDJU_PSQL_MDP_APP absent de l''environnement de psql'; END $$;
\endif

-- Rôles, créés s'ils manquent ; attributs et mots de passe remis à jour à chaque passage.
SELECT 'CREATE ROLE fidju_migration' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'fidju_migration') \gexec
SELECT 'CREATE ROLE fidju_app' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'fidju_app') \gexec
ALTER ROLE fidju_migration WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS INHERIT PASSWORD :'mdp_migration';
ALTER ROLE fidju_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS INHERIT PASSWORD :'mdp_app';
ALTER ROLE fidju_migration IN DATABASE :"app_db" SET search_path = fidju, public;
ALTER ROLE fidju_app IN DATABASE :"app_db" SET search_path = fidju, public;

-- Base : connexion pour ces deux rôles seulement (ni création de schéma, ni tables temporaires).
REVOKE ALL ON DATABASE :"app_db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"app_db" TO fidju_migration, fidju_app;

-- Schéma public : personne n'y crée d'objet (les extensions y sont déjà, créées par le
-- superutilisateur) ; lecture des types et fonctions PostGIS et TimescaleDB.
REVOKE CREATE ON SCHEMA public FROM PUBLIC;

-- Schéma applicatif, propriété du rôle de migration.
CREATE SCHEMA IF NOT EXISTS fidju AUTHORIZATION fidju_migration;
ALTER SCHEMA fidju OWNER TO fidju_migration;
REVOKE ALL ON SCHEMA fidju FROM PUBLIC;
REVOKE CREATE ON SCHEMA fidju FROM fidju_app;
GRANT USAGE ON SCHEMA fidju TO fidju_app;

-- Objets existants (passage sur un volume déjà migré) et objets futurs créés par Flyway.
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA fidju TO fidju_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA fidju TO fidju_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration IN SCHEMA fidju
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO fidju_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration IN SCHEMA fidju
  GRANT USAGE, SELECT ON SEQUENCES TO fidju_app;
EOSQL
unset mdp_migration mdp_app

echo "[roles-coeur] rôles fidju_migration et fidju_app, schéma fidju et droits à jour."
