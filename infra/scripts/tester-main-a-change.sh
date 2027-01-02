#!/usr/bin/env bash
# Essai de infra/scripts/main-a-change.sh sur un dépôt jetable (git seul).
set -euo pipefail

script="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/main-a-change.sh"
depot="$(mktemp -d)"
trap 'rm -rf "$depot"' EXIT
cd "$depot"

g() { git -c user.name=essai -c user.email=essai@example.invalid -c commit.gpgsign=false "$@"; }
ecrire() {
  mkdir -p "$(dirname "$1")"
  echo "$2" >"$1"
  g add -- "$1"
  g commit -q -m "$1"
}

echecs=0
verifier() { # <nom> <attendu> <commit> <chemin>…
  local nom="$1" attendu="$2" obtenu
  shift 2
  obtenu="$("$script" "$@" 2>/dev/null)" || obtenu="erreur"
  if [ "$obtenu" = "$attendu" ]; then
    echo "ok    $nom"
  else
    echo "ECHEC $nom : attendu « $attendu », obtenu « $obtenu »"
    echecs=$((echecs + 1))
  fi
}

g init -q -b main
ecrire backend/A.java un
base="$(git rev-parse HEAD)"

verifier "main inchangé" changement=non "$base" backend
ecrire docs/rapport.md rapport
verifier "changement hors des chemins" changement=non "$base" backend mobile
ecrire backend/A.java deux
verifier "changement dans un chemin" changement=oui "$base" mobile backend
verifier "aucune nuit précédente" changement=oui "" backend
verifier "commit introuvable" changement=oui 0000000000000000000000000000000000000000 backend
verifier "arguments manquants" erreur "$base"

[ "$echecs" -eq 0 ]
