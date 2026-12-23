#!/usr/bin/env bash
# Essai de l'adresse IP comptée par le cœur derrière le frontal Caddy (L1-ACC-01, issue #671 ; ADR 0078 et 0090). Il prouve
# le COMPORTEMENT, pas la configuration : des clients d'adresses différentes ont des compteurs distincts sur requestOtp
# (20 par 15 minutes) et verifyOtp (60 par 15 minutes), et un client ne choisit pas l'adresse sous laquelle il est compté.
#
# Ce que l'essai exécute (mode docker, celui de la CI) : le VRAI Caddyfile de infra/recette/caddy/Caddyfile, le VRAI cœur en
# profil recette déjà démarré et OUVERT, le VRAI réseau docker compose de la recette (service `frontal`, démarré ici sans ses
# dépendances). Les clients sont de vraies adresses source distinctes : des alias posés sur le pont du réseau Docker de la
# recette (ip addr add), d'où curl se lie à une adresse précise (--interface) pour joindre le frontal.
#
# Appels : POST sans jeton, corps INVALIDE ({"phoneNumber":"pas-un-numero"}). Le compteur passe avant la lecture du corps
# (OtpRequestAccessFilter, PassengerLoginAccessFilter) : un appel admis est refusé à la validation (400), sans code généré,
# sans SMS, sans appel au fournisseur ; un appel refusé par le compteur reçoit 429 RATE_LIMITED. Aucun numéro réel, aucun secret.
# Les adresses « usurpées » sont des adresses de documentation (RFC 5737 et 3849), jamais des adresses réelles.
#
# Phase 1, le vrai Caddyfile :
#   - client A : 429 exactement au rang LIMITE+1 ; client B (autre adresse) : pas de 429 pendant que A est refusé ;
#   - client C qui change X-Forwarded-For, Forwarded, X-Real-IP (valeurs multiples, plusieurs en-têtes, IPv6) à chaque appel :
#     429 au MÊME rang que A, donc compté sous son adresse réelle ;
#   - client C2 qui se donne l'adresse de D à chaque appel : 429 au rang LIMITE+1 (sous la sienne), puis D, qui n'a rien
#     envoyé, n'est pas refusé.
# Phase 2, contre-épreuve : même essai avec une COPIE du Caddyfile qui déclare `trusted_proxies static private_ranges` (la panne
# à détecter : Caddy garderait l'en-tête du client). L'essai doit alors DÉTECTER la panne : le client C n'atteint plus 429 au
# rang LIMITE+1. Si la panne passait inaperçue, l'essai échoue.
# Fin : le journal du cœur écrit pendant l'essai ne contient aucune des adresses utilisées.
#
# Usage (mode docker) : avec les variables de la pile de recette posées comme dans le job « Client du cœur en recette »
#   (COMPOSE_FILE, FIDJU_DOMAIN=localhost, secrets jetables) et le cœur démarré ET ouvert :
#     infra/scripts/essayer-adresse-client-recette.sh [--sortie F.md]
# Usage (sans docker, pour essayer le script lui-même, voir tester-essayer-adresse-client-recette.sh) :
#     essayer-adresse-client-recette.sh --sans-docker URL --sources "IP1 IP2 IP3 IP4 IP5 IP6" [--sortie F.md]
#   Phase 1 seulement : le code de sortie dit si la protection tient.
# Le mode docker n'est lancé que par la CI (GITHUB_ACTIONS=true) : sinon, code 2 avant toute action.
# Codes de sortie : 0 tout est conforme ; 1 écart (le tableau dit lequel) ; 2 emploi ou précondition (route fermée, pas de pile).
# Dépendances : curl, jq, python3 ; docker et ip (droits root ou sudo sans mot de passe) en mode docker.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RACINE="$(cd "$SCRIPT_DIR/../.." && pwd)"
CADDYFILE="$RACINE/infra/recette/caddy/Caddyfile"

SANS_DOCKER="" SOURCES_ARG="" SORTIE=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --sans-docker) SANS_DOCKER="${2:?--sans-docker demande une adresse (ex. http://127.0.0.1:8080)}"; shift 2 ;;
    --sources) SOURCES_ARG="${2:?--sources demande six adresses}"; shift 2 ;;
    --sortie) SORTIE="${2:?--sortie demande un fichier}"; shift 2 ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done
