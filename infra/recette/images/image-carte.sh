#!/usr/bin/env bash
# Image du fond de carte de la recette (fidju-carte), construite une seule fois par version des
# sources de la carte, puis reprise telle quelle (L1-TRK-03, partie 2a).
#
# Usage, depuis n'importe quel dossier (docker et python3 requis) :
#   infra/recette/images/image-carte.sh <dépôt GHCR> <étiquette locale> [--publier]
#     ex. (workflow « Recette ») : image-carte.sh ghcr.io/moustapha-abi/fidju-carte fidju-carte:recette --publier
#     ex. (workflow « Infra »)   : image-carte.sh ghcr.io/moustapha-abi/fidju-carte fidju-carte:ci
#
# Étiquette de version : source-<empreinte des sources de la carte> (fichiers ci-dessous). Si
# <dépôt>:source-<empreinte> existe déjà au registre, l'image est reprise (docker pull) : même
# source, même carte, sans nouvelle extraction. Sinon :
#   1. extraction (infra/recette/carte/extraire.py), dans un environnement Python dont les
#      dépendances sont vérifiées par empreinte (requirements.txt, --require-hashes) ;
#   2. construction de l'image (images/carte.Dockerfile) depuis un dossier temporaire qui ne
#      contient que le Caddyfile et les fichiers produits ;
#   3. avec --publier, envoi au registre sous <dépôt>:source-<empreinte>.
# Dans tous les cas, l'image est étiquetée <étiquette locale>. Avec --publier, la dernière ligne
# de la sortie standard est la référence par empreinte : <dépôt>@sha256:…
#
# Une nouvelle carte (autre build Protomaps, autre emprise) passe donc par une pull request qui
# change extraire.py : l'empreinte change, l'extraction est rejouée en CI (workflow « Infra »),
# puis publiée après la fusion (workflow « Recette »).
set -euo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
readonly racine
log() { printf '[image-carte] %s\n' "$*" >&2; }
die() {
  printf '[image-carte] ERREUR : %s\n' "$*" >&2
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
[[ "$depot" =~ ^ghcr\.io/[a-z0-9._-]+/[a-z0-9._-]+$ ]] || die "dépôt GHCR attendu (ghcr.io/<propriétaire>/fidju-carte)."
[[ "$locale" =~ ^[a-z0-9._/-]+:[A-Za-z0-9._-]+$ ]] || die "étiquette locale attendue (nom:étiquette)."

# Sources dont dépend le contenu de l'image (les essais n'en font pas partie).
sources=(
  infra/recette/carte/Caddyfile
  infra/recette/carte/extraire.py
  infra/recette/carte/OFL.txt
  infra/recette/carte/requirements.txt
  infra/recette/images/carte.Dockerfile
  infra/recette/images/image-carte.sh
)
empreinte="$(cd "$racine" && sha256sum "${sources[@]}" | sha256sum | cut -c1-32)"
distant="$depot:source-$empreinte"
log "version des sources de la carte : source-$empreinte"

if docker buildx imagetools inspect "$distant" >/dev/null 2>&1; then
  log "image déjà construite pour ces sources : reprise de $distant"
  docker pull --quiet "$distant" >/dev/null
  docker tag "$distant" "$locale"
else
  log "aucune image pour ces sources : extraction puis construction"
  travail="$(mktemp -d)"
  trap 'rm -rf "$travail"' EXIT
  umask 022
  python3 -m venv "$travail/venv"
  "$travail/venv/bin/pip" install --quiet --disable-pip-version-check --no-deps --require-hashes \
    -r "$racine/infra/recette/carte/requirements.txt"
  mkdir -p "$travail/contexte/srv"
  PYTHONDONTWRITEBYTECODE=1 "$travail/venv/bin/python" "$racine/infra/recette/carte/extraire.py" \
    --sortie "$travail/contexte/srv" >&2
  cp "$racine/infra/recette/carte/Caddyfile" "$travail/contexte/Caddyfile"
  chmod -R a+rX "$travail/contexte"
  etiquettes=(--label "sn.fidju.carte.source=$empreinte")
  if [ -n "${GITHUB_SERVER_URL:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ]; then
    etiquettes+=(--label "org.opencontainers.image.source=${GITHUB_SERVER_URL}/${GITHUB_REPOSITORY}")
  fi
  docker build --quiet --file "$racine/infra/recette/images/carte.Dockerfile" "${etiquettes[@]}" \
    --tag "$locale" "$travail/contexte" >/dev/null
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
