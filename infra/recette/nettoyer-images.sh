#!/usr/bin/env bash
# Nettoyage des images Docker du serveur de recette, en fin de deployer.sh.
#
# Usage : nettoyer-images.sh <dossier-pile> [<dossier-pile>…]
#   chaque dossier contient le compose.yaml et le .env d'une version à conserver :
#   /opt/fidju/infra/recette (version en service) et /opt/fidju/infra.precedent/recette (retour
#   arrière), quand il existe.
#
# Supprime chaque image qui n'est ni utilisée par un conteneur (en marche ou arrêté), ni référencée
# par l'une de ces versions. La comparaison se fait par empreinte (sha256) : toutes les images de la
# pile sont épinglées (deployer.sh pour le cœur et le back-office, epingler-images.sh pour les
# images tierces). Les images de la version précédente restent ainsi sur le serveur : le retour
# arrière n'a rien à télécharger, alors que les identifiants GHCR sont effacés dès l'étape 2.
#
# `docker image prune --all --filter until=…` ne convient pas : il supprime toute image sans
# conteneur, et `until` porte sur la date de construction de l'image, pas sur sa durée d'inutilisation.
#
# Prudence : si une version ne se lit pas, ou si l'une de ses images n'est pas épinglée par
# empreinte, rien n'est supprimé. Une image qui résiste à la suppression est signalée et laissée.
# Le script ne fait pas échouer le déploiement : code 0, sauf usage incorrect (code 2).
set -uo pipefail

log() { printf '[nettoyer-images] %s\n' "$*"; }
abandon() {
  log "avertissement : $*. Nettoyage abandonné, aucune image supprimée."
  exit 0
}

[ "$#" -ge 1 ] || {
  printf 'usage : %s <dossier-pile> [<dossier-pile>…]\n' "$0" >&2
  exit 2
}

# Empreintes à conserver : celles des images de chaque version.
declare -A garder=()
for dossier in "$@"; do
  [ -f "$dossier/compose.yaml" ] || abandon "$dossier/compose.yaml absent"
  references="$(docker compose --project-directory "$dossier" -f "$dossier/compose.yaml" config --images)" ||
    abandon "configuration illisible dans $dossier"
  [ -n "$references" ] || abandon "aucune image dans $dossier"
  while IFS= read -r ref; do
    [ -n "$ref" ] || continue
    [[ "$ref" =~ @(sha256:[0-9a-f]{64})$ ]] || abandon "image sans empreinte dans $dossier : $ref"
    garder["${BASH_REMATCH[1]}"]=1
  done <<<"$references"
done

# Images utilisées par un conteneur, même arrêté (par exemple la préparation des données OSRM).
declare -A utilisees=()
conteneurs="$(docker container ls --all --quiet --no-trunc)" || abandon "liste des conteneurs illisible"
for c in $conteneurs; do
  id="$(docker container inspect --format '{{.Image}}' "$c")" || abandon "conteneur $c illisible"
  utilisees["$id"]=1
done

images="$(docker image ls --quiet --no-trunc)" || abandon "liste des images illisible"
supprimees=0
conservees=0
for id in $(printf '%s\n' "$images" | sort -u); do
  if [ -n "${utilisees[$id]:-}" ]; then
    conservees=$((conservees + 1))
    continue
  fi
  # Identifiant et empreintes de dépôt (repo@sha256:…) : l'image est gardée si l'un d'eux figure
  # parmi les empreintes à conserver (magasin d'images classique comme magasin containerd).
  empreintes="$(docker image inspect --format '{{.Id}}{{range .RepoDigests}} {{.}}{{end}}' "$id")" ||
    abandon "image $id illisible"
  garde=0
  for e in $empreintes; do
    if [ -n "${garder[${e##*@}]:-}" ]; then
      garde=1
      break
    fi
  done
  if [ "$garde" -eq 1 ]; then
    conservees=$((conservees + 1))
  elif docker image rm "$id" >/dev/null; then
    supprimees=$((supprimees + 1))
  else
    log "avertissement : image $id non supprimée."
  fi
done
log "$supprimees image(s) supprimée(s), $conservees conservée(s) (version en service, version précédente, conteneurs)."
