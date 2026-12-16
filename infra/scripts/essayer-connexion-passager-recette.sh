#!/usr/bin/env bash
# Connexion du passager par ticket sur la pile de RECETTE de la CI (L1-ACC-01, issue #669 partie 2b ;
# ADR 0077 et 0086). CI SEULEMENT : crée des comptes d'essai dans le royaume fidju. Jamais contre la
# recette en ligne.
#
# Usage (secret du compte de service d'essai sur l'entrée standard, jamais en argument) :
#   printf '%s' "$SECRET" | infra/scripts/essayer-connexion-passager-recette.sh <action> \
#     https://localhost http://localhost:8180/auth <client de service> [--insecure] [--direct] \
#     [--cle-privee FICHIER] [--journal-compose]
#
#   --insecure         certificat de l'autorité interne de Caddy (CI) ;
#   --direct           appelle le point de jeton à l'adresse d'administration (HTTP) avec les en-têtes que pose le
#                      frontal (X-Forwarded-Proto, -Host, -For), au lieu de passer par le frontal : essai sur un
#                      Keycloak lancé à la main, sans Caddy ;
#   --cle-privee F     clé privée EC P-256 (PEM) dont la clé publique a été posée dans le secret
#                      `passager_ticket_cles_publiques` : requise par `ouverte` ;
#   --journal-compose  cherche aussi les tickets et les jetons dans le journal du service keycloak
#                      (`docker compose logs keycloak`).
#
# Actions :
#   defaire   ramène le royaume fidju à l'état d'AVANT cette version, comme sur le serveur de recette : client et
#             flux du passager supprimés, `offline_access` de nouveau offert aux clients intégrés et au royaume,
#             rôle par défaut tel que l'import le laisse, session hors ligne aux valeurs par défaut de Keycloak.
#             Aucun compte, aucun autre client, aucun secret n'est touché. Le redémarrage de Keycloak qui suit doit
#             tout remettre. L'essai du Keycloak du back-office (`essayer-connexion-backoffice.sh defaire`) fait le reste.
#   fermee    Keycloak démarré SANS clé publique du ticket : réglages lus par l'API d'administration, compte sans
#             nom ni prénom accepté, ticket authentique refusé, mot de passe sans ticket refusé, aucune session
#             hors ligne pour un autre client, plafond de 10 heures du back-office inchangé.
#   ouverte   clé publique posée (secret, puis redémarrage) : ticket accepté pour un passager (sans nom ni prénom),
#             refusé pour tout autre rôle, ticket rejoué refusé, renouvellement hors ligne à usage unique, session
#             hors ligne refusée aux autres clients, ni ticket ni jeton dans les journaux.
#
# Aucune valeur secrète ou jetable ne passe en argument d'une commande lancée (R79, R87) : secret du compte de
# service, jetons, tickets et mots de passe passent par des fichiers du dossier temporaire privé (curl @fichier,
# entrée standard). Le ticket est la seule valeur présentée en argument de `jeton`, par --data-urlencode @fichier.
# Outils : curl, jq, openssl, perl.
# shellcheck disable=SC2016  # les règles jq sont entre apostrophes : `$x` y est du jq, pas du shell
set -uo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
infra_dir="$(cd "$script_dir/.." && pwd)"
action="${1:-}"
base="${2:-}"
admin="${3:-}"
client_service="${4:-}"
insecure=()
direct=0
journal_compose=0
cle_privee=""
args=("${@:5}")
i=0
while [ "$i" -lt "${#args[@]}" ]; do
  case "${args[$i]}" in
    --insecure) insecure=(--insecure) ;;
    --direct) direct=1 ;;
    --journal-compose) journal_compose=1 ;;
    --cle-privee) i=$((i + 1)); cle_privee="${args[$i]:-}" ;;
    *) echo "option inconnue : ${args[$i]}" >&2; exit 2 ;;
  esac
  i=$((i + 1))
