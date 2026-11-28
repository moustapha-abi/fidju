#!/usr/bin/env bash
# Commande imposée de la clé de déploiement (compte `deploy`, serveur de recette FIDJU).
#
# Installé par preparer-deploiement.sh dans /usr/local/sbin/fidju-deploiement (root, 0755) et
# déclaré dans ~deploy/.ssh/authorized_keys :
#   command="/usr/local/sbin/fidju-deploiement",restrict ssh-ed25519 AAAA… fidju-deploiement-recette
# Quelle que soit la commande demandée par le client SSH, sshd lance ce script, qui lit la
# demande dans SSH_ORIGINAL_COMMAND et n'accepte que trois opérations (revue PR #75, C34 ; la
# troisième, L1-OPS-02a partie 2, ADR 0072 décision 4) :
#
#   recevoir            archive tar.gz de la nouvelle version sur l'entrée standard (5 Mo au
#                       plus, dossiers recette/ et osrm/ seulement, ni lien, ni chemin absolu,
#                       ni « .. »), extraite dans /opt/fidju/infra.nouveau ;
#   deployer <compte>   lance /opt/fidju/infra.nouveau/recette/deployer.sh <compte> (compte GitHub,
#                       lettres, chiffres et tirets), jeton GHCR sur l'entrée standard.
#
#   publier-apk <id>    archive tar.gz des APK de recette sur l'entrée standard (600 Mo au plus,
#                       fichiers à plat : fidju-passager-recette.apk, fidju-chauffeur-recette.apk,
#                       index.html, SHA256SUMS, et acces.hash facultatif = empreinte bcrypt du
#                       mot de passe de /apk/). <id> = <numéro d'exécution Mobile>-<12 premiers
#                       caractères du commit>. Contrôles (liste fermée de noms, empreintes
#                       SHA-256 relues, APK = archive zip, version pas plus ancienne que celle en
#                       ligne), dépôt dans /opt/fidju/apk/versions/<id>, puis bascule atomique du
#                       lien symbolique /opt/fidju/apk/courant (rename). Seules les deux dernières
#                       versions sont gardées. Écrit uniquement sous /opt/fidju/apk et dans le
#                       secret apk_basic_auth_hash ; ne lance aucun fichier de l'archive.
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
readonly taille_max_apk=$((600 * 1024 * 1024))

demande="${SSH_ORIGINAL_COMMAND:-}"
client="${SSH_CLIENT:-local}"

