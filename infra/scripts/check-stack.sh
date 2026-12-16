#!/usr/bin/env bash
# Vérification de la pile de développement FIDJU (utilisé par la CI et à la main).
#
# Usage, depuis n'importe quel dossier, une fois `docker compose up -d` lancé :
#   infra/scripts/check-stack.sh
#
# Contrôles :
#   - PostgreSQL : extensions postgis et timescaledb actives ; rôles du cœur (R16) : le rôle de
#     migration crée dans le schéma fidju une hypertable avec une colonne geography, le rôle
#     d'exécution y lit et écrit mais ne peut ni créer ni supprimer de table.
#   - Keycloak : royaume `fidju` publié, un jeton par compte de test avec le bon rôle, jetons des
#     tablettes (client credentials, rôle TABLET), flux interdits refusés ; client du passager : mot de
#     passe sans ticket refusé, aucun ticket accepté tant qu'aucune clé publique n'est posée. L'essai
#     complet de la connexion du passager est infra/scripts/essayer-connexion-passager.sh.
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

# Service ponctuel des rôles du cœur : terminé avec le code 0.
deadline=$((SECONDS + timeout))
while :; do
  id="$(docker compose ps -aq postgres-roles 2>/dev/null)"
  state="$( [ -n "$id" ] && docker inspect -f '{{.State.Status}} {{.State.ExitCode}}' "$id" 2>/dev/null)"
  if [ "$state" = "exited 0" ]; then
    ok "postgres-roles : rôles du cœur à jour"
    break
  fi
  if [ "${state%% *}" = exited ] || [ $SECONDS -ge $deadline ]; then
    ko "postgres-roles : non terminé avec succès (état : ${state:-absent})"
    break
  fi
  sleep 2
done

section "PostgreSQL"
db_psql() {
  docker compose exec -T postgres psql --no-psqlrc -v ON_ERROR_STOP=1 -tA \
    "postgresql://$1:$2@127.0.0.1:5432/fidju" "${@:3}"
}
migration_psql=(db_psql fidju_migration "${FIDJU_DB_MIGRATION_PASSWORD:-dev-fidju-migration}")
app_psql=(db_psql fidju_app "${FIDJU_DB_APP_PASSWORD:-dev-fidju-app}")

extensions="$("${app_psql[@]}" -c "SELECT string_agg(extname || ' ' || extversion, ', ' ORDER BY extname) FROM pg_extension WHERE extname IN ('postgis', 'timescaledb')" 2>&1)"
if [[ "$extensions" == *postgis* && "$extensions" == *timescaledb* ]]; then
  ok "extensions actives dans la base fidju : $extensions"
else
  ko "extensions postgis et timescaledb attendues dans la base fidju, obtenu : $extensions"
fi

# Le rôle de migration crée la table (schéma fidju par search_path), le rôle d'exécution s'en sert.
"${migration_psql[@]}" -c 'DROP TABLE IF EXISTS check_positions' >/dev/null 2>&1
created="$("${migration_psql[@]}" 2>&1 <<'EOSQL'
CREATE TABLE check_positions (
  id bigint GENERATED ALWAYS AS IDENTITY,
  recorded_at timestamptz NOT NULL,
  location geography(Point, 4326) NOT NULL
);
SELECT create_hypertable('check_positions', by_range('recorded_at')) \gset
SELECT schemaname FROM pg_tables WHERE tablename = 'check_positions';
EOSQL
)"
if [ "$(printf '%s\n' "$created" | tail -n 1)" = fidju ]; then
  ok "fidju_migration : hypertable avec colonne geography créée dans le schéma fidju"
else
  ko "fidju_migration n'a pas pu créer d'hypertable dans le schéma fidju : $created"
fi

# Deux instants éloignés : le second crée un nouveau morceau (chunk) de l'hypertable.
distance="$("${app_psql[@]}" 2>&1 <<'EOSQL'
INSERT INTO check_positions (recorded_at, location) VALUES
  (now(), ST_SetSRID(ST_MakePoint(-16.2719, 12.5833), 4326)::geography),
  (now() - interval '60 days', ST_SetSRID(ST_MakePoint(-16.2719, 12.5833), 4326)::geography);
UPDATE check_positions SET recorded_at = recorded_at WHERE true;
DELETE FROM check_positions WHERE recorded_at < now() - interval '30 days';
SELECT round(ST_Distance(location, ST_SetSRID(ST_MakePoint(-16.2818, 12.5556), 4326)::geography))::int FROM check_positions;
EOSQL
)"
distance="$(printf '%s\n' "$distance" | grep -E '^[0-9]+$' | tail -n 1)"
if [ -n "$distance" ] && [ "$distance" -gt 0 ]; then
  ok "fidju_app : lecture, écriture, mise à jour et suppression, distance PostGIS calculée (${distance} m)"
else
  ko "fidju_app n'a pas pu lire ou écrire dans la table du schéma fidju"
fi

for sql in 'CREATE TABLE fidju.check_interdite (id int)' 'CREATE TABLE public.check_interdite (id int)' \
  'DROP TABLE check_positions' 'ALTER TABLE check_positions ADD COLUMN x int' 'TRUNCATE check_positions'; do
  if "${app_psql[@]}" -c "$sql" >/dev/null 2>&1; then
    ko "fidju_app ne devrait pas pouvoir faire : $sql"
  else
    ok "fidju_app refusé : $sql"
  fi
