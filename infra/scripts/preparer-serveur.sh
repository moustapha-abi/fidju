#!/usr/bin/env bash
# Préparation et durcissement d'un serveur Ubuntu 24.04 LTS fraîchement livré : serveur de
# recette FIDJU (VPS OVHcloud), puis serveur de production, toujours lancé par un humain.
#
# Usage, sur le serveur, depuis le compte livré par OVHcloud (`ubuntu`) :
#   sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh
#   sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh --verifier   # contrôle seul
#
# Ce que fait le script (chaque étape vérifie l'état avant d'agir : le relancer ne change rien
# à un serveur déjà préparé) :
#   1. paquets de base et mises à jour en attente ;
#   2. fuseau UTC et synchronisation de l'heure ;
#   3. compte d'administration nominatif, membre de `sudo`, connexion par clé SSH seulement ;
#   4. SSH : connexion root refusée, mot de passe refusé (après contrôle qu'une clé est en place) ;
#   5. pare-feu ufw : entrées refusées sauf 22, 80 et 443 en TCP ;
#   6. fail2ban sur SSH ;
#   7. mises à jour de sécurité automatiques (unattended-upgrades) ;
#   8. agent invité QEMU (utile à la sauvegarde automatisée d'un VPS OVHcloud, sans effet
#      sur une instance Public Cloud) ;
#   9. Docker Engine et plugin compose, depuis le dépôt officiel de Docker ;
#  10. fichier d'échange (swap) s'il n'y en a aucun ;
#  11. contrôle final (le même que --verifier), puis rappel du redémarrage si une mise à jour
#      le demande (/var/run/reboot-required).
#
# Paramètres (variables d'environnement, aucun secret) :
#   FIDJU_ADMIN_USER              obligatoire, y compris avec --verifier : compte nominatif à
#                                 créer, ou à contrôler (minuscules, ex. `prenom`)
#   FIDJU_ADMIN_SSH_PUBKEY        clés SSH publiques du compte, une par ligne (facultatif)
#   FIDJU_ADMIN_SSH_PUBKEY_FILE   fichier de clés SSH publiques (facultatif)
#                                 Sans l'un ni l'autre : clés du compte qui lance `sudo`
#                                 (celle ajoutée à la commande du VPS).
#   FIDJU_ADMIN_SUDO_NOPASSWD     1 (défaut) : sudo sans mot de passe, le compte n'en ayant pas ;
#                                 0 : sudo demande le mot de passe du compte (à définir avant).
#   FIDJU_HOSTNAME                nom de la machine, ex. `fidju-recette` (facultatif)
#   FIDJU_SWAP_SIZE               taille du fichier d'échange créé s'il n'y en a pas (défaut 2G ; 0 : aucun)
#   FIDJU_APT_UPGRADE             1 (défaut) : applique les mises à jour en attente ; 0 : non
#   FIDJU_AUTO_REBOOT             false (défaut) ou true : redémarrage automatique après une mise à
#                                 jour qui l'exige, à FIDJU_AUTO_REBOOT_TIME (défaut 04:00, UTC)
#   FIDJU_DOCKER_VERSION          version apt exacte de docker-ce et docker-ce-cli, retenue ensuite
#                                 (apt-mark hold), ex. `5:28.5.1-1~ubuntu.24.04~noble` ;
#                                 liste : `apt-cache madison docker-ce`. Vide : dernière version stable.
#
# Les mises à jour automatiques ne portent que sur les correctifs de sécurité d'Ubuntu : Docker
# n'est pas mis à jour automatiquement, sa mise à jour est un geste volontaire.
set -euo pipefail

readonly marker="# Géré par infra/scripts/preparer-serveur.sh (FIDJU). Ne pas modifier à la main."
readonly docker_gpg_fingerprint="9DC858229FC7DD38854AE2D88D81803C0EBFCD88"
readonly sshd_dropin=/etc/ssh/sshd_config.d/00-fidju.conf
readonly docker_daemon_json=/etc/docker/daemon.json
readonly swap_file=/swapfile

admin_user="${FIDJU_ADMIN_USER:-}"
sudo_nopasswd="${FIDJU_ADMIN_SUDO_NOPASSWD:-1}"
new_hostname="${FIDJU_HOSTNAME:-}"
swap_size="${FIDJU_SWAP_SIZE:-2G}"
apt_upgrade="${FIDJU_APT_UPGRADE:-1}"
auto_reboot="${FIDJU_AUTO_REBOOT:-false}"
auto_reboot_time="${FIDJU_AUTO_REBOOT_TIME:-04:00}"
docker_version="${FIDJU_DOCKER_VERSION:-}"

