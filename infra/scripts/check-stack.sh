#!/usr/bin/env bash
# Vérification de la pile de développement FIDJU (utilisé par la CI et à la main).
#
# Usage, depuis n'importe quel dossier, une fois `docker compose up -d` lancé :
#   infra/scripts/check-stack.sh
#
# Contrôles :
#   - PostgreSQL : extensions postgis et timescaledb actives, utilisables par le rôle applicatif
#     (hypertable avec une colonne geography créée puis annulée).
#   - Keycloak : royaume `fidju` publié, un jeton par compte de test avec le bon rôle, jetons des
#     tablettes (client credentials, rôle TABLET), flux interdits refusés.
#   - OSRM : itinéraire entre deux points de Ziguinchor.
#
# Outils requis sur le poste : docker (avec compose), curl, jq, base64.
# Délai d'attente de la santé des services : FIDJU_CHECK_TIMEOUT secondes (600 par défaut).
set -uo pipefail

infra_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$infra_dir" || exit 1

set -a
# shellcheck disable=SC1091
. ./.env.example
if [ -f .env ]; then
  # shellcheck disable=SC1091
  . ./.env
fi
set +a

keycloak_url="http://localhost:${FIDJU_KEYCLOAK_PORT:-8180}"
osrm_url="http://localhost:${FIDJU_OSRM_PORT:-5000}"
realm_url="${keycloak_url}/realms/fidju"
token_url="${realm_url}/protocol/openid-connect/token"
timeout="${FIDJU_CHECK_TIMEOUT:-600}"

failures=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; failures=$((failures + 1)); }
section() { printf '\n== %s ==\n' "$*"; }
http() { curl --silent --show-error --noproxy localhost --max-time 30 "$@"; }

# Décode la charge utile (deuxième partie) d'un JWT, encodée en base64url sans remplissage.
jwt_payload() {
  local p
  p="$(printf '%s' "$1" | cut -d . -f 2 | tr '_-' '/+')"
  case $(( ${#p} % 4 )) in
    2) p="${p}==" ;;
    3) p="${p}=" ;;
  esac
  printf '%s' "$p" | base64 -d 2>/dev/null
}

wait_healthy() {
  local service="$1" deadline=$((SECONDS + timeout)) id status
  while :; do
    id="$(docker compose ps -q "$service" 2>/dev/null)"
    status=""
    if [ -n "$id" ]; then
      status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null)"
    fi
    if [ "$status" = "healthy" ]; then
      ok "$service : en bonne santé"
      return 0
    fi
    if [ $SECONDS -ge $deadline ]; then
      ko "$service : pas en bonne santé après ${timeout} s (état : ${status:-absent})"
      return 1
    fi
    sleep 5
  done
}

section "Santé des services"
wait_healthy postgres
wait_healthy keycloak
wait_healthy osrm

section "PostgreSQL"
app_psql=(docker compose exec -T postgres psql --no-psqlrc -v ON_ERROR_STOP=1 -tA
  "postgresql://fidju:${FIDJU_DB_PASSWORD}@127.0.0.1:5432/fidju")

extensions="$("${app_psql[@]}" -c "SELECT string_agg(extname || ' ' || extversion, ', ' ORDER BY extname) FROM pg_extension WHERE extname IN ('postgis', 'timescaledb')" 2>&1)"
if [[ "$extensions" == *postgis* && "$extensions" == *timescaledb* ]]; then
  ok "extensions actives dans la base fidju : $extensions"
else
  ko "extensions postgis et timescaledb attendues dans la base fidju, obtenu : $extensions"
fi

distance="$("${app_psql[@]}" 2>&1 <<'EOSQL'
BEGIN;
CREATE TABLE check_positions (
  recorded_at timestamptz NOT NULL,
  location geography(Point, 4326) NOT NULL
);
SELECT create_hypertable('check_positions', by_range('recorded_at')) \gset
INSERT INTO check_positions VALUES (now(), ST_SetSRID(ST_MakePoint(-16.2719, 12.5833), 4326)::geography);
SELECT round(ST_Distance(location, ST_SetSRID(ST_MakePoint(-16.2818, 12.5556), 4326)::geography))::int FROM check_positions;
ROLLBACK;
EOSQL
)"
distance="$(printf '%s\n' "$distance" | grep -E '^[0-9]+$' | tail -n 1)"
if [ -n "$distance" ] && [ "$distance" -gt 0 ]; then
  ok "rôle fidju : hypertable TimescaleDB avec colonne geography PostGIS (distance calculée : ${distance} m)"
else
  ko "le rôle fidju n'a pas pu créer d'hypertable avec une colonne geography"
fi

section "Keycloak"
issuer="$(http "${realm_url}/.well-known/openid-configuration" | jq -r '.issuer // empty' 2>/dev/null)"
if [ "$issuer" = "$realm_url" ]; then
  ok "royaume fidju publié, émetteur $issuer"
else
  ko "royaume fidju introuvable ou émetteur inattendu (obtenu : ${issuer:-rien})"
fi