done
if [[ ! "$action" =~ ^(defaire|fermee|ouverte)$ ]] || [[ ! "$base" =~ ^https://[a-z0-9.-]+$ ]] ||
  [[ ! "$admin" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+/auth$ ]] || [ -z "$client_service" ]; then
  echo "usage : printf '%s' \"\$SECRET\" | $0 defaire|fermee|ouverte https://<domaine> http://localhost:8180/auth <client> [--insecure] [--direct] [--cle-privee F] [--journal-compose]" >&2
  exit 2
fi
if [ "$action" = ouverte ] && [ ! -s "$cle_privee" ]; then
  echo "--cle-privee FICHIER est requis pour l'action ouverte" >&2
  exit 2
fi
for outil in curl jq openssl perl; do
  command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }
done
dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT
umask 077
cat >"$dossier/secret"
[ -s "$dossier/secret" ] || { echo "secret du compte de service attendu sur l'entrée standard" >&2; exit 2; }
hote="${base#https://}"
realm=fidju
client=fidju-passenger-app

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
cas() { # description, attendu, obtenu
  if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu : $2 ; obtenu : $3)"; fi
}

# --- API d'administration (adresse du tunnel) ------------------------------------------------
curl --silent --show-error --max-time 20 --noproxy '*' "$admin/realms/master/protocol/openid-connect/token" \
  --data grant_type=client_credentials --data-urlencode "client_id=$client_service" \
  --data-urlencode "client_secret@$dossier/secret" | jq -j '.access_token // empty' >"$dossier/jeton-admin"
if [ "$(wc -c <"$dossier/jeton-admin")" -le 10 ]; then
  echo "jeton du compte de service $client_service refusé" >&2
  exit 1
fi
printf 'Authorization: Bearer %s\n' "$(<"$dossier/jeton-admin")" >"$dossier/autorisation-admin"
api() { # méthode chemin [corps JSON par l'entrée standard de curl] : corps de la réponse sur la sortie
  if [ -z "${3:-}" ]; then
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" "$admin/admin/realms/$2"
  else
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" \
      --header 'Content-Type: application/json' --data-binary @- "$admin/admin/realms/$2" <<<"$3"
  fi
}
code_api() { # méthode chemin corps : code HTTP seul
  curl --silent --max-time 20 --noproxy '*' --output /dev/null --write-out '%{http_code}' --request "$1" \
    --header @"$dossier/autorisation-admin" --header 'Content-Type: application/json' --data-binary @- "$admin/admin/realms/$2" <<<"$3"
}
id_client() { api GET "$realm/clients?clientId=$1" | jq -r '.[0].id // empty'; }

# --- defaire ----------------------------------------------------------------------------------
if [ "$action" = defaire ]; then
  printf 'Royaume fidju ramené à l'"'"'état d'"'"'avant la connexion du passager\n'
  id="$(id_client "$client")"
  [ -z "$id" ] || api DELETE "$realm/clients/$id"
  fid="$(api GET "$realm/authentication/flows" | jq -r '.[] | select(.alias == "fidju-ticket-passager") | .id')"
  [ -z "$fid" ] || api DELETE "$realm/authentication/flows/$fid"
  offline="$(api GET "$realm/client-scopes" | jq -r '.[] | select(.name == "offline_access") | .id')"
  api PUT "$realm/default-optional-client-scopes/$offline" >/dev/null
  while IFS= read -r c; do
    [ -n "$c" ] || continue
    api PUT "$realm/clients/$c/optional-client-scopes/$offline" >/dev/null
  done < <(api GET "$realm/clients" | jq -r '.[] | select(.clientId | IN("account","account-console","admin-cli","broker","security-admin-console")) | .id')
  api POST "$realm/roles/default-roles-fidju/composites" \
    "$(api GET "$realm/roles/offline_access" | jq -c '[., input]' - <(api GET "$realm/roles/uma_authorization"))" >/dev/null
  api PUT "$realm" '{"offlineSessionMaxLifespanEnabled":false,"offlineSessionMaxLifespan":5184000,"offlineSessionIdleTimeout":2592000}' >/dev/null
  if [ -z "$(id_client "$client")" ] &&
    [ "$(api GET "$realm/authentication/flows" | jq '[.[] | select(.alias == "fidju-ticket-passager")] | length')" = 0 ] &&
    [ "$(api GET "$realm/clients/$(id_client admin-cli)/optional-client-scopes" | jq '[.[] | select(.name == "offline_access")] | length')" = 1 ]; then
    ok "royaume fidju sans client ni flux du passager, offline_access de nouveau offert, rôle par défaut de l'import"
    exit 0
  fi
  ko "état d'avant la connexion du passager non obtenu"
  exit 1