export DEBIAN_FRONTEND=noninteractive
# needrestart (Ubuntu 24.04) redémarre les services touchés sans poser de question.
export NEEDRESTART_MODE=a
apt_opts=(-y -q -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold)

log() { printf '[preparer-serveur] %s\n' "$*"; }
warn() { printf '[preparer-serveur] ATTENTION : %s\n' "$*" >&2; }
die() {
  printf '[preparer-serveur] ERREUR : %s\n' "$*" >&2
  exit 1
}

usage() {
  sed -n '2,/^set -euo pipefail$/p' "${BASH_SOURCE[0]}" | sed '$d; s/^# \{0,1\}//'
}

# Écrit l'entrée standard dans $1 (droits $2) si le contenu diffère. Code 0 si le fichier a
# changé, 1 s'il était déjà à jour. Appelée dans des conditions (où `set -e` ne joue pas) :
# chaque erreur arrête donc le script explicitement.
install_file() {
  local dest="$1" mode="$2" tmp
  tmp="$(mktemp)" || die "mktemp impossible."
  cat >"$tmp" || die "écriture impossible dans $tmp."
  if [ -f "$dest" ] && cmp -s "$tmp" "$dest"; then
    rm -f "$tmp"
    return 1
  fi
  install -D -m "$mode" -o root -g root "$tmp" "$dest" || die "écriture impossible : $dest."
  rm -f "$tmp"
  return 0
}

is_installed() {
  dpkg-query -W -f='${Status}' "$1" 2>/dev/null | grep -q 'install ok installed'
}

# Nombre de clés publiques valides dans un fichier authorized_keys (lignes invalides ignorées).
count_valid_keys() {
  if [ -s "$1" ]; then
    ssh-keygen -l -f "$1" 2>/dev/null | wc -l
  else
    echo 0
  fi
}

# FIDJU_ADMIN_USER, obligatoire pour préparer comme pour vérifier : sans nom, le contrôle ne
# pourrait pas voir qu'un compte a disparu ou perdu sudo ou sa clé.
check_admin_user_param() {
  [ -n "$admin_user" ] ||
    die "FIDJU_ADMIN_USER est obligatoire (compte nominatif, ex. sudo env FIDJU_ADMIN_USER=prenom bash $0 ${1:-})."
  [[ "$admin_user" =~ ^[a-z][a-z0-9-]{1,30}$ ]] ||
    die "FIDJU_ADMIN_USER invalide : minuscules, chiffres et tirets, 2 à 31 caractères."
  case "$admin_user" in root | ubuntu | admin | docker) die "FIDJU_ADMIN_USER doit être nominatif (pas $admin_user)." ;; esac
}

check_prerequisites() {
  [ "$(id -u)" -eq 0 ] || die "à lancer en root : sudo env FIDJU_ADMIN_USER=prenom bash $0"
  [ -r /etc/os-release ] || die "/etc/os-release introuvable."
  # shellcheck disable=SC1091
  . /etc/os-release
  if [ "${ID:-}" != ubuntu ] || [ "${VERSION_ID:-}" != 24.04 ]; then
    die "système attendu : Ubuntu 24.04 LTS (trouvé : ${PRETTY_NAME:-inconnu})."
  fi
  [ "$(dpkg --print-architecture)" = amd64 ] || die "architecture attendue : amd64."

  check_admin_user_param
  case "$sudo_nopasswd" in 0 | 1) ;; *) die "FIDJU_ADMIN_SUDO_NOPASSWD vaut 0 ou 1." ;; esac
  case "$apt_upgrade" in 0 | 1) ;; *) die "FIDJU_APT_UPGRADE vaut 0 ou 1." ;; esac
  case "$auto_reboot" in true | false) ;; *) die "FIDJU_AUTO_REBOOT vaut true ou false." ;; esac
  [[ "$auto_reboot_time" =~ ^([01][0-9]|2[0-3]):[0-5][0-9]$ ]] || die "FIDJU_AUTO_REBOOT_TIME au format HH:MM."
  [[ "$swap_size" =~ ^(0|[1-9][0-9]*[MG])$ ]] || die "FIDJU_SWAP_SIZE : 0, ou un nombre suivi de M ou G (ex. 2G)."
  if [ -n "$new_hostname" ]; then
    [[ "$new_hostname" =~ ^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$ ]] || die "FIDJU_HOSTNAME invalide."
  fi
  if [ -n "${FIDJU_ADMIN_SSH_PUBKEY_FILE:-}" ] && [ ! -r "$FIDJU_ADMIN_SSH_PUBKEY_FILE" ]; then
    die "FIDJU_ADMIN_SSH_PUBKEY_FILE illisible : $FIDJU_ADMIN_SSH_PUBKEY_FILE"
  fi
}

