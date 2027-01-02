#!/usr/bin/env bash
# Choisit les paquets Flutter que le workflow « Mobile » doit vérifier
# (.github/workflows/mobile.yml, job « périmètre »).
#
# Usage :
#   choisir-paquets.sh --tout            tous les paquets (main : nuit ou workflow_dispatch)
#   choisir-paquets.sh --branche <base>  workflow_dispatch sur une branche : les fichiers changés
#                                        depuis la merge-base de <base> (origin/main) et HEAD,
#                                        puis la même règle que --fichiers. Base illisible :
#                                        sortie non nulle (rien n'est sauté en silence)
#   choisir-paquets.sh --fichiers        liste des fichiers changés sur l'entrée standard,
#                                        un chemin par ligne, relatif à la racine du dépôt
#                                        (git diff --no-renames --name-only)
#
# Sortie standard, deux lignes prêtes pour $GITHUB_OUTPUT :
#   paquets=["shared","passager","chauffeur"]    tableau JSON, [] si rien à vérifier
#   ios=true|false                               la PR touche passager, shared ou le workflow
#
# Règle (premier motif qui correspond) :
#   **/*.md et mobile/captures/**          ignorés (aucune analyse, test ni compilation ne les lit)
#   mobile/passager/**                     passager (et iOS)
#   mobile/chauffeur/**                    chauffeur
#   mobile/shared/**                       shared, passager et chauffeur (les deux apps dépendent
#                                          de shared par chemin et lisent ses polices) ; iOS
#   .github/workflows/mobile.yml           les trois paquets ; iOS
#   docs/design/captures/<date>-[mobile-]chauffeur-*   chauffeur (images de référence de ses tests)
#   docs/design/captures/<date>-[mobile-]passager-*    passager, sans iOS
#   docs/design/captures/<date>-backoffice-*           ignorées (aucun test mobile ne les lit)
#   tout autre chemin (mobile/scripts/, mobile/ inconnu, hors de mobile/) : les trois paquets
#
# Liste vide ou illisible : les trois paquets. Une liste vide n'arrive pas sur une pull
# request qui a déclenché le workflow ; elle signalerait plutôt une erreur de calcul, et
# vérifier trop vaut mieux que ne rien vérifier. Option inconnue : sortie non nulle.
set -euo pipefail

usage() {
  echo "Usage : $0 --tout | --branche <base> | --fichiers (liste de chemins sur l'entrée standard)" >&2
  exit 2
}

if [ "${1:-}" = "--branche" ]; then
  [ "$#" -eq 2 ] || usage
  base="$(git merge-base "$2" HEAD)"
  fichiers="$(git -c core.quotePath=false diff --no-renames --name-only "$base" HEAD)"
  printf 'Fichiers changés depuis %s :\n%s\n' "$base" "$fichiers" >&2
  printf '%s\n' "$fichiers" | "${BASH_SOURCE[0]}" --fichiers
  exit
fi

[ "$#" -eq 1 ] || usage

shared=0
passager=0
chauffeur=0
ios=0

tout() {
  shared=1
  passager=1
  chauffeur=1
}

case "$1" in
  --tout)
    tout
    ios=1
    ;;
  --fichiers)
    vus=0
    while IFS= read -r fichier || [ -n "$fichier" ]; do
      [ -n "$fichier" ] || continue
      vus=$((vus + 1))
      case "$fichier" in
        *.md | mobile/captures/*) ;;
        docs/design/captures/????-??-??-backoffice-*) ;;
        docs/design/captures/????-??-??-chauffeur-* | docs/design/captures/????-??-??-mobile-chauffeur-*)
          chauffeur=1
          ;;
        docs/design/captures/????-??-??-passager-* | docs/design/captures/????-??-??-mobile-passager-*)
          passager=1
          ;;
        mobile/passager/*)
          passager=1
          ios=1
          ;;
        mobile/chauffeur/*)
          chauffeur=1
          ;;
        mobile/shared/*)
          tout
          ios=1
          ;;
        .github/workflows/mobile.yml)
          tout
          ios=1
          ;;
        *)
          tout
          ;;
      esac
    done
    if [ "$vus" -eq 0 ]; then
      echo "Liste de fichiers vide : les trois paquets sont vérifiés par prudence." >&2
      tout
      ios=1
    fi
    ;;
  *)
    usage
    ;;
esac

paquets=()
[ "$shared" -eq 1 ] && paquets+=('"shared"')
[ "$passager" -eq 1 ] && paquets+=('"passager"')
[ "$chauffeur" -eq 1 ] && paquets+=('"chauffeur"')

json="[]"
if [ "${#paquets[@]}" -gt 0 ]; then
  json="[$(IFS=,; echo "${paquets[*]}")]"
fi
echo "paquets=${json}"
if [ "$ios" -eq 1 ]; then echo "ios=true"; else echo "ios=false"; fi