fi

# --- fermee et ouverte : réglages lus par l'API d'administration --------------------------------
printf 'Royaume fidju : connexion du passager, phase %s (API d administration par %s)\n' "$action" "$admin"
compose_yaml="$infra_dir/recette/compose.yaml"
ISSUER="$(sed -n 's/^[[:space:]]*FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER:[[:space:]]*//p' "$compose_yaml" | head -n 1)"
AUD="$(sed -n 's/^[[:space:]]*FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE:[[:space:]]*//p' "$compose_yaml" | head -n 1)"
if [ -z "$ISSUER" ] || [ -z "$AUD" ] || [ "$ISSUER" = "$AUD" ]; then
  echo "émetteur ou audience du ticket absents de recette/compose.yaml" >&2
  exit 2
fi

id="$(id_client "$client")"
if [ -z "$id" ]; then ko "client $client absent"; exit 1; fi
c="$(api GET "$realm/clients/$id")"
if jq -e '.publicClient == true and .standardFlowEnabled == false and .implicitFlowEnabled == false
    and .directAccessGrantsEnabled == true and .serviceAccountsEnabled == false and .fullScopeAllowed == false
    and .attributes["oauth2.device.authorization.grant.enabled"] == "false"
    and .attributes["oidc.ciba.grant.enabled"] == "false" and .attributes["standard.token.exchange.enabled"] == "false"
    and .attributes["client.offline.session.idle.timeout"] == "2592000"
    and .attributes["client.offline.session.max.lifespan"] == "7776000"' <<<"$c" >/dev/null 2>&1; then
  ok "client $client : public, connexion directe seule, portée de rôles limitée, 30 jours d'inactivité et 90 jours au plus"
else
  ko "client $client mal réglé"
fi
cas "client $client : portée de rôles PASSENGER et offline_access, aucun rôle de client" "PASSENGER,offline_access 0" \
  "$(api GET "$realm/clients/$id/scope-mappings" | jq -r '[((.realmMappings // []) | map(.name) | sort | join(",")), ((.clientMappings // {}) | length)] | join(" ")')"
cas "client $client : portées par défaut sans offline_access, offline_access seule portée facultative" \
  'acr,basic,email,profile,roles,web-origins offline_access' \
  "$(api GET "$realm/clients/$id/default-client-scopes" | jq -r 'map(.name) | sort | join(",")') $(api GET "$realm/clients/$id/optional-client-scopes" | jq -r 'map(.name) | sort | join(",")')"
cas "client $client : audience fidju-backend seule, aucun autre mappeur" 'fidju-backend 1' \
  "$(api GET "$realm/clients/$id/protocol-mappers/models" | jq -r '[([.[] | select(.protocolMapper == "oidc-audience-mapper") | .config["included.custom.audience"]] | join(",")), length] | join(" ")')"
