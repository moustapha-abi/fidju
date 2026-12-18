#!/usr/bin/env bash
# Contrôle des réglages décidés du cœur de recette, dans le rendu de `docker compose config` (L1-ACC-01, #671, #634).
#
# Vérifie que le service `coeur` reçoit, avec ces valeurs exactes :
#   FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=60   FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=15m   (ADR 0090)
#   FIDJU_PAYMENT_WAVE_QR_ENABLED=false                                                           (ADR 0089)
# et, dans cette configuration seulement, que ce changement n'ouvre rien de plus :
#   - aucune limite de requestOtp (ADR 0078 : conditionnées à la livraison de #516) ;
#   - aucune clé de signature du ticket dans le cœur (sans elle, verifyOtp reste fermée, ADR 0086) ;
#   - le Caddyfile ne déclare ni proxy de confiance ni réécriture de X-Forwarded-For (le cœur compte par adresse IP).
# Ce contrôle lit la configuration ; il ne démarre aucune pile et ne prouve pas le comportement de bout en bout.
#
# Usage : infra/scripts/controler-reglages-coeur-recette.sh [rendu.json]
#   sans argument : rend infra/recette/compose.yaml (ou COMPOSE_FILE) avec `docker compose config --format json`,
#                   donc les variables obligatoires (FIDJU_DOMAIN, FIDJU_CORE_IMAGE...) doivent être posées ;
#   avec un fichier : contrôle ce rendu (essai des refus : tester-controler-reglages-coeur-recette.sh).
# Variable d'essai : FIDJU_CADDYFILE (Caddyfile à contrôler). Code de sortie : 0 conforme, 1 écart, 2 usage ou outil absent.
set -euo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
caddyfile="${FIDJU_CADDYFILE:-$racine/infra/recette/caddy/Caddyfile}"
command -v jq >/dev/null || { echo "jq est requis." >&2; exit 2; }

rendu="$(mktemp)"
trap 'rm -f "$rendu"' EXIT
if [ "$#" -ge 1 ]; then
  [ -r "$1" ] || { echo "Rendu illisible : $1" >&2; exit 2; }
  cp "$1" "$rendu"
else
  command -v docker >/dev/null || { echo "docker est requis pour rendre la configuration." >&2; exit 2; }
  COMPOSE_FILE="${COMPOSE_FILE:-$racine/infra/recette/compose.yaml}" docker compose config --format json >"$rendu"
fi
jq -e '.services.coeur' "$rendu" >/dev/null || { echo "Service coeur absent du rendu." >&2; exit 2; }

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }

# Valeur d'une variable du cœur dans le rendu, ou « absente ».
valeur() { jq -r --arg v "$1" '.services.coeur.environment[$v] // "absente"' "$rendu"; }

exige() { # variable, valeur attendue, décision
  local obtenu
  obtenu="$(valeur "$1")"
  if [ "$obtenu" = "$2" ]; then ok "$1 = $2 ($3)"; else ko "$1 : « $obtenu » au lieu de « $2 » ($3)"; fi
}
exige FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT 60 "ADR 0090"
exige FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW 15m "ADR 0090"
exige FIDJU_PAYMENT_WAVE_QR_ENABLED false "ADR 0089"

# Rien d'autre n'est ouvert.
trouvees="$(jq -r '.services.coeur.environment | keys[] | select(test("^FIDJU_ANONYMOUS_REQUEST_OTP_|^FIDJU_ACCOUNT_OTP_"))' "$rendu")"
if [ -z "$trouvees" ]; then
  ok "aucune limite de requestOtp ni de SMS de code posée (ADR 0078, en attente de #516)"
else
  ko "limites de requestOtp posées avant la livraison de #516 (ADR 0078) : $(tr '\n' ' ' <<<"$trouvees")"
fi
cle="$(jq -r '[(.services.coeur.environment | keys[] | select(test("PASSENGER_?TICKET_?PRIVATE"; "i")))] + [(.services.coeur.secrets // [])[] | .target // .source | select(test("passenger[-_.]?ticket"; "i"))] | join(" ")' "$rendu")"
if [ -z "$cle" ]; then
  ok "aucune clé de signature du ticket dans le cœur : verifyOtp reste fermée"
else
  ko "clé de signature du ticket fournie au cœur ($cle) : verifyOtp pourrait s'ouvrir"
fi

# Adresse du client : le frontal doit écraser X-Forwarded-For, donc ne déclarer aucun proxy de confiance.
if [ ! -r "$caddyfile" ]; then
  ko "Caddyfile illisible : $caddyfile"
else
  sans_commentaires="$(grep -vE '^[[:space:]]*#' "$caddyfile" || true)"
  if grep -qE '(^|[[:space:]])(trusted_proxies|trusted_proxies_strict|client_ip_headers)([[:space:]]|$)' <<<"$sans_commentaires"; then
    ko "le Caddyfile déclare des proxys de confiance : un client pourrait choisir l'adresse comptée par le cœur"
  elif grep -qiE '(header_up|request_header|header)[[:space:]]+([^[:space:]]+[[:space:]]+)?[-+]?"?x-forwarded-for|^[[:space:]]*[-+?>]?"?x-forwarded-for"?([[:space:]]|$)' <<<"$sans_commentaires"; then
    ko "le Caddyfile réécrit X-Forwarded-For : un client pourrait choisir l'adresse comptée par le cœur"
  else
    ok "le Caddyfile ne déclare aucun proxy de confiance ni réécriture de X-Forwarded-For"
  fi
fi

if [ "$echecs" -ne 0 ]; then
  echo "$echecs écart(s)." >&2
  exit 1
fi
echo "Réglages du cœur de recette conformes."
