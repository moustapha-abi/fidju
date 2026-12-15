#!/usr/bin/env bash
# Enrôlement d'un téléphone de chauffeur dans Keycloak : client `fidju-tablette-<id>` (ADR 0040,
# points 1, 2, 8 et 9 ; ADR 0055 décision 3 ; ADR 0065 ; issue #294).
# À lancer par une personne habilitée sur Keycloak (technicien d'ABI), après la création de la fiche
# de la tablette au back-office. Le script ne contient aucune valeur secrète. Il ne crée aucun compte
# de chauffeur.
#
# Usage (secret du compte de service d'administration sur l'entrée standard, jamais en argument) :
#   printf '%s' "$SECRET" | infra/scripts/enroler-tablette.sh creer <id> --cle-publique cle.pem \
#     http://localhost:8180/auth <client de service> [--royaume fidju] [--adresse-retour sn.fidju.chauffeur:/retour]
#   printf '%s' "$SECRET" | infra/scripts/enroler-tablette.sh controler <id> [--cle-publique cle.pem] <adresse> <client de service>
#   printf '%s' "$SECRET" | infra/scripts/enroler-tablette.sh desactiver <id> <adresse> <client de service>
#   printf '%s' "$SECRET" | infra/scripts/enroler-tablette.sh controler-tous <adresse> <client de service>
#
#   <id>              identifiant de la fiche `Tablet`, tel que le copie le back-office : `fidju-tablette-<UUID>`
#                     (ADR 0087), ou l'<UUID> seul. Dans les deux cas le client visé est le même,
#                     fidju-tablette-<UUID> (motif `^fidju-tablette-[a-z0-9-]+$` du cœur), nom affiché, kid
#                     et JWKS compris. Un seul préfixe est retiré. Sont refusés, avant tout appel réseau (code 2) :
#                     valeur vide, préfixe seul, préfixe doublé, majuscule, espace, retour à la ligne, tout
#                     caractère hors minuscules, chiffres et tirets. Le script n'exige pas la forme UUID
#                     (identifiants courts de essayer-connexion-chauffeur.sh, `dev-1` du développement). L'<id>
#                     vient de la fiche du back-office, jamais du message qui porte la clé. Pas-à-pas :
#                     docs/backlog/actions/recette-enrolement-telephone-test.md ;
#   --cle-publique    clé publique de la tablette, EC P-256, au format PEM (SubjectPublicKeyInfo) : celle
#                     que génère l'Android Keystore. Keycloak ne connaît que la clé publique ;
#   <adresse>         adresse de l'API d'administration : http://localhost:8180/auth (tunnel SSH, recette)
#                     ou http://127.0.0.1:8180/auth depuis le serveur ; sans /auth en développement ;
#   <client de service>  client de service d'administration du royaume master (voir « Reprise » de
#                     infra/recette/README.md : `kc.sh bootstrap-admin service`), temporaire.
#
# Actions :
#   creer       crée le client, ou le remet à l'état voulu s'il existe (rejouable : remplace la clé).
#   controler   lit le client sur le royaume déployé et vérifie chaque réglage ci-dessous ; sort en
#               erreur au moindre écart. Avec --cle-publique, vérifie aussi que la clé est celle donnée.
#   controler-tous  (sans <id>) lit TOUS les clients fidju-tablette-* du royaume déployé et refuse tout
#               client public, à connexion directe par mot de passe ou à fullScopeAllowed true ou absent
#               (ADR 0055 point 70, issue #523), même créé à la main. `creer` et `controler` la lancent
#               aussi en fin d'exécution : un client voisin en écart fait échouer l'enrôlement.
#   desactiver  désactive le client (révocation d'une tablette volée, ADR 0040 point 9) : plus aucun
#               jeton ni renouvellement. Il n'existe aucune action de réactivation, et `creer` refuse
#               un client désactivé : la remise en service d'un client révoqué n'est pas décidée.
#
# Réglages posés et contrôlés (ADR 0040 point 1, ADR 0055 décision 3, ADR 0065) :
#   - client confidentiel, authentifié par JWT signé (`client-jwt`), ES256, clé publique donnée en JWKS ;
#     aucun secret de client n'est transmis ni utilisé (Keycloak en garde un, aléatoire, inutilisable) ;
#   - code d'autorisation avec PKCE `S256` seulement : connexion directe par mot de passe fermée, flux
#     implicite fermé, jetons de portée « hors ligne » absents ;
#   - COMPTE DE SERVICE NON ACTIVÉ (ADR 0065) : un téléphone volé ne peut pas obtenir de jeton par le
#     flux client credentials. Le rôle TABLET n'est donc pas dans la portée du client ;
#   - adresse de retour EXACTE, schéma privé de l'app (sn.fidju.chauffeur:/<chemin>), sans joker, sans
#     http ni https ; même adresse pour la déconnexion ; aucune origine web ;
#   - portée des rôles limitée à DRIVER (fullScopeAllowed: false), portées de client acr, basic,
#     profile, roles, web-origins seulement, audience fidju-backend ;
#   - thème : celui du royaume (loginTheme `fidju`, vérifié par infra/recette/verifier.sh).
# Non posés ici : les durées de session de l'ADR 0021 (12 heures au plus, inactivité de 30 minutes) :
# Keycloak borne un client par son royaume, qui est à 10 heures (voir infra/recette/README.md).
# Outils : curl, jq, openssl, python3.
# Les règles jq sont entre apostrophes : `$k`, `$retour` y sont du jq, pas du shell.
# shellcheck disable=SC2016
set -uo pipefail