flux="$(jq -r '.authenticationFlowBindingOverrides.direct_grant // empty' <<<"$c")"
alias_flux="$(api GET "$realm/authentication/flows" | jq -r --arg i "$flux" '.[] | select(.id == $i) | .alias')"
exec_flux="$(api GET "$realm/authentication/flows/${alias_flux:-absent}/executions")"
cas "connexion directe du client : flux fidju-ticket-passager, une seule exécution, le ticket, obligatoire" \
  'fidju-ticket-passager 1 fidju-passenger-ticket REQUIRED' \
  "${alias_flux:--} $(jq -r '[length, (.[0].providerId // "-"), (.[0].requirement // "-")] | join(" ")' <<<"$exec_flux")"
config_id="$(jq -r '.[0].authenticationConfig // empty' <<<"$exec_flux")"
config="$(api GET "$realm/authentication/config/${config_id:-absent}")"
cas "flux du passager : émetteur, audience et client de recette/compose.yaml" "$ISSUER $AUD $client" \
  "$(jq -r '.config | [.issuer, .audience, .client_id] | join(" ")' <<<"$config")"
if [ "$action" = fermee ]; then
  cas "flux du passager : aucune clé publique réglée (fermé par défaut)" "vide" "$(jq -r '.config.public_keys | if . == "" or . == null then "vide" else "renseignée" end' <<<"$config")"
else
  cas "flux du passager : une clé publique réglée" "1" "$(jq -r '.config.public_keys // "" | split("##") | map(select(. != "")) | length' <<<"$config")"
fi
royaume="$(api GET "$realm")"
cas "royaume : session hors ligne de 30 jours d'inactivité et 90 jours au plus, plafond actif" "2592000 7776000 true" \
  "$(jq -r '[.offlineSessionIdleTimeout, .offlineSessionMaxLifespan, .offlineSessionMaxLifespanEnabled] | join(" ")' <<<"$royaume")"
cas "royaume : journal des connexions en base, gardé 90 jours" "true 7776000" "$(jq -r '[.eventsEnabled, .eventsExpiration] | join(" ")' <<<"$royaume")"
cas "royaume : le flux direct du royaume n'est pas touché (double facteur du back-office)" "fidju-direct-otp-back-office" "$(jq -r .directGrantFlow <<<"$royaume")"
cas "plafond de 10 heures du back-office inchangé, sur le royaume et sur le client" "1800 36000 1800 36000" \
  "$(jq -r '[.ssoSessionIdleTimeout, .ssoSessionMaxLifespan] | join(" ")' <<<"$royaume") $(api GET "$realm/clients/$(id_client fidju-backoffice)" | jq -r '[.attributes["client.session.idle.timeout"], .attributes["client.session.max.lifespan"]] | join(" ")')"
cas "rôle par défaut du royaume vide (ni offline_access, ni uma_authorization, ni console de compte)" "0" "$(api GET "$realm/roles/default-roles-$realm/composites" | jq length)"
cas "offline_access n'est plus offert d'office aux clients créés plus tard" "0" \
  "$(api GET "$realm/default-optional-client-scopes" | jq '[.[] | select(.name == "offline_access")] | length')"
autres=""
while IFS=' ' read -r cid nom; do
  [ -n "$cid" ] || continue
  if api GET "$realm/clients/$cid/optional-client-scopes" | jq -e 'any(.[]; .name == "offline_access")' >/dev/null; then autres="$autres $nom"; fi
done < <(api GET "$realm/clients" | jq -r --arg c "$client" '.[] | select(.clientId != $c and .clientId != "realm-management") | "\(.id) \(.clientId)"')
cas "aucun autre client (intégrés de Keycloak, back-office, tablettes) n'offre offline_access" "" "${autres# }"
cas "profil utilisateur : prénom et nom facultatifs, adresse facultative, modifiable par l'administrateur seul" "oui" \
  "$(api GET "$realm/users/profile" | jq -r 'if ([.attributes[] | select(.name == "firstName" or .name == "lastName" or .name == "email") | .required] | all(. == null)) and all(.attributes[]; .permissions.edit == ["admin"]) then "oui" else "non" end')"