step_packages() {
  log "1. Paquets de base"
  apt-get update -q
  if [ "$apt_upgrade" = 1 ]; then
    apt-get "${apt_opts[@]}" upgrade
  fi
  apt-get "${apt_opts[@]}" install \
    ca-certificates curl gnupg openssh-server sudo ufw fail2ban python3-systemd \
    unattended-upgrades qemu-guest-agent
}

step_time() {
  log "2. Fuseau UTC et synchronisation de l'heure"
  if [ "$(timedatectl show -p Timezone --value)" != "Etc/UTC" ]; then
    timedatectl set-timezone Etc/UTC
  fi
  timedatectl set-ntp true || warn "synchronisation NTP non activée par timedatectl (autre service de temps ?)."
  if [ -n "$new_hostname" ] && [ "$(hostnamectl --static)" != "$new_hostname" ]; then
    hostnamectl set-hostname "$new_hostname"
    log "   nom de la machine : $new_hostname"
  fi
  if [ -n "$new_hostname" ] && [ -d /etc/cloud/cloud.cfg.d ]; then
    # Sans cela, cloud-init peut remettre le nom d'origine au redémarrage.
    printf '%s\npreserve_hostname: true\n' "$marker" |
      install_file /etc/cloud/cloud.cfg.d/99-fidju-hostname.cfg 0644 || true
  fi
}

# Clés à installer pour le compte nominatif, sur la sortie standard (messages sur l'erreur).
collect_keys() {
  if [ -n "${FIDJU_ADMIN_SSH_PUBKEY:-}" ]; then
    printf '%s\n' "$FIDJU_ADMIN_SSH_PUBKEY"
  fi
  if [ -n "${FIDJU_ADMIN_SSH_PUBKEY_FILE:-}" ]; then
    cat "$FIDJU_ADMIN_SSH_PUBKEY_FILE"
  fi
  if [ -z "${FIDJU_ADMIN_SSH_PUBKEY:-}" ] && [ -z "${FIDJU_ADMIN_SSH_PUBKEY_FILE:-}" ] &&
    [ -n "${SUDO_USER:-}" ] && [ "$SUDO_USER" != root ] && [ "$SUDO_USER" != "$admin_user" ]; then
    local home
    home="$(getent passwd "$SUDO_USER" | cut -d: -f6)"
    if [ -r "$home/.ssh/authorized_keys" ]; then
      log "   clés reprises du compte $SUDO_USER (clé ajoutée à la commande du serveur)" >&2
      cat "$home/.ssh/authorized_keys"
    fi
  fi
}