action="${1:-}"
shift || true
id_tablette=""
if [ "$action" != controler-tous ]; then
  id_tablette="${1:-}"
  shift || true
fi
cle_publique=""
royaume=fidju
adresse_retour='sn.fidju.chauffeur:/retour'
positionnels=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --cle-publique) cle_publique="${2:-}"; shift 2 ;;
    --royaume) royaume="${2:-}"; shift 2 ;;
    --adresse-retour) adresse_retour="${2:-}"; shift 2 ;;
    --*) echo "option inconnue : $1" >&2; exit 2 ;;
    *) positionnels+=("$1"); shift ;;
  esac
done
admin="${positionnels[0]:-}"
client_service="${positionnels[1]:-}"

# Les classes [a-z] dépendent de la langue du poste (tri de la locale) : les motifs d'identifiants se
# contrôlent en locale C, sans toucher à l'affichage des accents du reste du script.
motif_c() { local LC_ALL=C; [[ "$1" =~ $2 ]]; }

usage() {
  echo "usage : printf '%s' \"\$SECRET\" | $0 creer|controler|desactiver <id : fidju-tablette-<UUID> ou <UUID>> [--cle-publique cle.pem] <adresse /auth> <client de service> (ou controler-tous <adresse /auth> <client de service>)" >&2
  exit 2
}
[[ "$action" =~ ^(creer|controler|desactiver|controler-tous)$ ]] || usage
if [ "$action" = controler-tous ]; then
  [ -z "$cle_publique" ] || usage
else
  # Identifiant copié du back-office (fidju-tablette-<UUID>) ou UUID seul : un seul préfixe est retiré, de sorte
  # que le client visé est toujours fidju-tablette-<UUID>. Tout est refusé ici, avant le moindre appel réseau.
  id_saisi="$id_tablette"
  id_tablette="${id_saisi#fidju-tablette-}"
  if [ -z "$id_saisi" ]; then
    echo "identifiant de tablette vide : copiez-le depuis la fiche du back-office (fidju-tablette-<UUID>)" >&2; exit 2
  elif [ -z "$id_tablette" ] || [ "$id_tablette" = fidju-tablette ]; then
    echo "identifiant de tablette incomplet : le préfixe fidju-tablette- seul ne suffit pas, il manque l'UUID de la fiche" >&2; exit 2
  elif [[ "$id_tablette" == fidju-tablette-* ]]; then
    echo "identifiant de tablette invalide : le préfixe fidju-tablette- est répété ($(printf '%q' "$id_saisi")) ; collez l'identifiant de la fiche une seule fois" >&2; exit 2
  elif ! motif_c "$id_tablette" '^[a-z0-9]([a-z0-9-]{0,58}[a-z0-9])?$'; then
    echo "identifiant de tablette invalide ($(printf '%q' "$id_saisi")) : fidju-tablette-<UUID> ou <UUID> seul, en minuscules, chiffres et tirets, sans espace ni retour à la ligne" >&2; exit 2
  fi
