#!/usr/bin/env bash
# Lance pgBackRest avec les réglages FIDJU (pgbackrest-env.sh), depuis les variables FIDJU_BACKUP_*.
# Monté dans le conteneur postgres sous /opt/fidju/pgbackrest/. Deux usages :
#   - commande d'archivage des WAL de PostgreSQL (archive_command) :
#       bash /opt/fidju/pgbackrest/pgbackrest.sh archive-push %p
#   - sauvegardes et contrôles, par infra/recette/postgres/sauvegarde.sh (docker compose exec) :
#       bash /opt/fidju/pgbackrest/pgbackrest.sh backup --type=full
# Le nom du fichier contient « pgbackrest » et la commande « archive-push » : pgBackRest le vérifie
# dans archive_command (contrôle `check`).
set -euo pipefail

dossier="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=/dev/null
source "$dossier/pgbackrest-env.sh"
fidju_backup_env

if ! command -v pgbackrest >/dev/null 2>&1; then
  echo "pgbackrest : programme absent de l'image PostgreSQL." >&2
  exit 127
fi
exec pgbackrest "$@"
