#!/usr/bin/env bash
# Essai, sans Keycloak, de la logique du client du cœur dans infra/recette/keycloak/demarrer.sh (C22, #702) et du
# choix d'annuaire de infra/recette/coeur/demarrer.sh : les fonctions du premier sont extraites du script réel et
# jouées contre un faux `kc` qui enregistre les appels. Prouve, pour chaque état du fichier de secret : ce qui est
# appelé (rien, désactivation, réglage complet), que le secret ne passe jamais en argument d'un appel, et que seuls
# manage-users et view-users sont demandés. L'essai avec un vrai Keycloak est infra/scripts/essayer-client-coeur-recette.sh.
# Usage : infra/scripts/tester-client-coeur-demarrer.sh
# Variables posées par `eval` d'après le script réel, et fonctions de remplacement appelées par les fonctions extraites.
# shellcheck disable=SC2154,SC2317,SC2329,SC2337
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
demarrer="$racine/infra/recette/keycloak/demarrer.sh"
coeur="$racine/infra/recette/coeur/demarrer.sh"
dossier="$(mktemp -d)"
trap 'rm -rf "$dossier"' EXIT
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { # description, attendu, obtenu
  if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi
}

# Fonctions du client du cœur, extraites du script réel (de « lire_secret_coeur() » à « regler_fidju() »).
awk '/^lire_secret_coeur\(\) \{/{on=1} /^regler_fidju\(\) \{/{on=0} on' "$demarrer" >"$dossier/fonctions.sh"
[ -s "$dossier/fonctions.sh" ] || { echo "fonctions du client du cœur introuvables dans $demarrer" >&2; exit 1; }
grep -q '^fidju_coeur() {' "$dossier/fonctions.sh" || { echo "fidju_coeur introuvable" >&2; exit 1; }

# Valeurs constantes du script réel.
for v in client_coeur client_gestion secret_coeur_fichier secret_coeur_ferme; do
  eval "$(grep -m1 "^readonly $v=" "$demarrer")"
done
eval "$(grep -m1 '^readonly roles_gestion_comptes=' "$demarrer")"

appels="$dossier/appels"
cas() { # nom ; état du fichier fourni par $contenu ("-" : fichier absent) ; client existant : $existant (id ou vide)
  : >"$appels"
  rm -f "$dossier/cree"
  secrets_mount="$dossier/secrets"
  rm -rf "$secrets_mount"; mkdir -p "$secrets_mount"
  if [ "$contenu" != "-" ]; then printf '%b' "$contenu" >"$secrets_mount/$secret_coeur_fichier"; fi
  # État de Keycloak simulé : rôles du compte de service et portées de rôles du client (modifiés par add-roles,
  # remove-roles et create).
  printf '%s' "${derive_realm:-default-roles-fidju}" >"$dossier/roles-realm"
  printf '%s' "${derive_gestion:-}" >"$dossier/roles-gestion"
  : >"$dossier/portees-gestion"
  (
    # shellcheck disable=SC1091
    source "$dossier/fonctions.sh"
    journal() { printf 'J %s\n' "$*" >>"$appels"; }
    alea() { printf 'aleatoire'; }
    id_client() {
      case "$1" in
        "$client_coeur") if [ -e "$dossier/cree" ]; then printf 'id-coeur'; else printf '%s' "$existant"; fi ;;
        "$client_gestion") printf 'id-gestion' ;;
      esac
    }
    kc() {
      local corps="" tout role
      printf 'KC %s\n' "$*" >>"$appels"
      if [ -n "${echec_sur:-}" ] && [[ "$*" == *"$echec_sur"* ]]; then return 1; fi
      case "$1 $2" in
        "get client-scopes") printf 'acr\nbasic\nroles\nservice_account\n' ;;
        "get clients/id-coeur/service-account-user") printf 'id-compte\n' ;;
        "get clients") printf 'id-gestion,realm-management\nid-coeur,fidju-backend\n' ;;
        "get clients/id-coeur/default-client-scopes") printf 'acr\nbasic\nroles\nservice_account\n' ;;
        "get users/id-compte/role-mappings/realm") cat "$dossier/roles-realm" ;;
        "get users/id-compte/role-mappings/clients/id-gestion") cat "$dossier/roles-gestion" ;;
        "get clients/id-coeur/scope-mappings/clients/id-gestion") cat "$dossier/portees-gestion" ;;
      esac
      case "$1 $2" in
        "get clients/id-gestion/roles/"*) printf '{"name":"%s"}' "${2##*/}" ;;
      esac
      case "$1" in
        update | create) corps="$(cat)"; [ -z "$corps" ] || printf 'BODY %s\n' "$corps" >>"$appels" ;;
        remove-roles)
          if [ -z "${remove_sans_effet:-}" ]; then
            tout="$*"; role="${tout##*--rolename }"
            if [[ "$*" == *"--cid"* ]]; then sed -i "/^$role\$/d" "$dossier/roles-gestion"; else sed -i "/^$role\$/d" "$dossier/roles-realm"; fi
          fi ;;
        add-roles)
          tout="$*"; role="${tout##*--rolename }"
          printf '%s\n' "$role" >>"$dossier/roles-gestion" ;;
      esac
      if [ "$1 $2" = "create clients/id-coeur/scope-mappings/clients/id-gestion" ]; then
        printf '%s\n' manage-users view-users >"$dossier/portees-gestion"
      fi
      return 0
    }
    client_creer_ou_regler() { cat >"$dossier/corps-client.json"; touch "$dossier/cree"; printf 'id-coeur'; }
    portees_exactes() { printf 'PORTEES %s | %s\n' "$2" "$3" >>"$appels"; }
    portee_roles_exacte() { printf 'ROLES-ROYAUME %s\n' "$*" >>"$appels"; }
    fidju_coeur_fermer_en_tete
    fidju_coeur
    printf 'RC %s\n' "$?" >>"$appels"
  )
}
# Le client n'est activé qu'une fois, à la fin ; jamais après un échec.
active() { grep -c '^BODY {"enabled":true}' "$appels"; }

