#!/bin/bash
# Démarrage du cœur en recette (service `coeur` de infra/recette/compose.yaml) : choisit l'administration des
# comptes Keycloak d'après la PRÉSENCE du secret du client `fidju-backend`, puis lance le cœur.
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
exec "$@"
