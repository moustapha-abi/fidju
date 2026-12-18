#!/bin/bash
# Démarrage du cœur en recette (service `coeur` de infra/recette/compose.yaml) : choisit l'administration des
# comptes Keycloak d'après la PRÉSENCE du secret du client `fidju-backend`, choisit le fournisseur de SMS d'après la
# PRÉSENCE des identifiants LAfricaMobile (voir plus bas), puis lance le cœur.
#
# Pourquoi ici : la décision est prise à CHAQUE démarrage du conteneur, donc aussi après un
# `docker compose restart coeur` ou un `up` fait à la main, pas seulement pendant un déploiement. Le fichier
# de secret est lu au même instant par Spring (configtree) : le choix et le secret ne peuvent pas diverger.
#
#   - fichier /run/secrets/fidju.account.keycloak-admin.client-secret absent, vide ou fait de blancs (secret JAMAIS
#     posé) : FIDJU_KC_ADMIN_PROVIDER=fake (faux annuaire en mémoire, avertissement du cœur au démarrage) ;
#   - fichier posé : FIDJU_KC_ADMIN_PROVIDER=keycloak et FIDJU_KC_ADMIN_SERVER_URL=http://keycloak:8080/auth (réseau
#     interne, sans le chemin du royaume). Le secret lui-même n'est PAS lu ni exporté ici : le cœur le lit dans ce
#     fichier (configtree, propriété fidju.account.keycloak-admin.client-secret), jamais par une variable
#     d'environnement ni par un argument ;
#   - fichier contenant exactement la valeur réservée FERME (geste d'urgence, generer-secret-coeur.sh --fermer) :
#     même mode Keycloak que ci-dessus. Le client est désactivé côté Keycloak : chaque appel d'administration
#     échoue visiblement. Le faux annuaire n'est PAS repris, car il répondrait « réussi » au retrait d'un rôle
#     (ADMIN) que Keycloak garde. La valeur réservée n'est jamais le secret d'un client.
#
# Le cœur ne contacte Keycloak qu'au premier appel d'administration (jeton demandé à ce moment, oublié sur un 401) :
# démarrer avant que keycloak/demarrer.sh ait créé le client ne l'arrête pas ; seul le premier appel échoue.
#
# Variable d'essai hors conteneur : FIDJU_SECRET_COEUR (chemin du fichier de secret).
set -euo pipefail

fichier="${FIDJU_SECRET_COEUR:-/run/secrets/fidju.account.keycloak-admin.client-secret}"
etat=absent
if [ -e "$fichier" ] && [ ! -r "$fichier" ]; then
  etat=inaccessible
elif [ -r "$fichier" ] && [ -s "$fichier" ]; then
  brut="$(
    cat "$fichier"
    printf x
  )"
  brut="${brut%x}"
  if [ "$brut" = FERME ]; then
    etat=ferme
  elif [ -n "${brut//[[:space:]]/}" ]; then
    etat=pose
  fi
  unset brut
fi

case "$etat" in
  pose)
    export FIDJU_KC_ADMIN_PROVIDER=keycloak
    export FIDJU_KC_ADMIN_SERVER_URL=http://keycloak:8080/auth
    echo "[fidju-coeur] administration des comptes : Keycloak (secret du client fidju-backend posé)."
    ;;
  ferme)
    export FIDJU_KC_ADMIN_PROVIDER=keycloak
    export FIDJU_KC_ADMIN_SERVER_URL=http://keycloak:8080/auth
    echo "[fidju-coeur] administration des comptes : Keycloak, client fidju-backend FERMÉ (chaque création ou modification de compte échoue tant qu'un nouveau secret n'est pas posé)."
    ;;
  inaccessible)
    # Jamais « absent » : le fichier existe mais ce compte ne le lit pas ; le cœur ne pourra pas non plus lire le
    # secret et refusera de démarrer en mode Keycloak, ce qui se voit.
    export FIDJU_KC_ADMIN_PROVIDER=keycloak
    export FIDJU_KC_ADMIN_SERVER_URL=http://keycloak:8080/auth
    echo "[fidju-coeur] ATTENTION : le fichier du secret du client fidju-backend existe mais n'est pas lisible (droits du fichier) : mode Keycloak, démarrage refusé faute de secret."
    ;;
  *)
    export FIDJU_KC_ADMIN_PROVIDER=fake
    unset FIDJU_KC_ADMIN_SERVER_URL
    echo "[fidju-coeur] administration des comptes : faux annuaire (secret du client fidju-backend absent : les comptes créés n'existent pas dans Keycloak)."
    ;;