fi
[[ "$admin" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+(/auth)?$ ]] || usage
[ -n "$client_service" ] || usage
motif_c "$royaume" '^[a-z0-9-]+$' || usage
# Adresse de retour : schéma privé de l'app seulement, chemin exact, ni joker ni paramètre.
motif_c "$adresse_retour" '^sn\.fidju\.chauffeur:/[a-z0-9-]+$' || { echo "adresse de retour invalide : schéma sn.fidju.chauffeur: et chemin exact seulement" >&2; exit 2; }
if [ "$action" = creer ] && [ -z "$cle_publique" ]; then echo "--cle-publique obligatoire pour creer" >&2; exit 2; fi
if [ -n "$cle_publique" ] && [ ! -s "$cle_publique" ]; then echo "clé publique illisible : $cle_publique" >&2; exit 2; fi

dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT
umask 077
cat >"$dossier/secret"
[ -s "$dossier/secret" ] || { echo "secret du compte de service attendu sur l'entrée standard" >&2; exit 2; }
client="fidju-tablette-$id_tablette"
# shellcheck source=SCRIPTDIR/controler-clients-tablette.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/controler-clients-tablette.sh"

ok() { printf '  [ok]     %s\n' "$*"; }
echecs=0
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }

# --- Clé publique : PEM -> JWK EC P-256 ----------------------------------------------------------
jwks_depuis_pem() { # fichier PEM, identifiant de clé -> JWKS sur stdout
  local pem="$1" kid="$2"
  openssl pkey -pubin -in "$pem" -noout -text 2>/dev/null | grep -q 'prime256v1\|P-256' || { echo "la clé publique n'est pas une clé EC P-256" >&2; return 1; }
  openssl pkey -pubin -in "$pem" -outform DER 2>/dev/null >"$dossier/cle.der" || return 1
  python3 -I - "$dossier/cle.der" "$kid" <<'PY'
import base64, json, sys
der = open(sys.argv[1], 'rb').read()
# SubjectPublicKeyInfo d'une clé EC P-256 : 91 octets, point non compressé 0x04 || X || Y à la fin.
if len(der) != 91 or der[-65] != 4:
    sys.exit("clé publique inattendue : EC P-256 (SubjectPublicKeyInfo, 91 octets) attendu")
b64 = lambda b: base64.urlsafe_b64encode(b).rstrip(b'=').decode()
print(json.dumps({"keys": [{"kty": "EC", "crv": "P-256", "use": "sig", "alg": "ES256", "kid": sys.argv[2],
                            "x": b64(der[-64:-32]), "y": b64(der[-32:])}]}, separators=(',', ':')))
PY
}

# --- API d'administration ------------------------------------------------------------------------
curl --silent --show-error --max-time 20 --noproxy '*' "$admin/realms/master/protocol/openid-connect/token" \
  --data grant_type=client_credentials --data-urlencode "client_id=$client_service" \
  --data-urlencode "client_secret@$dossier/secret" | jq -j '.access_token // empty' >"$dossier/jeton"
if [ "$(wc -c <"$dossier/jeton")" -le 10 ]; then echo "jeton du compte de service $client_service refusé" >&2; exit 1; fi
printf 'Authorization: Bearer %s\n' "$(<"$dossier/jeton")" >"$dossier/autorisation"
api() { # méthode chemin [corps JSON, par l'entrée standard de curl]
  if [ -z "${3:-}" ]; then
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation" "$admin/admin/realms/$royaume/$2"
  else
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation" \
      --header 'Content-Type: application/json' --data-binary @- "$admin/admin/realms/$royaume/$2" <<<"$3"
  fi
}
statut() { # méthode chemin [corps] -> code HTTP
  curl --silent --output /dev/null --write-out '%{http_code}' --max-time 20 --noproxy '*' --request "$1" \
    --header @"$dossier/autorisation" --header 'Content-Type: application/json' --data-binary "${3:-}" "$admin/admin/realms/$royaume/$2"
}
id_client() { api GET "clients?clientId=$client" | jq -r '.[0].id // empty'; }

