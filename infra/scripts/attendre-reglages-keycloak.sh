#!/usr/bin/env bash
# Attend la fin des réglages de infra/recette/keycloak/demarrer.sh, lue dans le journal du service
# `keycloak` (pile désignée par COMPOSE_FILE), en CI.
#
# Usage : infra/scripts/attendre-reglages-keycloak.sh [depuis] [délai]
#   depuis  instant RFC 3339 à partir duquel lire le journal (défaut : tout le journal) ;
#   délai   en secondes (défaut : 420).
# Sortie : les lignes [fidju-keycloak] lues. Code 0 sur « réglages terminés », 1 sur une ligne
# ATTENTION ou à l'expiration du délai.
set -uo pipefail

depuis=("--since" "${1:-}")
[ -n "${1:-}" ] || depuis=()
fin=$((SECONDS + ${2:-420}))
lignes=""
while :; do
  lignes="$(docker compose logs --no-color "${depuis[@]}" keycloak 2>/dev/null | grep -F '[fidju-keycloak]')"
  if grep -qF 'réglages terminés' <<<"$lignes"; then
    printf '%s\n' "$lignes"
    exit 0
  fi
  if grep -qF 'ATTENTION' <<<"$lignes" || [ "$SECONDS" -ge "$fin" ]; then
    printf '%s\n' "${lignes:-aucune ligne [fidju-keycloak] dans le journal de keycloak}"
    exit 1
  fi
  sleep 5
done
