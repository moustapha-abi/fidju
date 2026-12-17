#!/usr/bin/env bash
# Contrôle statique du royaume Keycloak de recette (infra/recette/keycloak/realm-fidju-recette.json),
# lancé par la CI : ce qui ne doit jamais passer du développement à la recette (revue de
# conformité de la PR #48, tableau « Risque de reprise en recette ou en production »).
#
# Usage : infra/scripts/controler-royaume-recette.sh [fichier]     (outil requis : jq)
#
# Les règles sont des expressions jq entre apostrophes : `$d` et `${` y sont du jq, pas du shell.
# shellcheck disable=SC2016
set -uo pipefail

infra_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
royaume="${1:-$infra_dir/recette/keycloak/realm-fidju-recette.json}"

jq empty "$royaume" || exit 1

echecs=0
regle() { # description, expression jq qui doit valoir true
  if jq -e "$2" "$royaume" >/dev/null 2>&1; then
    printf '  [ok]     %s\n' "$1"
  else
    printf '  [ÉCHEC]  %s\n' "$1"
    echecs=$((echecs + 1))
  fi
}

printf 'Royaume de recette : %s\n' "${royaume#"$infra_dir"/}"
regle "royaume fidju" '.realm == "fidju"'
regle "HTTPS exigé partout (sslRequired: all)" '.sslRequired == "all"'
regle "aucun compte (comptes de test interdits)" '(.users // []) | length == 0'
regle "aucun client de développement (-dev)" '[(.clients // [])[] | select(.clientId | test("-dev"))] | length == 0'
regle "aucune connexion directe par mot de passe" '[(.clients // [])[] | select(.directAccessGrantsEnabled == true)] | length == 0'
regle "aucun flux implicite" '[(.clients // [])[] | select(.implicitFlowEnabled == true)] | length == 0'
regle "rôles restreints par client (fullScopeAllowed: false)" '[(.clients // [])[] | select(.fullScopeAllowed != false)] | length == 0'
regle "clients de tablette (fidju-tablette-*) : jamais de compte de service, ni de flux hors code avec PKCE (ADR 0065, #294)" \
  '[(.clients // [])[] | select(.clientId | test("^fidju-tablette-")) |
    select(.serviceAccountsEnabled == true or .implicitFlowEnabled == true or .directAccessGrantsEnabled == true)] | length == 0'
regle "aucun secret écrit en clair dans un client" '[(.clients // [])[] | select(.secret != null and (.secret | startswith("${") | not))] | length == 0'
regle "inscription libre, réinitialisation par courriel, « se souvenir de moi » fermés" \
  '.registrationAllowed == false and .resetPasswordAllowed == false and .rememberMe == false'
regle "connexion par adresse électronique refusée (C21)" '.loginWithEmailAllowed == false'
regle "blocage progressif après échecs de connexion" '.bruteForceProtected == true'
regle "rotation des jetons de renouvellement (C20)" '.revokeRefreshToken == true and .refreshTokenMaxReuse == 0'
# Keycloak ajoute de toute façon offline_access et les rôles de la console de compte au rôle par
# défaut pendant l'import : le fichier ne peut que ne pas en ajouter d'autres. Le retrait effectif
# se fera avant le premier compte (voir infra/recette/README.md, « Keycloak »).
regle "rôle par défaut déclaré (default-roles-fidju), sans offline_access ni console de compte écrits dans le fichier" \
  '.defaultRole.name == "default-roles-fidju" and
   ([.roles.realm[] | select(.name == "default-roles-fidju")] as $d | ($d | length == 1) and
   ([$d[] | (.composites // {}) | .. | strings
     | select(. == "offline_access" or . == "manage-account" or . == "manage-account-links")] | length == 0))'
regle "thème de connexion FIDJU (#294)" '.loginTheme == "fidju"'
regle "journaux de connexion activés, avec durée de conservation (R18)" '.eventsEnabled == true and (.eventsExpiration // 0) > 0'
regle "journaux d'administration activés, avec durée de conservation (R18)" \
  '.adminEventsEnabled == true and ((.attributes.adminEventsExpiration // "0") | tonumber) > 0'
regle "aucune copie des journaux de connexion dans le journal du conteneur (pas d'écouteur jboss-logging : adresse IP et identifiant)" \
  '(.eventsListeners // []) | index("jboss-logging") == null'
regle "sessions hors ligne du passager : 30 jours d'inactivité, 90 jours au plus (ADR 0077)" \
  '.offlineSessionIdleTimeout == 2592000 and .offlineSessionMaxLifespanEnabled == true and .offlineSessionMaxLifespan == 7776000'

if [ "$echecs" -gt 0 ]; then
  printf '%d règle(s) non respectée(s).\n' "$echecs"
  exit 1
fi
printf 'Royaume de recette conforme aux règles de reprise.\n'
