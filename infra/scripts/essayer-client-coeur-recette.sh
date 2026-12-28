#!/usr/bin/env bash
# Essai du client `fidju-backend` du cœur sur la pile de recette de la CI (C22, #52, #702), contre un VRAI Keycloak
# réglé par infra/recette/keycloak/demarrer.sh. CI SEULEMENT : crée un compte d'essai, un client et un groupe
# jetables, et supprime des droits. Jamais contre la recette en ligne.
#
# Usage (secret du compte de service d'essai, du royaume master, sur l'entrée standard, jamais en argument) :
#   printf '%s' "$SECRET" | infra/scripts/essayer-client-coeur-recette.sh <mode> <adresse admin> <client de service> \
#     <dossier des secrets> [<fichier de l'ancien secret>]
#
#   <adresse admin>    API d'administration : http://localhost:8180/auth ;
#   <dossier des secrets>  contient fidju_backend_client_secret (celui du cœur, lu comme le fait le cœur) ;
#
# Modes :
#   sans-secret    secret absent : aucun client actif (inexistant ou désactivé), aucun jeton, rien d'autre ne bouge ;
#   controle       secret posé : client exactement réglé (confidentiel, compte de service seul, droits attribués strictement
#                  manage-users et view-users, droits effectifs ces deux-là et les deux que view-users inclut), jeton de service et ses revendications, suite d'appels du cœur
#                  (créer un compte DRIVER, lui donner son rôle, le chercher, le désactiver, révoquer ses sessions,
#                  retirer son rôle, le supprimer), refus attendus, audience fidju-backend des autres clients ;
#   derive         ajoute à la main des droits en trop et des flux ouverts, et prouve qu'ils sont réels (jeton) ;
#                  à suivre d'un redémarrage de Keycloak puis du mode « controle » (ils doivent avoir disparu) ;
#   ancien-refuse  le secret du <fichier de l'ancien secret> est refusé, le secret courant accepté (rotation) ;
#   ferme          client désactivé, fichier de secret contenant la valeur réservée FERME, le secret du <fichier de
#                  l'ancien secret> est refusé, la valeur réservée aussi (geste d'urgence) ;
#   desactive      client désactivé, le secret du <fichier de l'ancien secret> est refusé (secret illisible) ;
#   supprimer-client  supprime le client (simule un client absent ; le redémarrage de Keycloak le recrée).
# Aucune valeur secrète ne passe en argument d'une commande (visible dans `ps`) : fichiers d'un dossier privé, lus par
# curl (`@fichier`) ; les corps JSON passent par l'entrée standard de curl.
# Outils : curl, jq, openssl, python3.
# `A && ok … || ko …` : ok() réussit toujours, ko n'est donc appelé que si A échoue.
# shellcheck disable=SC2015
set -uo pipefail

mode="${1:-}"
admin="${2:-}"
client_service="${3:-}"
secrets="${4:-}"
ancien="${5:-}"
case "$mode" in
  sans-secret | controle | derive | supprimer-client) ;;
  ancien-refuse | ferme | desactive) [ -s "$ancien" ] || { echo "fichier de l'ancien secret attendu pour le mode $mode" >&2; exit 2; } ;;
  *) echo "usage : printf '%s' \"\$SECRET\" | $0 <sans-secret|controle|derive|ancien-refuse|ferme|desactive|supprimer-client> http://localhost:8180/auth <client de service> <dossier des secrets> [ancien secret]" >&2; exit 2 ;;
esac
[[ "$admin" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+(/auth)?$ ]] && [ -n "$client_service" ] && [ -d "$secrets" ] || { echo "arguments invalides" >&2; exit 2; }
fichier_secret="$secrets/fidju_backend_client_secret"
dossier="$(mktemp -d)"
umask 077
cat >"$dossier/secret-admin"
[ -s "$dossier/secret-admin" ] || { echo "secret du compte de service attendu sur l'entrée standard" >&2; exit 2; }
oidc="$admin/realms/fidju/protocol/openid-connect"

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { # description, attendu, obtenu
  if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi
}

# --- API d'administration, par le compte de service d'essai du royaume master ------------------------------------
curl --silent --show-error --max-time 20 --noproxy '*' "$admin/realms/master/protocol/openid-connect/token" \
  --data grant_type=client_credentials --data-urlencode "client_id=$client_service" \
  --data-urlencode "client_secret@$dossier/secret-admin" | jq -j '.access_token // empty' >"$dossier/jeton-admin"