step_admin_user() {
  log "3. Compte d'administration nominatif : $admin_user"
  if ! id "$admin_user" >/dev/null 2>&1; then
    useradd --create-home --shell /bin/bash --groups sudo "$admin_user"
    log "   compte créé"
  elif ! id -nG "$admin_user" | tr ' ' '\n' | grep -qx sudo; then
    usermod -aG sudo "$admin_user"
  fi
  # Un compte créé par useradd a le mot de passe « ! » (verrouillé), ce qui peut bloquer la
  # connexion par clé selon la configuration PAM. « * » : aucun mot de passe valide, compte actif.
  if [ "$(getent shadow "$admin_user" | cut -d: -f2)" = '!' ]; then
    usermod -p '*' "$admin_user"
  fi

  local home ssh_dir auth_keys keys line added=0
  keys="$(collect_keys)"
  home="$(getent passwd "$admin_user" | cut -d: -f6)"
  ssh_dir="$home/.ssh"
  auth_keys="$ssh_dir/authorized_keys"
  install -d -m 0700 -o "$admin_user" -g "$admin_user" "$ssh_dir"
  [ -f "$auth_keys" ] || install -m 0600 -o "$admin_user" -g "$admin_user" /dev/null "$auth_keys"

  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    case "$line" in '' | '#'*) continue ;; esac
    case "$line" in *PRIVATE\ KEY*) die "une clé PRIVÉE a été fournie. Elle ne doit jamais quitter le poste de son titulaire : la régénérer." ;; esac
    if ! ssh-keygen -l -f - <<<"$line" >/dev/null 2>&1; then
      die "clé publique invalide : ${line:0:40}…"
    fi
    if ! grep -qxF -- "$line" "$auth_keys"; then
      printf '%s\n' "$line" >>"$auth_keys"
      added=$((added + 1))
    fi
  done <<<"$keys"
  chown "$admin_user:$admin_user" "$auth_keys"
  chmod 0600 "$auth_keys"
  [ "$added" -eq 0 ] || log "   $added clé(s) ajoutée(s)"

  local sudoers="/etc/sudoers.d/90-fidju-$admin_user" tmp
  if [ "$sudo_nopasswd" = 1 ]; then
    tmp="$(mktemp)"
    printf '%s\n%s ALL=(ALL) NOPASSWD:ALL\n' "$marker" "$admin_user" >"$tmp"
    visudo -cqf "$tmp" || die "règle sudo invalide."
    install_file "$sudoers" 0440 <"$tmp" || true
    rm -f "$tmp"
  else
    case "$(getent shadow "$admin_user" | cut -d: -f2)" in
      '*' | '!'* | '') die "FIDJU_ADMIN_SUDO_NOPASSWD=0 mais $admin_user n'a pas de mot de passe : sudo passwd $admin_user d'abord." ;;
      *) rm -f "$sudoers" ;;
    esac
  fi
}

# Sous Ubuntu 24.04, SSH est activé par socket (ssh.socket) : le dossier de séparation des
# privilèges /run/sshd n'existe pas tant que sshd n'a pas tourné, et `sshd -t` ou `sshd -T`
# échouent sans lui. Dossier d'exécution, recréé à chaque démarrage : sans effet durable.
ensure_sshd_rundir() {
  install -d -m 0755 -o root -g root /run/sshd
}

# Fait prendre la nouvelle configuration à sshd, avec ou sans activation par socket. Le port et
# les adresses d'écoute ne changent pas : ssh.socket n'a pas à être régénéré.
reload_ssh() {
  if systemctl is-active --quiet ssh.service; then
    # sshd tourne (démarré par ssh.socket ou en service classique) : il relit sa configuration ;
    # les sessions ouvertes sont conservées.
    systemctl reload ssh.service || systemctl restart ssh.service
  elif systemctl is-active --quiet ssh.socket; then
    # Seul le socket écoute : sshd démarrera à la prochaine connexion et lira la nouvelle
    # configuration. Rien à recharger.
    log "   ssh.socket actif, sshd démarrera avec la nouvelle configuration à la prochaine connexion"
  else
    systemctl start ssh.socket 2>/dev/null || systemctl start ssh.service
  fi
}

step_ssh() {
  log "4. SSH : clé seulement, pas de connexion root"
  local home keys
  home="$(getent passwd "$admin_user" | cut -d: -f6)"
  keys="$(count_valid_keys "$home/.ssh/authorized_keys")"
  # Garde-fou : sans clé valide pour le compte nominatif, couper le mot de passe fermerait la porte.
  [ "$keys" -ge 1 ] ||
    die "aucune clé SSH valide pour $admin_user : SSH n'est pas modifié. Fournir FIDJU_ADMIN_SSH_PUBKEY ou FIDJU_ADMIN_SSH_PUBKEY_FILE."

  grep -Eq '^[[:space:]]*Include[[:space:]]+/etc/ssh/sshd_config\.d/\*\.conf' /etc/ssh/sshd_config ||
    die "/etc/ssh/sshd_config n'inclut pas sshd_config.d : configuration inattendue, rien n'est changé."

  local backup=""
  [ -f "$sshd_dropin" ] && backup="$(mktemp)" && cp -p "$sshd_dropin" "$backup"
  # Premier fichier lu de sshd_config.d : pour sshd, la première valeur lue l'emporte, y compris
  # sur 50-cloud-init.conf, qui peut autoriser le mot de passe.
  if install_file "$sshd_dropin" 0644 <<EOF; then
$marker
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitEmptyPasswords no
PubkeyAuthentication yes
AuthenticationMethods publickey
MaxAuthTries 3
LoginGraceTime 30
X11Forwarding no
ClientAliveInterval 300
ClientAliveCountMax 2
EOF
    ensure_sshd_rundir
    if ! sshd -t; then
      if [ -n "$backup" ]; then cp -p "$backup" "$sshd_dropin"; else rm -f "$sshd_dropin"; fi
      die "configuration SSH refusée par sshd -t : retour à l'état précédent."
    fi
    reload_ssh
    log "   configuration SSH appliquée. Avant de fermer cette session, vérifier dans un autre terminal : ssh $admin_user@<adresse>"
  fi
  [ -z "$backup" ] || rm -f "$backup"
  passwd -l root >/dev/null
}

