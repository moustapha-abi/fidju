#!/usr/bin/env bash
# Test de sauvegarde et de restauration à un instant donné (pgBackRest), L1-OPS-01.
#
# Usage, depuis n'importe quel dossier, sur la pile de DÉVELOPPEMENT (données fictives) :
#   infra/scripts/tester-restauration-pgbackrest.sh
# Autre pile (recette, avec l'extension de sauvegarde) : COMPOSE_FILE="…/compose.yaml:…/compose.sauvegarde.yaml".
#
# Déroulé, sur une base jetable `fidju_restauration_essai` créée dans le serveur de la pile :
#   1. stanza créée si besoin, archivage contrôlé ;
#   2. base jetable avec une table `flyway_schema_history` fictive et une table `temoin` ;
#   3. sauvegarde COMPLÈTE ; témoin A ; sauvegarde INCRÉMENTALE ; témoin C ; instant visé T ; témoin B ;
#   4. archivage du dernier WAL contrôlé (le témoin B est donc bien dans le dépôt) ;
#   5. le dépôt est chiffré (aes-256-cbc) et contient les deux sauvegardes ;
#   6. restauration À T dans un conteneur jetable (service `postgres-restauration`) : A et C présents,
#      B absent, `flyway_schema_history` présente, extensions postgis et timescaledb présentes ;
#   7. contrôle inverse : restauration du dernier état, B présent ;
#   8. restauration SUR PLACE à T (service `postgres-reprise`) : arrêt de postgres, reprise, redémarrage,
#      mêmes témoins. ATTENTION : la base de la pile revient à son état de T ;
#   9. nettoyage : base jetable supprimée, conteneur de restauration supprimé (`--rm`).
# Le test laisse dans le dépôt de sauvegarde ses deux sauvegardes (fictives) ; elles expirent avec la
# durée de conservation, et partent avec le volume (`docker compose down -v`).
#
# Code de sortie non nul au premier constat d'échec. Aucun mot de passe n'est lu ni affiché : la
# phrase de chiffrement reste dans l'environnement des conteneurs.
# Outils sur le poste : docker (avec compose), jq.
set -uo pipefail

# Dossier absolu du script, résolu avant tout changement de dossier (appel par un chemin relatif).
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)" || exit 1
if [ -z "${COMPOSE_FILE:-}" ]; then
  cd "$script_dir/.." || exit 1
fi
sauvegarde="$script_dir/../recette/postgres/sauvegarde.sh"
[ -f "$sauvegarde" ] || { echo "sauvegarde.sh introuvable : $sauvegarde" >&2; exit 1; }

base=fidju_restauration_essai
failures=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; failures=$((failures + 1)); }
etape() { printf '\n== %s ==\n' "$*"; }
fatal() {
  printf '  [ÉCHEC]  %s\n' "$*"
  printf '\nSauvegarde pgBackRest : test interrompu.\n'
  exit 1
}

su_psql() {
  docker compose exec -T postgres psql --no-psqlrc -v ON_ERROR_STOP=1 -U postgres -tA "$@"
}
temoin() { su_psql -d "$base" -c "INSERT INTO temoin (etiquette) VALUES ('$1')" >/dev/null; }

nettoyer() {
  su_psql -d postgres -c "DROP DATABASE IF EXISTS ${base}" >/dev/null 2>&1 || true
}
trap nettoyer EXIT

etape "Pile PostgreSQL"
docker compose up -d --wait postgres >/dev/null 2>&1 || fatal "le service postgres ne démarre pas (docker compose up -d --wait postgres)."
ok "postgres démarré et en bonne santé"
version="$("$sauvegarde" version 2>&1)" || fatal "pgBackRest absent ou mal réglé dans le conteneur : ${version}"
ok "$version"

etape "Stanza et archivage"
"$sauvegarde" initialiser >/dev/null 2>&1 || {
  "$sauvegarde" initialiser 2>&1 | tail -n 15
  fatal "stanza ou archivage en échec (voir ci-dessus ; variables FIDJU_BACKUP_*)."
}
ok "stanza créée, archivage des WAL contrôlé (pgbackrest check)"