if [ "$(wc -c <"$dossier/jeton-admin")" -le 10 ]; then
  echo "jeton du compte de service $client_service refusé" >&2
  rm -rf "$dossier"
  exit 1
fi
printf 'Authorization: Bearer %s\n' "$(<"$dossier/jeton-admin")" >"$dossier/autorisation-admin"
api() { # méthode chemin [corps JSON] : réponse sur la sortie standard
  if [ -z "${3:-}" ]; then
    case "$1" in
      POST | PUT) curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" --data-binary '' "$admin/admin/realms/$2" ;;
      *) curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" "$admin/admin/realms/$2" ;;
    esac
  else
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" \
      --header 'Content-Type: application/json' --data-binary @- "$admin/admin/realms/$2" <<<"$3"
  fi
}
id_client() { api GET "fidju/clients?clientId=$1" | jq -r '.[0].id // empty'; }

comptes=()
groupes=()
nettoyer() {
  local u g
  for u in "${comptes[@]}"; do api DELETE "fidju/users/$u" >/dev/null 2>&1; done
  for g in "${groupes[@]}"; do api DELETE "fidju/groups/$g" >/dev/null 2>&1; done
  rm -rf "$dossier"
}
trap nettoyer EXIT

# --- Outils -------------------------------------------------------------------------------------------------------
charge() { # fichier d'un JWT → sa partie centrale, en JSON
  python3 -I -c 'import base64, sys; p = open(sys.argv[1]).read().strip().split(".")[1]; print(base64.urlsafe_b64decode(p + "=" * (-len(p) % 4)).decode())' "$1"
}
jeton() { # fichier de secret [champs de formulaire…] : code HTTP dans $code_jeton, réponse dans reponse-jeton
  local f="$1"
  shift
  code_jeton="$(curl --silent --max-time 20 --noproxy '*' --output "$dossier/reponse-jeton" --write-out '%{http_code}' \
    --data client_id=fidju-backend --data-urlencode "client_secret@$f" "$@" "$oidc/token")" || code_jeton=000
}
sans_jeton() { # la dernière réponse est un refus (400, 401 ou 403 ; une panne n'en est pas un), sans jeton d'accès
  case "$code_jeton" in 400 | 401 | 403) ;; *) return 1 ;; esac
  ! jq -e '.access_token // empty' "$dossier/reponse-jeton" >/dev/null 2>&1
}
coeur() { # méthode chemin-après-admin/realms [corps] : appel avec le jeton du cœur ; code dans $code, corps dans r, en-têtes dans h
  local m="$1" url="$admin/admin/realms/$2" corps="${3:-}"
  if [ -n "$corps" ]; then
    code="$(curl --silent --max-time 20 --noproxy '*' --output "$dossier/r" --dump-header "$dossier/h" --write-out '%{http_code}' \
      --request "$m" --header @"$dossier/autorisation-coeur" --header 'Content-Type: application/json' --data-binary @- "$url" <<<"$corps")" || code=000
  elif [ "$m" = POST ] || [ "$m" = PUT ]; then
    code="$(curl --silent --max-time 20 --noproxy '*' --output "$dossier/r" --dump-header "$dossier/h" --write-out '%{http_code}' \
      --request "$m" --header @"$dossier/autorisation-coeur" --data-binary '' "$url")" || code=000
  else
    code="$(curl --silent --max-time 20 --noproxy '*' --output "$dossier/r" --dump-header "$dossier/h" --write-out '%{http_code}' \
      --request "$m" --header @"$dossier/autorisation-coeur" "$url")" || code=000
  fi
}
prendre_jeton_coeur() { # secret courant → jeton gardé pour coeur()
  jeton "$fichier_secret" --data grant_type=client_credentials
  if [ "$code_jeton" = 200 ] && jq -e '.access_token' "$dossier/reponse-jeton" >/dev/null 2>&1; then
    jq -j '.access_token' "$dossier/reponse-jeton" >"$dossier/jeton-coeur"
    printf 'Authorization: Bearer %s\n' "$(<"$dossier/jeton-coeur")" >"$dossier/autorisation-coeur"
    return 0
  fi
  return 1
}
roles_du_compte() { # liste triée des rôles de royaume (directs) et de realm-management du compte de service, une ligne chacun
  local uid="$1" rm_id="$2"
  { api GET "fidju/users/$uid/role-mappings/realm" | jq -r '.[].name | "royaume:" + .'
    api GET "fidju/users/$uid/role-mappings/clients/$rm_id" | jq -r '.[].name | "gestion:" + .'
  } | sort
}