step_firewall() {
  log "5. Pare-feu ufw : 22, 80 et 443 en TCP"
  ufw default deny incoming >/dev/null
  ufw default allow outgoing >/dev/null
  ufw allow 22/tcp comment 'SSH' >/dev/null
  ufw allow 80/tcp comment 'HTTP (redirection et certificats)' >/dev/null
  ufw allow 443/tcp comment 'HTTPS' >/dev/null
  ufw --force enable >/dev/null
  local extra
  extra="$(ufw show added | grep '^ufw ' | sed "s/ comment '.*'$//" |
    grep -vxE 'ufw allow (22|80|443)/tcp' || true)"
  [ -z "$extra" ] || warn "règles ufw en plus de 22, 80 et 443, à examiner : $(printf '%s' "$extra" | tr '\n' ';')"
}

step_fail2ban() {
  log "6. fail2ban sur SSH"
  if install_file /etc/fail2ban/jail.d/fidju.local 0644 <<EOF; then
$marker
[DEFAULT]
bantime = 1h
findtime = 10m
maxretry = 5

[sshd]
enabled = true
backend = systemd
EOF
    systemctl restart fail2ban.service
  fi
  systemctl enable --now fail2ban.service >/dev/null
}

step_unattended_upgrades() {
  log "7. Mises à jour de sécurité automatiques"
  install_file /etc/apt/apt.conf.d/20auto-upgrades 0644 <<EOF || true
$marker
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
APT::Periodic::AutocleanInterval "7";
EOF
  # Les origines autorisées restent celles d'Ubuntu (50unattended-upgrades : sécurité seulement).
  install_file /etc/apt/apt.conf.d/52fidju-unattended-upgrades 0644 <<EOF || true
$marker
Unattended-Upgrade::Remove-Unused-Kernel-Packages "true";
Unattended-Upgrade::Remove-Unused-Dependencies "true";
Unattended-Upgrade::Automatic-Reboot "$auto_reboot";
Unattended-Upgrade::Automatic-Reboot-Time "$auto_reboot_time";
EOF
  systemctl enable --now unattended-upgrades.service apt-daily.timer apt-daily-upgrade.timer >/dev/null
}

step_guest_agent() {
  log "8. Agent invité QEMU"
  # Unité statique, démarrée par udev quand le canal virtio est présent. La sauvegarde automatisée
  # d'un VPS OVHcloud en dépend ; celle d'une instance Public Cloud ne s'en sert pas. Inoffensif.
  systemctl start qemu-guest-agent.service 2>/dev/null ||
    log "   qemu-guest-agent inactif (canal virtio absent) : normal sur une instance Public Cloud ; à corriger seulement sur un VPS."
}

