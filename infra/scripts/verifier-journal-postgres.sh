#!/usr/bin/env bash
# Preuve du réglage `log_error_verbosity = terse` du serveur PostgreSQL (L1-RID-05, mesure de
# docs/conception/anonymisation-courses.md §2.4).
#
# Usage, la pile démarrée (développement ou recette) :
#   infra/scripts/verifier-journal-postgres.sh                                  # développement
#   COMPOSE_FILE=infra/recette/compose.yaml infra/scripts/verifier-journal-postgres.sh
#
# Sur une base jetable (`fidju_journal_essai`, créée puis supprimée), le script :
#   1. lit `SHOW log_error_verbosity` : doit valoir « terse » ;
#   2. provoque une violation de contrainte de vérification avec une valeur témoin aléatoire, par
#      le protocole étendu (paramètre lié, comme JDBC) : le journal du conteneur doit contenir
#      l'erreur (l'essai a bien eu lieu), mais ni ligne `DETAIL`, ni la valeur témoin ;
#   3. contrôle positif : la même violation avec `log_error_verbosity = default` posé sur la
#      seule session de l'essai (réservé au superutilisateur ; « 'default' » entre guillemets, sinon
#      SET y verrait le mot-clé DEFAULT et reviendrait à terse) doit, elle, écrire `DETAIL` et son
#      témoin. Sans ce contrôle, un journal vide passerait pour une preuve.
# Le journal d'un conteneur n'est pas effaçable : les deux témoins aléatoires y restent jusqu'à sa
# rotation (voir infra/README.md). Ce sont des valeurs jetables, sans lien avec une personne.
#
# Le superutilisateur se connecte par le socket local du conteneur, sans mot de passe.
# Outils : docker (avec compose), grep, awk, od.
set -uo pipefail

if [ -z "${COMPOSE_FILE:-}" ]; then
  cd "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)" || exit 1
fi

base=fidju_journal_essai
jeton="$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')"
nom_contrainte="essai_${jeton}_check"
contrainte="violates check constraint \"${nom_contrainte}\""
failures=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; failures=$((failures + 1)); }

su_psql() {
  docker compose exec -T postgres psql --no-psqlrc -U postgres -tA "$@"
}

random_token() { printf 'TEMOIN%s' "$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"; }
temoin_refuse="$(random_token)"
temoin_controle="$(random_token)"

cleanup() { su_psql -d postgres -c "DROP DATABASE IF EXISTS ${base}" >/dev/null 2>&1; }
trap cleanup EXIT

printf '== Journal du serveur PostgreSQL ==\n'
verbosity="$(su_psql -d postgres -c 'SHOW log_error_verbosity' 2>&1)"
if [ "$verbosity" = "terse" ]; then
  ok "log_error_verbosity = terse (réglage du serveur)"
else
  ko "log_error_verbosity = ${verbosity:-illisible} au lieu de terse"
fi

cleanup
if ! su_psql -d postgres -c "CREATE DATABASE ${base}" >/dev/null 2>&1; then
  ko "impossible de créer la base jetable ${base}"
  exit 1
fi
su_psql -d "$base" -c "CREATE TABLE essai (id int, valeur text CONSTRAINT ${nom_contrainte} CHECK (valeur = 'valide'))" >/dev/null 2>&1 ||
  ko "impossible de créer la table d'essai"

# Violation par le protocole étendu : la valeur ne figure que dans les paramètres, jamais dans le
# texte de l'instruction que le journal recopie après l'erreur.
su_psql -d "$base" >/dev/null 2>&1 <<EOSQL
INSERT INTO essai VALUES (1, \$1) \bind '${temoin_refuse}' \g
EOSQL
su_psql -d "$base" >/dev/null 2>&1 <<EOSQL
SET log_error_verbosity = 'default';
INSERT INTO essai VALUES (2, \$1) \bind '${temoin_controle}' \g
EOSQL

# Le journal du conteneur arrive de façon asynchrone : attente des deux erreurs.
journal=""
erreurs=0
for _ in $(seq 1 15); do
  journal="$(docker compose logs --no-log-prefix postgres 2>&1)"
  erreurs="$(printf '%s\n' "$journal" | grep -Fc "$contrainte")"
  [ "$erreurs" -ge 2 ] && break
  sleep 1
done

if [ "$erreurs" -ge 2 ]; then
  ok "les deux violations d'essai figurent au journal (${erreurs} lignes ERROR)"
else
  ko "violations d'essai absentes du journal (${erreurs} sur 2) : la preuve n'a pas porté"
fi

# Recherches par here-string et non par tube : sous pipefail, `printf | grep -q` renvoie faux
# malgré une correspondance (grep sort à la première, printf reçoit SIGPIPE) quand le journal est long.
if grep -Fq -- "$temoin_refuse" <<<"$journal"; then
  ko "la valeur témoin d'une violation sous terse figure au journal"
else
  ok "valeur témoin absente du journal (réglage serveur terse)"
fi

# Journal avant le contrôle positif (écrit en second) : aucune ligne DETAIL pour la violation
# sous terse. La fenêtre commence à la première erreur portant le nom de contrainte propre à ce
# passage (jeton aléatoire) : les lignes d'un passage antérieur sur le même conteneur, dont le
# DETAIL du contrôle positif, n'y entrent pas.
depuis_essai="$(printf '%s\n' "$journal" | awk -v c="$contrainte" 'index($0, c) { on = 1 } on { print }')"
avant_controle="$(printf '%s\n' "$depuis_essai" | awk -v t="$temoin_controle" 'index($0, t) { exit } { print }')"
if grep -q 'DETAIL' <<<"$avant_controle"; then
  ko "ligne DETAIL au journal pour la violation sous terse"
else
  ok "aucune ligne DETAIL au journal pour la violation sous terse"
fi

lignes_detail="$(grep 'DETAIL' <<<"$journal")"
if grep -Fq -- "$temoin_controle" <<<"$lignes_detail"; then
  ok "contrôle positif : sous default, DETAIL et sa valeur apparaissent (l'essai sait voir la fuite)"
else
  ko "contrôle positif : pas de DETAIL avec le témoin sous default, la preuve ne sait pas voir la fuite"
fi

if [ "$failures" -eq 0 ]; then
  printf '\nJournal PostgreSQL : tout est conforme.\n'
else
  printf '\nJournal PostgreSQL : %d échec(s).\n' "$failures"
  exit 1
fi
