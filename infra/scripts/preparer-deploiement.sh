#!/usr/bin/env bash
# Préparation du serveur de recette FIDJU au déploiement automatique (workflow « Recette »).
#
# À lancer par un administrateur, sur un serveur déjà préparé par preparer-serveur.sh (Docker
# installé), depuis son compte nominatif, avec fidju-deploiement.sh dans le même dossier :
#   sudo env FIDJU_DEPLOY_PUBKEY_FILE=fidju_deploiement_recette.pub bash preparer-deploiement.sh
#   sudo bash preparer-deploiement.sh --verifier     # contrôle seul, ne change rien
#
# Ce que fait le script (chaque étape vérifie l'état avant d'agir : le relancer ne change rien) :
#   1. compte `deploy` : sans mot de passe, sans sudo, membre du seul groupe docker ;
#   2. commande imposée de la clé : fidju-deploiement.sh copié dans
#      /usr/local/sbin/fidju-deploiement (root, 0755). Il n'accepte que « recevoir » (archive de
#      la pile), « deployer <compte> » (revue PR #75, C34) et « publier-apk <id> » (APK de
#      recette, L1-OPS-02a partie 2) : le relancer après chaque changement de ce script, car un
#      redéploiement de la recette ne le met pas à jour ;
#      clé publique de déploiement dans ~deploy/.ssh/authorized_keys, avec cette commande imposée
#      et l'option `restrict` (ni redirection de ports, ni transfert d'agent, ni terminal). Le
#      fichier ne contient que cette clé : relancer le script avec une nouvelle clé remplace
#      l'ancienne (rotation) ;
#   3. dossier de la pile /opt/fidju et dossier des secrets /opt/fidju/secrets (0700), propriété
#      de deploy ;
#   4. secrets applicatifs absents générés sur place (openssl rand, 256 bits), jamais affichés ;
#      un secret existant n'est jamais remplacé ;
#   5. contrôle final, puis affichage des empreintes à comparer (clé de déploiement, clé d'hôte).
#
# Paramètres (aucun secret : une clé PUBLIQUE seulement) :
#   FIDJU_DEPLOY_PUBKEY        clé publique ed25519 de déploiement, une ligne `ssh-ed25519 AAAA… commentaire`
#   FIDJU_DEPLOY_PUBKEY_FILE   ou fichier qui la contient
#                              Obligatoire au premier passage ; ensuite, sans l'un ni l'autre, la clé
#                              en place est gardée.
#
# Le groupe docker donne la main sur Docker, donc l'équivalent d'un accès root au serveur : la
# clé de déploiement est dédiée, sans autre usage, et ne vit que dans les secrets GitHub.
set -euo pipefail

readonly marker="# Géré par infra/scripts/preparer-deploiement.sh (FIDJU). Ne pas modifier à la main."
readonly deploy_user=deploy
readonly stack_dir=/opt/fidju
readonly secrets_dir=/opt/fidju/secrets
readonly secrets=(postgres_password keycloak_db_password keycloak_admin_password
  fidju_db_migration_password fidju_db_app_password)
readonly dispatcher=/usr/local/sbin/fidju-deploiement
readonly key_options="command=\"$dispatcher\",restrict"
dispatcher_source="$(dirname "${BASH_SOURCE[0]}")/fidju-deploiement.sh"
readonly dispatcher_source

log() { printf '[preparer-deploiement] %s\n' "$*"; }
die() {
  printf '[preparer-deploiement] ERREUR : %s\n' "$*" >&2
  exit 1
}

usage() {
  sed -n '2,/^set -euo pipefail$/p' "${BASH_SOURCE[0]}" | sed '$d; s/^# \{0,1\}//'
}

deploy_home() {
  getent passwd "$deploy_user" | cut -d: -f6
}

# Clé fournie par FIDJU_DEPLOY_PUBKEY ou FIDJU_DEPLOY_PUBKEY_FILE (vide si aucune), une ligne.
provided_key() {
  local key=""
  if [ -n "${FIDJU_DEPLOY_PUBKEY:-}" ]; then
    key="$FIDJU_DEPLOY_PUBKEY"
  elif [ -n "${FIDJU_DEPLOY_PUBKEY_FILE:-}" ]; then
    [ -r "$FIDJU_DEPLOY_PUBKEY_FILE" ] || die "FIDJU_DEPLOY_PUBKEY_FILE illisible : $FIDJU_DEPLOY_PUBKEY_FILE"
    key="$(cat "$FIDJU_DEPLOY_PUBKEY_FILE")"
  fi
  case "$key" in *PRIVATE\ KEY*) die "une clé PRIVÉE a été fournie. Seule la clé publique (.pub) va sur le serveur : régénérer la paire de clés." ;; esac
  key="$(printf '%s\n' "$key" | tr -d '\r' | grep -v -e '^[[:space:]]*$' -e '^#' || true)"
  if [ -n "$key" ]; then
    [ "$(printf '%s\n' "$key" | wc -l)" -eq 1 ] || die "une seule clé de déploiement attendue."
    [[ "$key" =~ ^ssh-ed25519\ [A-Za-z0-9+/=]+(\ .*)?$ ]] ||
      die "clé attendue : une ligne « ssh-ed25519 AAAA… commentaire » (ssh-keygen -t ed25519)."
    ssh-keygen -l -f - <<<"$key" >/dev/null 2>&1 || die "clé publique invalide."
  fi
  printf '%s' "$key"
}