step_docker() {
  log "9. Docker Engine et plugin compose (dépôt officiel Docker)"
  local pkg conflicts=()
  for pkg in docker.io docker-doc docker-compose docker-compose-v2 podman-docker containerd runc; do
    if is_installed "$pkg"; then conflicts+=("$pkg"); fi
  done
  if [ "${#conflicts[@]}" -gt 0 ]; then
    log "   retrait des paquets en conflit : ${conflicts[*]}"
    apt-get "${apt_opts[@]}" remove "${conflicts[@]}"
  fi

  local key_tmp fpr repo_changed=0
  key_tmp="$(mktemp)"
  curl -fsSL --proto '=https' --tlsv1.2 https://download.docker.com/linux/ubuntu/gpg -o "$key_tmp"
  fpr="$(gpg --show-keys --with-colons "$key_tmp" 2>/dev/null | awk -F: '/^fpr:/ { print $10; exit }')"
  if [ "$fpr" != "$docker_gpg_fingerprint" ]; then
    rm -f "$key_tmp"
    die "empreinte de la clé du dépôt Docker inattendue : ${fpr:-aucune}."
  fi
  if install_file /etc/apt/keyrings/docker.asc 0644 <"$key_tmp"; then repo_changed=1; fi
  rm -f "$key_tmp"

  if install_file /etc/apt/sources.list.d/docker.sources 0644 <<EOF; then repo_changed=1; fi
$marker
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: noble
Components: stable
Architectures: amd64
Signed-By: /etc/apt/keyrings/docker.asc
EOF
  [ "$repo_changed" -eq 0 ] || apt-get update -q

  local packages=(containerd.io docker-buildx-plugin docker-compose-plugin)
  if [ -n "$docker_version" ]; then
    apt-mark unhold docker-ce docker-ce-cli >/dev/null 2>&1 || true
    apt-get "${apt_opts[@]}" install --allow-downgrades \
      "docker-ce=$docker_version" "docker-ce-cli=$docker_version" "${packages[@]}"
    apt-mark hold docker-ce docker-ce-cli >/dev/null
  else
    apt-get "${apt_opts[@]}" install docker-ce docker-ce-cli "${packages[@]}"
  fi

  # Docker publie les ports en contournant ufw. Par défaut, un port publié n'écoute donc que sur
  # 127.0.0.1 : seul le service frontal (80, 443) doit publier explicitement sur 0.0.0.0.
  #   - "ip" ne vaut que pour le réseau bridge par défaut (docker0) ;
  #   - "default-network-opts" (Docker Engine 24.0 et plus) s'applique aux réseaux bridge créés
  #     ensuite, dont ceux de docker compose. Les réseaux déjà créés gardent leur réglage.
  local daemon_tmp
  daemon_tmp="$(mktemp)"
  cat >"$daemon_tmp" <<'EOF'
{
  "ip": "127.0.0.1",
  "default-network-opts": {
    "bridge": {
      "com.docker.network.bridge.host_binding_ipv4": "127.0.0.1"
    }
  },
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "10m",
    "max-file": "5"
  }
}
EOF
  if ! dockerd --validate --config-file "$daemon_tmp" >/dev/null; then
    rm -f "$daemon_tmp"
    die "configuration du démon Docker refusée par dockerd --validate : $docker_daemon_json n'est pas modifié."
  fi
  if install_file "$docker_daemon_json" 0644 <"$daemon_tmp"; then
    systemctl restart docker.service
  fi
  rm -f "$daemon_tmp"
  systemctl enable --now containerd.service docker.service >/dev/null

  local exposed
  exposed="$(exposed_bridge_networks)"
  if [ -n "$exposed" ]; then
    warn "réseaux bridge créés avant ce réglage, qui publient encore sur toutes les adresses : $(printf '%s' "$exposed" | tr '\n' ' ')"
    warn "les recréer : « docker compose down » puis « docker compose up -d » dans le projet concerné, ou « docker network rm »."
  fi
}

# Réseaux bridge (hors bridge par défaut) dont les ports publiés sans adresse écouteraient sur
# toutes les interfaces : nom de chacun sur une ligne.
exposed_bridge_networks() {
  local id name binding
  docker network ls --filter driver=bridge --format '{{.ID}} {{.Name}}' | while read -r id name; do
    [ "$name" != bridge ] || continue
    binding="$(docker network inspect -f '{{index .Options "com.docker.network.bridge.host_binding_ipv4"}}' "$id" 2>/dev/null || true)"
    [ "$binding" = 127.0.0.1 ] || printf '%s\n' "$name"
  done
}

# Contrôle réel du réglage effectif : crée un réseau bridge temporaire, sans conteneur ni image,
# lit l'adresse de publication par défaut que le démon lui a donnée, puis le supprime.
new_network_binding() {
  local net="fidju-verif-$$" binding=""
  docker network create --driver bridge "$net" >/dev/null 2>&1 || return 1
  binding="$(docker network inspect -f '{{index .Options "com.docker.network.bridge.host_binding_ipv4"}}' "$net" 2>/dev/null || true)"
  docker network rm "$net" >/dev/null 2>&1 || true
  printf '%s\n' "$binding"
}