journal() { logger -t fidju-deploiement -- "$*" 2>/dev/null || true; }
refuser() {
  journal "refusé (${client%% *}) : $1"
  printf 'fidju-deploiement : %s. Opérations acceptées : recevoir, deployer <compte>, publier-apk <id>.\n' "$1" >&2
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
  publier-apk:2)
    id="${mots[1]}"
    [[ "$id" =~ ^[0-9]{1,9}-[0-9a-f]{12}$ ]] || refuser "identifiant de version APK invalide"
    journal "publier-apk $id (${client%% *})"
    apk="$racine/apk"
    secret_acces="$racine/secrets/apk_basic_auth_hash"
    umask 022 # dossiers 0755 et fichiers 0644 : le frontal lit sans CAP_DAC_OVERRIDE
    mkdir -p "$apk/versions"
    archive="$(mktemp)"
    reception="$(mktemp -d "$apk/.reception.XXXXXX")"
    trap 'rm -rf "$archive" "$reception"' EXIT
    head -c "$((taille_max_apk + 1))" >"$archive"
    [ "$(stat -c %s "$archive")" -le "$taille_max_apk" ] || refuser "archive de plus de 600 Mo"
    tar -tvzf "$archive" >/dev/null 2>&1 || refuser "archive illisible"
    if tar -tvzf "$archive" | cut -c1 | grep -qv -- '-'; then
      refuser "archive avec autre chose que des fichiers ordinaires"
    fi
    noms="$(tar -tzf "$archive")"
    while IFS= read -r nom; do
      [[ "$nom" =~ ^(fidju-passager-recette\.apk|fidju-chauffeur-recette\.apk|index\.html|SHA256SUMS|acces\.hash)$ ]] ||
        refuser "fichier refusé dans l'archive"
    done <<<"$noms"
    [ "$(sort <<<"$noms" | uniq -d | wc -l)" -eq 0 ] || refuser "fichier en double dans l'archive"
    tar -xzf "$archive" -C "$reception" --no-same-owner --no-same-permissions
    for requis in fidju-passager-recette.apk fidju-chauffeur-recette.apk index.html SHA256SUMS; do
      [ -s "$reception/$requis" ] || refuser "$requis absent de l'archive"
    done
    for requis in fidju-passager-recette.apk fidju-chauffeur-recette.apk; do
      [ "$(head -c 2 "$reception/$requis")" = PK ] || refuser "$requis n'est pas une archive Android (zip)"
    done
    [ "$(wc -l <"$reception/SHA256SUMS")" -eq 2 ] || refuser "SHA256SUMS doit lister les deux APK"
    (cd "$reception" && sha256sum --check --strict --quiet SHA256SUMS) || refuser "empreinte SHA-256 différente de SHA256SUMS"
    # L'empreinte du mot de passe est sortie du dossier servi avant tout changement de droits.
    hash_acces=""
    if [ -e "$reception/acces.hash" ]; then
      hash_acces="$(cat "$reception/acces.hash")"
      [[ "$hash_acces" =~ ^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$ ]] || refuser "empreinte bcrypt illisible"
      rm -f "$reception/acces.hash"
    fi
    chmod 0755 "$reception"
    chmod 0644 "$reception"/*
    # Pas de retour en arrière : un numéro d'exécution plus ancien que celui en ligne est refusé.
    actuelle=""
    if [ -L "$apk/courant" ]; then
      actuelle="$(basename "$(readlink "$apk/courant")")"
      [[ "$actuelle" =~ ^[0-9]{1,9}-[0-9a-f]{12}$ ]] || actuelle=""
    fi
    if [ -n "$actuelle" ] && [ "${id%%-*}" -lt "${actuelle%%-*}" ]; then
      refuser "version plus ancienne que celle en ligne ($actuelle)"
    fi
    # Dépôt puis bascule atomique : le dossier est complet avant d'être désigné, et le lien est
    # remplacé par rename (mv -T), sans instant où /apk/ n'a pas de version.
    if [ -d "$apk/versions/$id" ]; then
      rm -rf "$reception" # même version redéposée : rien à changer
    else
      mv "$reception" "$apk/versions/$id"
    fi
    # Reste d'une publication interrompue : sans cette suppression, ln échouerait à chaque fois.
    rm -f "$apk/.courant.nouveau"
    ln -s "versions/$id" "$apk/.courant.nouveau"
    mv -T "$apk/.courant.nouveau" "$apk/courant"
    for dossier in "$apk"/versions/*; do
      [ -d "$dossier" ] || continue
      nom="$(basename "$dossier")"
      if [ "$nom" != "$id" ] && [ "$nom" != "$actuelle" ]; then
        rm -rf "$dossier"
      fi
    done
    journal "apk $id en ligne"
    printf 'fidju-deploiement : version APK %s en ligne.\n' "$id"
    # Mot de passe : empreinte écrite SUR PLACE (même fichier, donc même inode : le secret est un
    # montage de fichier, un renommage laisserait Caddy lire l'ancien), puis rechargement de la
    # configuration par SIGUSR1 (l'API d'administration de Caddy est coupée). Le rechargement est
    # confirmé par le journal du frontal avant d'être annoncé.
    # Rechargement en attente : marque posée avant l'écriture et retirée seulement après la
    # confirmation. Une publication interrompue entre les deux (signal ou confirmation en échec)
    # retente donc le rechargement à la relance, même si l'empreinte est déjà dans le fichier.
    attente_rechargement="$racine/secrets/.apk-rechargement-en-attente"
    if [ -n "$hash_acces" ] && { [ "$(cat "$secret_acces" 2>/dev/null || true)" != "$hash_acces" ] || [ -e "$attente_rechargement" ]; }; then
      mkdir -p "$racine/secrets"
      : >"$attente_rechargement"
      if [ "$(cat "$secret_acces" 2>/dev/null || true)" != "$hash_acces" ]; then
        if [ -e "$secret_acces" ]; then
          chmod u+w "$secret_acces"
        fi
        printf '%s' "$hash_acces" >"$secret_acces"
        chmod 0444 "$secret_acces"
        journal "empreinte du mot de passe de /apk/ remplacée"
      fi
      if [ -f "$racine/infra/recette/compose.yaml" ]; then
        depuis="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
        (cd "$racine/infra/recette" && docker compose kill --signal SIGUSR1 frontal >/dev/null) ||
          refuser "empreinte écrite, mais signal au frontal impossible"
        confirme=0
        for _ in 1 2 3 4 5 6 7 8 9 10; do
          if (cd "$racine/infra/recette" && docker compose logs --no-color --since "$depuis" frontal 2>/dev/null |
            grep -F '"msg":"successfully reloaded config from file"' >/dev/null); then
            confirme=1
            break
          fi
          sleep 1
        done
        [ "$confirme" -eq 1 ] || refuser "empreinte écrite, rechargement du frontal non confirmé au journal (docker compose logs frontal)"
        rm -f "$attente_rechargement"
        printf 'fidju-deploiement : mot de passe de /apk/ mis à jour, rechargement confirmé au journal du frontal.\n'
      else
        rm -f "$attente_rechargement"
        printf 'fidju-deploiement : mot de passe de /apk/ mis à jour (frontal absent : pas de rechargement).\n'
      fi
    fi
    ;;
  *)
    refuser "opération inconnue ou arguments en trop : ${mots[0]}"
    ;;
esac