readonly portees_voulues=(acr basic profile roles web-origins)
readonly mappeur_audience='{"name":"audience-fidju-backend","protocol":"openid-connect","protocolMapper":"oidc-audience-mapper","config":{"included.custom.audience":"fidju-backend","id.token.claim":"false","access.token.claim":"true","introspection.token.claim":"true"}}'

# --- creer ---------------------------------------------------------------------------------------
if [ "$action" = creer ]; then
  jwks="$(jwks_depuis_pem "$cle_publique" "tablette-$id_tablette")" || exit 1
  corps="$(jq -n --arg client "$client" --arg id "$id_tablette" --arg retour "$adresse_retour" --arg jwks "$jwks" '{
    clientId: $client,
    name: ("Tablette " + $id),
    description: "Téléphone du chauffeur, enrôlé par infra/scripts/enroler-tablette.sh (ADR 0040, 0055, 0065). Réglé par le script : un changement fait dans la console est défait au prochain enrôlement.",
    enabled: true, protocol: "openid-connect",
    publicClient: false, bearerOnly: false, consentRequired: false,
    clientAuthenticatorType: "client-jwt",
    standardFlowEnabled: true, implicitFlowEnabled: false, directAccessGrantsEnabled: false,
    serviceAccountsEnabled: false, authorizationServicesEnabled: false,
    frontchannelLogout: false, fullScopeAllowed: false,
    redirectUris: [$retour], webOrigins: [],
    attributes: {
      "pkce.code.challenge.method": "S256",
      "post.logout.redirect.uris": $retour,
      "token.endpoint.auth.signing.alg": "ES256",
      "use.jwks.url": "false", "use.jwks.string": "true", "jwks.string": $jwks,
      "oauth2.device.authorization.grant.enabled": "false",
      "oidc.ciba.grant.enabled": "false",
      "standard.token.exchange.enabled": "false"
    },
    defaultClientScopes: ["acr","basic","profile","roles","web-origins"], optionalClientScopes: []
  }')"
  id="$(id_client)"
  # Client existant : seul `enabled == true`, lu explicitement, autorise la mise à jour. Un client révoqué
  # (false) ou dont l'état est illisible (lecture en échec, vide, null, autre valeur) n'est pas touché :
  # ni la clé ni l'état ne changent (ADR 0040, point 9).
  if [ -n "$id" ]; then
    etat_client="$(api GET "clients/$id" | jq -r '.enabled')" || etat_client=""
    case "$etat_client" in
      true) ;;
      false)
        echo "client $client révoqué : remise en service non décidée (ADR 0040, point 9), rien n'a été changé" >&2
        exit 1 ;;
      *)
        echo "client $client : état illisible (enabled = '${etat_client:-vide}'), impossible de savoir s'il est révoqué, rien n'a été changé" >&2
        exit 1 ;;
    esac
  fi
  if [ -z "$id" ]; then
    [ "$(statut POST clients "$corps")" = 201 ] || { echo "création du client $client refusée" >&2; exit 1; }
    id="$(id_client)"
  else
    [ "$(statut PUT "clients/$id" "$(jq --arg id "$id" '. + {id: $id}' <<<"$corps")")" = 204 ] || { echo "mise à jour du client $client refusée" >&2; exit 1; }
  fi
  [ -n "$id" ] || { echo "client $client introuvable après création" >&2; exit 1; }

  # Portées de client : exactement celles voulues, aucune portée facultative (donc ni offline_access).
  for genre in default optional; do
    while IFS=$'\t' read -r pid nom; do
      [ -n "$pid" ] || continue
      if [ "$genre" = optional ] || [[ " ${portees_voulues[*]} " != *" $nom "* ]]; then
        statut DELETE "clients/$id/$genre-client-scopes/$pid" >/dev/null
      fi
    done < <(api GET "clients/$id/$genre-client-scopes" | jq -r '.[] | [.id, .name] | @tsv')
  done
  existantes="$(api GET "clients/$id/default-client-scopes" | jq -r '.[].name')"
  for nom in "${portees_voulues[@]}"; do
    grep -qx "$nom" <<<"$existantes" && continue
    pid="$(api GET client-scopes | jq -r --arg n "$nom" '.[] | select(.name == $n) | .id')"
    [ -n "$pid" ] || { echo "portée de client $nom introuvable" >&2; exit 1; }
    statut PUT "clients/$id/default-client-scopes/$pid" >/dev/null
  done
  # Audience fidju-backend, et aucun autre mappeur (un mappeur ajouté pourrait écrire des rôles dans le jeton).
  pid=""
  while IFS=$'\t' read -r mid nom; do
    [ -n "$mid" ] || continue
    if [ "$nom" = audience-fidju-backend ]; then pid="$mid"; else statut DELETE "clients/$id/protocol-mappers/models/$mid" >/dev/null; fi
  done < <(api GET "clients/$id/protocol-mappers/models" | jq -r '.[] | [.id, .name] | @tsv')
  if [ -z "$pid" ]; then
    statut POST "clients/$id/protocol-mappers/models" "$mappeur_audience" >/dev/null
  else
    statut PUT "clients/$id/protocol-mappers/models/$pid" "$(jq --arg id "$pid" '. + {id: $id}' <<<"$mappeur_audience")" >/dev/null
  fi
  # Portée de rôles : DRIVER seulement (ADR 0040 point 1 ; ADR 0065 : pas de rôle TABLET, pas de compte de service).
  while read -r role; do
    [ -n "$role" ] || continue
    [ "$role" = DRIVER ] && continue
    statut DELETE "clients/$id/scope-mappings/realm" "[$(api GET "roles/$role")]" >/dev/null
  done < <(api GET "clients/$id/scope-mappings/realm" | jq -r '.[].name')
  if ! api GET "clients/$id/scope-mappings/realm" | jq -e 'any(.[]; .name == "DRIVER")' >/dev/null; then
    statut POST "clients/$id/scope-mappings/realm" "[$(api GET roles/DRIVER)]" >/dev/null
  fi
  printf 'Client %s créé ou remis à l'"'"'état voulu (royaume %s).\n' "$client" "$royaume"
  action=controler