# --- Comptes d'essai (supprimés à la fin) --------------------------------------------------------
suffixe="$(openssl rand -hex 4)"
openssl rand -hex 16 | tr -d '\n' >"$dossier/mdp"
: >"$dossier/comptes"
creer_compte() { # nom, rôles (liste séparée par des espaces), sans nom ni prénom si $3 = sans-nom
  local u r corps
  if [ "${3:-}" = sans-nom ]; then
    corps="$(jq -nc --arg u "$1" --rawfile p "$dossier/mdp" '{username: $u, enabled: true, credentials: [{type: "password", value: $p, temporary: false}]}')"
  else
    corps="$(jq -nc --arg u "$1" --rawfile p "$dossier/mdp" '{username: $u, enabled: true, firstName: "Essai", lastName: "CI", credentials: [{type: "password", value: $p, temporary: false}]}')"
  fi
  code_api POST "$realm/users" "$corps" >"$dossier/code-creation"
  u="$(api GET "$realm/users?username=$1&exact=true" | jq -r '.[0].id // empty')"
  [ -z "$u" ] || printf '%s\n' "$u" >>"$dossier/comptes"
  if [ -n "$u" ]; then
    api POST "$realm/users/$u/role-mappings/realm" "$(for r in $2; do api GET "$realm/roles/$r"; done | jq -sc .)" >/dev/null
  fi
  printf '%s' "$u"
}
nettoyer_comptes() { local u; while IFS= read -r u; do [ -z "$u" ] || api DELETE "$realm/users/$u" >/dev/null; done <"$dossier/comptes"; }
trap 'nettoyer_comptes; rm -rf "$dossier"' EXIT
nom_pax="essai-pax-$suffixe"
uid_pax="$(creer_compte "$nom_pax" "PASSENGER offline_access" sans-nom)"
cas "compte passager sans prénom ni nom ni adresse électronique : créé" "201" "$(cat "$dossier/code-creation")"
uid_bo="$(creer_compte "essai-bo-$suffixe" "ADMIN")"
uid_ch="$(creer_compte "essai-ch-$suffixe" "DRIVER")"
uid_pax2="$(creer_compte "essai-pax2-$suffixe" "PASSENGER offline_access")"
if [ -z "$uid_pax" ] || [ -z "$uid_bo" ] || [ -z "$uid_ch" ] || [ -z "$uid_pax2" ]; then ko "comptes d'essai non créés"; exit 1; fi

# --- Point de jeton -----------------------------------------------------------------------------
if [ "$direct" = 1 ]; then
  jeton_url="$admin/realms/$realm/protocol/openid-connect/token"
  en_tetes=(--header "X-Forwarded-Proto: https" --header "X-Forwarded-Host: $hote" --header "X-Forwarded-For: 203.0.113.9")
else
  jeton_url="$base/auth/realms/$realm/protocol/openid-connect/token"
  en_tetes=()
fi
HTTP=""
CORPS=""
jeton() { # arguments de curl : formulaire au point de jeton ; jetons reçus gardés pour la recherche dans les journaux
  HTTP="$(curl --silent --max-time 30 --noproxy '*' "${insecure[@]}" "${en_tetes[@]}" --output "$dossier/rep.json" \
    --write-out '%{http_code}' "$jeton_url" "$@")"
  CORPS="$(cat "$dossier/rep.json")"
  jq -r '[.access_token, .refresh_token] | .[] | select(. != null)' "$dossier/rep.json" >>"$dossier/jetons.txt" 2>/dev/null || true
}
: >"$dossier/jetons.txt"
: >"$dossier/tickets.txt"
resume() { # « 200 jetons » ou « CODE erreur motif »
  if [ "$HTTP" = 200 ] && [ "$(jq -r '(.access_token != null) and (.refresh_token != null)' <<<"$CORPS")" = true ]; then
    echo "200 jetons"
  else
    echo "$HTTP $(jq -r '[.error // "-", .error_description // "-"] | join(" ")' <<<"$CORPS" 2>/dev/null || echo illisible)"
  fi
}
REFUS="400 invalid_grant fidju_ticket_refused"
NON_PASSAGER="400 invalid_grant fidju_account_not_passenger"

