#!/usr/bin/env bash
# Exécutions de nuit (backend.yml, mobile.yml, issue #908) : les chemins donnés ont-ils changé
# depuis le commit de la dernière exécution planifiée réussie ?
#
# Usage : main-a-change.sh <commit ou chaîne vide> <chemin> [<chemin>…]
#         (depuis la racine d'un dépôt récupéré avec tout l'historique)
# Sortie : « changement=oui » ou « changement=non ».
#
# Commit vide ou introuvable (première nuit, historique réécrit) : oui, par prudence.
# Erreur de git : sortie non nulle, rien n'est sauté en silence.
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "Usage : $0 <commit ou chaîne vide> <chemin> [<chemin>…]" >&2
  exit 2
fi
dernier="$1"
shift

git rev-parse --verify --quiet 'HEAD^{commit}' >/dev/null || { echo "HEAD illisible." >&2; exit 1; }
if [ -z "$dernier" ] || ! git cat-file -e "${dernier}^{commit}" 2>/dev/null; then
  echo "changement=oui"
  exit 0
fi
fichiers="$(git -c core.quotePath=false diff --no-renames --name-only "$dernier" HEAD -- "$@")"
if [ -z "$fichiers" ]; then
  echo "changement=non"
else
  printf 'Fichiers changés depuis %s :\n%s\n' "$dernier" "$fichiers" >&2
  echo "changement=oui"
fi