fi

# --- desactiver ----------------------------------------------------------------------------------
if [ "$action" = desactiver ]; then
  id="$(id_client)"
  [ -n "$id" ] || { echo "client $client introuvable" >&2; exit 1; }
  [ "$(statut PUT "clients/$id" "$(api GET "clients/$id" | jq -c '.enabled = false')")" = 204 ] || { echo "désactivation refusée" >&2; exit 1; }
  # Un client désactivé n'émet plus de jeton et refuse le renouvellement : Keycloak 26 n'a pas de route
  # de fermeture des sessions d'un client, et la désactivation suffit (contrôlé par essayer-connexion-chauffeur.sh).
  if [ "$(api GET "clients/$id" | jq -r '.enabled')" = false ]; then ok "client $client désactivé : plus aucun jeton ni renouvellement"; exit 0; fi
  ko "client $client toujours actif"
  exit 1
fi

# --- controler-tous ------------------------------------------------------------------------------
# Tous les clients fidju-tablette-* du royaume déployé (ADR 0055 point 70, issue #523), y compris
# ceux créés à la main dans la console : aucun public, à connexion directe ou à portée de rôles complète.
controler_tous() {
  local liste ecarts ligne
  liste="$(api GET "$REQUETE_CLIENTS_TABLETTE")"
  if ! ecarts="$(ecarts_clients_tablette <<<"$liste" 2>/dev/null)"; then
    ko "clients du royaume $royaume : liste illisible ou peut-être tronquée, clients fidju-tablette-* non contrôlés"
  elif [ -n "$ecarts" ]; then
    while IFS= read -r ligne; do ko "$ligne"; done <<<"$ecarts"
  else
    ok "tous les clients fidju-tablette-* du royaume $royaume : ni public, ni connexion directe, portée limitée ($(nombre_clients_tablette <<<"$liste") contrôlé(s))"
  fi
}
if [ "$action" = controler-tous ]; then
  controler_tous
  [ "$echecs" -eq 0 ] || { printf '%d écart(s).\n' "$echecs"; exit 1; }
  exit 0
fi

