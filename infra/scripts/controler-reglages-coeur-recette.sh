#!/usr/bin/env bash
# Contrôle des réglages décidés du cœur de recette, dans le rendu de `docker compose config` (L1-ACC-01, #671, #634).
#
# Vérifie que le service `coeur` reçoit, avec ces valeurs exactes :
#   FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=60   FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=15m   (ADR 0090)
#   FIDJU_PAYMENT_WAVE_QR_ENABLED=false                                                           (ADR 0089)
#   FIDJU_PRICING_ESTIMATE_VALIDITY=10m                       (décision du titulaire du 28 décembre 2026, #117)
#   FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE=1 et les textes FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE et _CASH
#                                             (décision du titulaire du 29 décembre 2026, L1-PAY-04, #865)
# et que l'OUVERTURE de la connexion du passager (routes requestOtp et verifyOtp, ensemble) est décidée par le seul
# infra/recette/coeur/demarrer.sh, d'après des fichiers montés (clé de signature, interrupteur, secret fidju-backend) :
#   - la clé privée est un secret monté sous le nom de la propriété Spring (jamais une variable), et l'interrupteur
#     d'ouverture passenger_login_open (écrit par le seul geste du titulaire) est un secret monté lui aussi : la clé
#     seule n'ouvre rien, demarrer.sh exige le contenu exact OUVERT ;
#   - le point d'entrée du service coeur reste /opt/fidju/demarrer.sh : sans lui, la clé montée par configtree serait lue
#     par Spring sans aucune des vérifications ci-dessus ;
#   - le cœur ne reçoit de compose.yaml NI limite de requestOtp, NI adresse de Keycloak pour le ticket, NI aucun autre
#     réglage du passager que l'émetteur et l'audience du ticket (aucun second interrupteur, aucune limite posée sans clé) ;
#   - émetteur et audience du ticket : non vides et identiques à ceux de Keycloak ;
#   - demarrer.sh transmet, à l'ouverture, exactement les limites de l'ADR 0078 (20 par 15m, 100 par 1h, 2s) et l'adresse
#     interne de Keycloak, chacune une seule fois ;
#   - le Caddyfile ne déclare ni proxy de confiance ni réécriture de X-Forwarded-For (le cœur compte par adresse IP).
# Ce contrôle lit la configuration ; il ne démarre aucune pile. Le comportement du script de démarrage est prouvé par
# tester-coeur-ticket-demarrer.sh, et celui du vrai cœur par le job « Client du cœur en recette ».
#
# Usage : infra/scripts/controler-reglages-coeur-recette.sh [rendu.json]
#   sans argument : rend infra/recette/compose.yaml (ou COMPOSE_FILE) avec `docker compose config --format json`,
#                   donc les variables obligatoires (FIDJU_DOMAIN, FIDJU_CORE_IMAGE...) doivent être posées ;
#   avec un fichier : contrôle ce rendu (essai des refus : tester-controler-reglages-coeur-recette.sh).
# Variables d'essai : FIDJU_CADDYFILE (Caddyfile à contrôler), FIDJU_DEMARRER_COEUR (script de démarrage du cœur à contrôler). Code de sortie : 0 conforme, 1 écart, 2 usage ou outil absent.
set -euo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
caddyfile="${FIDJU_CADDYFILE:-$racine/infra/recette/caddy/Caddyfile}"
demarrer="${FIDJU_DEMARRER_COEUR:-$racine/infra/recette/coeur/demarrer.sh}"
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
exige FIDJU_PRICING_ESTIMATE_VALIDITY 10m "décision du 28 décembre 2026, #117"
decision_recu="décision du 29 décembre 2026, #865"
exige FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE 1 "$decision_recu"
exige FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE "Recu {receiptNumber} du {date} {time} : {amountXof} FCFA paye par Wave. Merci d'avoir voyage avec FIDJU." "$decision_recu"
exige FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH "Recu {receiptNumber} du {date} {time} : {amountXof} FCFA paye en especes. Merci d'avoir voyage avec FIDJU." "$decision_recu"

# Connexion du passager : décidée par demarrer.sh seul (clé, interrupteur et client fidju-backend lus dans des fichiers montés).
trouvees="$(jq -r '.services.coeur.environment | keys[] | select(test("^FIDJU_ANONYMOUS_REQUEST_OTP_|^FIDJU_ACCOUNT_OTP_|PASSENGER_?TICKET_?(PRIVATE|SERVER)"; "i"))' "$rendu")"
if [ -z "$trouvees" ]; then
  ok "aucune limite de requestOtp, adresse de Keycloak ni clé du ticket en variable du cœur (posées par demarrer.sh à l'ouverture)"
else
  ko "réglage de la connexion du passager posé par compose.yaml, hors de demarrer.sh : $(tr '\n' ' ' <<<"$trouvees")"