step_swap() {
  log "10. Fichier d'échange"
  if [ -n "$(swapon --show --noheadings)" ]; then
    log "   déjà présent : $(swapon --show --noheadings | awk '{ print $1 " " $3 }' | tr '\n' ' ')"
  elif [ "$swap_size" = 0 ]; then
    log "   aucun (FIDJU_SWAP_SIZE=0)"
  else
    if [ ! -f "$swap_file" ]; then
      fallocate -l "$swap_size" "$swap_file" 2>/dev/null ||
        dd if=/dev/zero of="$swap_file" bs=1M count="$(numfmt --from=iec "$swap_size" | awk '{ print int($1 / 1048576) }')" status=none
      chmod 0600 "$swap_file"
      mkswap "$swap_file" >/dev/null
    fi
    swapon "$swap_file"
    log "   $swap_file ($swap_size) activé"
  fi
  if [ -f "$swap_file" ] && ! grep -qE "^${swap_file}[[:space:]]" /etc/fstab; then
    printf '%s none swap sw 0 0\n' "$swap_file" >>/etc/fstab
  fi
  if install_file /etc/sysctl.d/99-fidju.conf 0644 <<EOF; then
$marker
vm.swappiness = 10
EOF
    sysctl -q --system
  fi
}

# Contrôle de l'état du serveur, sans rien changer. Code de sortie non nul si un point manque.
# Chaque contrôle est une commande entre apostrophes, évaluée par check() : les variables
# locales qu'elle cite (sshd_effective, home) ne sont lues que dans ces commandes.
# shellcheck disable=SC2016,SC2034
verify() {
  log "Contrôle du serveur"
  local failures=0 sshd_effective
  check() {
    if eval "$2" >/dev/null 2>&1; then
      printf '  [ok]     %s\n' "$1"
    else
      printf '  [ÉCHEC]  %s\n' "$1"
      failures=$((failures + 1))
    fi
  }
  ensure_sshd_rundir
  sshd_effective="$(sshd -T 2>/dev/null || true)"
  check "SSH : connexion root refusée" 'grep -qx "permitrootlogin no" <<<"$sshd_effective"'
  check "SSH : mot de passe refusé" 'grep -qx "passwordauthentication no" <<<"$sshd_effective"'
  check "SSH : saisie interactive refusée" 'grep -qx "kbdinteractiveauthentication no" <<<"$sshd_effective"'
  # Compte nominatif : toujours contrôlé, FIDJU_ADMIN_USER étant obligatoire (voir main).
  local home expire
  home="$(getent passwd "$admin_user" | cut -d: -f6 || true)"
  expire="$(getent shadow "$admin_user" | cut -d: -f8 || true)"
  check "compte $admin_user présent" 'getent passwd "$admin_user"'
  check "compte $admin_user : actif (non expiré, shell de connexion)" 'getent passwd "$admin_user" && { [ -z "$expire" ] || [ "$expire" -gt "$(( $(date +%s) / 86400 ))" ]; } && ! getent passwd "$admin_user" | cut -d: -f7 | grep -Eq "(nologin|false)$"'
  check "compte $admin_user : membre de sudo, droits sudo effectifs" 'id -nG "$admin_user" | tr " " "\n" | grep -qx sudo && sudo -l -U "$admin_user" | grep -q "(ALL"'
  check "compte $admin_user : au moins une clé SSH valide" '[ -n "$home" ] && [ "$(count_valid_keys "$home/.ssh/authorized_keys")" -ge 1 ]'
  local others
  others="$(getent group sudo | cut -d: -f4 | tr ',' '\n' | grep -vxF -e "$admin_user" -e ubuntu -e '' | tr '\n' ' ' || true)"
  [ -z "$others" ] || log "Autres comptes du groupe sudo, à contrôler aussi (FIDJU_ADMIN_USER=nom) : $others"
  check "pare-feu ufw actif" 'ufw status | grep -q "^Status: active"'
  check "ufw : entrées refusées par défaut" 'ufw status verbose | grep -q "deny (incoming)"'
  check "ufw : 22, 80, 443 ouverts, rien d'autre" '[ "$(ufw show added | grep "^ufw " | sed "s/ comment .*$//" | sort | tr "\n" " ")" = "ufw allow 22/tcp ufw allow 443/tcp ufw allow 80/tcp " ]'
  check "fail2ban : prison sshd active" 'fail2ban-client status sshd'
  check "mises à jour de sécurité automatiques" 'eval "$(apt-config shell uu APT::Periodic::Unattended-Upgrade)" && [ "${uu:-}" = 1 ] && systemctl is-enabled unattended-upgrades.service'
  check "fuseau UTC" '[ "$(timedatectl show -p Timezone --value)" = Etc/UTC ]'
  check "heure synchronisée (NTP actif)" '[ "$(timedatectl show -p NTP --value)" = yes ]'
  check "Docker actif" 'systemctl is-active docker.service && docker info'
  check "plugin docker compose" 'docker compose version'
  check "Docker : version 24.0 ou plus (default-network-opts)" '[ "$(docker version --format "{{.Server.Version}}" | cut -d. -f1)" -ge 24 ]'
  check "Docker : configuration du démon valide" 'dockerd --validate --config-file "$docker_daemon_json"'
  check "Docker : bridge par défaut publié sur 127.0.0.1" '[ "$(docker network inspect -f "{{index .Options \"com.docker.network.bridge.host_binding_ipv4\"}}" bridge)" = 127.0.0.1 ]'
  check "Docker : nouveau réseau bridge publié sur 127.0.0.1 (réseau temporaire créé puis supprimé)" '[ "$(new_network_binding)" = 127.0.0.1 ]'
  check "Docker : aucun réseau bridge existant publié sur toutes les adresses" '[ -z "$(exposed_bridge_networks)" ]'
  if command -v docker >/dev/null 2>&1 && systemctl is-active --quiet docker.service; then
    local exposed
    exposed="$(exposed_bridge_networks)"
    [ -z "$exposed" ] ||
      warn "réseaux à recréer (docker compose down puis up -d, ou docker network rm) : $(printf '%s' "$exposed" | tr '\n' ' ')"
  fi
  check "fichier d'échange actif" '[ -n "$(swapon --show --noheadings)" ] || [ "$swap_size" = 0 ]'

  if command -v docker >/dev/null 2>&1; then
    log "Docker $(docker version --format '{{.Server.Version}}' 2>/dev/null || echo '?'), $(docker compose version --short 2>/dev/null | sed 's/^/compose /')"
  fi
  # Information seulement : l'agent ne sert qu'à la sauvegarde automatisée d'un VPS.
  if systemctl is-active --quiet qemu-guest-agent.service 2>/dev/null; then
    log "Agent invité QEMU actif."
  else
    log "Agent invité QEMU inactif : sans effet sur une instance Public Cloud ; requis seulement sur un VPS."
  fi
  if [ "$failures" -gt 0 ]; then
    printf '[preparer-serveur] %d point(s) en échec.\n' "$failures" >&2
    return 1
  fi
  log "Tous les points sont conformes (compte nominatif contrôlé : $admin_user)."
}