# Le mode docker pose des alias d'adresse (sudo ip), recrée le frontal et modifie son Caddyfile : réservé au runner de la CI.
if [ -z "$SANS_DOCKER" ] && [ "${GITHUB_ACTIONS:-}" != true ]; then
  echo "Mode docker refusé hors CI (GITHUB_ACTIONS n'est pas « true ») : rien n'a été fait." >&2
  exit 2
fi
for outil in curl jq python3 openssl; do command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }; done

# Limites de l'ADR 0078 (requestOtp) et de l'ADR 0090 (verifyOtp) : valeurs décidées, pas lues d'une configuration à prouver.
readonly LIMITE_DEMANDE=20 LIMITE_VERIFICATION=60
readonly CHEMIN_DEMANDE=/api/v1/auth/otp/requests CHEMIN_VERIFICATION=/api/v1/auth/otp/verifications
readonly CORPS='{"phoneNumber":"pas-un-numero"}'

NUM=0 ECARTS=0
WORK="$(mktemp -d)"; chmod 0755 "$WORK"
RAPPORT="$WORK/rapport.md"
ALIAS_POSES=() PONT="" SUDO=""
BASE_URL="" RESOLVE=() TLS=()
MODE=docker
SOURCES=()
DEBUT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
FRONTAL_MODIFIE=0

cas() { # cas "libellé" "attendu" "obtenu"
  NUM=$((NUM + 1)); local statut="conforme"
  if [ "$2" != "$3" ]; then statut="ÉCART"; ECARTS=$((ECARTS + 1)); fi
  printf '%3d. %-8s %s | attendu : %s | obtenu : %s\n' "$NUM" "$statut" "$1" "$2" "$3"
  printf '| %d | %s | %s | %s | %s |\n' "$NUM" "$1" "$2" "$3" "$statut" >> "$RAPPORT"
}
section() { printf '\n== %s ==\n' "$1"; printf '| | **%s** | | | |\n' "$1" >> "$RAPPORT"; }
{ echo "# Adresse du client comptée par le cœur derrière le frontal"; echo; echo "| N° | Cas | Attendu | Obtenu | Statut |"; echo "| --- | --- | --- | --- | --- |"; } > "$RAPPORT"

nettoyer() {
  local statut=$?
  if [ "$MODE" = docker ]; then
    if [ "$FRONTAL_MODIFIE" = 1 ]; then rendre_le_vrai_caddyfile >/dev/null 2>&1 || true; fi
    local a
    for a in "${ALIAS_POSES[@]}"; do $SUDO ip addr del "$a/32" dev "$PONT" 2>/dev/null || true; done
  fi
  if [ -n "$SORTIE" ] && [ -s "$RAPPORT" ]; then cp "$RAPPORT" "$SORTIE"; fi
  rm -rf "$WORK"
  exit "$statut"
}
trap nettoyer EXIT

# ---------------------------------------------------------------------------------------------
# Un appel : code HTTP de la réponse. $1 adresse source, $2 chemin, puis les en-têtes de l'appel (« Nom: valeur »).
# ---------------------------------------------------------------------------------------------
appeler() {
  local source="$1" chemin="$2" code; shift 2
  local h args=()
  for h in "$@"; do args+=(--header "$h"); done
  code="$(curl --silent --max-time 30 --output /dev/null --write-out '%{http_code}' "${TLS[@]}" "${RESOLVE[@]}" \
    --interface "$source" --request POST --header 'Content-Type: application/json' --data "$CORPS" \
    "${args[@]}" "$BASE_URL$chemin" || true)"
  echo "$code"
}
# Appel admis par le compteur : refusé ensuite par la validation du corps (4xx), ni 401 (route fermée), ni 403, ni 429.
admis() { case "$1" in 401 | 403 | 429) return 1 ;; 4[0-9][0-9]) return 0 ;; *) return 1 ;; esac }

