#!/usr/bin/env bash
# Essai de infra/scripts/controler-reglages-coeur-recette.sh : le contrôle réussit sur la configuration réelle et ÉCHOUE
# quand une valeur manque, change, ou quand quelque chose d'interdit apparaît. Prouve aussi qu'un .env ou une variable
# du shell ne peut pas changer les trois réglages (valeurs fixées dans compose.yaml).
# Les variables obligatoires de compose.yaml reçoivent des valeurs d'essai si elles ne sont pas déjà posées.
# Aucun démarrage de conteneur : seul `docker compose config` est lancé. Aucun secret.
# Usage : infra/scripts/tester-controler-reglages-coeur-recette.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
controle="$racine/infra/scripts/controler-reglages-coeur-recette.sh"
dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }

if ! command -v docker >/dev/null || ! command -v jq >/dev/null; then
  echo "docker (compose) et jq sont requis." >&2
  exit 2
fi
export COMPOSE_FILE="$racine/infra/recette/compose.yaml"
: "${FIDJU_DOMAIN:=localhost}" "${FIDJU_CORE_IMAGE:=fidju-coeur:essai}" "${FIDJU_BACKOFFICE_IMAGE:=fidju-backoffice:essai}"
: "${FIDJU_CARTE_IMAGE:=fidju-carte:essai}" "${FIDJU_KEYCLOAK_IMAGE:=fidju-keycloak:essai}"
: "${FIDJU_OSRM_EXTRACT_URL:=https://exemple.invalide/essai.osm.pbf}" "${FIDJU_SECRETS_DIR:=$dossier/secrets}" "${FIDJU_APK_DIR:=$dossier/apk}"
export FIDJU_DOMAIN FIDJU_CORE_IMAGE FIDJU_BACKOFFICE_IMAGE FIDJU_CARTE_IMAGE FIDJU_KEYCLOAK_IMAGE FIDJU_OSRM_EXTRACT_URL FIDJU_SECRETS_DIR FIDJU_APK_DIR
# Rien d'hérité du poste ne doit fausser l'essai.
unset FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW FIDJU_PAYMENT_WAVE_QR_ENABLED

docker compose config --format json >"$dossier/base.json" || { echo "docker compose config a échoué." >&2; exit 2; }

passe() { # description, rendu [Caddyfile]
  if FIDJU_CADDYFILE="${3:-}" "$controle" "$2" >"$dossier/sortie" 2>&1; then ok "$1"; else ko "$1 : le contrôle aurait dû réussir"; sed 's/^/           /' "$dossier/sortie"; fi
}
refuse() { # description, rendu, motif attendu dans la sortie [Caddyfile]
  if FIDJU_CADDYFILE="${4:-}" "$controle" "$2" >"$dossier/sortie" 2>&1; then
    ko "$1 : le contrôle aurait dû échouer"
  elif grep -qF -- "$3" "$dossier/sortie"; then
    ok "$1 : refusé (« $3 »)"
  else
    ko "$1 : refusé, mais pour un autre motif"; sed 's/^/           /' "$dossier/sortie"
  fi
}
modifie() { # nom du rendu, filtre jq
  jq "$2" "$dossier/base.json" >"$dossier/$1.json"
}
caddyfile_reel="$racine/infra/recette/caddy/Caddyfile"

echo "Configuration réelle"
passe "rendu réel de compose.yaml" "$dossier/base.json" "$caddyfile_reel"

echo "Une valeur manque ou change"
for v in FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW FIDJU_PAYMENT_WAVE_QR_ENABLED; do
  modifie "sans-$v" "del(.services.coeur.environment.$v)"
  refuse "$v absente" "$dossier/sans-$v.json" "$v : « absente »" "$caddyfile_reel"
done
modifie limite-autre '.services.coeur.environment.FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT = "20"'
refuse "limite à 20 au lieu de 60" "$dossier/limite-autre.json" "au lieu de « 60 »" "$caddyfile_reel"
modifie fenetre-autre '.services.coeur.environment.FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW = "1h"'
refuse "fenêtre de 1h au lieu de 15m" "$dossier/fenetre-autre.json" "au lieu de « 15m »" "$caddyfile_reel"
modifie wave-actif '.services.coeur.environment.FIDJU_PAYMENT_WAVE_QR_ENABLED = "true"'
refuse "paiement Wave par QR actif" "$dossier/wave-actif.json" "au lieu de « false »" "$caddyfile_reel"
modifie sans-environnement 'del(.services.coeur.environment)'
refuse "service sans aucune variable" "$dossier/sans-environnement.json" "« absente »" "$caddyfile_reel"