echo "Client du cœur : états du fichier de secret"
secret64="$(printf 'a%.0s' $(seq 1 64))"

contenu="-"; existant=""; cas
verifie "fichier absent, client inexistant : aucun appel à Keycloak, aucun échec" "J client fidju-backend : secret absent, client non créé (le cœur garde le faux annuaire des comptes).
RC 0" "$(cat "$appels")"

contenu=""; existant=""; cas
verifie "fichier vide, client inexistant : aucun client créé" "0" "$(grep -c '^KC create' "$appels")"

contenu=" \n"; existant="id-coeur"; cas
verifie "fichier de blancs, client existant : désactivé avec un secret remplacé, aucun échec" "KC update clients/id-coeur -r fidju -f -" "$(grep '^KC' "$appels")"
verifie "  … journal : secret absent, client désactivé" "oui" "$(grep -q 'secret absent, client désactivé' "$appels" && grep -q '^RC 0' "$appels" && echo oui || echo non)"

contenu="trop-court"; existant="id-coeur"; cas
verifie "secret illisible (trop court) : ligne ATTENTION et code 1" "oui" "$(grep -q '^J ATTENTION : client fidju-backend' "$appels" && grep -q '^RC 1' "$appels" && echo oui || echo non)"
verifie "  … client désactivé quand même" "1" "$(grep -c '^KC update clients/id-coeur' "$appels")"

contenu="${secret64}\n"; existant=""; cas
verifie "retour à la ligne final : illisible (le cœur lirait un secret différent de celui de Keycloak)" "oui" "$(grep -q '^J ATTENTION' "$appels" && grep -q '^RC 1' "$appels" && echo oui || echo non)"

contenu="${secret64}"; existant=""; cas
verifie "secret posé : code 0 et ligne « réglé »" "oui" "$(grep -q '^RC 0' "$appels" && grep -q '^J client fidju-backend : réglé' "$appels" && echo oui || echo non)"
verifie "  … le secret ne figure dans AUCUN appel de kc (seulement dans le corps lu sur l'entrée)" "0" "$(grep -c "$secret64" "$appels")"
verifie "  … il figure dans le corps du client" "1" "$(grep -c "\"secret\": \"$secret64\"" "$dossier/corps-client.json")"
verifie "  … portées : acr basic roles service_account, aucune facultative" "PORTEES  acr basic roles service_account  |  " "$(grep '^PORTEES' "$appels")"
verifie "  … aucune portée de rôle de royaume (aucun nom de rôle après l'identifiant du client)" "ROLES-ROYAUME id-coeur" "$(grep '^ROLES-ROYAUME' "$appels")"
verifie "  … rôles du compte de service ajoutés : manage-users et view-users, de realm-management, et eux seuls" \
  "manage-users view-users" "$(grep '^KC add-roles' "$appels" | sed -n 's/.*--rolename \(.*\)$/\1/p' | tr '\n' ' ' | sed 's/ $//')"
