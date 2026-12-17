#!/usr/bin/env bash
# Image Keycloak de la recette (fidju-keycloak) : Keycloak 26.7.5 épinglé par empreinte plus l'extension
# « ticket passager » (L1-ACC-01, ADR 0077 et 0086), construite une seule fois par version de ses sources,
# puis reprise telle quelle. Même schéma que image-carte.sh.
#
# Usage, depuis n'importe quel dossier (docker requis) :
#   infra/recette/images/image-keycloak.sh <dépôt GHCR> <étiquette locale> [--publier]
#     ex. (workflow « Recette ») : image-keycloak.sh ghcr.io/moustapha-abi/fidju-keycloak fidju-keycloak:recette --publier
#     ex. (workflow « Infra »)   : image-keycloak.sh ghcr.io/moustapha-abi/fidju-keycloak fidju-keycloak:ci
#
# Étiquette de version : source-<empreinte des fichiers de infra/keycloak/extension-ticket>. Si
# <dépôt>:source-<empreinte> existe déjà au registre, l'image est reprise (docker pull) : mêmes sources,
# même image, donc même empreinte d'un déploiement à l'autre tant que l'extension ne change pas. Sinon,
# `docker build` du Dockerfile de l'extension (ses tests tournent pendant la construction : pas d'image si l'un
# échoue), puis, avec --publier, envoi au registre. Dans tous les cas, l'image est étiquetée <étiquette locale>.
# Avec --publier, la dernière ligne de la sortie standard est la référence par empreinte : <dépôt>@sha256:…
set -euo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
readonly racine
readonly contexte=infra/keycloak/extension-ticket
log() { printf '[image-keycloak] %s\n' "$*" >&2; }
die() {
  printf '[image-keycloak] ERREUR : %s\n' "$*" >&2
  exit 1
}

depot="${1:-}"
locale="${2:-}"
publier=0
case "${3:-}" in
  '') ;;
  --publier) publier=1 ;;
  *) die "option inconnue : $3 (--publier seulement)" ;;
esac
[[ "$depot" =~ ^ghcr\.io/[a-z0-9._-]+/[a-z0-9._-]+$ ]] || die "dépôt GHCR attendu (ghcr.io/<propriétaire>/fidju-keycloak)."
[[ "$locale" =~ ^[a-z0-9._/-]+:[A-Za-z0-9._-]+$ ]] || die "étiquette locale attendue (nom:étiquette)."

# Tout ce que lit la construction : le dossier de l'extension (sources, tests, Maven, Dockerfile). Les fichiers produits par une construction locale (target/) n'en font pas partie.
empreinte="$(cd "$racine" && { git ls-files -z -- "$contexte" 2>/dev/null || find "$contexte" -type f -not -path '*/target/*' -print0; } |
  LC_ALL=C sort -z | xargs -0 sha256sum | sha256sum | cut -c1-32)"
distant="$depot:source-$empreinte"
log "version des sources de l'extension : source-$empreinte"

if docker buildx imagetools inspect "$distant" >/dev/null 2>&1; then
  log "image déjà construite pour ces sources : reprise de $distant"
  docker pull --quiet "$distant" >/dev/null
  docker tag "$distant" "$locale"
else
  log "aucune image pour ces sources : construction (tests de l'extension compris)"
  etiquettes=(--label "sn.fidju.keycloak.source=$empreinte")
  if [ -n "${GITHUB_SERVER_URL:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ]; then
    etiquettes+=(--label "org.opencontainers.image.source=${GITHUB_SERVER_URL}/${GITHUB_REPOSITORY}")
  fi
  docker build --quiet "${etiquettes[@]}" --tag "$locale" "$racine/$contexte" >/dev/null
  if [ "$publier" = 1 ]; then
    docker tag "$locale" "$distant"
    docker push --quiet "$distant" >/dev/null
    log "publiée : $distant"
  fi
fi

if [ "$publier" = 1 ]; then
  digest="$(docker buildx imagetools inspect "$distant" --format '{{json .Manifest}}' | jq -r '.digest')"
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || die "empreinte illisible pour $distant."
  printf '%s@%s\n' "$depot" "$digest"
fi