# Compte de test : identifiant et rôle de royaume attendu.
users=(
  "passager-test PASSENGER"
  "fdj-0001 DRIVER"
  "operateur-test OPERATOR"
  "gestionnaire-test FLEET_MANAGER"
  "support-test SUPPORT"
  "admin-test ADMIN"
)
for entry in "${users[@]}"; do
  read -r username role <<<"$entry"
  token="$(http -d grant_type=password -d client_id=fidju-dev-cli -d "username=${username}" \
    --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" "$token_url" | jq -r '.access_token // empty' 2>/dev/null)"
  if [ -z "$token" ]; then
    ko "$username : pas de jeton"
    continue
  fi
  if jwt_payload "$token" | jq -e --arg r "$role" '(.realm_access.roles | index($r)) and ((.aud | if type == "array" then . else [.] end) | index("fidju-backend")) and ((.realm_access.roles | index("offline_access")) | not)' >/dev/null; then
    ok "$username : jeton avec le rôle $role et l'audience fidju-backend, sans offline_access"
  else
    ko "$username : rôle $role ou audience fidju-backend absent du jeton, ou rôle offline_access présent"
  fi
done

# Aucun jeton de renouvellement hors ligne (ADR 0010, tablette partagée) : la portée
# offline_access est refusée.
response="$(http -d grant_type=password -d client_id=fidju-dev-cli -d username=fdj-0001 \
  --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" --data-urlencode 'scope=openid offline_access' "$token_url")"
if printf '%s' "$response" | jq -e '.error == "invalid_scope"' >/dev/null 2>&1; then
  ok "portée offline_access refusée : pas de jeton hors ligne"
else
  ko "portée offline_access non refusée (réponse : $(printf '%s' "$response" | jq -c '{error, jeton_de_renouvellement: (.refresh_token != null)}' 2>/dev/null))"
fi

# Rotation des jetons de renouvellement : un jeton sert une fois, sa réutilisation est refusée.
refresh_token="$(http -d grant_type=password -d client_id=fidju-dev-cli -d username=fdj-0001 \
  --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" "$token_url" | jq -r '.refresh_token // empty' 2>/dev/null)"
first_use="$(http -d grant_type=refresh_token -d client_id=fidju-dev-cli --data-urlencode "refresh_token=${refresh_token}" "$token_url" | jq -r 'if .access_token then "jeton" else .error end' 2>/dev/null)"
second_use="$(http -d grant_type=refresh_token -d client_id=fidju-dev-cli --data-urlencode "refresh_token=${refresh_token}" "$token_url" | jq -r 'if .access_token then "jeton" else .error end' 2>/dev/null)"
if [ -n "$refresh_token" ] && [ "$first_use" = "jeton" ] && [ "$second_use" = "invalid_grant" ]; then
  ok "rotation des jetons de renouvellement : premier usage accepté, réutilisation refusée"
else
  ko "rotation des jetons de renouvellement absente (premier usage : ${first_use:-rien}, réutilisation : ${second_use:-rien})"
fi

for n in 1 2 3; do
  secret_var="FIDJU_KC_TABLET_${n}_SECRET"
  token="$(http -d grant_type=client_credentials -d "client_id=fidju-tablette-dev-${n}" \
    --data-urlencode "client_secret=${!secret_var}" "$token_url" | jq -r '.access_token // empty' 2>/dev/null)"
  if [ -n "$token" ] && jwt_payload "$token" | jq -e '.realm_access.roles | index("TABLET")' >/dev/null; then
    ok "fidju-tablette-dev-${n} : jeton client credentials avec le rôle TABLET"
  else
    ko "fidju-tablette-dev-${n} : pas de jeton avec le rôle TABLET"
  fi
done

token="$(http -d grant_type=client_credentials -d client_id=fidju-backend \
  --data-urlencode "client_secret=${FIDJU_KC_BACKEND_CLIENT_SECRET}" "$token_url" | jq -r '.access_token // empty' 2>/dev/null)"
if [ -n "$token" ] && jwt_payload "$token" | jq -e '.resource_access["realm-management"].roles | index("manage-users")' >/dev/null; then
  ok "fidju-backend : compte de service autorisé à gérer les comptes"
else
  ko "fidju-backend : pas de jeton de service avec le droit manage-users"
fi

# Le mot de passe ne doit pas être accepté directement par les clients des apps (ADR 0010 :
# code SMS pour le passager, page de connexion Keycloak pour le chauffeur et le back-office).
for client in fidju-passenger-app fidju-driver-app fidju-backoffice; do
  error="$(http -d grant_type=password -d "client_id=${client}" -d username=fdj-0001 \
    --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" "$token_url" | jq -r '.error // empty' 2>/dev/null)"
  if [ "$error" = "unauthorized_client" ]; then
    ok "$client : connexion directe par mot de passe refusée"
  else
    ko "$client : connexion directe par mot de passe non refusée (réponse : ${error:-jeton délivré})"
  fi
done

section "OSRM"
# Centre de Ziguinchor (Escale) vers l'aéroport de Ziguinchor, coordonnées longitude,latitude.
route="$(http "${osrm_url}/route/v1/driving/-16.2719,12.5833;-16.2818,12.5556?overview=false" 2>&1)"
if printf '%s' "$route" | jq -e '.code == "Ok" and .routes[0].distance > 1000 and .routes[0].distance < 15000' >/dev/null 2>&1; then
  ok "itinéraire Escale → aéroport : $(printf '%s' "$route" | jq -r '"\(.routes[0].distance | round) m, \(.routes[0].duration / 60 | round) min"')"
else
  ko "pas d'itinéraire plausible entre deux points de Ziguinchor (réponse : ${route:0:300})"
fi

printf '\n'
if [ "$failures" -gt 0 ]; then
  printf '%s contrôle(s) en échec.\n' "$failures"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