esac

# --- Fournisseur de SMS (L1-ACC-01, L1-NOT-01, #353 ; ADR 0061 et 0062) -------------------------------------------
# Décidé à chaque démarrage, comme ci-dessus, d'après quatre fichiers montés comme secrets Docker et lus par le cœur
# (configtree, jamais une variable d'environnement), posés par coeur/saisir-sms.sh :
#   fidju.notification.sms.lafricamobile.account-id et .password   identifiants du compte (secrets)
#   fidju.notification.sms.allowed-numbers                         liste fermée des numéros de test (donnée personnelle)
#   fidju.notification.sms.daily-cap                               plafond quotidien d'envois réels (valeur du titulaire)
#
# Le faux fournisseur ne reste que si la saisie n'est pas faite ou pas finie (ADR 0062, décision 4 : pas de faux
# fournisseur en recette une fois la saisie faite) :
#   - identifiant ET mot de passe absents (jamais posés) : FIDJU_NOTIFICATION_SMS_PROVIDER=fake, avertissement. C'est
#     l'état d'avant, accord écrit du titulaire du 19 novembre 2026 : le faux fournisseur reste jusqu'à la saisie ;
#   - UN SEUL des deux posé (ou illisible) : faux fournisseur aussi (saisie pas finie), avec une ligne ATTENTION qui dit
#     lequel manque. Choisi plutôt qu'un démarrage en « lafricamobile » que le cœur refuserait (recette cassée) : jamais
#     un SMS réel avec une configuration incomplète, et jamais un silence : la ligne devient une annotation du déploiement ;
#   - les deux posés : TOUJOURS « lafricamobile », adresse de l'API et expéditeur fixés ci-dessous (valeurs non secrètes).
#     Liste ou plafond absents (fichier vide) : le cœur applique le refus par défaut (aucun SMS réel, refus journalisés).
#     Liste ou plafond mal formés ou illisibles (édition à la main, plafond fait de blancs) : le cœur refuserait de
#     démarrer ; les DEUX sont alors neutralisés par deux arguments de ligne de commande, de valeur vide, que Spring Boot
#     place avant les fichiers configtree (ordre de priorité documenté) : même refus par défaut, sans retour au faux
#     fournisseur. Le contenu du fichier n'est ni lu par le cœur ni écrit nulle part.
# La ligne d'état ne contient ni identifiant, ni mot de passe, ni numéro. Aucun appel à LAfricaMobile n'est fait ici.
# Variable d'essai hors conteneur : FIDJU_SECRETS_SMS (dossier des fichiers, défaut /run/secrets).
readonly sms_dossier="${FIDJU_SECRETS_SMS:-/run/secrets}"
readonly sms_adresse_api=https://lamsms.lafricamobile.com/api # adresse à utiliser selon l'issue #353 (17 décembre 2026, 22 h 13) : le compte d'ABI envoie déjà de vrais SMS par cette API
readonly sms_expediteur=Fidju # ADR 0062, décision 1 : casse exacte, valeur déclarée chez LAfricaMobile