echo "Client du cœur (fidju-backend), mode « $mode »"
id_coeur="$(id_client fidju-backend)"
id_gestion="$(id_client realm-management)"

# --- sans-secret ----------------------------------------------------------------------------------------------------
if [ "$mode" = sans-secret ]; then
  verifie "fichier de secret vide ou absent" "0" "$([ -s "$fichier_secret" ] && grep -q '[^[:space:]]' "$fichier_secret" && echo 1 || echo 0)"
  if [ -z "$id_coeur" ]; then
    ok "client fidju-backend inexistant (rien n'est créé sans secret)"
  else
    verifie "client fidju-backend désactivé" "false" "$(api GET "fidju/clients/$id_coeur" | jq -r '.enabled')"
  fi
  printf '%s' "$(openssl rand -hex 32)" >"$dossier/secret-quelconque"
  jeton "$dossier/secret-quelconque" --data grant_type=client_credentials
  sans_jeton && ok "aucun jeton de service sans secret (HTTP $code_jeton)" || ko "un jeton de service est délivré sans secret posé"
  verifie "aucun autre client du cœur ni compte de service ajouté au royaume (clients : fidju-backoffice et clients intégrés)" "0" \
    "$(api GET 'fidju/clients?max=100' | jq '[.[] | select(.clientId | test("^(fidju-backend|fidju-tablette-|fidju-passenger-app|fidju-backoffice|account|account-console|admin-cli|broker|realm-management|security-admin-console)") | not)] | length')"
fi

# --- supprimer-client -----------------------------------------------------------------------------------------------
if [ "$mode" = supprimer-client ]; then
  [ -n "$id_coeur" ] || { ko "client fidju-backend introuvable"; }
  [ -z "$id_coeur" ] || api DELETE "fidju/clients/$id_coeur" >/dev/null
  verifie "client fidju-backend supprimé" "" "$(id_client fidju-backend)"
fi

# --- ancien-refuse, ferme -------------------------------------------------------------------------------------------
if [ "$mode" = ancien-refuse ] || [ "$mode" = ferme ] || [ "$mode" = desactive ]; then
  jeton "$ancien" --data grant_type=client_credentials
  sans_jeton && ok "l'ancien secret est refusé (HTTP $code_jeton)" || ko "l'ancien secret donne encore un jeton"
  if [ "$mode" = ancien-refuse ]; then
    cmp -s "$ancien" "$fichier_secret" && ko "le secret n'a pas changé" || ok "le secret du fichier a changé"
    prendre_jeton_coeur && ok "le nouveau secret est accepté" || ko "le nouveau secret est refusé (HTTP $code_jeton)"
  else
    [ -n "$id_coeur" ] || ko "client fidju-backend introuvable (il devait être désactivé, pas supprimé)"
    verifie "client désactivé" "false" "$([ -n "$id_coeur" ] && api GET "fidju/clients/$id_coeur" | jq -r '.enabled')"
    if [ "$mode" = ferme ]; then
      verifie "fichier de secret : valeur réservée FERME" "FERME" "$(cat "$fichier_secret")"
      jeton "$fichier_secret" --data grant_type=client_credentials
      sans_jeton && ok "la valeur réservée FERME n'est jamais un secret accepté (HTTP $code_jeton)" || ko "la valeur réservée donne un jeton"
    fi
  fi
fi

