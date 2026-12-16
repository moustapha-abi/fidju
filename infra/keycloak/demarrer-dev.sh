#!/bin/bash
# Démarrage de Keycloak en DÉVELOPPEMENT (service `keycloak` de infra/docker-compose.yml, et essai
# infra/scripts/essayer-connexion-passager.sh, qui le rejoue tel quel).
#
# Pourquoi un script : à l'import d'un royaume, Keycloak ajoute d'office `offline_access`, `uma_authorization`,
# `view-profile` et `manage-account` au rôle par défaut du royaume, quoi que dise le fichier (limite vérifiée sur
# Keycloak 26.7.5, voir infra/recette/README.md). Or le rôle par défaut doit être vide : pas d'`offline_access`
# pour un chauffeur ou le back-office (C20, ADR 0010), pas de rôle de la console de compte (C21), et
# l'extension « ticket passager » refuse tout passager dont le rôle par défaut contient autre chose
# (ADR 0086, « rôles techniques »). Ce script retire donc ces rôles du rôle par défaut une fois Keycloak prêt,
# retire la portée facultative `offline_access` de tous les clients sauf `fidju-passenger-app`, puis pose un
# fichier repère : le contrôle de santé du service ne répond « sain » qu'ensuite.
#
# 1. Efface le repère d'un démarrage précédent.
# 2. En arrière-plan : attend Keycloak, se connecte avec le compte d'amorçage (valeurs de développement
#    publiques de .env.example, jamais celles d'un autre environnement), vide le rôle par défaut du royaume, retire
#    offline_access des autres clients, signale un royaume importé avant l'arrivée du flux du passager, pose le repère. Un échec est écrit au journal
#    (ligne « [fidju-keycloak] ATTENTION ») et le repère n'est pas posé : le service n'est jamais « sain ».
# 3. Lance Keycloak (`exec` : il garde le rôle de processus principal, il reçoit les signaux d'arrêt).
#
# Variables : FIDJU_KC_HOME (/opt/keycloak), FIDJU_KC_URL (http://localhost:8080), FIDJU_KC_REALM (fidju),
# FIDJU_KC_REPERE (/tmp/fidju-reglages-ok), KC_BOOTSTRAP_ADMIN_USERNAME et KC_BOOTSTRAP_ADMIN_PASSWORD.
set -uo pipefail

home="${FIDJU_KC_HOME:-/opt/keycloak}"
url="${FIDJU_KC_URL:-http://localhost:8080}"
royaume="${FIDJU_KC_REALM:-fidju}"
repere="${FIDJU_KC_REPERE:-/tmp/fidju-reglages-ok}"
parent="$$"

journal() { printf '[fidju-keycloak] %s\n' "$*"; }