# Écrit l'entrée standard dans $1 (propriétaire $2, droits $3) si le contenu diffère.
install_file() {
  local dest="$1" owner="$2" mode="$3" tmp
  tmp="$(mktemp)" || die "mktemp impossible."
  cat >"$tmp" || die "écriture impossible dans $tmp."
  if [ -f "$dest" ] && cmp -s "$tmp" "$dest"; then
    rm -f "$tmp"
    chown "$owner:$owner" "$dest"
    chmod "$mode" "$dest"
    return 1
  fi
  install -m "$mode" -o "$owner" -g "$owner" "$tmp" "$dest" || die "écriture impossible : $dest."
  rm -f "$tmp"
  return 0
}

check_prerequisites() {
  [ "$(id -u)" -eq 0 ] || die "à lancer en root : sudo env FIDJU_DEPLOY_PUBKEY_FILE=… bash $0"
  [ -r "$dispatcher_source" ] ||
    die "fidju-deploiement.sh introuvable à côté de ce script ($dispatcher_source) : le copier aussi."
  bash -n "$dispatcher_source" || die "fidju-deploiement.sh illisible par bash."
  getent group docker >/dev/null || die "groupe docker absent : lancer d'abord preparer-serveur.sh."
  command -v docker >/dev/null || die "Docker absent : lancer d'abord preparer-serveur.sh."
  command -v openssl >/dev/null || die "openssl absent (sudo apt-get install openssl)."
}

step_user() {
  log "1. Compte $deploy_user, sans sudo, membre du groupe docker"
  if ! id "$deploy_user" >/dev/null 2>&1; then
    useradd --create-home --shell /bin/bash --groups docker "$deploy_user"
    log "   compte créé"
  fi
  # Groupes secondaires exactement : docker (retire sudo, adm ou tout autre groupe ajouté).
  if [ "$(id -nG "$deploy_user" | tr ' ' '\n' | grep -vx "$deploy_user" | sort | tr '\n' ' ')" != "docker " ]; then
    usermod -G docker "$deploy_user"
    log "   groupes secondaires ramenés à docker"
  fi
  # « * » : aucun mot de passe valide, compte actif (« ! » peut bloquer la connexion par clé).
  if [ "$(getent shadow "$deploy_user" | cut -d: -f2)" != '*' ]; then
    usermod -p '*' "$deploy_user"
  fi
  rm -f "/etc/sudoers.d/90-fidju-$deploy_user"
}

step_key() {
  log "2. Commande imposée et clé de déploiement"
  local key="$1" home ssh_dir auth_keys
  if install_file "$dispatcher" root 0755 <"$dispatcher_source"; then
    log "   commande imposée installée : $dispatcher"
  fi
  home="$(deploy_home)"
  ssh_dir="$home/.ssh"
  auth_keys="$ssh_dir/authorized_keys"
  install -d -m 0700 -o "$deploy_user" -g "$deploy_user" "$ssh_dir"
  if [ -z "$key" ]; then
    [ -s "$auth_keys" ] ||
      die "aucune clé de déploiement en place : fournir FIDJU_DEPLOY_PUBKEY_FILE (fichier .pub)."
    # Clé en place gardée, réécrite avec les options attendues (mise à niveau d'un ancien fichier).
    key="$(grep -o 'ssh-ed25519 .*' "$auth_keys" | head -n 1)"
    [ -n "$key" ] || die "clé en place illisible : fournir FIDJU_DEPLOY_PUBKEY_FILE (fichier .pub)."
    log "   aucune clé fournie : clé en place gardée"
  fi
  if printf '%s\n%s\n' "$marker" "$key_options $key" | install_file "$auth_keys" "$deploy_user" 0600; then
    log "   clé installée (toute clé précédente est retirée)"
  else
    log "   clé déjà en place"
  fi
}

step_dirs() {
  log "3. Dossiers $stack_dir et $secrets_dir"
  install -d -m 0750 -o "$deploy_user" -g "$deploy_user" "$stack_dir"
  install -d -m 0700 -o "$deploy_user" -g "$deploy_user" "$secrets_dir"
}

