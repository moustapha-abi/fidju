#!/usr/bin/env bash
# Contrôle que le secret posé pour le client `fidju-backend` est accepté par Keycloak (C22, #702) : demande un
# jeton de compte de service (client_credentials) avec le contenu du fichier de secret. Lancé par deployer.sh à la
# fin d'un déploiement, par infra/recette/keycloak/generer-secret-coeur.sh, et par la CI.
#
# Usage : verifier-client-coeur.sh <dossier des secrets> [adresse de Keycloak]
#   adresse de Keycloak : défaut http://127.0.0.1:8180/auth (port publié sur la boucle locale du serveur), sans /realms.
#
# Codes de sortie : 0  secret absent (rien à contrôler : le cœur garde le faux annuaire), ou secret accepté ;
#                   1  secret posé mais refusé : la cause probable est écrite ;
#                   2  usage, ou Keycloak injoignable.
# Le secret est lu par curl dans le fichier (`--data-urlencode client_secret@fichier`) : il ne passe jamais en
# argument d'une commande, et rien de la réponse n'est affiché hors le code HTTP et le champ `error`.
set -uo pipefail

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
  echo "usage : $0 <dossier des secrets> [adresse de Keycloak]" >&2
  exit 2
fi
fichier="$1/fidju_backend_client_secret"
adresse="${2:-http://127.0.0.1:8180/auth}"

if [ ! -s "$fichier" ] || ! grep -q '[^[:space:]]' "$fichier"; then
  echo "client fidju-backend : secret absent, rien à contrôler (le cœur garde le faux annuaire des comptes)."
  exit 0
fi

reponse="$(mktemp)"
trap 'rm -f "$reponse"' EXIT
code="$(curl --silent --max-time 20 --noproxy '*' --output "$reponse" --write-out '%{http_code}' \
  --data grant_type=client_credentials --data client_id=fidju-backend \
  --data-urlencode "client_secret@$fichier" "$adresse/realms/fidju/protocol/openid-connect/token")" || code=000
if [ "$code" = 000 ]; then
  echo "client fidju-backend : Keycloak injoignable à $adresse (le service keycloak est-il prêt ?)." >&2
  exit 2
fi
if [ "$code" = 200 ] && grep -q '"access_token"' "$reponse"; then
  echo "client fidju-backend : jeton de service obtenu, le secret posé sur le serveur est accepté par Keycloak."
  exit 0
fi
erreur="$(sed -n 's/.*"error":"\([^"]*\)".*/\1/p' "$reponse" | head -n 1)"
echo "client fidju-backend : Keycloak refuse le jeton de service (HTTP $code, error=${erreur:-inconnue})." >&2
echo "  Causes possibles : le fichier fidju_backend_client_secret a changé sans que Keycloak redémarre (il retient le secret à son démarrage) ; le client est absent ou désactivé (lignes [fidju-keycloak] « client fidju-backend » du journal de Keycloak) ; le secret n'est pas celui que Keycloak a retenu." >&2
echo "  Remède : docs/backlog/actions/recette-secret-coeur-keycloak.md, « En cas de problème »." >&2
exit 1