verifie "  … portées de rôle de client : deux ajouts, manage-users et view-users de realm-management, et eux seuls" \
  "2 manage-users view-users" "$(grep -c '^KC create clients/id-coeur/scope-mappings/clients/id-gestion' "$appels") $(grep '^KC get clients/id-gestion/roles/' "$appels" | sed 's|.*/roles/||; s| .*||' | sort | tr '\n' ' ' | sed 's/ $//')"
verifie "  … ni realm-admin ni impersonation nulle part" "0" "$(cat "$appels" "$dossier/corps-client.json" | grep -ci 'realm-admin\|impersonation')"
# Corps du client : confidentiel, compte de service seul.
verifie "  … corps : confidentiel, compte de service seul, rien d'autre" "oui" "$(sed 's/"description": ".*"/"description": ""/' "$dossier/corps-client.json" |
  tr -d ' \n' | grep -q '"publicClient":false.*"standardFlowEnabled":false,"implicitFlowEnabled":false,"directAccessGrantsEnabled":false,"serviceAccountsEnabled":true,"authorizationServicesEnabled":false.*"fullScopeAllowed":false' && echo oui || echo non)"

# Droits en trop : retirés ; droits manquants : ajoutés.
contenu="${secret64}"; existant="id-coeur"
derive_realm=$'default-roles-fidju\nADMIN\n'; derive_gestion=$'manage-users\nrealm-admin\nimpersonation\n'
cas
verifie "droits ajoutés à la main (ADMIN, realm-admin, impersonation) : retirés" "3" "$(grep -c '^KC remove-roles' "$appels")"
verifie "  … rôle de l'application retiré du compte de service" "1" "$(grep -c '^KC remove-roles -r fidju --uid id-compte --rolename ADMIN$' "$appels")"
verifie "  … manage-users gardé, view-users ajouté" "1" "$(grep -c '^KC add-roles -r fidju --uid id-compte --cid id-gestion --rolename view-users$' "$appels")"
unset derive_realm derive_gestion

# Fermeture (secret « fermé »), en tête, sans jamais écrire la valeur réservée comme secret.
contenu="FERME"; existant="id-coeur"; cas
verifie "secret fermé, client existant : désactivé, journal « fermé », code 0" "oui" "$(grep -q '^J client fidju-backend : fermé, client désactivé' "$appels" && grep -q '^RC 0' "$appels" && echo oui || echo non)"
verifie "  … le cœur reste en mode Keycloak (dit au journal)" "oui" "$(grep -q 'reste en mode Keycloak' "$appels" && echo oui || echo non)"
verifie "  … la valeur réservée n'est jamais écrite comme secret du client" "0" "$(grep -c '"secret":"FERME"' "$appels")"
verifie "  … aucune activation" "0" "$(active)"
contenu="FERME\n"; existant="id-coeur"; cas
verifie "valeur réservée suivie d'un retour à la ligne : illisible (ATTENTION, code 1)" "oui" "$(grep -q '^J ATTENTION' "$appels" && grep -q '^RC 1' "$appels" && echo oui || echo non)"
contenu="FERME"; existant=""; cas
verifie "secret fermé, client inexistant : rien n'est créé" "0" "$(grep -c '^KC create' "$appels")"

# Fichier présent mais non lisible (R7) : message distinct de « absent ». Sans effet sous root.
if [ "$(id -u)" != 0 ]; then
  contenu="${secret64}"; existant="id-coeur"
  : >"$appels"; secrets_mount="$dossier/secrets"; rm -rf "$secrets_mount"; mkdir -p "$secrets_mount"
  printf '%s' "$secret64" >"$secrets_mount/$secret_coeur_fichier"; chmod 000 "$secrets_mount/$secret_coeur_fichier"
  # shellcheck disable=SC1091
  sortie="$( ( source "$dossier/fonctions.sh"; lire_secret_coeur; echo "$etat_secret_coeur" ) )"
  verifie "fichier existant mais non lisible : état « inaccessible », pas « absent »" "inaccessible" "$sortie"
  chmod 600 "$secrets_mount/$secret_coeur_fichier"
