#!/usr/bin/env bash
# Épinglage par empreinte (@sha256) des images tierces de la recette.
#
# Usage, depuis n'importe quel dossier (accès aux registres d'images et docker buildx requis) :
#   infra/scripts/epingler-images.sh             # contrôle (défaut), ne change rien
#   infra/scripts/epingler-images.sh --ecrire    # ajoute l'empreinte manquante dans les fichiers
#
# Fichiers lus : infra/recette/compose.yaml (lignes `image:`), infra/recette/images/*.Dockerfile et
# infra/keycloak/extension-ticket/Dockerfile Les images désignées par une variable (${…}), celles du cœur, du back-office, de Keycloak et de la carte,
# sont épinglées à chaque déploiement par le workflow « Recette » et ne sont pas traitées ici.
#
# Contrôle : chaque image doit porter une étiquette exacte (jamais `latest`) et une empreinte,
# et l'empreinte doit exister au registre. Pour une image sans empreinte, le script affiche la
# référence complète à reporter (empreinte actuelle de l'étiquette). En CI, chaque constat est
# aussi une annotation GitHub sur la ligne en cause.
# Écriture : seules les références sans empreinte sont complétées ; une empreinte déjà écrite
# n'est jamais remplacée (la changer est une décision, relue en pull request).
#
# Code de sortie : 0 tout est épinglé ; 1 image sans empreinte ou étiquette ; 2 erreur (registre
# injoignable, empreinte inconnue).
set -euo pipefail

infra_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mode=verifier
case "${1:-}" in
  '' | --verifier) ;;
  --ecrire) mode=ecrire ;;
  *)
    echo "option inconnue : $1 (--verifier ou --ecrire)" >&2
    exit 2
    ;;
esac

manquants=0
erreurs=0

annoter() { # niveau fichier ligne message
  if [ "${GITHUB_ACTIONS:-}" = true ]; then
    printf '::%s file=%s,line=%s::%s\n' "$1" "${2#"$PWD"/}" "$3" "$4"
  fi
}

# Empreinte actuelle d'une référence (index multi-architecture s'il existe).
empreinte() {
  docker buildx imagetools inspect "$1" --format '{{json .Manifest}}' 2>/dev/null | jq -r '.digest // empty'
}

# Échappe une chaîne pour sed (délimiteur |) : partie motif, puis partie remplacement.
echapper_motif() { printf '%s' "$1" | sed 's/[][\.*^$|]/\\&/g'; }
echapper_rempl() { printf '%s' "$1" | sed 's/[\&|]/\\&/g'; }

traiter() { # fichier ligne référence
  local fichier="$1" ligne="$2" ref="$3" nom etiquette digest actuel
  case "$ref" in *'$'*) return 0 ;; esac
  nom="${ref%%@*}"
  digest=""
  [ "$nom" = "$ref" ] || digest="${ref#*@}"
  etiquette=""
  if [[ "${nom##*/}" == *:* ]]; then etiquette="${nom##*:}"; fi
  if [ -z "$etiquette" ] || [ "$etiquette" = latest ]; then
    printf '  [ÉCHEC]  %s:%s : %s sans étiquette exacte\n' "${fichier#"$infra_dir"/}" "$ligne" "$ref"
    annoter error "$fichier" "$ligne" "Image sans étiquette exacte : $ref"
    manquants=$((manquants + 1))
    return 0
  fi

  if [ -n "$digest" ]; then
    if [[ ! "$digest" =~ ^sha256:[0-9a-f]{64}$ ]]; then
      printf '  [ÉCHEC]  %s:%s : empreinte mal formée : %s\n' "${fichier#"$infra_dir"/}" "$ligne" "$ref"
      annoter error "$fichier" "$ligne" "Empreinte mal formée : $ref"
      erreurs=$((erreurs + 1))
    elif ! docker buildx imagetools inspect "${nom%:*}@$digest" >/dev/null 2>&1; then
      printf '  [ÉCHEC]  %s:%s : empreinte inconnue du registre : %s\n' "${fichier#"$infra_dir"/}" "$ligne" "$ref"
      annoter error "$fichier" "$ligne" "Empreinte inconnue du registre : $ref"
      erreurs=$((erreurs + 1))
    else
      actuel="$(empreinte "$nom" || true)"
      if [ -n "$actuel" ] && [ "$actuel" != "$digest" ]; then
        printf "  [ok]     %s (l'étiquette désigne aujourd'hui %s : image reconstruite en amont, à reprendre à la prochaine mise à jour)\n" "$ref" "$actuel"
      else
        printf '  [ok]     %s\n' "$ref"
      fi
    fi
    return 0
  fi

  actuel="$(empreinte "$nom" || true)"
  if [ -z "$actuel" ]; then
    printf '  [ÉCHEC]  %s:%s : %s introuvable au registre\n' "${fichier#"$infra_dir"/}" "$ligne" "$nom"
    annoter error "$fichier" "$ligne" "Image introuvable au registre : $nom"
    erreurs=$((erreurs + 1))
    return 0
  fi
  if [ "$mode" = ecrire ]; then
    sed -i "${ligne}s|$(echapper_motif "$ref")|$(echapper_rempl "$nom@$actuel")|" "$fichier"
    printf '  [écrit]  %s:%s : %s@%s\n' "${fichier#"$infra_dir"/}" "$ligne" "$nom" "$actuel"
  else
    printf '  [ÉCHEC]  %s:%s : %s sans empreinte ; à reporter : %s@%s\n' \
      "${fichier#"$infra_dir"/}" "$ligne" "$nom" "$nom" "$actuel"
    annoter error "$fichier" "$ligne" "Image sans empreinte. À reporter : $nom@$actuel"
  fi
  manquants=$((manquants + 1))
}

compose="$infra_dir/recette/compose.yaml"
while IFS=: read -r ligne texte; do
  ref="$(sed -E 's/^[[:space:]]*image:[[:space:]]*//; s/[[:space:]]*(#.*)?$//; s/^["'\'']//; s/["'\'']$//' <<<"$texte")"
  traiter "$compose" "$ligne" "$ref"
done < <(grep -n -E '^[[:space:]]*image:' "$compose")

for dockerfile in "$infra_dir"/recette/images/*.Dockerfile "$infra_dir/keycloak/extension-ticket/Dockerfile"; do
  etapes=" "
  while IFS=: read -r ligne texte; do
    read -r _ ref reste <<<"$texte"
    alias="$(sed -nE 's/^[Aa][Ss][[:space:]]+([^[:space:]]+).*/\1/p' <<<"${reste:-}")"
    case "$etapes" in *" $ref "*) ;; *) [ "$ref" = scratch ] || traiter "$dockerfile" "$ligne" "$ref" ;; esac
    [ -z "$alias" ] || etapes="$etapes$alias "
  done < <(grep -n -E '^[[:space:]]*FROM[[:space:]]' "$dockerfile")
done

if [ "$erreurs" -gt 0 ]; then
  echo "$erreurs erreur(s)." >&2
  exit 2
fi
if [ "$manquants" -gt 0 ] && [ "$mode" = verifier ]; then
  echo "$manquants image(s) à épingler : infra/scripts/epingler-images.sh --ecrire, puis relire et committer." >&2
  exit 1
fi
if [ "$mode" = ecrire ] && [ "$manquants" -gt 0 ]; then
  echo "$manquants empreinte(s) écrite(s) : relire le diff et committer."
fi
exit 0