# En-têtes d'un client qui change d'adresse annoncée à chaque appel : $1 rang de l'appel. Un tour sur sept formes, avec
# des adresses de documentation (RFC 5737 : 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24 ; RFC 3849 : 2001:db8::/32).
entetes_rotation() {
  local i="$1" n=$(($1 % 250 + 1))
  case $((i % 7)) in
    0) ENT=("X-Forwarded-For: 203.0.113.$n") ;;
    1) ENT=("X-Forwarded-For: 198.51.100.$n, 192.0.2.$n, 203.0.113.$n") ;;
    2) ENT=("X-Forwarded-For: 203.0.113.$n" "X-Forwarded-For: 198.51.100.$n") ;;
    3) ENT=("Forwarded: for=203.0.113.$n;proto=https" "X-Real-IP: 198.51.100.$n") ;;
    4) ENT=("X-Real-IP: 192.0.2.$n") ;;
    5) ENT=("X-Forwarded-For: 2001:db8:$n::1") ;;
    *) ENT=("X-Forwarded-For: 203.0.113.$n" "Forwarded: for=198.51.100.$n" "X-Real-IP: 192.0.2.$n" "X-Forwarded-Host: autre.invalide" "X-Forwarded-Proto: http") ;;
  esac
}
# En-têtes d'un client qui se donne l'adresse de la victime ($2) : quatre formes en tournant.
entetes_usurpation() {
  case $(($1 % 4)) in
    0) ENT=("X-Forwarded-For: $2") ;;
    1) ENT=("X-Forwarded-For: $2, 203.0.113.9") ;;
    2) ENT=("Forwarded: for=$2" "X-Real-IP: $2") ;;
    *) ENT=("X-Forwarded-For: 203.0.113.9" "X-Forwarded-For: $2") ;;
  esac
}

# Fait LIMITE+1 appels depuis $1 vers $2 avec le générateur d'en-têtes $3 (et son argument $4) ; écrit le rang du premier 429
# (0 s'il n'y en a pas). Un appel qui n'est ni admis ni 429 (route fermée, cœur absent) arrête l'essai : on ne conclut rien.
rang_du_premier_429() { # source chemin limite generateur [argument]
  local source="$1" chemin="$2" limite="$3" generateur="$4" arg="${5:-}" i code rang=0
  for i in $(seq 1 $((limite + 1))); do
    ENT=()
    if [ "$generateur" != aucun ]; then "$generateur" "$i" "$arg"; fi
    code="$(appeler "$source" "$chemin" "${ENT[@]}")"
    if [ "$code" = 429 ]; then
      [ "$rang" -ne 0 ] || rang="$i"
    elif ! admis "$code"; then
      echo "Appel $i vers $chemin : code $code, ni admis (4xx) ni 429. Route fermée ou cœur absent : rien à conclure." >&2
      return 2
    fi
  done
  echo "$rang"
}
un_appel() { # source chemin [en-têtes] : code
  local source="$1" chemin="$2"; shift 2
  appeler "$source" "$chemin" "$@"
}

# ---------------------------------------------------------------------------------------------
# Phase 1 (et sa répétition en contre-épreuve) sur une route
# ---------------------------------------------------------------------------------------------
phase_une_route() { # nom chemin limite  (utilise SRC_A SRC_B SRC_C SRC_C2 SRC_D)
  local nom="$1" chemin="$2" limite="$3" attendu=$(($3 + 1)) rang code
  section "$nom : $limite appels admis par adresse, puis 429"
  rang="$(rang_du_premier_429 "$SRC_A" "$chemin" "$limite" aucun)" || exit 2
  cas "$nom, client A (adresse propre) : rang du premier 429" "$attendu" "$rang"
  code="$(un_appel "$SRC_B" "$chemin")"
  if admis "$code"; then code="admis"; fi
  cas "$nom, client B (autre adresse), pendant que A est refusé : premier appel" "admis" "$code"
  rang="$(rang_du_premier_429 "$SRC_C" "$chemin" "$limite" entetes_rotation)" || exit 2
  cas "$nom, client C qui change X-Forwarded-For, Forwarded et X-Real-IP à chaque appel : rang du premier 429" "$attendu" "$rang"
  rang="$(rang_du_premier_429 "$SRC_C2" "$chemin" "$limite" entetes_usurpation "$SRC_D")" || exit 2
  cas "$nom, client C2 qui se donne l'adresse de D à chaque appel : rang du premier 429 (compté sous sa propre adresse)" "$attendu" "$rang"
  code="$(un_appel "$SRC_D" "$chemin")"
  if admis "$code"; then code="admis"; fi
  cas "$nom, client D (adresse usurpée par C2, rien envoyé avant) : premier appel" "admis" "$code"
}

