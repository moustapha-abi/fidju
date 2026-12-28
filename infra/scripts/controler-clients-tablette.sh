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
#     1 sinon, 2 si l'entrée est vide, multiple, n'est pas une liste de clients, ou en compte
#     MAX_CLIENTS_TABLETTE ou plus : peut-être tronquée) :
#       curl … "$admin/admin/realms/fidju/$REQUETE_CLIENTS_TABLETTE" | infra/scripts/controler-clients-tablette.sh
#   - en bibliothèque : `source infra/scripts/controler-clients-tablette.sh`, puis
#     `ecarts_clients_tablette <<<"$liste"` écrit un écart par ligne (rien si conforme) et échoue
#     (code non nul) si la liste est inutilisable.
# Aucun secret n'est lu ni écrit. Outil : jq.

# Nombre maximal de clients demandé à Keycloak (`max=`). Une liste de cette taille est peut-être
# tronquée : elle est refusée plutôt que contrôlée à moitié.
readonly MAX_CLIENTS_TABLETTE=1000
# Requête de l'API d'administration : les clients dont le clientId contient le préfixe (le filtre
# exact sur le préfixe reste fait par la règle ci-dessous).
# shellcheck disable=SC2034 # utilisée par les scripts qui chargent cette bibliothèque
readonly REQUETE_CLIENTS_TABLETTE="clients?clientId=fidju-tablette-&search=true&max=$MAX_CLIENTS_TABLETTE"

ecarts_clients_tablette() { # exactement une liste JSON de clients sur l'entrée standard -> un écart par ligne
  jq -n -r --argjson max "$MAX_CLIENTS_TABLETTE" '
    [inputs] | if length != 1 then error("une seule liste JSON attendue")
      elif (.[0] | type) != "array" then error("liste de clients attendue")
      elif (.[0] | length) >= $max then error("liste peut-être tronquée")
      else .[0] end
    | .[] | select((.clientId // "") | startswith("fidju-tablette-")) | .clientId as $c
    | (if .publicClient == true then "client \($c) public (publicClient: true) : un téléphone volé pourrait s'"'"'en servir sans secret" else empty end),
      (if .directAccessGrantsEnabled == true then "client \($c) à connexion directe par mot de passe (directAccessGrantsEnabled: true)" else empty end),
      (if .fullScopeAllowed != false then "client \($c) à portée de rôles complète (fullScopeAllowed: \(.fullScopeAllowed // "absent"))" else empty end)'
}

nombre_clients_tablette() { # liste JSON valide sur l'entrée standard -> nombre de clients fidju-tablette-*
  jq -r '[.[] | select((.clientId // "") | startswith("fidju-tablette-"))] | length'
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  set -uo pipefail
  liste="$(cat)"
  if ! ecarts="$(ecarts_clients_tablette <<<"$liste" 2>&1)"; then
    echo "entrée inutilisable : une seule liste JSON de clients Keycloak (moins de $MAX_CLIENTS_TABLETTE) est attendue" >&2
    exit 2
  fi
  if [ -n "$ecarts" ]; then
    printf '%s\n' "$ecarts" >&2
    exit 1
  fi
  echo "clients fidju-tablette-* conformes ($(nombre_clients_tablette <<<"$liste") contrôlé(s))"
fi