reglages() {
  local config prets=0 vide flux
  config="$(mktemp)"
  for _ in $(seq 1 180); do
    kill -0 "$parent" 2>/dev/null || exit 0
    # Mot de passe par l'environnement de ce seul appel (KC_CLI_PASSWORD), pas en argument de commande.
    if KC_CLI_PASSWORD="${KC_BOOTSTRAP_ADMIN_PASSWORD:-}" "$home/bin/kcadm.sh" config credentials --config "$config" \
      --server "$url" --realm master --user "${KC_BOOTSTRAP_ADMIN_USERNAME:-admin}" >/dev/null 2>&1; then
      prets=1
      break
    fi
    sleep 2
  done
  if [ "$prets" != 1 ]; then
    journal "ATTENTION : connexion de réglage impossible, rôle par défaut non vidé."
    rm -f "$config"; exit 1
  fi
  # Le royaume est importé avant l'écoute du serveur ; on attend quand même sa présence.
  for _ in $(seq 1 30); do
    "$home/bin/kcadm.sh" get "realms/$royaume" --config "$config" --fields realm >/dev/null 2>&1 && break
    sleep 2
  done
  vide="$("$home/bin/kcadm.sh" get "roles/default-roles-$royaume/composites" -r "$royaume" --config "$config" 2>/dev/null)"
  if [ -z "$vide" ]; then
    journal "ATTENTION : rôle par défaut default-roles-$royaume illisible, rôle par défaut non vidé."
    rm -f "$config"; exit 1
  fi
  if [ "$(printf '%s' "$vide" | tr -d '[:space:]')" != "[]" ]; then
    if ! "$home/bin/kcadm.sh" delete "roles/default-roles-$royaume/composites" -r "$royaume" --config "$config" -b "$vide" >/dev/null 2>&1; then
      journal "ATTENTION : rôle par défaut default-roles-$royaume non vidé."
      rm -f "$config"; exit 1
    fi
    journal "rôle par défaut default-roles-$royaume vidé (offline_access, uma_authorization, rôles de la console de compte)."
  fi
  # offline_access : portée facultative du SEUL client fidju-passenger-app (ADR 0086). Keycloak l'offre d'office aux
  # clients qu'il crée (account, account-console, admin-cli, broker, realm-management, security-admin-console) et
  # à tout client créé ensuite : retrait ici, sinon un compte qui porte le rôle (un passager) obtiendrait une session
  # hors ligne par admin-cli et son mot de passe.
  local kc="$home/bin/kcadm.sh" id_offline clients portees ligne ret=0
  id_offline="$("$kc" get client-scopes -r "$royaume" --config "$config" --fields id,name --format csv --noquotes 2>/dev/null |
    sed -n 's/^\([^,]*\),offline_access$/\1/p')"
  if [ -z "$id_offline" ]; then
    journal "ATTENTION : portée offline_access introuvable, portée facultative non retirée des autres clients."
    rm -f "$config"; exit 1
  fi
  clients="$("$kc" get clients -r "$royaume" --config "$config" --fields id,clientId --format csv --noquotes 2>/dev/null)"
  if ! grep -q ',fidju-passenger-app$' <<<"$clients"; then
    journal "ATTENTION : liste des clients illisible, portée facultative non retirée des autres clients."
    rm -f "$config"; exit 1
  fi
  while IFS= read -r ligne; do
    # realm-management : client interne, réservé aux jetons (bearer-only) ; Keycloak refuse d'en modifier les portées (403).
    case "$ligne" in ''|*,fidju-passenger-app|*,realm-management) continue ;; esac
    # Une lecture en échec compte comme un échec : sans elle, rien ne prouve que la portée est retirée.
    portees=$("$kc" get "clients/${ligne%%,*}/optional-client-scopes" -r "$royaume" --config "$config" --fields id 2>/dev/null) || { ret=1; continue; }
    if grep -q "$id_offline" <<<"$portees"; then
      "$kc" delete "clients/${ligne%%,*}/optional-client-scopes/$id_offline" -r "$royaume" --config "$config" >/dev/null 2>&1 || ret=1
    fi
  done <<<"$clients"
  portees=$("$kc" get default-optional-client-scopes -r "$royaume" --config "$config" --fields id 2>/dev/null) || ret=1
  if grep -q "$id_offline" <<<"$portees"; then
    "$kc" delete "default-optional-client-scopes/$id_offline" -r "$royaume" --config "$config" >/dev/null 2>&1 || ret=1
  fi
  if [ "$ret" != 0 ]; then
    journal "ATTENTION : portée offline_access non retirée de tous les clients autres que fidju-passenger-app."
    rm -f "$config"; exit 1
  fi
  flux="$("$home/bin/kcadm.sh" get authentication/flows -r "$royaume" --config "$config" --fields alias 2>/dev/null)"
  if ! grep -q 'fidju-ticket-passager' <<<"$flux"; then
    journal "ATTENTION : le royaume $royaume n'a pas le flux fidju-ticket-passager (importé avec une version plus ancienne de realm-fidju.json) : le réimporter, voir infra/README.md, « Réinitialiser »."
    rm -f "$config"; exit 1
  fi
  rm -f "$config"
  : > "$repere"
  journal "réglages terminés"
}

rm -f "$repere"
reglages &
exec "$home/bin/kc.sh" "$@"