# Contenu brut d'un fichier de secret sms ($1 : nom), sur la sortie standard ; rien s'il est absent ou illisible.
sms_contenu() {
  local brut
  brut="$(
    cat "$sms_dossier/$1" 2>/dev/null
    printf x
  )"
  printf '%s' "${brut%x}"
}
# Identifiants : absent (inexistant, vide ou blancs), pose, ou illisible.
sms_etat() {
  local f="$sms_dossier/$1"
  if [ -e "$f" ] && [ ! -r "$f" ]; then
    echo illisible
  elif [ -n "$(sms_contenu "$1" | tr -d '[:space:]')" ]; then
    echo pose
  else
    echo absent
  fi
}
# Liste et plafond : absent (fichier inexistant ou VIDE : le cœur lit une valeur vide), pose (forme acceptée par le
# cœur : entrées +221 et 9 chiffres séparées par des virgules, blancs et virgule finale tolérés ; entier d'au moins 1),
# ou mauvais (illisible, fait de blancs, ou autre forme : le cœur refuserait de démarrer).
sms_etat_forme() { # $1 nom du fichier, $2 expression régulière
  local f="$sms_dossier/$1"
  if [ -e "$f" ] && [ ! -r "$f" ]; then
    echo mauvais
  elif [ ! -s "$f" ]; then
    echo absent
  elif [[ "$(sms_contenu "$1")" =~ $2 ]]; then
    echo pose
  else
    echo mauvais
  fi
}
re_liste='^[[:space:]]*\+221[0-9]{9}[[:space:]]*(,[[:space:]]*\+221[0-9]{9}[[:space:]]*)*,?[[:space:]]*$'
re_plafond='^[[:space:]]*0*[1-9][0-9]{0,8}[[:space:]]*$'

sms_id="$(sms_etat fidju.notification.sms.lafricamobile.account-id)"
sms_mdp="$(sms_etat fidju.notification.sms.lafricamobile.password)"
sms_liste="$(sms_etat_forme fidju.notification.sms.allowed-numbers "$re_liste")"
sms_plafond="$(sms_etat_forme fidju.notification.sms.daily-cap "$re_plafond")"

# Faux fournisseur : valeurs héritées de l'environnement effacées, comme pour l'adresse de Keycloak ci-dessus.
sms_fake() {
  export FIDJU_NOTIFICATION_SMS_PROVIDER=fake
  unset FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER
}

arguments_coeur=()
if [ "$sms_id" = absent ] && [ "$sms_mdp" = absent ]; then
  sms_fake
  echo "[fidju-coeur] SMS : faux fournisseur (identifiants LAfricaMobile non posés : aucun SMS ne part)."
elif [ "$sms_id" != pose ] || [ "$sms_mdp" != pose ]; then
  sms_fake
  echo "[fidju-coeur] SMS : ATTENTION, identifiants LAfricaMobile incomplets (identifiant : $sms_id, mot de passe : $sms_mdp) : faux fournisseur, aucun SMS ne part."
else
  export FIDJU_NOTIFICATION_SMS_PROVIDER=lafricamobile
  export FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL="$sms_adresse_api"
  export FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER="$sms_expediteur"
  etat_sms="LAfricaMobile, expéditeur $sms_expediteur (identifiants posés)."
  if [ "$sms_liste" = mauvais ] || [ "$sms_plafond" = mauvais ]; then
    arguments_coeur=(--fidju.notification.sms.allowed-numbers= --fidju.notification.sms.daily-cap=)
    etat_sms="$etat_sms ATTENTION, liste fermée ou plafond quotidien mal formé ou illisible : les deux sont NEUTRALISÉS, AUCUN SMS RÉEL ne partira (refus par défaut, refus journalisés)."
  elif [ "$sms_liste" = pose ] && [ "$sms_plafond" = pose ]; then
    etat_sms="$etat_sms Liste fermée : posée. Plafond quotidien : posé. Les envois réels partent vers les numéros de la liste, dans la limite du plafond."
  else
    etat_sms="$etat_sms Liste fermée : $([ "$sms_liste" = pose ] && echo posée || echo ABSENTE). Plafond quotidien : $([ "$sms_plafond" = pose ] && echo posé || echo ABSENT). AUCUN SMS RÉEL ne partira tant que les deux ne sont pas posés (refus par défaut)."
  fi
  echo "[fidju-coeur] SMS : $etat_sms"
fi
exec "$@" "${arguments_coeur[@]}"