fi
autres="$(jq -r '.services.coeur.environment | keys[] | select(test("PASSENGER|LOGIN|REQUEST_OTP|ACCOUNT_OTP"; "i")) | select(. != "FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER" and . != "FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE")' "$rendu")"
if [ -z "$autres" ]; then
  ok "aucun autre réglage du passager que l'émetteur et l'audience du ticket (aucun second interrupteur)"
else
  ko "réglage du passager inattendu dans le cœur (l'ouverture est décidée par demarrer.sh seul) : $(tr '\n' ' ' <<<"$autres")"
fi
cles="$(jq -r '[(.services.coeur.secrets // [])[] | select((.target // .source) | test("passenger[-_.]?ticket"; "i")) | .source + ">" + (.target // .source)] | sort | join(" ")' "$rendu")"
attendue=passenger_ticket_private_key'>'fidju.account.passenger-ticket.private-key
if [ "$cles" = "$attendue" ]; then
  ok "clé privée du ticket : secret passenger_ticket_private_key monté sous fidju.account.passenger-ticket.private-key"
else
  ko "secrets du ticket dans le cœur : « ${cles:-aucun} » au lieu de « $attendue »"
fi
interr="$(jq -r '[(.services.coeur.secrets // [])[] | select(.source == "passenger_login_open") | (.target // .source)] | join(" ")' "$rendu")"
fichier_interr="$(jq -r '.secrets.passenger_login_open.file // "absent"' "$rendu")"
if [ "$interr" = passenger_login_open ] && [ "${fichier_interr##*/}" = passenger_login_open ]; then
  ok "interrupteur d'ouverture : secret passenger_login_open monté dans le cœur, fichier du dossier des secrets"
else
  ko "interrupteur d'ouverture passenger_login_open absent du cœur ou mal monté (« ${interr:-aucun} », fichier « $fichier_interr »)"
fi
entree="$(jq -r '(.services.coeur.entrypoint // []) | .[0:2] | join(" ")' "$rendu")"
if [ "$entree" = "/bin/bash /opt/fidju/demarrer.sh" ]; then
  ok "point d'entrée du cœur : /opt/fidju/demarrer.sh (la clé montée par configtree n'est lue qu'après ses vérifications)"
else
  ko "point d'entrée du cœur : « ${entree:-aucun} » au lieu de « /bin/bash /opt/fidju/demarrer.sh » : sans demarrer.sh, la clé montée serait lue par Spring sans les vérifications d'ouverture"
fi
fichier_cle="$(jq -r '.secrets.passenger_ticket_private_key.file // "absent"' "$rendu")"
if [ "${fichier_cle##*/}" = passenger_ticket_private_key ]; then
  ok "le secret vient du fichier passenger_ticket_private_key du dossier des secrets"
else
  ko "le secret passenger_ticket_private_key vient de « $fichier_cle »"
fi
for v in FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE; do
  c="$(valeur "$v")"
  k="$(jq -r --arg v "$v" '.services.keycloak.environment[$v] // "absente"' "$rendu")"
  if [ "$c" != absente ] && [ -n "$c" ] && [ "$c" = "$k" ]; then ok "$v : même valeur pour le cœur et pour Keycloak"; else ko "$v : cœur « $c », Keycloak « $k » (non vide et identique attendu)"; fi
done
if [ ! -r "$demarrer" ]; then
  ko "script de démarrage du cœur illisible : $demarrer"
else
  sans_commentaires="$(grep -vE '^[[:space:]]*#' "$demarrer" || true)"
  if grep -qF 'passenger_login_open' <<<"$sans_commentaires" && grep -qF '!= OUVERT' <<<"$sans_commentaires"; then
    ok "demarrer.sh exige le contenu exact OUVERT de l'interrupteur passenger_login_open"
  else
    ko "demarrer.sh n'exige plus le contenu exact OUVERT de l'interrupteur passenger_login_open"
  fi
  for reglage in FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=http://keycloak:8080/auth \
    FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT=20 FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW=15m \
    FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT=100 FIDJU_ACCOUNT_OTP_GLOBAL_SMS_WINDOW=1h FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME=2s; do
    nom="${reglage%%=*}"
    posees="$(grep -E "^[[:space:]]*(export[[:space:]]+)?$nom=" <<<"$sans_commentaires" || true)"
    if [ "$(grep -c . <<<"$posees")" = 1 ] && [ "$(sed -E 's/^[[:space:]]*(export[[:space:]]+)?//; s/[[:space:]]+$//' <<<"$posees")" = "$reglage" ]; then
      ok "demarrer.sh transmet $reglage à l'ouverture, une seule fois (ADR 0078, 0086)"
    else
      ko "demarrer.sh ne transmet pas exactement $reglage une seule fois (ADR 0078, 0086) : « $(tr '\n' ' ' <<<"$posees") »"
    fi
  done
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