step_secrets() {
  log "4. Secrets applicatifs (valeurs jamais affichées)"
  local name file tmp
  for name in "${secrets[@]}"; do
    file="$secrets_dir/$name"
    if [ -s "$file" ]; then
      log "   $name : déjà présent, gardé"
    else
      tmp="$(mktemp)"
      openssl rand -hex 32 | tr -d '\n' >"$tmp"
      install -m 0444 -o "$deploy_user" -g "$deploy_user" "$tmp" "$file"
      rm -f "$tmp"
      log "   $name : créé"
    fi
    # Lisible par les conteneurs (fichier monté sous /run/secrets) ; le dossier 0700 le cache aux
    # autres comptes du serveur.
    chown "$deploy_user:$deploy_user" "$file"
    chmod 0444 "$file"
  done
}

# Contrôle de l'état, sans rien changer. Code de sortie non nul si un point manque.
# shellcheck disable=SC2016
verify() {
  log "Contrôle"
  local failures=0 home
  home="$(deploy_home || true)"
  check() {
    if eval "$2" >/dev/null 2>&1; then
      printf '  [ok]     %s\n' "$1"
    else
      printf '  [ÉCHEC]  %s\n' "$1"
      failures=$((failures + 1))
    fi
  }
  check "compte $deploy_user présent" 'id "$deploy_user"'
  check "$deploy_user : groupes secondaires = docker seulement" '[ "$(id -nG "$deploy_user" | tr " " "\n" | grep -vx "$deploy_user" | sort | tr "\n" " ")" = "docker " ]'
  check "$deploy_user : pas de sudo" '! sudo -l -U "$deploy_user" | grep -q "may run"'
  check "$deploy_user : aucun mot de passe" '[ "$(getent shadow "$deploy_user" | cut -d: -f2)" = "*" ]'
  check "$deploy_user : une seule clé, commande imposée et option restrict" '[ "$(grep -cF "$key_options ssh-ed25519 " "$home/.ssh/authorized_keys")" -eq 1 ] && [ "$(grep -v "^#" "$home/.ssh/authorized_keys" | grep -vcF "$key_options ssh-ed25519 ")" -eq 0 ]'
  check "commande imposée $dispatcher : root, 0755" '[ "$(stat -c "%U %G %a" "$dispatcher")" = "root root 755" ] && bash -n "$dispatcher"'
  check "$deploy_user : droits de ~/.ssh (0700) et authorized_keys (0600)" '[ "$(stat -c %a "$home/.ssh")" = 700 ] && [ "$(stat -c %a "$home/.ssh/authorized_keys")" = 600 ]'
  check "$stack_dir : propriété de $deploy_user, 0750" '[ "$(stat -c "%U %a" "$stack_dir")" = "$deploy_user 750" ]'
  check "$secrets_dir : propriété de $deploy_user, 0700" '[ "$(stat -c "%U %a" "$secrets_dir")" = "$deploy_user 700" ]'
  local name
  for name in "${secrets[@]}"; do
    check "secret $name présent" '[ -s "$secrets_dir/$name" ]'
  done
  check "Docker actif" 'systemctl is-active docker.service'

  if [ -s "$home/.ssh/authorized_keys" ]; then
    log "Empreinte de la clé de déploiement installée (à comparer avec ssh-keygen -lf sur le Mac) :"
    grep -o 'ssh-ed25519 .*' "$home/.ssh/authorized_keys" | ssh-keygen -l -f - | sed 's/^/  /'
  fi
  if [ -r /etc/ssh/ssh_host_ed25519_key.pub ]; then
    log "Empreinte de la clé d'hôte du serveur (à comparer avec ssh-keyscan, fiche de déploiement) :"
    ssh-keygen -l -f /etc/ssh/ssh_host_ed25519_key.pub | sed 's/^/  /'
  fi
  if [ "$failures" -gt 0 ]; then
    printf '[preparer-deploiement] %d point(s) en échec.\n' "$failures" >&2
    return 1
  fi
  log "Tous les points sont conformes."
}

main() {
  case "${1:-}" in
    '') ;;
    --verifier)
      [ "$(id -u)" -eq 0 ] || die "à lancer en root : sudo bash $0 --verifier"
      verify
      return
      ;;
    -h | --help)
      usage
      return 0
      ;;
    *) die "option inconnue : $1 (--verifier ou --help)" ;;
  esac
  check_prerequisites
  # Clé contrôlée avant tout changement : une clé privée ou invalide n'ouvre rien.
  local key
  key="$(provided_key)"
  step_user
  step_key "$key"
  step_dirs
  step_secrets
  verify
}

# Chargé par `source` (essais des fonctions), le script ne lance rien.
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
