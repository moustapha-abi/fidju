#!/usr/bin/env bash
# Contrôle des clients `fidju-tablette-*` d'un royaume Keycloak DÉPLOYÉ (ADR 0055 point 70, issue #523).
#
# controler-royaume-recette.sh lit le FICHIER du royaume ; il ne voit pas les clients créés après
# l'import (enrôlement d'une tablette, ou réglage fait à la main dans la console). Cette règle
# s'applique à la liste des clients lue par l'API d'administration.
#
# Refuse tout client dont le clientId commence par `fidju-tablette-` et qui est :
#   - public (publicClient: true) ;
#   - à connexion directe par mot de passe (directAccessGrantsEnabled: true) ;
#   - à portée de rôles complète (fullScopeAllowed: true, ou absent : Keycloak le met à true par défaut).
# Les autres clients (back-office, console, développement) sont ignorés.
#
# Deux usages :
#   - en ligne de commande, la liste JSON des clients sur l'entrée standard (sortie 0 si conforme,
#     1 sinon, 2 si l'entrée n'est pas une liste de clients) :
#       curl … "$admin/admin/realms/fidju/clients?max=1000" | infra/scripts/controler-clients-tablette.sh
#   - en bibliothèque : `source infra/scripts/controler-clients-tablette.sh`, puis
#     `ecarts_clients_tablette <<<"$liste"` écrit un écart par ligne (rien si conforme).
# Aucun secret n'est lu ni écrit. Outil : jq.

ecarts_clients_tablette() { # liste JSON des clients sur l'entrée standard -> un écart par ligne
  jq -r '
    if type != "array" then error("liste de clients attendue") else . end
    | .[] | select((.clientId // "") | startswith("fidju-tablette-")) | .clientId as $c
    | (if .publicClient == true then "client \($c) public (publicClient: true) : un téléphone volé pourrait s'"'"'en servir sans secret" else empty end),
      (if .directAccessGrantsEnabled == true then "client \($c) à connexion directe par mot de passe (directAccessGrantsEnabled: true)" else empty end),
      (if .fullScopeAllowed != false then "client \($c) à portée de rôles complète (fullScopeAllowed: \(.fullScopeAllowed // "absent"))" else empty end)'
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  set -uo pipefail
  liste="$(cat)"
  if ! ecarts="$(ecarts_clients_tablette <<<"$liste" 2>&1)"; then
    echo "entrée illisible : liste JSON de clients Keycloak attendue" >&2
    exit 2
  fi
  if [ -n "$ecarts" ]; then
    printf '%s\n' "$ecarts" >&2
    exit 1
  fi
  echo "clients fidju-tablette-* conformes"
fi
