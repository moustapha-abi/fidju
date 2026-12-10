#!/usr/bin/env bash
# Essai de infra/scripts/cache-osm.sh sur de faux extraits (aucun réseau, aucun Docker).
set -euo pipefail

ici="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
script="$ici/cache-osm.sh"
essai="$(mktemp -d)"
trap 'rm -rf "$essai"' EXIT
url=https://exemple.invalide/senegal.osm.pbf

faux_extrait() {
  rm -rf "$essai/extract"
  mkdir -p "$essai/extract"
  printf '\0\0\0\rOSMHeader donnees factices' > "$essai/extract/region.osm.pbf"
  printf '%s\n' "$url" > "$essai/extract/SOURCE_URL"
  date -u +%Y-%m-%dT%H:%M:%SZ > "$essai/extract/DOWNLOADED_AT"
}

doit_reussir() {
  local nom="$1"; shift
  "$@" >/dev/null 2>&1 || { echo "ÉCHEC : $nom (code de sortie non nul)" >&2; exit 1; }
  echo "ok : $nom"
}

doit_echouer_et_vider() {
  local nom="$1"; shift
  if "$@" >/dev/null 2>&1; then echo "ÉCHEC : $nom (accepté à tort)" >&2; exit 1; fi
  if [ -n "$(ls -A "$essai/extract")" ]; then echo "ÉCHEC : $nom (dossier non vidé)" >&2; exit 1; fi
  echo "ok : $nom"
}

# Extrait sain.
faux_extrait
doit_reussir "scellement" "$script" sceller "$essai/extract"
doit_reussir "extrait sain accepté" "$script" verifier "$essai/extract" "$url"

# Cache vide ou absent.
rm -rf "$essai/extract"; mkdir "$essai/extract"
doit_echouer_et_vider "cache vide refusé" "$script" verifier "$essai/extract" "$url"

# Extrait modifié après scellement (corruption).
faux_extrait; "$script" sceller "$essai/extract" >/dev/null
printf 'x' >> "$essai/extract/region.osm.pbf"
doit_echouer_et_vider "extrait corrompu refusé" "$script" verifier "$essai/extract" "$url"

# Extrait d'une autre zone (autre adresse d'origine).
faux_extrait; "$script" sceller "$essai/extract" >/dev/null
doit_echouer_et_vider "autre adresse refusée" "$script" verifier "$essai/extract" "https://exemple.invalide/autre.osm.pbf"

# Somme absente.
faux_extrait
doit_echouer_et_vider "somme absente refusée" "$script" verifier "$essai/extract" "$url"

# Fichier qui n'est pas un PBF OSM (par exemple une page d'erreur HTML) : refusé au scellement.
faux_extrait
printf '<html>503</html>' > "$essai/extract/region.osm.pbf"
if "$script" sceller "$essai/extract" >/dev/null 2>&1; then echo "ÉCHEC : fichier non OSM scellé" >&2; exit 1; fi
echo "ok : fichier non OSM refusé au scellement"

echo "cache-osm.sh : tous les essais réussis."