echo "Ce qui ne doit pas s'ouvrir"
modifie request-otp '.services.coeur.environment.FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT = "20"'
refuse "limite de requestOtp posée" "$dossier/request-otp.json" "#516" "$caddyfile_reel"
modifie sms-global '.services.coeur.environment.FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT = "100"'
refuse "limite globale de SMS posée" "$dossier/sms-global.json" "#516" "$caddyfile_reel"
modifie cle-variable '.services.coeur.environment.FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY = "x"'
refuse "clé du ticket en variable" "$dossier/cle-variable.json" "clé de signature du ticket" "$caddyfile_reel"
modifie cle-secret '.services.coeur.secrets += [{"source": "passenger_ticket_private_key", "target": "fidju.account.passenger-ticket.private-key"}]'
refuse "clé du ticket en secret monté" "$dossier/cle-secret.json" "clé de signature du ticket" "$caddyfile_reel"
printf '{\n\tservers {\n\t\ttrusted_proxies static private_ranges\n\t}\n}\n' >"$dossier/Caddyfile-confiant"
refuse "Caddyfile avec proxys de confiance" "$dossier/base.json" "proxys de confiance" "$dossier/Caddyfile-confiant"
i=0
for d in 'header_up X-Forwarded-For {header.X-Forwarded-For}' 'header_up +X-Forwarded-For {header.X-Forwarded-For}' \
  'header_up -X-Forwarded-For' 'HEADER_UP x-forwarded-for {http.request.header.X-Forwarded-For}' 'header_up @autre X-Forwarded-For 1.2.3.4' \
  'request_header X-Forwarded-For 1.2.3.4' 'request_header -x-forwarded-for' 'request_header {' ; do
  i=$((i + 1))
  if [ "$d" = 'request_header {' ]; then
    printf ':443 {\n\treverse_proxy coeur:8080 {\n\t\theader_up {\n\t\t\tX-Forwarded-For 1.2.3.4\n\t\t}\n\t}\n}\n' >"$dossier/Caddyfile-xff-$i"
    d='bloc header_up avec X-Forwarded-For'
  else
    printf ':443 {\n\treverse_proxy coeur:8080 {\n\t\t%s\n\t}\n}\n' "$d" >"$dossier/Caddyfile-xff-$i"
  fi
  refuse "Caddyfile : $d" "$dossier/base.json" "réécrit X-Forwarded-For" "$dossier/Caddyfile-xff-$i"
done
printf ':443 {\n\treverse_proxy coeur:8080 {\n\t\t# header_up X-Forwarded-For 1.2.3.4\n\t\theader_up X-Real-IP {remote_host}\n\t}\n}\n' >"$dossier/Caddyfile-xff-commentaire"
passe "réécriture de X-Forwarded-For citée en commentaire seulement, autre en-tête admis" "$dossier/base.json" "$dossier/Caddyfile-xff-commentaire"
modifie cle-spring '.services.coeur.environment.FIDJU_ACCOUNT_PASSENGERTICKET_PRIVATEKEY = "x"'
refuse "clé du ticket, forme Spring sans tirets" "$dossier/cle-spring.json" "clé de signature du ticket" "$caddyfile_reel"
printf '# trusted_proxies : cité en commentaire seulement\n{\n}\n' >"$dossier/Caddyfile-commentaire"
passe "mot cité en commentaire seulement" "$dossier/base.json" "$dossier/Caddyfile-commentaire"

echo "Un .env ou le shell ne change pas les réglages"
printf '%s\n' FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=1 FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=1s FIDJU_PAYMENT_WAVE_QR_ENABLED=true >"$dossier/hostile.env"
docker compose --env-file "$dossier/hostile.env" config --format json >"$dossier/avec-env.json" || ko "rendu avec fichier .env hostile impossible"
passe "fichier .env hostile ignoré" "$dossier/avec-env.json" "$caddyfile_reel"
FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=1 FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=1s FIDJU_PAYMENT_WAVE_QR_ENABLED=true \
  docker compose config --format json >"$dossier/avec-shell.json" || ko "rendu avec variables du shell hostiles impossible"
passe "variables du shell hostiles ignorées" "$dossier/avec-shell.json" "$caddyfile_reel"

if [ "$echecs" -ne 0 ]; then
  echo "$echecs essai(s) en échec." >&2
  exit 1
fi
echo "Tous les essais sont conformes."
