#!/usr/bin/env bash
# Commande imposée de la clé de déploiement (compte `deploy`, serveur de recette FIDJU).
#
# Installé par preparer-deploiement.sh dans /usr/local/sbin/fidju-deploiement (root, 0755) et
# déclaré dans ~deploy/.ssh/authorized_keys :
#   command="/usr/local/sbin/fidju-deploiement",restrict ssh-ed25519 AAAA… fidju-deploiement-recette
# Quelle que soit la commande demandée par le client SSH, sshd lance ce script, qui lit la
# demande dans SSH_ORIGINAL_COMMAND et n'accepte que deux opérations (revue PR #75, C34) :
#
#   recevoir            archive tar.gz de la nouvelle version sur l'entrée standard (5 Mo au
#                       plus, dossiers recette/ et osrm/ seulement, ni lien, ni chemin absolu,
#                       ni « .. »), extraite dans /opt/fidju/infra.nouveau ;
#   deployer <compte>   lance /opt/fidju/infra.nouveau/recette/deployer.sh <compte> (compte GitHub,
#                       lettres, chiffres et tirets), jeton GHCR sur l'entrée standard.
#
# Tout le reste (shell, autre commande, arguments en trop) est refusé avec le code 1. Chaque
# appel est inscrit au journal système (journalctl -t fidju-deploiement), sans le jeton.
#
# Limite : la commande imposée limite le protocole et journalise chaque appel, mais le porteur de
# la clé choisit ce qui est déployé, donc il a la main sur le serveur. L'opération deployer lance
# le deployer.sh de l'archive reçue juste avant avec la même clé ; compose.yaml et .env en
# viennent aussi. Rien ne prouve ici que cette archive vient de main : une archive forgée (un
# deployer.sh qui lit /opt/fidju/secrets, un compose.yaml qui monte /) donne les droits root.
# Risque accepté pour la recette seulement (revue PR #75, C34, option B) ; une origine vérifiée
# sur le serveur (option A) est obligatoire avant la production ou des données réelles en recette.
#
# FIDJU_RACINE (défaut /opt/fidju) ne sert qu'aux essais : sshd ne transmet pas l'environnement
# du client (PermitUserEnvironment désactivé par défaut).
set -euo pipefail

readonly racine="${FIDJU_RACINE:-/opt/fidju}"
readonly nouveau="$racine/infra.nouveau"
readonly taille_max=$((5 * 1024 * 1024))

demande="${SSH_ORIGINAL_COMMAND:-}"
client="${SSH_CLIENT:-local}"

journal() { logger -t fidju-deploiement -- "$*" 2>/dev/null || true; }
refuser() {
  journal "refusé (${client%% *}) : $1"
  printf 'fidju-deploiement : %s. Opérations acceptées : recevoir, deployer <compte>.\n' "$1" >&2
  exit 1
}

# Une demande lisible tient sur une ligne courte, sans caractère de contrôle.
if [ -z "$demande" ]; then
  refuser "aucune opération demandée (session interactive refusée)"
fi
if [ "${#demande}" -gt 80 ] || [[ "$demande" =~ [^A-Za-z0-9\ -] ]]; then
  refuser "opération illisible"
fi

read -r -a mots <<<"$demande"
case "${mots[0]}:${#mots[@]}" in
  recevoir:1)
    journal "recevoir (${client%% *})"
    archive="$(mktemp)"
    trap 'rm -f "$archive"' EXIT
    head -c "$((taille_max + 1))" >"$archive"
    [ "$(stat -c %s "$archive")" -le "$taille_max" ] || refuser "archive de plus de 5 Mo"
    # Contrôle du contenu avant toute extraction : fichiers et dossiers ordinaires seulement,
    # sous recette/ ou osrm/.
    tar -tvzf "$archive" >/dev/null 2>&1 || refuser "archive illisible"
    if tar -tvzf "$archive" | cut -c1 | grep -qv '[-d]'; then
      refuser "archive avec un lien ou un fichier spécial"
    fi
    while IFS= read -r chemin; do
      [[ "$chemin" =~ ^(recette|osrm)(/[A-Za-z0-9._-]+)*/?$ ]] || refuser "chemin refusé dans l'archive"
      case "/$chemin/" in */../* | */./*) refuser "chemin refusé dans l'archive" ;; esac
    done < <(tar -tzf "$archive")
    rm -rf "$nouveau"
    mkdir -m 0750 "$nouveau"
    tar -xzf "$archive" -C "$nouveau" --no-same-owner --no-same-permissions
    journal "archive reçue ($(stat -c %s "$archive") octets)"
    ;;
  deployer:2)
    compte="${mots[1]}"
    [[ "$compte" =~ ^[A-Za-z0-9][A-Za-z0-9-]{0,38}$ ]] || refuser "compte GitHub invalide"
    [ -f "$nouveau/recette/deployer.sh" ] || refuser "aucune version reçue (lancer d'abord recevoir)"
    journal "deployer $compte (${client%% *})"
    exec bash "$nouveau/recette/deployer.sh" "$compte"
    ;;
  *)
    refuser "opération inconnue ou arguments en trop : ${mots[0]}"
    ;;
esac