# ---------------------------------------------------------------------------------------------
# Mode docker
# ---------------------------------------------------------------------------------------------
compose() { docker compose "$@"; }
frontal_pret() { # attend que le frontal réponde sur /actuator/health, via le cœur (donc de bout en bout)
  local fin=$((SECONDS + 120)) code
  until code="$(curl --silent --max-time 10 --output /dev/null --write-out '%{http_code}' "${TLS[@]}" "${RESOLVE[@]}" "$BASE_URL/actuator/health" || true)"; [ "$code" = 200 ]; do
    if [ "$SECONDS" -ge "$fin" ]; then
      compose logs --no-color --tail 40 frontal >&2 || true
      echo "Le frontal ne répond pas 200 sur /actuator/health (dernier code : $code)." >&2
      return 1
    fi
    sleep 2
  done
}
adresse_frontal() {
  local id; id="$(compose ps -q frontal)" || return 1
  docker inspect "$id" | jq -r '.[0].NetworkSettings.Networks | to_entries[0].value.IPAddress'
}
demarrer_frontal() { # [fichiers compose supplémentaires] ; le Caddyfile monté est celui du compose passé
  compose up -d --no-deps --force-recreate frontal >/dev/null || return 1
  local ip; ip="$(adresse_frontal)" || return 1
  if [ -z "$ip" ] || [ "$ip" = null ]; then echo "Adresse du frontal introuvable." >&2; return 1; fi
  RESOLVE=(--resolve "localhost:443:$ip")
  frontal_pret || return 1
}
# Appelée sous `||` (arrêt de l'essai) : set -e n'y agit pas, chaque étape se termine donc par `|| return 1`.
rendre_le_vrai_caddyfile() {
  local ancien="$COMPOSE_FILE"
  COMPOSE_FILE="${COMPOSE_FILE_ORIGINE:-$ancien}"; export COMPOSE_FILE
  demarrer_frontal || return 1
  if [ "$(compose exec -T frontal sh -c 'grep -c trusted_proxies /etc/caddy/Caddyfile || true')" != 0 ]; then
    echo "Le frontal porte encore la copie avec la panne." >&2
    return 1
  fi
  FRONTAL_MODIFIE=0
}
preparer_docker() {
  command -v docker >/dev/null || { echo "Outil manquant : docker" >&2; exit 2; }
  command -v ip >/dev/null || { echo "Outil manquant : ip" >&2; exit 2; }
  [ -n "${COMPOSE_FILE:-}" ] || { echo "COMPOSE_FILE n'est pas posé : lancer l'essai avec les variables de la pile de recette." >&2; exit 2; }
  COMPOSE_FILE_ORIGINE="$COMPOSE_FILE"
  if [ "$(id -u)" -ne 0 ]; then SUDO="sudo -n"; fi
  BASE_URL="https://localhost"; TLS=(--insecure)
  local id etat
  id="$(compose ps -q coeur)"
  [ -n "$id" ] || { echo "Le cœur n'est pas démarré (docker compose up -d postgres keycloak coeur, route ouverte)." >&2; exit 2; }
  etat="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id")"
  [ "$etat" = healthy ] || { echo "Le cœur n'est pas en bonne santé ($etat)." >&2; exit 2; }
  # Le cœur est celui de la recette, avec le faux fournisseur de SMS et la connexion du passager OUVERTE, aux limites décidées.
  local journal env_coeur v
  journal="$(compose logs --no-color coeur)"
  grep -qF '[fidju-coeur] SMS : faux fournisseur' <<<"$journal" || { echo "Le cœur n'est pas sur le faux fournisseur de SMS : l'essai ne tourne pas." >&2; exit 2; }
  grep -qF '[fidju-coeur] connexion du passager : OUVERTE' <<<"$journal" || { echo "La connexion du passager n'est pas OUVERTE : le compteur ne s'applique pas (401)." >&2; exit 2; }
  env_coeur="$(compose exec -T coeur sh -c "tr '\\0' '\\n' </proc/1/environ")"
  for v in FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT=$LIMITE_DEMANDE FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW=15m \
    FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=$LIMITE_VERIFICATION FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=15m SPRING_PROFILES_ACTIVE=recette; do
    grep -qxF "$v" <<<"$env_coeur" || { echo "Le cœur ne porte pas $v : l'essai attend les limites des ADR 0078 et 0090." >&2; exit 2; }
  done
  # Le vrai Caddyfile, tel que le compose le monte.
  demarrer_frontal || { echo "Le frontal n'a pas démarré." >&2; exit 2; }
  [ "$(compose exec -T frontal sh -c 'grep -c trusted_proxies /etc/caddy/Caddyfile || true')" = 0 ] ||
    { echo "Le Caddyfile monté déclare trusted_proxies : ce n'est pas celui de la recette." >&2; exit 2; }
  cmp -s "$CADDYFILE" <(compose exec -T frontal cat /etc/caddy/Caddyfile) || { echo "Le Caddyfile monté diffère de infra/recette/caddy/Caddyfile." >&2; exit 2; }
  # Six adresses source : les dernières adresses du sous-réseau du frontal, posées en alias sur son pont.
  local frontal_ip reseau sous_reseau ip i
  frontal_ip="$(adresse_frontal)"
  PONT="$(ip -o route get "$frontal_ip" | sed -n 's/.* dev \([^ ]*\).*/\1/p' | head -n 1)"
  [ -n "$PONT" ] || { echo "Pont du réseau du frontal introuvable." >&2; exit 2; }
  reseau="$(docker inspect "$(compose ps -q frontal)" | jq -r '.[0].NetworkSettings.Networks | to_entries[0].value.NetworkID')"
  sous_reseau="$(docker network inspect "$reseau" | jq -r '[.[0].IPAM.Config[].Subnet | select(contains(":") | not)][0]')"
  mapfile -t SOURCES < <(python3 -I -c 'import ipaddress, sys
n = ipaddress.ip_network(sys.argv[1])
for k in range(2, 8):
    print(n.broadcast_address - k)' "$sous_reseau")
  for ip in "${SOURCES[@]}"; do
    $SUDO ip addr add "$ip/32" dev "$PONT"
    ALIAS_POSES+=("$ip")
  done
  i=${#SOURCES[@]}; [ "$i" = 6 ] || { echo "Six adresses source attendues, obtenu $i." >&2; exit 2; }
}
# Même essai, mais le Caddyfile est une copie avec la panne : Caddy fait confiance aux adresses privées et garde l'en-tête du client.
installer_la_panne() {
  local pile="$WORK/panne"; mkdir -p "$pile"; chmod 0755 "$pile"
  sed 's/^\([[:space:]]*\)protocols h1 h2$/&\n\1trusted_proxies static private_ranges/' "$CADDYFILE" > "$pile/Caddyfile"
  chmod 0644 "$pile/Caddyfile"
  grep -qE '^[[:space:]]*trusted_proxies static private_ranges$' "$pile/Caddyfile" || { echo "La copie du Caddyfile n'a pas reçu la panne (le Caddyfile a changé ?)." >&2; exit 2; }
  printf 'services:\n  frontal:\n    volumes:\n      - %s:/etc/caddy/Caddyfile:ro\n' "$pile/Caddyfile" > "$pile/surcharge.yaml"
  FRONTAL_MODIFIE=1
  COMPOSE_FILE="$COMPOSE_FILE_ORIGINE:$pile/surcharge.yaml"; export COMPOSE_FILE
  demarrer_frontal || { echo "Le frontal n'a pas redémarré avec la copie portant la panne." >&2; exit 2; }
  [ "$(compose exec -T frontal sh -c 'grep -c "trusted_proxies static private_ranges" /etc/caddy/Caddyfile || true')" = 1 ] ||
    { echo "Le frontal n'a pas pris la copie avec la panne." >&2; exit 2; }
}

# ---------------------------------------------------------------------------------------------
# Déroulement
# ---------------------------------------------------------------------------------------------
if [ -n "$SANS_DOCKER" ]; then
  MODE=essai
  BASE_URL="${SANS_DOCKER%/}"
  # shellcheck disable=SC2206 # séparation voulue : une adresse par mot
  SOURCES=($SOURCES_ARG)
  [ "${#SOURCES[@]}" = 6 ] || { echo "--sources demande six adresses." >&2; exit 2; }
else
  preparer_docker
fi
SRC_A="${SOURCES[0]}" SRC_B="${SOURCES[1]}" SRC_C="${SOURCES[2]}" SRC_C2="${SOURCES[3]}" SRC_D="${SOURCES[4]}" SRC_E="${SOURCES[5]}"

section "Phase 1 : vrai Caddyfile"
phase_une_route "requestOtp" "$CHEMIN_DEMANDE" "$LIMITE_DEMANDE"
phase_une_route "verifyOtp" "$CHEMIN_VERIFICATION" "$LIMITE_VERIFICATION"

if [ "$MODE" = docker ]; then
  # Format réel du journal de Caddy : une requête GET /actuator/health?preuve=<mot> (mot tiré au hasard) depuis le client A ;
  # la ligne du journal du frontal qui porte ce mot doit porter l'adresse source de A dans remote_ip. L'adresse n'est jamais écrite.
  mot="adresse$(openssl rand -hex 8)"
  appeler_get() { curl --silent --max-time 30 --output /dev/null --write-out '%{http_code}' "${TLS[@]}" "${RESOLVE[@]}" --interface "$1" "$BASE_URL$2" || true; }
  section "Journal du frontal"
  cas "requête GET /actuator/health?preuve=… depuis A : code" 200 "$(appeler_get "$SRC_A" "/actuator/health?preuve=$mot")"
  ligne="absente"
  for _ in 1 2 3 4 5; do
    ligne="$(compose logs --no-color --no-log-prefix frontal 2>&1 | grep -F "preuve=$mot" | tail -n 1 || true)"
    [ -z "$ligne" ] || break
    sleep 1
  done
  if [ -z "$ligne" ]; then resultat="ligne absente du journal"
  elif grep -qF "\"remote_ip\":\"$SRC_A\"" <<<"$ligne"; then resultat="conforme"
  else resultat="non conforme"; fi
  cas "journal du frontal : remote_ip de la ligne ?preuve= égale à l'adresse source de A" "conforme" "$resultat"
  # Journal du cœur : aucune adresse utilisée par l'essai (sources, adresses de documentation annoncées).
  journal="$(compose logs --no-color --since "$DEBUT" coeur 2>&1)"
  trouve="aucune"
  for ip in "${SOURCES[@]}"; do if grep -qF -- "$ip" <<<"$journal"; then trouve="adresse $ip"; fi; done
  if grep -qE '(^|[^0-9])(203\.0\.113|198\.51\.100|192\.0\.2)\.[0-9]|2001:db8' <<<"$journal"; then trouve="adresse de documentation annoncée par un client"; fi
  section "Journal du cœur"
  cas "adresse d'un client dans le journal du cœur écrit pendant l'essai" "aucune" "$trouve"

  # Phase 2 : contre-épreuve. La panne est installée ; l'essai doit la voir.
  section "Phase 2 : contre-épreuve (Caddyfile avec trusted_proxies : la panne doit être détectée)"
  installer_la_panne
  for r in "requestOtp $CHEMIN_DEMANDE $LIMITE_DEMANDE" "verifyOtp $CHEMIN_VERIFICATION $LIMITE_VERIFICATION"; do
    # shellcheck disable=SC2086 # trois mots
    set -- $r
    rang="$(rang_du_premier_429 "$SRC_E" "$2" "$3" entetes_rotation)" || exit 2
    if [ "$rang" = "$(($3 + 1))" ]; then resultat="panne NON détectée (429 au rang $rang)"; else resultat="panne détectée (premier 429 : $([ "$rang" = 0 ] && echo aucun || echo "rang $rang") au lieu du rang $(($3 + 1)))"; fi
    cas "$1, client E qui change X-Forwarded-For avec la panne installée : l'essai la détecte" "panne détectée (premier 429 : aucun au lieu du rang $(($3 + 1)))" "$resultat"
  done
  rendre_le_vrai_caddyfile || { echo "Le vrai Caddyfile n'a pas pu être remis en place." >&2; ECARTS=$((ECARTS + 1)); }
fi

echo
if [ "$ECARTS" -eq 0 ]; then
  echo "Résultat : $NUM cas conformes."
else
  echo "Résultat : $ECARTS écart(s) sur $NUM cas." >&2
  exit 1
fi