# --- derive ---------------------------------------------------------------------------------------------------------
if [ "$mode" = derive ]; then
  [ -n "$id_coeur" ] && [ -n "$id_gestion" ] || { echo "client fidju-backend ou realm-management introuvable" >&2; exit 1; }
  uid_compte="$(api GET "fidju/clients/$id_coeur/service-account-user" | jq -r '.id')"
  api POST "fidju/users/$uid_compte/role-mappings/clients/$id_gestion" "[$(api GET "fidju/clients/$id_gestion/roles/realm-admin")]" >/dev/null
  api POST "fidju/clients/$id_coeur/scope-mappings/clients/$id_gestion" "[$(api GET "fidju/clients/$id_gestion/roles/realm-admin")]" >/dev/null
  api POST "fidju/users/$uid_compte/role-mappings/realm" "[$(api GET fidju/roles/ADMIN)]" >/dev/null
  api POST "fidju/clients/$id_coeur/scope-mappings/realm" "[$(api GET fidju/roles/ADMIN)]" >/dev/null
  api PUT "fidju/clients/$id_coeur" '{"directAccessGrantsEnabled":true,"implicitFlowEnabled":true,"attributes":{"standard.token.exchange.enabled":"true","oidc.ciba.grant.enabled":"true","access.token.lifespan":"36000"}}' >/dev/null
  scope_offline="$(api GET fidju/client-scopes | jq -r '.[] | select(.name == "offline_access") | .id')"
  [ -z "$scope_offline" ] || api PUT "fidju/clients/$id_coeur/optional-client-scopes/$scope_offline" >/dev/null
  api POST "fidju/clients/$id_coeur/protocol-mappers/models" \
    '{"name":"ajout-a-la-main","protocol":"openid-connect","protocolMapper":"oidc-hardcoded-role-mapper","config":{"role":"ADMIN","access.token.claim":"true"}}' >/dev/null
  groupe="$(api POST fidju/groups '{"name":"ci-derive"}' >/dev/null; api GET 'fidju/groups?search=ci-derive' | jq -r '.[0].id // empty')"
  if [ -n "$groupe" ]; then
    groupes+=("$groupe")
    api PUT "fidju/users/$uid_compte/groups/$groupe" >/dev/null
  fi
  echo "Dérives ajoutées à la main (royaume, compte de service, client) : preuve qu'elles sont réelles avant le redémarrage"
  if prendre_jeton_coeur; then
    charge "$dossier/jeton-coeur" >"$dossier/charge.json"
    verifie "le jeton porte maintenant realm-admin" "oui" "$(jq -r '(.resource_access["realm-management"].roles // []) | if index("realm-admin") then "oui" else "non" end' "$dossier/charge.json")"
    verifie "le jeton porte maintenant le rôle ADMIN de l'application" "oui" "$(jq -r '(.realm_access.roles // []) | if index("ADMIN") then "oui" else "non" end' "$dossier/charge.json")"
  else
    ko "plus de jeton de service après les dérives (HTTP $code_jeton)"
  fi
  verifie "durée du jeton d'accès portée à 36000 secondes" "36000" "$(api GET "fidju/clients/$id_coeur" | jq -r '.attributes["access.token.lifespan"] // "absent"')"
  verifie "connexion directe par mot de passe ouverte sur le client" "true" "$(api GET "fidju/clients/$id_coeur" | jq -r '.directAccessGrantsEnabled')"
  verifie "portée facultative offline_access ajoutée" "oui" "$(api GET "fidju/clients/$id_coeur/optional-client-scopes" | jq -r 'map(.name) | if index("offline_access") then "oui" else "non" end')"
  verifie "mappeur ajouté à la main" "1" "$(api GET "fidju/clients/$id_coeur/protocol-mappers/models" | jq 'length')"
  verifie "compte de service dans un groupe" "1" "$(api GET "fidju/users/$uid_compte/groups" | jq 'length')"
fi