# Fabrication des tickets : la bibliothèque de l'essai de l'extension, une seule copie.
WORK="$dossier"
# shellcheck source-path=SCRIPTDIR/../keycloak/extension-ticket/essai source=ticket-lib.sh
. "$infra_dir/keycloak/extension-ticket/essai/ticket-lib.sh"
if [ -n "$cle_privee" ]; then
  cp "$cle_privee" "$dossier/cle-rec.pem"
  chmod 0600 "$dossier/cle-rec.pem"
  openssl pkey -in "$dossier/cle-rec.pem" -pubout -out "$dossier/cle-rec.pub.pem"
else
  nouvelle_cle_ec cle-rec
fi
KID="$(kid_de cle-rec)"
presenter() { # sujet [scope] [client] [fichier de ticket]
  fabriquer cle-rec "$KID" "$1" >"$dossier/ticket"
  local a=(-d grant_type=password -d "client_id=${3:-$client}" --data-urlencode "fidju_ticket@$dossier/ticket")
  [ -z "${2:-}" ] || a+=(--data-urlencode "scope=$2")
  jeton "${a[@]}"
}

if [ "$action" = fermee ]; then
  presenter "$uid_pax" offline_access
  cas "ticket authentique, aucune clé publique : refusé" "$REFUS" "$(resume)"
fi
jeton -d grant_type=password -d "client_id=$client" -d "username=$nom_pax" --data-urlencode "password@$dossier/mdp"
cas "mot de passe valide du passager sur $client, sans ticket : refusé" "$REFUS" "$(resume)"
jeton -d grant_type=password -d "client_id=$client" -d "username=essai-bo-$suffixe" --data-urlencode "password@$dossier/mdp" -d scope=offline_access
cas "mot de passe valide d'un compte du back-office sur $client, sans ticket : refusé" "$REFUS" "$(resume)"

# Aucune session hors ligne pour les autres clients : un compte qui PORTE offline_access (le passager) ne l'obtient
# pas par un client intégré, et un chauffeur non plus.
jeton -d grant_type=password -d client_id=admin-cli -d "username=$nom_pax" --data-urlencode "password@$dossier/mdp" -d scope=offline_access
cas "admin-cli, passager (porte offline_access), scope offline_access : refusé" "400 invalid_scope" "$HTTP $(jq -r .error <<<"$CORPS")"
jeton -d grant_type=password -d client_id=admin-cli -d "username=essai-ch-$suffixe" --data-urlencode "password@$dossier/mdp" -d scope=offline_access
cas "admin-cli, chauffeur, scope offline_access : refusé" "400 invalid_scope" "$HTTP $(jq -r .error <<<"$CORPS")"