done
"${migration_psql[@]}" -c 'DROP TABLE check_positions' >/dev/null 2>&1 ||
  ko "fidju_migration n'a pas pu supprimer la table de contrôle"

# Journal du serveur (L1-RID-05) : log_error_verbosity = terse, aucune ligne DETAIL ni valeur d'une
# ligne refusée. Le script écrit ses propres lignes [ok] / [ÉCHEC].
# Lancé deux fois sur le même conteneur : le second passage ne doit pas être gêné par les lignes
# du premier.
if "$infra_dir/scripts/verifier-journal-postgres.sh" && "$infra_dir/scripts/verifier-journal-postgres.sh"; then
  ok "journal du serveur PostgreSQL : pas de DETAIL, pas de valeur de ligne refusée"
else
  ko "journal du serveur PostgreSQL : voir le détail ci-dessus"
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
  # offline_access : donné aux seuls comptes passagers (ADR 0086), jamais au chauffeur ni au back-office (C20).
  if [ "$role" = PASSENGER ]; then want_offline=true; else want_offline=false; fi
  if jwt_payload "$token" | jq -e --arg r "$role" --argjson off "$want_offline" '(.realm_access.roles | index($r)) and ((.aud | if type == "array" then . else [.] end) | index("fidju-backend")) and (((.realm_access.roles | index("offline_access")) != null) == $off) and ((.resource_access // {}) | has("account") | not)' >/dev/null; then
    if [ "$want_offline" = true ]; then
      ok "$username : jeton avec le rôle $role, offline_access (compte passager) et l'audience fidju-backend, sans rôle de la console de compte"
    else
      ok "$username : jeton avec le rôle $role et l'audience fidju-backend, sans offline_access ni rôle de la console de compte"
    fi
  else
    ko "$username : rôle $role ou audience fidju-backend absent du jeton, ou rôle offline_access mal placé, ou rôle de la console de compte présent"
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
# page de connexion Keycloak pour le chauffeur et le back-office ; ADR 0077 : ticket du cœur pour le passager).
# Le client du passager n'a plus le flux de mot de passe de Keycloak : son flux dédié ne lit que le ticket.
response="$(http -d grant_type=password -d client_id=fidju-passenger-app -d username=passager-test \
  --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" "$token_url")"
if printf '%s' "$response" | jq -e '.error == "invalid_grant" and .error_description == "fidju_ticket_refused" and (.access_token == null)' >/dev/null 2>&1; then
  ok "fidju-passenger-app : mot de passe valide sans ticket refusé par le flux du ticket"
else
  ko "fidju-passenger-app : mot de passe sans ticket non refusé par le flux du ticket (réponse : $(printf '%s' "$response" | jq -c '{error, error_description, jeton: (.access_token != null)}' 2>/dev/null))"
fi

# Fermé par défaut : tant qu'aucune clé publique n'est posée (infra/.env.example, vide), aucun ticket n'est accepté,
# même signé par une clé valide. Le ticket est fabriqué par la bibliothèque de l'essai de l'extension.
if [ -z "${FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS:-}" ] && command -v openssl >/dev/null && command -v perl >/dev/null; then
  work="$(mktemp -d)"
  chmod 0700 "$work"
  passenger_id="$(http -d grant_type=password -d client_id=fidju-dev-cli -d username=passager-test \
    --data-urlencode "password=${FIDJU_KC_TEST_USERS_PASSWORD}" "$token_url" | jq -r '.access_token // empty' | { read -r t; jwt_payload "$t" | jq -r '.sub // empty'; })"
  (
    WORK="$work" ISSUER="${FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:-}" AUD="${FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:-}"
    # shellcheck source-path=SCRIPTDIR/../keycloak/extension-ticket/essai source=ticket-lib.sh
    . "$infra_dir/keycloak/extension-ticket/essai/ticket-lib.sh"
    nouvelle_cle_ec cle
    fabriquer cle "$(kid_de cle)" "$passenger_id"
  ) > "$work/ticket" 2>/dev/null || true
  ticket_ok=0
  # Un ticket vide recevrait le même refus : le contrôle ne vaut que pour un vrai ticket (trois segments) d'un vrai compte.
  if [ -n "$passenger_id" ] && grep -Eq '^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$' "$work/ticket"; then ticket_ok=1; fi
  response="$(http -d grant_type=password -d client_id=fidju-passenger-app --data-urlencode "fidju_ticket@$work/ticket" "$token_url")"
  rm -rf "$work"
  if [ "$ticket_ok" != 1 ]; then
    ko "fidju-passenger-app : ticket d'essai non fabriqué, contrôle « fermé par défaut » impossible"
  elif printf '%s' "$response" | jq -e '.error == "invalid_grant" and .error_description == "fidju_ticket_refused" and (.access_token == null)' >/dev/null 2>&1; then
    ok "fidju-passenger-app : aucune clé publique configurée, ticket signé d'une clé valide refusé (fermé par défaut)"
  else
    ko "fidju-passenger-app : un ticket est accepté ou mal refusé sans clé publique configurée (réponse : $(printf '%s' "$response" | jq -c '{error, error_description, jeton: (.access_token != null)}' 2>/dev/null))"
  fi
fi

for client in fidju-driver-app fidju-backoffice; do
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