# --- controle -------------------------------------------------------------------------------------------------------
if [ "$mode" = controle ]; then
  [ -n "$id_coeur" ] && [ -n "$id_gestion" ] || { echo "client fidju-backend ou realm-management introuvable" >&2; exit 1; }
  client="$(api GET "fidju/clients/$id_coeur")"
  verifie "client activé, confidentiel, authentifié par secret, compte de service activé, pas bearer-only" "true false client-secret true false" \
    "$(jq -r '[.enabled, .publicClient, .clientAuthenticatorType, .serviceAccountsEnabled, .bearerOnly] | map(tostring) | join(" ")' <<<"$client")"
  verifie "ni code d'autorisation, ni implicite, ni connexion directe, ni autorisations fines : un seul flux, le compte de service" "false false false false" \
    "$(jq -r '[.standardFlowEnabled, .implicitFlowEnabled, .directAccessGrantsEnabled, (.authorizationServicesEnabled // false)] | map(tostring) | join(" ")' <<<"$client")"
  verifie "ni appareil, ni CIBA, ni échange de jetons ; aucun jeton de renouvellement pour le compte de service" "false false false false" \
    "$(jq -r '[(.attributes["oauth2.device.authorization.grant.enabled"] // "false"), (.attributes["oidc.ciba.grant.enabled"] // "false"), (.attributes["standard.token.exchange.enabled"] // "false"), (.attributes["client_credentials.use_refresh_token"] // "false")] | join(" ")' <<<"$client")"
  verifie "portée de rôles limitée (fullScopeAllowed faux)" "false" "$(jq -r '.fullScopeAllowed' <<<"$client")"
  verifie "durée du jeton d'accès : 300 secondes (fixée dans le client, pas héritée du royaume)" "300" "$(jq -r '.attributes["access.token.lifespan"] // "absent"' <<<"$client")"
  verifie "aucune adresse de retour, aucune origine admise" "0 0" "$(jq -r '[(.redirectUris // [] | length), (.webOrigins // [] | length)] | join(" ")' <<<"$client")"
  verifie "portées par défaut : acr, basic, roles (et service_account de Keycloak), aucune facultative (ni offline_access)" "oui 0" \
    "$(api GET "fidju/clients/$id_coeur/default-client-scopes" | jq -r 'map(.name) | if (. - ["acr","basic","roles","service_account"] | length) == 0 and index("roles") then "oui" else "non" end') $(api GET "fidju/clients/$id_coeur/optional-client-scopes" | jq 'length')"
  verifie "aucun mappeur sur le client" "0" "$(api GET "fidju/clients/$id_coeur/protocol-mappers/models" | jq 'length')"
  portees="$(api GET "fidju/clients/$id_coeur/scope-mappings")"
  verifie "portée de rôles de royaume : aucune" "0" "$(jq '(.realmMappings // []) | length' <<<"$portees")"
  verifie "portée de rôles de clients : realm-management seul, manage-users et view-users seuls" "realm-management manage-users view-users" \
    "$(jq -r '(.clientMappings // {}) as $c | ($c | keys | join(",")) + " " + ([($c["realm-management"].mappings // [])[].name] | sort | join(" "))' <<<"$portees")"
  # Keycloak n'émet authorizationServicesEnabled que lorsqu'il est activé (champ absent sinon) : absent vaut faux, vrai reste vrai.
  # view-users est un rôle composite de Keycloak : il contient query-users et query-groups. Les rôles DIRECTEMENT attribués
  # sont manage-users et view-users seuls (contrôlés plus bas) ; les rôles EFFECTIFS, ceux du jeton, sont ces deux-là et
  # leurs rôles inclus, soit quatre rôles, et pas un de plus.
  verifie "view-users est composite : il inclut query-groups et query-users, rien d'autre" "query-groups query-users" \
    "$(api GET "fidju/clients/$id_gestion/roles/view-users/composites" | jq -r '[.[].name] | sort | join(" ")')"
  verifie "manage-users n'inclut aucun rôle hors query-groups et query-users" "0" \
    "$(api GET "fidju/clients/$id_gestion/roles/manage-users/composites" | jq '[.[].name | select(. != "query-groups" and . != "query-users")] | length')"
  uid_compte="$(api GET "fidju/clients/$id_coeur/service-account-user" | jq -r '.id')"
  verifie "compte de service : aucun rôle de royaume hors rôle par défaut (aucun rôle de l'application), realm-management : manage-users et view-users, rien d'autre" \
    "gestion:manage-users gestion:view-users royaume:default-roles-fidju" "$(roles_du_compte "$uid_compte" "$id_gestion" | tr '\n' ' ' | sed 's/ $//')"
  verifie "compte de service : rôles effectifs de realm-management : les deux attribués et leurs rôles inclus, quatre rôles, rien d'autre" \
    "manage-users query-groups query-users view-users" \
    "$(api GET "fidju/users/$uid_compte/role-mappings/clients/$id_gestion/composite" | jq -r '[.[].name] | sort | join(" ")')"
  verifie "compte de service : aucun rôle d'un autre client que realm-management" "0" \
    "$(api GET "fidju/users/$uid_compte/role-mappings" | jq '[(.clientMappings // {}) | to_entries[] | select(.key != "realm-management")] | length')"
  verifie "compte de service : aucun groupe" "0" "$(api GET "fidju/users/$uid_compte/groups" | jq 'length')"
  verifie "rôles effectifs de royaume du compte de service : aucun rôle de l'application, ni offline_access" "0" \
    "$(api GET "fidju/users/$uid_compte/role-mappings/realm/composite" | jq '[.[].name | select(. != "default-roles-fidju")] | length')"

  echo "Journal d'administration de Keycloak (événements d'administration gardés avec leurs détails, R18)"
  if api GET 'fidju/admin-events?max=500' >"$dossier/evenements.json" && jq -e 'type == "array"' "$dossier/evenements.json" >/dev/null 2>&1; then
    verifie "  … le client a été réglé : événements d'administration lus ($(jq 'length' "$dossier/evenements.json"))" "oui" "$([ "$(jq 'length' "$dossier/evenements.json")" -gt 0 ] && echo oui || echo non)"
    if grep -qF -f "$fichier_secret" "$dossier/evenements.json"; then ko "le secret figure dans les événements d'administration de Keycloak"; else ok "le secret ne figure dans aucun événement d'administration"; fi
  else
    ko "événements d'administration illisibles"
  fi

  echo "Jeton de service"
  if prendre_jeton_coeur; then
    ok "jeton de service obtenu par client_credentials avec le secret du serveur"
    charge "$dossier/jeton-coeur" >"$dossier/charge.json"
    verifie "  … azp fidju-backend, émetteur du royaume fidju" "fidju-backend oui" "$(jq -r '.azp + " " + (if (.iss | test("/auth/realms/fidju$")) then "oui" else "non" end)' "$dossier/charge.json")"
    verifie "  … droits dans le jeton : realm-management seul, les quatre rôles effectifs (manage-users, view-users et les deux que view-users inclut), ni realm-admin ni impersonation" "realm-management manage-users query-groups query-users view-users" \
      "$(jq -r '(.resource_access // {}) as $r | ($r | keys | join(",")) + " " + ([($r["realm-management"].roles // [])[]] | sort | join(" "))' "$dossier/charge.json")"
    verifie "  … aucun rôle de l'application, ni offline_access, dans le jeton" "0" \
      "$(jq '[(.realm_access.roles // [])[] | select(. == "PASSENGER" or . == "DRIVER" or . == "OPERATOR" or . == "FLEET_MANAGER" or . == "SUPPORT" or . == "ADMIN" or . == "TABLET" or . == "fidju-double-facteur" or . == "offline_access")] | length' "$dossier/charge.json")"
    verifie "  … aucun jeton de renouvellement dans la réponse" "0" "$(jq '[.refresh_token // empty] | length' "$dossier/reponse-jeton")"
    verifie "  … portée de la réponse sans offline_access" "0" "$(jq -r '(.scope // "") | [scan("offline_access")] | length' "$dossier/reponse-jeton")"
  else
    ko "jeton de service refusé (HTTP $code_jeton) : le reste de l'essai ne peut pas continuer"
    [ "$echecs" -eq 0 ] || { printf '%d vérification(s) en échec.\n' "$echecs"; exit 1; }
  fi

  echo "Ce que fait le cœur, avec ce jeton (KeycloakHttpAdmin)"
  nom="ci-coeur-$(openssl rand -hex 4)"
  coeur POST fidju/users "{\"username\":\"$nom\",\"firstName\":\"Essai\",\"lastName\":\"Coeur\",\"enabled\":true}"
  verifie "création d'un compte (POST users)" "201" "$code"
  uid="$(grep -i '^location:' "$dossier/h" | sed 's|.*/||' | tr -d '\r\n')"
  if [[ "$uid" =~ ^[0-9a-f-]{36}$ ]]; then
    comptes+=("$uid")
    coeur GET "fidju/users/$uid/role-mappings/realm/available"
    verifie "rôles attribuables (role-mappings/realm/available)" "200" "$code"
    role_driver="$(jq -c '.[] | select(.name == "DRIVER")' "$dossier/r")"
    [ -n "$role_driver" ] && ok "  … DRIVER attribuable" || ko "  … DRIVER absent des rôles attribuables"
    coeur POST "fidju/users/$uid/role-mappings/realm" "[$role_driver]"
    verifie "attribution du rôle DRIVER" "204" "$code"
    coeur GET "fidju/users?exact=true&username=$nom"
    verifie "recherche du compte par nom exact" "200 1" "$code $(jq 'length' "$dossier/r")"
    coeur GET "fidju/users/$uid/role-mappings/realm/composite"
    verifie "rôles effectifs du compte (composite)" "200 oui" "$code $(jq -r 'map(.name) | if index("DRIVER") then "oui" else "non" end' "$dossier/r")"
    coeur GET "fidju/users/$uid"
    verifie "lecture du compte" "200" "$code"
    representation="$(jq -c '.enabled = false' "$dossier/r")"
    coeur PUT "fidju/users/$uid" "$representation"
    verifie "désactivation du compte (PUT users/{id})" "204" "$code"
    coeur POST "fidju/users/$uid/logout"
    verifie "révocation des sessions" "204" "$code"
    id_bo="$(id_client fidju-backoffice)"
    if [ -n "$id_bo" ]; then
      exemple="$(api GET "fidju/clients/$id_bo/evaluate-scopes/generate-example-access-token?scope=openid&userId=$uid")"
      verifie "audience : le jeton du back-office porte toujours fidju-backend (mappeur included.custom.audience), client fidju-backend existant" "oui" \
        "$(jq -r '(.aud // []) | if type == "array" then . else [.] end | if index("fidju-backend") then "oui" else "non" end' <<<"$exemple" 2>/dev/null || echo non)"
    else
      ko "client fidju-backoffice introuvable pour contrôler l'audience"
    fi

    echo "Ce que le client n'a PAS le droit de faire"
    coeur POST "fidju/users/$uid/impersonation"
    case "$code" in 403) ok "usurper l'identité d'un compte (impersonation) : refusé (403)" ;; *) ko "usurpation d'identité : HTTP $code (403 attendu)" ;; esac
    coeur POST fidju/clients '{"clientId":"fidju-intrus","publicClient":true}'
    verifie "créer un client : refusé" "403" "$code"
    verifie "  … et aucun client créé" "" "$(id_client fidju-intrus)"
    coeur GET "fidju/clients/$id_coeur/client-secret"
    verifie "lire son propre secret de client : refusé" "403" "$code"
    coeur GET "fidju/clients/${id_bo}/client-secret"
    verifie "lire le secret d'un autre client (fidju-backoffice) : refusé" "403" "$code"
    coeur POST "fidju/clients/$id_coeur/client-secret"
    verifie "régénérer un secret de client : refusé" "403" "$code"
    coeur PUT "fidju/clients/${id_bo}" '{"redirectUris":["https://pirate.example/*"]}'
    verifie "modifier un autre client (adresses de retour du back-office) : refusé" "403" "$code"
    verifie "  … adresses de retour du back-office inchangées" "0" "$(api GET "fidju/clients/${id_bo}" | jq '[(.redirectUris // [])[] | select(test("pirate"))] | length')"
    coeur PUT fidju '{"realm":"fidju","displayName":"pirate"}'
    verifie "modifier le royaume : refusé" "403" "$code"
    verifie "  … nom du royaume inchangé" "0" "$(api GET fidju | jq '(.displayName // "") | select(test("pirate"))' | wc -l | tr -d ' ')"
    coeur POST fidju/roles '{"name":"INTRUS"}'
    verifie "créer un rôle de royaume : refusé" "403" "$code"
    role_realm_admin="$(api GET "fidju/clients/$id_gestion/roles/realm-admin")"
    coeur POST "fidju/users/$uid/role-mappings/clients/$id_gestion" "[$role_realm_admin]"
    verifie "donner realm-admin à un compte : refusé" "403" "$code"
    [ "$code" != 204 ] || api DELETE "fidju/users/$uid/role-mappings/clients/$id_gestion" "[$role_realm_admin]" >/dev/null
    coeur POST "fidju/users/$uid_compte/role-mappings/clients/$id_gestion" "[$role_realm_admin]"
    verifie "donner realm-admin à son propre compte de service : refusé" "403" "$code"
    [ "$code" != 204 ] || api DELETE "fidju/users/$uid_compte/role-mappings/clients/$id_gestion" "[$role_realm_admin]" >/dev/null
    # Limite C22 connue, écrite ici pour ne pas être oubliée : avec manage-users, le cœur peut attribuer le rôle ADMIN
    # de l'application (et réinitialiser un mot de passe). Keycloak ne sait pas restreindre les rôles attribuables sans
    # les autorisations fines, non branchées. Le résultat est donc ENREGISTRÉ, sans faire échouer l'essai ; un 403
    # signifierait que la limite a disparu.
    role_admin_app="$(api GET fidju/roles/ADMIN)"
    coeur POST "fidju/users/$uid/role-mappings/realm" "[$role_admin_app]"
    case "$code" in
      204) ok "LIMITE C22 CONNUE : donner le rôle ADMIN de l'application à un compte est ACCEPTÉ (204) avec manage-users" ;;
      403) ok "donner le rôle ADMIN : refusé (403) : la limite C22 n'existe plus, la fiche est à corriger" ;;
      *) ko "donner le rôle ADMIN : HTTP $code (204 ou 403 attendu)" ;;
    esac
    [ "$code" != 204 ] || coeur DELETE "fidju/users/$uid/role-mappings/realm" "[$role_admin_app]"
    coeur GET fidju/events
    verifie "lire le journal des événements : refusé" "403" "$code"
    coeur GET master/users
    case "$code" in 401 | 403) ok "administrer un autre royaume (master) : refusé ($code)" ;; *) ko "royaume master : HTTP $code (401 ou 403 attendu)" ;; esac
    jeton "$fichier_secret" --data grant_type=password --data username=x --data password=y
    sans_jeton && ok "connexion directe par mot de passe avec ce client : refusée (HTTP $code_jeton, $(jq -r '.error // "?"' "$dossier/reponse-jeton"))" || ko "le flux mot de passe délivre un jeton"
    jeton "$fichier_secret" --data grant_type=client_credentials --data scope=offline_access
    verifie "portée offline_access : refusée" "400 invalid_scope" "$code_jeton $(jq -r '.error // "?"' "$dossier/reponse-jeton")"
    jeton "$fichier_secret" --data grant_type=urn:ietf:params:oauth:grant-type:token-exchange \
      --data-urlencode "subject_token@$dossier/jeton-coeur" --data subject_token_type=urn:ietf:params:oauth:token-type:access_token \
      --data "requested_subject=$uid"
    sans_jeton && ok "échange de jetons avec usurpation (requested_subject) : refusé (HTTP $code_jeton)" || ko "l'échange de jetons délivre un jeton"
    printf '%s' "$(openssl rand -hex 32)" >"$dossier/mauvais-secret"
    jeton "$dossier/mauvais-secret" --data grant_type=client_credentials
    case "$code_jeton" in 400 | 401) sans_jeton && ok "mauvais secret : refusé (HTTP $code_jeton)" || ko "mauvais secret : un jeton est délivré" ;; *) ko "mauvais secret : HTTP $code_jeton (400 ou 401 attendu)" ;; esac
    code_appareil="$(curl --silent --max-time 20 --noproxy '*' --output "$dossier/reponse-appareil" --write-out '%{http_code}' \
      --data client_id=fidju-backend --data-urlencode "client_secret@$fichier_secret" "$oidc/auth/device")" || code_appareil=000
    verifie "flux appareil : refusé (HTTP $code_appareil, aucun device_code)" "0" "$(jq '[.device_code // empty] | length' "$dossier/reponse-appareil" 2>/dev/null || echo 0)"

    coeur POST "fidju/users/$uid/role-mappings/realm" "[$role_driver]"
    coeur GET "fidju/users/$uid/role-mappings/realm"
    role_a_retirer="$(jq -c '[.[] | select(.name == "DRIVER")]' "$dossier/r")"
    coeur DELETE "fidju/users/$uid/role-mappings/realm" "$role_a_retirer"
    verifie "retrait du rôle (DELETE role-mappings/realm)" "204" "$code"
    coeur DELETE "fidju/users/$uid"
    verifie "suppression du compte (compensation du cœur)" "204" "$code"
    [ "$code" != 204 ] || comptes=()
  else
    ko "identifiant du compte créé illisible : la suite des appels du cœur est abandonnée"
  fi
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Client du cœur : conforme."