if [ "$action" = ouverte ]; then
  presenter "$uid_pax" offline_access
  cas "ticket authentique, passager sans prénom ni nom, scope offline_access : jetons obtenus" "200 jetons" "$(resume)"
  at="$(jq -r .access_token <<<"$CORPS")"
  ort1="$(jq -r .refresh_token <<<"$CORPS")"
  cas "jeton d'accès : client, audience du cœur, sujet, rôles PASSENGER et offline_access seulement" \
    "$client fidju-backend $uid_pax PASSENGER,offline_access" \
    "$(champ_jwt "$at" '[.azp, (.aud | if type == "array" then join(",") else . end), .sub] | join(" ")') $(champ_jwt "$at" '(.realm_access.roles // []) | map(select(. != "default-roles-fidju")) | sort | join(",")')"
  cas "jeton de renouvellement : session hors ligne, 30 jours d'inactivité" "Offline 2592000" \
    "$(champ_jwt "$ort1" .typ) $(jq -r .refresh_expires_in <<<"$CORPS")"
  cas "session hors ligne présente pour ce client, aucune pour un autre" "1 0" \
    "$(api GET "$realm/users/$uid_pax/offline-sessions/$id" | jq length) $(api GET "$realm/users/$uid_pax/offline-sessions/$(id_client admin-cli)" | jq length)"
  presenter "$uid_pax"
  cas "ticket neuf, sans scope offline_access : session ordinaire (jeton de renouvellement ordinaire)" "200 jetons Refresh" \
    "$(resume) $(champ_jwt "$(jq -r .refresh_token <<<"$CORPS")" .typ)"
  # Rejeu : le même ticket une seconde fois.
  fabriquer cle-rec "$KID" "$uid_pax2" >"$dossier/ticket-rejeu"
  jeton -d grant_type=password -d "client_id=$client" --data-urlencode "fidju_ticket@$dossier/ticket-rejeu"
  premier="$(resume)"
  jeton -d grant_type=password -d "client_id=$client" --data-urlencode "fidju_ticket@$dossier/ticket-rejeu"
  cas "ticket rejoué : accepté une fois, refusé la seconde" "200 jetons|$REFUS" "$premier|$(resume)"
  presenter "$uid_bo" offline_access
  cas "ticket authentique d'un compte ADMIN, scope offline_access : refusé (non passager)" "$NON_PASSAGER" "$(resume)"
  presenter "$uid_ch" offline_access
  cas "ticket authentique d'un chauffeur, scope offline_access : refusé (non passager)" "$NON_PASSAGER" "$(resume)"
  fabriquer cle-rec "$KID" "$uid_pax" >"$dossier/ticket-autre-client"
  jeton -d grant_type=password -d client_id=admin-cli --data-urlencode "fidju_ticket@$dossier/ticket-autre-client" -d scope=offline_access
  cas "ticket authentique présenté par un autre client (admin-cli) : refusé, aucun jeton" "refusé" \
    "$([[ "$HTTP" == 4* ]] && ! grep -q access_token <<<"$CORPS" && echo refusé || echo "$HTTP")"
  # Renouvellement à usage unique, session hors ligne comprise.
  jeton -d grant_type=refresh_token -d "client_id=$client" --data-urlencode "refresh_token=$ort1"
  cas "renouvellement hors ligne : jetons, durée non nulle, reste hors ligne" "200 jetons Offline" \
    "$(resume) $(champ_jwt "$(jq -r '.refresh_token // ""' <<<"$CORPS")" .typ 2>/dev/null)"
  jeton -d grant_type=refresh_token -d "client_id=$client" --data-urlencode "refresh_token=$ort1"
  cas "même jeton de renouvellement rejoué : refusé" "400 invalid_grant" "$HTTP $(jq -r .error <<<"$CORPS")"
fi

# --- Journaux : ni ticket, ni jeton -----------------------------------------
if [ "$journal_compose" = 1 ]; then
  sleep 2
  docker compose logs --no-color keycloak >"$dossier/journal.txt" 2>/dev/null
  cas "journal de Keycloak non vide (le contrôle a de quoi chercher)" "oui" "$([ "$(wc -l <"$dossier/journal.txt")" -gt 20 ] && echo oui || echo non)"
  trouves=0
  while IFS= read -r motif; do
    [ -n "$motif" ] || continue
    grep -qF -f <(printf '%s\n' "$motif") "$dossier/journal.txt" && trouves=$((trouves + 1))
  done < <(cat "$dossier/tickets.txt" "$dossier/jetons.txt")
  cas "aucun ticket ni jeton (entier) dans le journal du service keycloak" "0" "$trouves"
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d écart(s).\n' "$echecs"
  exit 1
fi
printf 'Connexion du passager (%s) conforme.\n' "$action"