main() {
  local mode=preparer
  case "${1:-}" in
    '') ;;
    --verifier) mode=verifier ;;
    -h | --help)
      usage
      exit 0
      ;;
    *) die "option inconnue : $1 (--verifier ou --help)" ;;
  esac

  local rc=0
  if [ "$mode" = verifier ]; then
    check_admin_user_param --verifier
    [ "$(id -u)" -eq 0 ] || die "à lancer en root : sudo env FIDJU_ADMIN_USER=$admin_user bash $0 --verifier"
    verify || rc=$?
    reboot_notice
    return "$rc"
  fi

  check_prerequisites
  step_packages
  step_time
  step_admin_user
  step_ssh
  step_firewall
  step_fail2ban
  step_unattended_upgrades
  step_guest_agent
  step_docker
  step_swap
  verify || rc=$?
  reboot_notice
  return "$rc"
}

# Dernier message affiché : rappel du redémarrage si une mise à jour l'a demandé.
reboot_notice() {
  if [ -f /var/run/reboot-required ]; then
    warn "redémarrage conseillé : une mise à jour l'a demandé (/var/run/reboot-required)."
    if [ -r /var/run/reboot-required.pkgs ]; then
      warn "paquets concernés : $(sort -u /var/run/reboot-required.pkgs | tr '\n' ' ')"
    fi
    warn "lancer « sudo reboot » à un moment sans essai en cours, puis relancer le contrôle : sudo env FIDJU_ADMIN_USER=$admin_user bash $0 --verifier"
  fi
}

# Chargé par `source` (essais des fonctions), le script ne lance rien.
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
