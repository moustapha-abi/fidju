#!/usr/bin/env bash
# Contrôle que le secret posé pour le client `fidju-backend` est accepté par Keycloak (C22, #702) : demande un
# jeton de compte de service (client_credentials) avec le contenu du fichier de secret. Lancé par deployer.sh à la
# fin d'un déploiement, par infra/recette/keycloak/generer-secret-coeur.sh, et par la CI.
#
# Usage : verifier-client-coeur.sh <dossier des secrets> [adresse de Keycloak]
#         verifier-client-coeur.sh --refuse <fichier contenant un secret> [adresse de Keycloak]
#   adresse de Keycloak : défaut http://127.0.0.1:8180/auth (port publié sur la boucle locale du serveur), sans /realms.
#
# Premier usage, selon le contenu de fidju_backend_client_secret :
#   - absent, vide ou de blancs (secret jamais posé) : rien à contrôler, code 0 ;
#   - valeur réservée FERME (geste d'urgence) : PREUVE de la fermeture. Seule la réponse `invalid_client` (client
#     désactivé ou absent) vaut preuve : code 0. Jeton accordé, ou `unauthorized_client` (client encore ACTIF, qui
#     refuse seulement cette valeur) : code 1 ;
#   - secret posé : un jeton de service doit être accordé : accordé = code 0, refusé = code 1.
# Second usage (--refuse) : le secret du fichier donné doit être REFUSÉ (ancien secret après une rotation ou une
# fermeture) : refusé = code 0, accepté = code 1. Un refus est une réponse 400 ou 401 avec l'erreur `invalid_client` ou
# `unauthorized_client`.
# Code 2 : usage, Keycloak injoignable, ou réponse qui ne prouve rien (erreur 5xx, réponse inattendue) : une panne
# n'est jamais prise pour un refus.
# Le secret est lu par curl dans un fichier (`--data-urlencode client_secret@fichier`) : il ne passe jamais en
# argument d'une commande, et rien de la réponse n'est affiché hors le code HTTP et le champ `error`.
set -uo pipefail

refuse=0
if [ "${1:-}" = --refuse ]; then
  refuse=1
  shift
fi
if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
  echo "usage : $0 <dossier des secrets> [adresse de Keycloak] | $0 --refuse <fichier de secret> [adresse]" >&2
  exit 2
fi
adresse="${2:-http://127.0.0.1:8180/auth}"
if [ "$refuse" = 1 ]; then
  fichier="$1"
  [ -s "$fichier" ] || { echo "fichier de secret introuvable ou vide : $fichier" >&2; exit 2; }
  mode=refuse
else
  fichier="$1/fidju_backend_client_secret"
  if [ ! -s "$fichier" ] || ! grep -q '[^[:space:]]' "$fichier"; then
    echo "client fidju-backend : secret absent, rien à contrôler (le cœur garde le faux annuaire des comptes)."
    exit 0
  fi
  mode=pose
  if [ "$(cat "$fichier")" = FERME ]; then mode=ferme; fi
fi

# Réponse de Keycloak : dans /dev/shm (mémoire) quand il existe, sinon dans le dossier temporaire.
reponse="$(mktemp -p /dev/shm fidju-verifier.XXXXXX 2>/dev/null || mktemp)"
trap 'rm -f "$reponse"' EXIT
code="$(curl --silent --max-time 20 --noproxy '*' --output "$reponse" --write-out '%{http_code}' \
  --data grant_type=client_credentials --data client_id=fidju-backend \
  --data-urlencode "client_secret@$fichier" "$adresse/realms/fidju/protocol/openid-connect/token")" || code=000
if [ "$code" = 000 ]; then
  echo "client fidju-backend : Keycloak injoignable à $adresse (le service keycloak est-il prêt ?)." >&2
  exit 2
fi
accorde=0
if [ "$code" = 200 ] && grep -q '"access_token"' "$reponse"; then accorde=1; fi
erreur="$(sed -n 's/.*"error":"\([^"]*\)".*/\1/p' "$reponse" | head -n 1)"
# Refus explicite du client ou de son secret, seul à valoir preuve.
refus=""
case "$code:$erreur" in 400:invalid_client | 401:invalid_client | 400:unauthorized_client | 401:unauthorized_client) refus="$erreur" ;; esac
if [ "$mode" != pose ] && [ "$accorde" = 0 ] && [ -z "$refus" ]; then
  echo "client fidju-backend : RIEN DE PROUVÉ, Keycloak ne répond ni par un jeton ni par un refus (HTTP $code, error=${erreur:-inconnue}). Attendre que le service keycloak soit prêt, puis relancer." >&2
  exit 2
fi
if [ "$mode" = ferme ] && [ "$refus" = unauthorized_client ]; then
  echo "client fidju-backend : ÉCHEC DE LA FERMETURE, le client est encore actif : Keycloak refuse la valeur réservée, pas le client (HTTP $code, error=$erreur)." >&2
  echo "  Remède immédiat : console Keycloak, royaume fidju, Clients, fidju-backend, Enabled sur Off, puis Credentials, Regenerate. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md." >&2
  exit 1
fi

case "$mode:$accorde" in
  pose:1)
    echo "client fidju-backend : jeton de service obtenu, le secret posé sur le serveur est accepté par Keycloak."
    exit 0
    ;;
  ferme:0)
    echo "client fidju-backend : FERMÉ, preuve : Keycloak refuse le jeton (HTTP $code, error=${erreur:-inconnue})."
    exit 0
    ;;
  refuse:0)
    echo "client fidju-backend : l'ancien secret est refusé par Keycloak (HTTP $code, error=${erreur:-inconnue})."
    exit 0
    ;;
  ferme:1 | refuse:1)
    echo "client fidju-backend : ÉCHEC DE LA FERMETURE, Keycloak accorde encore un jeton à ce secret (client toujours actif)." >&2
    echo "  Remède immédiat : console Keycloak, royaume fidju, Clients, fidju-backend, Enabled sur Off, puis Credentials, Regenerate. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md." >&2
    exit 1
    ;;
esac
echo "client fidju-backend : Keycloak refuse le jeton de service (HTTP $code, error=${erreur:-inconnue})." >&2
echo "  Causes possibles : le fichier fidju_backend_client_secret a changé sans que Keycloak redémarre (il retient le secret à son démarrage) ; le client est absent ou désactivé (lignes [fidju-keycloak] « client fidju-backend » du journal de Keycloak) ; le secret n'est pas celui que Keycloak a retenu." >&2
echo "  Remède : docs/backlog/actions/recette-secret-coeur-keycloak.md, « En cas de problème »." >&2
exit 1