etape "Données fictives"
nettoyer
su_psql -d postgres -c "CREATE DATABASE ${base}" >/dev/null || fatal "création de la base jetable impossible."
su_psql -d "$base" >/dev/null <<'EOSQL' || fatal "création des tables d'essai impossible."
CREATE TABLE flyway_schema_history (installed_rank int PRIMARY KEY, version text, description text, success boolean);
INSERT INTO flyway_schema_history VALUES (1, '1', 'essai', true);
CREATE TABLE temoin (id serial PRIMARY KEY, etiquette text NOT NULL);
EOSQL
ok "base ${base} : flyway_schema_history fictive et table temoin"

etape "Sauvegardes"
"$sauvegarde" complete --start-fast >/dev/null 2>&1 || fatal "sauvegarde complète en échec."
ok "sauvegarde complète"
temoin A
"$sauvegarde" incrementale --start-fast >/dev/null 2>&1 || fatal "sauvegarde incrémentale en échec."
ok "sauvegarde incrémentale (contient le témoin A)"
temoin C
# Marge autour de l'instant visé : la cible doit suivre la fin de la sauvegarde et précéder B.
sleep 2
cible="$(su_psql -d postgres -c "SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') || '+00'")"
[[ "$cible" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}\ [0-9:.]+\+00$ ]] || fatal "instant visé illisible : ${cible:-vide}"
sleep 2
temoin B
ok "témoin C avant l'instant visé ${cible}, témoin B après"

etape "Archivage du dernier WAL"
"$sauvegarde" verifier >/dev/null 2>&1 || fatal "pgbackrest check en échec : le témoin B n'est pas assuré dans le dépôt."
ok "WAL courant archivé"

etape "Dépôt"
info="$("$sauvegarde" info --output=json 2>/dev/null)" || fatal "pgbackrest info en échec."
types="$(jq -r '[.[0].backup[].type] | join(",")' <<<"$info" 2>/dev/null || true)"
if [[ ",$types," == *,full,* && ",$types," == *,incr,* ]]; then
  ok "sauvegardes présentes : ${types}"
else
  ko "sauvegardes attendues : full et incr (trouvé : ${types:-rien})"
fi
if jq -e '[.. | objects | .cipher? // empty] | length > 0 and all(. == "aes-256-cbc")' <<<"$info" >/dev/null 2>&1; then
  ok "dépôt chiffré : aes-256-cbc"
else
  ko "chiffrement aes-256-cbc non constaté dans pgbackrest info"
fi
# Dépôt local : un fichier chiffré par pgBackRest commence par « Salted__ » (en-tête OpenSSL).
if [ "$(docker compose exec -T postgres printenv FIDJU_BACKUP_REPO_TYPE 2>/dev/null | tr -d '\r\n')" != s3 ]; then
  entete="$(docker compose exec -T postgres bash -c 'head -c 8 "${FIDJU_BACKUP_REPO_PATH:-/var/lib/pgbackrest}/backup/${FIDJU_BACKUP_STANZA:-fidju}/backup.info"' 2>/dev/null || true)"
  if [ "$entete" = "Salted__" ]; then
    ok "backup.info illisible sans la phrase (en-tête Salted__)"
  else
    ko "backup.info n'a pas l'en-tête d'un fichier chiffré"
  fi
fi

# Requêtes jouées sur le serveur restauré : une ligne « clé=valeur » chacune.
requetes="$(mktemp)"
trap 'rm -f "$requetes" "${requetes}.err"; nettoyer' EXIT
cat >"$requetes" <<EOSQL
SELECT 'en_recuperation=' || pg_is_in_recovery();
\\connect fidju
SELECT 'extensions=' || coalesce(string_agg(extname, ',' ORDER BY extname), '') FROM pg_extension WHERE extname IN ('postgis', 'timescaledb');
\\connect ${base}
SELECT 'flyway_schema_history=' || (to_regclass('public.flyway_schema_history') IS NOT NULL);
SELECT 'temoin_A=' || count(*) FROM temoin WHERE etiquette = 'A';
SELECT 'temoin_B=' || count(*) FROM temoin WHERE etiquette = 'B';
SELECT 'temoin_C=' || count(*) FROM temoin WHERE etiquette = 'C';
EOSQL

