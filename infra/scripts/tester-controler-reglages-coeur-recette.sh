#!/usr/bin/env bash
# Essai de infra/scripts/controler-reglages-coeur-recette.sh : le contrôle réussit sur la configuration réelle et ÉCHOUE
# quand une valeur manque, change, ou quand quelque chose d'interdit apparaît : limite de requestOtp ou clé du ticket posée
# par compose.yaml, second interrupteur, secret de la clé absent ou mal nommé, émetteur ou audience qui diffèrent de ceux de
# Keycloak, limite de l'ADR 0078 absente, changée ou doublée dans demarrer.sh. Prouve aussi qu'un .env ou une variable du
# shell ne peut pas changer les sept réglages (valeurs fixées dans compose.yaml).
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
unset FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW FIDJU_PAYMENT_WAVE_QR_ENABLED \
  FIDJU_PRICING_ESTIMATE_VALIDITY FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE \
  FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH

docker compose config --format json >"$dossier/base.json" || { echo "docker compose config a échoué." >&2; exit 2; }

demarrer_reel="$racine/infra/recette/coeur/demarrer.sh"
passe() { # description, rendu [Caddyfile [demarrer.sh]]
  if FIDJU_CADDYFILE="${3:-}" FIDJU_DEMARRER_COEUR="${4:-$demarrer_reel}" "$controle" "$2" >"$dossier/sortie" 2>&1; then ok "$1"; else ko "$1 : le contrôle aurait dû réussir"; sed 's/^/           /' "$dossier/sortie"; fi
}
refuse() { # description, rendu, motif attendu dans la sortie [Caddyfile [demarrer.sh]]
  if FIDJU_CADDYFILE="${4:-}" FIDJU_DEMARRER_COEUR="${5:-$demarrer_reel}" "$controle" "$2" >"$dossier/sortie" 2>&1; then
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
for v in FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW FIDJU_PAYMENT_WAVE_QR_ENABLED \
  FIDJU_PRICING_ESTIMATE_VALIDITY FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE \
  FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH; do
  modifie "sans-$v" "del(.services.coeur.environment.$v)"
  refuse "$v absente" "$dossier/sans-$v.json" "$v : « absente »" "$caddyfile_reel"
done
modifie limite-autre '.services.coeur.environment.FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT = "20"'
refuse "limite à 20 au lieu de 60" "$dossier/limite-autre.json" "au lieu de « 60 »" "$caddyfile_reel"
modifie fenetre-autre '.services.coeur.environment.FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW = "1h"'
refuse "fenêtre de 1h au lieu de 15m" "$dossier/fenetre-autre.json" "au lieu de « 15m »" "$caddyfile_reel"
modifie wave-actif '.services.coeur.environment.FIDJU_PAYMENT_WAVE_QR_ENABLED = "true"'
refuse "paiement Wave par QR actif" "$dossier/wave-actif.json" "au lieu de « false »" "$caddyfile_reel"
modifie validite-autre '.services.coeur.environment.FIDJU_PRICING_ESTIMATE_VALIDITY = "30m"'
refuse "prix valable 30m au lieu de 10m" "$dossier/validite-autre.json" "au lieu de « 10m »" "$caddyfile_reel"
modifie recu-limite-autre '.services.coeur.environment.FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE = "3"'
refuse "3 envois du reçu au lieu de 1" "$dossier/recu-limite-autre.json" "au lieu de « 1 »" "$caddyfile_reel"
for v in FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH; do
  modifie "autre-$v" ".services.coeur.environment.$v |= \"FIDJU \" + ."
  refuse "$v changé (« FIDJU » ajouté au début)" "$dossier/autre-$v.json" "au lieu de « Recu " "$caddyfile_reel"
done
modifie sans-environnement 'del(.services.coeur.environment)'
refuse "service sans aucune variable" "$dossier/sans-environnement.json" "« absente »" "$caddyfile_reel"

echo "L'ouverture est décidée par demarrer.sh seul (fichiers montés : clé, interrupteur, client fidju-backend)"
for v in FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT=20 FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW=15m FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT=100 \
  FIDJU_ACCOUNT_OTP_GLOBAL_SMS_WINDOW=1h FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME=2s FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=http://keycloak:8080/auth \
  FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY=x FIDJU_ACCOUNT_PASSENGERTICKET_PRIVATEKEY=x; do
  modifie "env-${v%%=*}" ".services.coeur.environment.${v%%=*} = \"${v#*=}\""
  refuse "${v%%=*} posée par compose.yaml" "$dossier/env-${v%%=*}.json" "hors de demarrer.sh" "$caddyfile_reel"
done
modifie interrupteur '.services.coeur.environment.FIDJU_PASSENGER_LOGIN_ENABLED = "true"'
refuse "second interrupteur de la connexion du passager" "$dossier/interrupteur.json" "l'ouverture est décidée par demarrer.sh seul" "$caddyfile_reel"
modifie sans-secret-cle 'del(.services.coeur.secrets[] | select(.source == "passenger_ticket_private_key"))'
refuse "clé du ticket non montée dans le cœur" "$dossier/sans-secret-cle.json" "« aucun » au lieu de" "$caddyfile_reel"
modifie sans-interrupteur 'del(.services.coeur.secrets[] | select(.source == "passenger_login_open"))'
refuse "interrupteur d'ouverture non monté dans le cœur" "$dossier/sans-interrupteur.json" "passenger_login_open absent du cœur" "$caddyfile_reel"
modifie interrupteur-fichier '.secrets.passenger_login_open.file = "/opt/fidju/secrets/autre"'
refuse "interrupteur lu dans un autre fichier" "$dossier/interrupteur-fichier.json" "passenger_login_open absent du cœur ou mal monté" "$caddyfile_reel"
modifie sans-point-entree 'del(.services.coeur.entrypoint)'
refuse "cœur sans le point d'entrée demarrer.sh" "$dossier/sans-point-entree.json" "point d'entrée du cœur : « aucun »" "$caddyfile_reel"
modifie autre-point-entree '.services.coeur.entrypoint = ["java", "-jar", "/app/fidju-core.jar"]'
refuse "cœur lancé directement, sans demarrer.sh" "$dossier/autre-point-entree.json" "au lieu de « /bin/bash /opt/fidju/demarrer.sh »" "$caddyfile_reel"
sed "s/!= OUVERT/!= PRET/" "$demarrer_reel" >"$dossier/demarrer-sans-ouvert.sh"
refuse "demarrer.sh n'exige plus le contenu exact OUVERT" "$dossier/base.json" "n'exige plus le contenu exact OUVERT" "$caddyfile_reel" "$dossier/demarrer-sans-ouvert.sh"
modifie cle-autre-nom '(.services.coeur.secrets[] | select(.source == "passenger_ticket_private_key") | .target) = "fidju.account.passenger-ticket.private-keys"'
refuse "clé du ticket montée sous un autre nom" "$dossier/cle-autre-nom.json" "au lieu de" "$caddyfile_reel"
modifie cle-doublee '.services.coeur.secrets += [{"source": "passenger_ticket_public_keys", "target": "passenger_ticket_public_keys"}]'
refuse "second secret du ticket dans le cœur" "$dossier/cle-doublee.json" "au lieu de" "$caddyfile_reel"
modifie cle-autre-fichier '.secrets.passenger_ticket_private_key.file = "/opt/fidju/secrets/autre"'
refuse "secret de la clé lu dans un autre fichier" "$dossier/cle-autre-fichier.json" "vient de" "$caddyfile_reel"
modifie emetteur-autre '.services.coeur.environment.FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER = "autre-emetteur"'
refuse "émetteur du cœur différent de celui de Keycloak" "$dossier/emetteur-autre.json" "FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER : cœur" "$caddyfile_reel"
modifie audience-autre '.services.keycloak.environment.FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE = "autre-audience"'
refuse "audience de Keycloak différente de celle du cœur" "$dossier/audience-autre.json" "FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE : cœur" "$caddyfile_reel"
modifie audience-vide 'del(.services.coeur.environment.FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE) | del(.services.keycloak.environment.FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE)'
refuse "audience absente des deux côtés" "$dossier/audience-vide.json" "non vide et identique" "$caddyfile_reel"
# Limites de l'ADR 0078 dans demarrer.sh : valeur changée, absente, doublée, citée en commentaire seulement.
cp "$demarrer_reel" "$dossier/demarrer-base.sh"
for r in FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT=20@21 FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW=15m@1h FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT=100@1000 \
  FIDJU_ACCOUNT_OTP_GLOBAL_SMS_WINDOW=1h@15m FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME=2s@1s FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=http://keycloak:8080/auth@http://keycloak:8080; do
  nom="${r%%=*}"; reste="${r#*=}"; avant="${reste%@*}"; apres="${reste#*@}"
  sed "s|^\( *export $nom\)=.*|\1=$apres|" "$dossier/demarrer-base.sh" >"$dossier/demarrer-$nom-change.sh"
  cmp -s "$dossier/demarrer-base.sh" "$dossier/demarrer-$nom-change.sh" && ko "essai mal construit : $nom inchangé"
  refuse "demarrer.sh : $nom = $apres au lieu de $avant" "$dossier/base.json" "ne transmet pas exactement $nom=$avant" "$caddyfile_reel" "$dossier/demarrer-$nom-change.sh"
  grep -vE "^ *export $nom=" "$dossier/demarrer-base.sh" >"$dossier/demarrer-$nom-absent.sh"
  refuse "demarrer.sh : $nom absente" "$dossier/base.json" "ne transmet pas exactement $nom=$avant" "$caddyfile_reel" "$dossier/demarrer-$nom-absent.sh"
  { cat "$dossier/demarrer-base.sh"; printf 'export %s=%s\n' "$nom" "$apres"; } >"$dossier/demarrer-$nom-double.sh"
  refuse "demarrer.sh : $nom posée deux fois" "$dossier/base.json" "ne transmet pas exactement $nom=$avant" "$caddyfile_reel" "$dossier/demarrer-$nom-double.sh"
  sed "s|^ *export $nom=|  # export $nom=|" "$dossier/demarrer-base.sh" >"$dossier/demarrer-$nom-commente.sh"
  refuse "demarrer.sh : $nom citée en commentaire seulement" "$dossier/base.json" "ne transmet pas exactement $nom=$avant" "$caddyfile_reel" "$dossier/demarrer-$nom-commente.sh"
done
refuse "script de démarrage du cœur introuvable" "$dossier/base.json" "illisible" "$caddyfile_reel" "$dossier/n-existe-pas.sh"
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
printf '# trusted_proxies : cité en commentaire seulement\n{\n}\n' >"$dossier/Caddyfile-commentaire"
passe "mot cité en commentaire seulement" "$dossier/base.json" "$dossier/Caddyfile-commentaire"

echo "Un .env ou le shell ne change pas les réglages"
printf '%s\n' FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=1 FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=1s FIDJU_PAYMENT_WAVE_QR_ENABLED=true FIDJU_PRICING_ESTIMATE_VALIDITY=1s FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE=9 \
  FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE=autre FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH=autre >"$dossier/hostile.env"
docker compose --env-file "$dossier/hostile.env" config --format json >"$dossier/avec-env.json" || ko "rendu avec fichier .env hostile impossible"
passe "fichier .env hostile ignoré" "$dossier/avec-env.json" "$caddyfile_reel"
FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=1 FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=1s FIDJU_PAYMENT_WAVE_QR_ENABLED=true FIDJU_PRICING_ESTIMATE_VALIDITY=1s FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE=9 \
  FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE=autre FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH=autre \
  docker compose config --format json >"$dossier/avec-shell.json" || ko "rendu avec variables du shell hostiles impossible"
passe "variables du shell hostiles ignorées" "$dossier/avec-shell.json" "$caddyfile_reel"

if [ "$echecs" -ne 0 ]; then
  echo "$echecs essai(s) en échec." >&2
  exit 1
fi
echo "Tous les essais sont conformes."
