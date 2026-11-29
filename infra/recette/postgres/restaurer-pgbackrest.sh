#!/usr/bin/env bash
# Restauration pgBackRest, à lancer DANS un conteneur de l'image PostgreSQL (services
# `postgres-restauration` et `postgres-reprise` des fichiers compose), jamais sur le conteneur de la base.
#
# Usage :
#   restaurer-pgbackrest.sh essai [--cible "AAAA-MM-JJ HH:MM:SS+00"] < requetes.sql
#       Restaure dans un dossier jetable du conteneur, démarre un serveur sans réseau et sans archivage
#       (archive_mode=off : il ne pousse rien dans le dépôt), joue le SQL lu sur l'entrée standard
#       (résultats sur la sortie, `psql -tA`), puis arrête le serveur et supprime le dossier.
#   restaurer-pgbackrest.sh en-place [--cible "AAAA-MM-JJ HH:MM:SS+00"]
#       Restaure sur place dans PGDATA (volume de la base), le serveur étant ARRÊTÉ : `--delta` ne
#       remplace que ce qui diffère. Ne démarre rien : la récupération se fait au démarrage de postgres.
# Sans --cible : dernier état archivé. Avec --cible : instant donné, à la microseconde, avec son fuseau
# (exemple : 2026-12-01 09:30:00+00). La cible doit tomber après la fin d'une sauvegarde.
# Réglages (dépôt, chiffrement) : variables FIDJU_BACKUP_*, comme pgbackrest.sh. Aucun secret affiché.
set -euo pipefail

dossier="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=/dev/null
source "$dossier/pgbackrest-env.sh"

mode="${1:-}"
[ "$#" -eq 0 ] || shift
cible=""
if [ "${1:-}" = "--cible" ]; then
  cible="${2:-}"
  [[ "$cible" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}\ [0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]+)?([+-][0-9]{2}(:?[0-9]{2})?)?$ ]] || {
    echo "restauration : --cible attend « AAAA-MM-JJ HH:MM:SS+00 » (reçu : ${cible:-rien})." >&2
    exit 2
  }
  shift 2
fi
[ "$#" -eq 0 ] || {
  echo "restauration : argument inattendu : $1" >&2
  exit 2
}

fidju_backup_env

options_cible=()
if [ -n "$cible" ]; then
  options_cible=(--type=time "--target=$cible" --target-action=promote)
fi

# Programmes de PostgreSQL : dans le PATH de l'image, sinon dans /usr/lib/postgresql/<version>/bin.
trouver() {
  local p
  p="$(command -v "$1" 2>/dev/null || true)"
  [ -n "$p" ] || p="$(find /usr/lib/postgresql -path "*/bin/$1" 2>/dev/null | sort -V | tail -n 1 || true)"
  [ -n "$p" ] || {
    echo "restauration : $1 introuvable dans l'image." >&2
    exit 1
  }
  printf '%s' "$p"
}

case "$mode" in
  en-place)
    [ -n "${PGBACKREST_PG1_PATH:-}" ] || {
      echo "restauration : PGDATA inconnu (FIDJU_BACKUP_PGDATA ou PGDATA)." >&2
      exit 1
    }
    if [ -e "$PGBACKREST_PG1_PATH/postmaster.pid" ]; then
      echo "restauration : postmaster.pid présent, le serveur PostgreSQL n'est pas arrêté." >&2
      exit 1
    fi
    # pgBackRest ne recopie pas la phrase de chiffrement dans la restore_command qu'il écrit : le
    # conteneur postgres redémarré la relirait sans phrase. On impose donc la commande de FIDJU, qui
    # lit FIDJU_BACKUP_* dans l'environnement de ce conteneur.
    pgbackrest restore --delta "${options_cible[@]}" \
      '--recovery-option=restore_command=bash /opt/fidju/pgbackrest/pgbackrest.sh archive-get %f "%p"'
    echo "Restauration faite dans $PGBACKREST_PG1_PATH. Démarrer postgres : la récupération des WAL se fait au démarrage."
    ;;
  essai)
    pg_ctl="$(trouver pg_ctl)"
    psql="$(trouver psql)"
    cible_dir="$(mktemp -d /tmp/fidju-restauration.XXXXXX)"
    socket_dir="$(mktemp -d /tmp/fidju-socket.XXXXXX)"
    chmod 0700 "$cible_dir" "$socket_dir"
    journal="$cible_dir.log"
    arreter() {
      "$pg_ctl" -D "$cible_dir" -m immediate -w stop >/dev/null 2>&1 || true
      rm -rf "$cible_dir" "$socket_dir" "$journal"
    }
    trap arreter EXIT

    pgbackrest restore --pg1-path="$cible_dir" "${options_cible[@]}"

    # Aucun accès réseau, aucun archivage (le serveur restauré ne doit rien pousser dans le dépôt),
    # bibliothèque TimescaleDB préchargée comme sur la base d'origine.
    if ! "$pg_ctl" -D "$cible_dir" -l "$journal" -w -t 300 start \
      -o "-c listen_addresses='' -c unix_socket_directories=$socket_dir -c archive_mode=off -c shared_preload_libraries=timescaledb -c timescaledb.telemetry_level=off -c log_error_verbosity=terse"; then
      echo "restauration : le serveur restauré n'a pas démarré. Fin de son journal :" >&2
      tail -n 30 "$journal" >&2 || true
      exit 1
    fi

    # Fin de la récupération (promotion à l'instant visé, ou fin des WAL archivés).
    fini=0
    for _ in $(seq 1 120); do
      etat="$("$psql" -h "$socket_dir" -U postgres -d postgres --no-psqlrc -tAc 'SELECT pg_is_in_recovery()' 2>/dev/null || true)"
      if [ "$etat" = "f" ]; then
        fini=1
        break
      fi
      sleep 1
    done
    if [ "$fini" -ne 1 ]; then
      echo "restauration : la récupération n'est pas terminée après 120 s. Fin du journal du serveur restauré :" >&2
      tail -n 30 "$journal" >&2 || true
      exit 1
    fi

    "$psql" -h "$socket_dir" -U postgres -d postgres --no-psqlrc -v ON_ERROR_STOP=1 -tA
    ;;
  *)
    sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d; s/^# \{0,1\}//' >&2
    exit 2
    ;;
esac