restaurer() { # [instant] : sortie des requêtes, ou échec
  local args=(essai)
  [ -z "${1:-}" ] || args+=(--cible "$1")
  docker compose run --rm --no-deps -T postgres-restauration "${args[@]}" <"$requetes"
}
valeur() { sed -n "s/^$1=//p" <<<"$2" | tail -n 1; }
attendu() { # nom attendu constaté
  if [ "$3" = "$2" ]; then ok "$1 = $3"; else ko "$1 : attendu ${2}, constaté ${3:-rien}"; fi
}

etape "Restauration à l'instant ${cible}"
sortie="$(restaurer "$cible" 2>"${requetes}.err")" || {
  tail -n 20 "${requetes}.err"
  rm -f "${requetes}.err"
  fatal "restauration à l'instant visé en échec."
}
rm -f "${requetes}.err"
attendu "serveur restauré hors récupération" false "$(valeur en_recuperation "$sortie")"
attendu "extensions de la base fidju" postgis,timescaledb "$(valeur extensions "$sortie")"
attendu "table flyway_schema_history" true "$(valeur flyway_schema_history "$sortie")"
attendu "témoin A (dans la sauvegarde incrémentale)" 1 "$(valeur temoin_A "$sortie")"
attendu "témoin C (rejoué depuis les WAL)" 1 "$(valeur temoin_C "$sortie")"
attendu "témoin B (après l'instant visé)" 0 "$(valeur temoin_B "$sortie")"

etape "Contrôle inverse : dernier état archivé"
sortie="$(restaurer "" 2>"${requetes}.err")" || {
  tail -n 20 "${requetes}.err"
  rm -f "${requetes}.err"
  fatal "restauration du dernier état en échec."
}
rm -f "${requetes}.err"
attendu "témoin B (présent au dernier état)" 1 "$(valeur temoin_B "$sortie")"

etape "Restauration sur place à l'instant ${cible}"
# Remplace la base de la pile par son état de T (la base jetable comprise), puis redémarre postgres :
# la récupération passe par la restore_command imposée, donc par pgbackrest.sh qui lit la phrase.
docker compose stop postgres >/dev/null 2>&1 || fatal "arrêt de postgres impossible."
docker compose run --rm --no-deps -T postgres-reprise en-place --cible "$cible" >/dev/null 2>"${requetes}.err" || {
  tail -n 20 "${requetes}.err"
  fatal "restauration sur place en échec."
}
ok "base restaurée sur place"
docker compose up -d --wait postgres >/dev/null 2>&1 || fatal "postgres ne redémarre pas après la restauration sur place."
fini=0
for _ in $(seq 1 120); do
  [ "$(su_psql -d postgres -c 'SELECT pg_is_in_recovery()' 2>/dev/null)" = f ] && { fini=1; break; }
  sleep 1
done
if [ "$fini" -ne 1 ]; then
  docker compose logs --no-color --tail 20 postgres
  fatal "la récupération sur place n'est pas terminée après 120 s."
fi
ok "récupération terminée, postgres promu"
for t in A:1 C:1 B:0; do
  attendu "témoin ${t%%:*} sur place" "${t##*:}" "$(su_psql -d "$base" -c "SELECT count(*) FROM temoin WHERE etiquette = '${t%%:*}'" 2>/dev/null)"
done

etape "Nettoyage"
nettoyer
if [ "$(su_psql -d postgres -c "SELECT count(*) FROM pg_database WHERE datname = '${base}'")" = 0 ]; then
  ok "base jetable supprimée"
else
  ko "base jetable ${base} encore présente"
fi

if [ "$failures" -eq 0 ]; then
  printf '\nSauvegarde pgBackRest : restauration à un instant donné vérifiée.\n'
else
  printf '\nSauvegarde pgBackRest : %d échec(s).\n' "$failures"
  exit 1
fi