# --- controler -----------------------------------------------------------------------------------
id="$(id_client)"
if [ -z "$id" ]; then echo "client $client introuvable" >&2; exit 1; fi
c="$(api GET "clients/$id")"
regle() { # description, expression jq sur le client, qui doit valoir true
  if jq -e --arg retour "$adresse_retour" "$2" <<<"$c" >/dev/null 2>&1; then ok "$1"; else ko "$1"; fi
}
printf 'Client %s\n' "$client"
regle "client activé" '.enabled == true'
# Keycloak garde un secret aléatoire dans la fiche d'un client confidentiel, même authentifié par JWT :
# il ne sert à rien tant que l'authentificateur est client-jwt (refus du secret éprouvé par
# infra/scripts/essayer-connexion-chauffeur.sh).
regle "client confidentiel authentifié par JWT signé (client-jwt) : le secret ne sert pas" '.publicClient == false and .clientAuthenticatorType == "client-jwt"'
regle "signature de l'assertion : ES256, clé publique en JWKS" '.attributes["token.endpoint.auth.signing.alg"] == "ES256" and .attributes["use.jwks.string"] == "true" and .attributes["use.jwks.url"] != "true"'
regle "une seule clé publique, EC P-256, aucune clé privée (d)" '(.attributes["jwks.string"] | fromjson | .keys) as $k | ($k | length == 1) and ($k[0].kty == "EC") and ($k[0].crv == "P-256") and ($k[0] | has("d") | not)'
regle "code d'autorisation avec PKCE S256" '.standardFlowEnabled == true and .attributes["pkce.code.challenge.method"] == "S256"'
regle "flux implicite fermé" '.implicitFlowEnabled == false'
regle "connexion directe par mot de passe fermée" '.directAccessGrantsEnabled == false'
regle "compte de service non activé (ADR 0065)" '.serviceAccountsEnabled == false'
regle "ni autorisation fine, ni consentement, ni client réservé aux jetons porteurs" '(.authorizationServicesEnabled // false) == false and .consentRequired == false and .bearerOnly == false'
regle "adresse de retour exacte, schéma privé, sans joker" '.redirectUris == [$retour] and (.redirectUris[0] | test("^sn\\.fidju\\.chauffeur:/[a-z0-9-]+$"))'
regle "adresse de déconnexion : la même, exacte" '.attributes["post.logout.redirect.uris"] == $retour'
regle "aucune origine web, aucune adresse racine" '(.webOrigins // []) == [] and (.rootUrl // "") == "" and (.baseUrl // "") == ""'
regle "portée des rôles limitée (fullScopeAllowed: false)" '.fullScopeAllowed == false'
regle "flux d'appareil et CIBA fermés" '(.attributes["oauth2.device.authorization.grant.enabled"] // "false") == "false" and (.attributes["oidc.ciba.grant.enabled"] // "false") == "false"'
regle "portées de client par défaut : acr, basic, profile, roles, web-origins ; aucune facultative" \
  '((.defaultClientScopes | sort) == ["acr","basic","profile","roles","web-origins"]) and ((.optionalClientScopes // []) == [])'
regle "un seul mappeur : audience fidju-backend" '[.protocolMappers[]? | .name] == ["audience-fidju-backend"]'
if [ "$(api GET "clients/$id/scope-mappings/realm" | jq -c '[.[].name]')" = '["DRIVER"]' ]; then ok "portée de rôles : DRIVER seulement"; else ko "portée de rôles : DRIVER seulement"; fi
if [ "$(api GET "clients/$id/scope-mappings" | jq -c '.clientMappings // {}')" = '{}' ]; then ok "aucune portée de rôle d'un autre client"; else ko "portée de rôle d'un autre client"; fi
if [ -n "$cle_publique" ]; then
  attendue="$(jwks_depuis_pem "$cle_publique" x | jq -c '.keys[0] | {x, y}')"
  if [ "$(jq -c '.attributes["jwks.string"] | fromjson | .keys[0] | {x, y}' <<<"$c")" = "$attendue" ]; then ok "la clé inscrite est celle de la clé publique donnée"; else ko "la clé inscrite n'est pas celle de la clé publique donnée"; fi
fi
controler_tous
[ "$echecs" -eq 0 ] || { printf '%d réglage(s) en écart.\n' "$echecs"; exit 1; }
printf 'Client %s conforme.\n' "$client"
