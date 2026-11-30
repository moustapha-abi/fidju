#!/usr/bin/env bash
# Opérations de sauvegarde pgBackRest sur le conteneur `postgres` de la pile en cours.
#
# Usage :
#   sauvegarde.sh initialiser              crée la stanza (sans effet si elle existe) puis contrôle l'archivage
#   sauvegarde.sh complete [options]       sauvegarde complète
#   sauvegarde.sh differentielle [options] depuis la dernière complète
#   sauvegarde.sh incrementale [options]   depuis la dernière sauvegarde, de tout type
#   sauvegarde.sh verifier                 contrôle de la configuration et de l'archivage (`pgbackrest check`)
#   sauvegarde.sh info                     liste des sauvegardes et des WAL archivés
#   sauvegarde.sh expirer                  applique la durée de conservation tout de suite
#   sauvegarde.sh version                  version de pgBackRest de l'image
# Les options en plus sont transmises à pgBackRest (exemple : --start-fast pour un point de reprise
# immédiat au lieu d'attendre le prochain checkpoint).
#
# Pile visée :
#   - développement : lancé depuis n'importe où, le script se place dans infra/ ;
#   - recette : COMPOSE_FILE="/opt/fidju/infra/recette/compose.yaml:/opt/fidju/infra/recette/compose.sauvegarde.yaml"
#     et lancé depuis /opt/fidju/infra/recette (même dossier de projet que le déploiement).
# La durée de conservation, la phrase de chiffrement et le dépôt viennent de l'environnement du
# conteneur (FIDJU_BACKUP_*), jamais de ce script. Rien de secret n'est affiché.
set -euo pipefail

self="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/$(basename "${BASH_SOURCE[0]}")"
if [ -z "${COMPOSE_FILE:-}" ]; then
  cd "$(dirname "$self")/../.."
fi

commande="${1:-}"
[ "$#" -eq 0 ] || shift

pgbackrest() {
  docker compose exec -T postgres bash /opt/fidju/pgbackrest/pgbackrest.sh "$@"
}

case "$commande" in
  initialiser)
    pgbackrest stanza-create "$@"
    pgbackrest check
    ;;
  complete) pgbackrest backup --type=full "$@" ;;
  differentielle) pgbackrest backup --type=diff "$@" ;;
  incrementale) pgbackrest backup --type=incr "$@" ;;
  verifier) pgbackrest check "$@" ;;
  info) pgbackrest info "$@" ;;
  expirer) pgbackrest expire "$@" ;;
  version) pgbackrest version ;;
  *)
    sed -n '2,/^set -euo/p' "$self" | sed '$d; s/^# \{0,1\}//' >&2
    exit 2
    ;;
esac