fi

# Pannes (B3) : une lecture en échec ne donne jamais « réglé » ; le client reste désactivé.
echo "Client du cœur : pannes pendant le réglage"
for motif in "users/id-compte/role-mappings/realm" "users/id-compte/role-mappings/clients/id-gestion" "clients/id-coeur/protocol-mappers/models" "clients/id-coeur/scope-mappings/clients/id-gestion" "users/id-compte/groups" "clients/id-coeur/default-client-scopes"; do
  contenu="${secret64}"; existant="id-coeur"; echec_sur="get $motif"; cas
  verifie "lecture en échec ($motif) : code 1, jamais « réglé », client non activé, client désactivé" "1 0 0 oui" \
    "$(grep -c '^RC 1' "$appels") $(grep -c '^J client fidju-backend : réglé' "$appels") $(active) $(grep -q '^BODY {"enabled":false' "$appels" && echo oui || echo non)"
done
unset echec_sur
contenu="${secret64}"; existant=""; echec_sur="add-roles"; cas
verifie "client créé puis échec : le client est désactivé même s'il n'existait pas au départ" "oui" "$(grep -q '^BODY {"enabled":false' "$appels" && grep -q '^RC 1' "$appels" && echo oui || echo non)"
unset echec_sur
contenu="${secret64}"; existant="id-coeur"; derive_gestion=$'manage-users\nview-users\nrealm-admin\n'; remove_sans_effet=1; cas
verifie "realm-admin ajouté à la main et retrait sans effet : relu, refusé, client non activé" "1 0 0" "$(grep -c '^RC 1' "$appels") $(grep -c '^J client fidju-backend : réglé' "$appels") $(active)"
verifie "  … motif écrit au journal" "oui" "$(grep -q 'rôles inattendus du compte de service' "$appels" && echo oui || echo non)"
unset derive_gestion remove_sans_effet
contenu="${secret64}"; existant="id-coeur"; cas
verifie "réglage complet : activé une seule fois, à la fin, après la relecture" "1 oui" "$(active) $(awk '/^KC get users\/id-compte\/groups/{r=NR} /^BODY \{"enabled":true\}/{a=NR} END{print (a>r && r>0) ? "oui" : "non"}' "$appels")"
verifie "  … ligne « réglé »" "1" "$(grep -c '^J client fidju-backend : réglé' "$appels")"

echo "Cœur : choix de l'annuaire d'après le fichier"
choix() { # contenu ("-" absent) → « PROVIDER URL »
  local f="$dossier/secret-coeur"
  rm -f "$f"
  [ "$1" = "-" ] || printf '%b' "$1" >"$f"
  FIDJU_SECRET_COEUR="$f" FIDJU_KC_ADMIN_SERVER_URL=herite bash "$coeur" bash -c 'echo "$FIDJU_KC_ADMIN_PROVIDER ${FIDJU_KC_ADMIN_SERVER_URL-sans}"' | tail -n 1
}
verifie "fichier absent : fake, adresse héritée effacée" "fake sans" "$(choix -)"
verifie "fichier vide : fake" "fake sans" "$(choix '')"
verifie "fichier de blancs : fake" "fake sans" "$(choix ' \n\n')"
verifie "fichier posé : keycloak et adresse interne" "keycloak http://keycloak:8080/auth" "$(choix "$secret64")"
verifie "fichier fermé (FERME) : le cœur RESTE en keycloak (jamais le faux annuaire)" "keycloak http://keycloak:8080/auth" "$(choix FERME)"
fuite="$(FIDJU_SECRET_COEUR="$dossier/secret-coeur" bash "$coeur" bash -c 'env' 2>&1 | grep -c "$secret64")"
verifie "le secret n'est ni exporté, ni affiché par le choix" "0" "$fuite"

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Client du cœur : logique conforme."
