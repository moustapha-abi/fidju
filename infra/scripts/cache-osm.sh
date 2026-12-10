#!/usr/bin/env bash
# Intégrité de l'extrait OSM gardé en cache par la CI (workflow Infra, issue #593).
#
#   cache-osm.sh sceller  <dossier-extract>        écrit region.osm.pbf.sha256 à côté de l'extrait
#   cache-osm.sh verifier <dossier-extract> <url>  code 0 si l'extrait du cache est sain ;
#                                                  sinon vide le dossier et sort avec le code 1
#
# L'extrait est jugé sain quand : le fichier existe et n'est pas vide, SOURCE_URL (écrit par
# infra/osrm/download.sh) vaut l'adresse attendue (donc même zone), la somme SHA-256 scellée au
# moment du téléchargement correspond, et l'en-tête est celui d'un fichier OSM PBF.
# Le téléchargement lui-même reste celui de infra/osrm/download.sh (somme MD5 de Geofabrik).
# Poste de développement et recette n'utilisent pas ce script.
set -euo pipefail

pbf=region.osm.pbf
somme=region.osm.pbf.sha256

en_tete_osm() {
  head -c 256 "$1" | grep -aq 'OSMHeader'
}

purger() {
  find "$1" -mindepth 1 -delete 2>/dev/null || true
}

cmd="${1:-}"
dir="${2:-}"
if [ -z "$cmd" ] || [ -z "$dir" ]; then
  echo "usage : $0 sceller <dossier> | verifier <dossier> <url>" >&2
  exit 2
fi

case "$cmd" in
  sceller)
    [ -s "$dir/$pbf" ] || { echo "Extrait absent ou vide : $dir/$pbf" >&2; exit 1; }
    en_tete_osm "$dir/$pbf" || { echo "L'extrait n'a pas l'en-tête d'un fichier OSM PBF." >&2; exit 1; }
    (cd "$dir" && sha256sum "$pbf" > "$somme")
    echo "Extrait scellé : $(cut -d ' ' -f 1 "$dir/$somme")"
    ;;
  verifier)
    url="${3:-}"
    [ -n "$url" ] || { echo "usage : $0 verifier <dossier> <url>" >&2; exit 2; }
    refuser() {
      echo "Extrait du cache refusé : $1. Il sera retéléchargé." >&2
      purger "$dir"
      exit 1
    }
    [ -s "$dir/$pbf" ] || { echo "Aucun extrait dans le cache : téléchargement nécessaire." >&2; purger "$dir"; exit 1; }
    [ "$(cat "$dir/SOURCE_URL" 2>/dev/null || true)" = "$url" ] || refuser "adresse d'origine différente de $url"
    [ -s "$dir/$somme" ] || refuser "somme SHA-256 absente"
    (cd "$dir" && sha256sum --check --status "$somme") || refuser "somme SHA-256 incorrecte"
    en_tete_osm "$dir/$pbf" || refuser "en-tête OSM PBF absent"
    echo "Extrait du cache sain ($(cut -d ' ' -f 1 "$dir/$somme"), téléchargé le $(cat "$dir/DOWNLOADED_AT" 2>/dev/null || echo '?'))."
    ;;
  *)
    echo "usage : $0 sceller <dossier> | verifier <dossier> <url>" >&2
    exit 2
    ;;
esac
