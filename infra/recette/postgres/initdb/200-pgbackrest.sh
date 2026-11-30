#!/bin/bash
# Crée la stanza pgBackRest au premier démarrage sur un volume vide (développement et recette avec
# l'extension de sauvegarde). Exécuté par l'image après 100-*.sh, pendant que le serveur temporaire
# d'initialisation tourne.
#
# Non bloquant : si la création échoue (dépôt illisible, variable manquante), le démarrage de la base
# continue, un avertissement est écrit, et la stanza se crée ensuite à la main :
#   infra/recette/postgres/sauvegarde.sh initialiser
# La même commande sert pour un volume qui existait avant la sauvegarde (ce script ne rejoue pas).
set -uo pipefail

if bash /opt/fidju/pgbackrest/pgbackrest.sh stanza-create; then
  echo "FIDJU : stanza pgBackRest « ${FIDJU_BACKUP_STANZA:-fidju} » créée."
else
  echo "FIDJU : ATTENTION, stanza pgBackRest non créée ; lancer sauvegarde.sh initialiser (voir infra/runbooks/sauvegarde-restauration.md)." >&2
fi
