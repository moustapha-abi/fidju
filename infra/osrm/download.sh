#!/bin/sh
# Service `osrm-download` : télécharge l'extrait OpenStreetMap utilisé par OSRM.
#
# Ne télécharge qu'au premier démarrage : l'extrait reste dans le volume `osrm-data`.
# Retéléchargement si l'adresse change (FIDJU_OSRM_EXTRACT_URL) ou si FIDJU_OSRM_REFRESH=1.
# Image : curlimages/curl (Alpine, shell busybox), lancée en root pour écrire dans le volume.
set -eu

url="${FIDJU_OSRM_EXTRACT_URL:?FIDJU_OSRM_EXTRACT_URL manquant (voir infra/.env.example)}"
dir=/data/extract
pbf="$dir/region.osm.pbf"
tmp="$dir/download.tmp"

mkdir -p "$dir"

if [ -s "$pbf" ] && [ "$(cat "$dir/SOURCE_URL" 2>/dev/null || true)" = "$url" ] && [ "${FIDJU_OSRM_REFRESH:-0}" != "1" ]; then
  echo "Extrait OSM déjà présent (téléchargé le $(cat "$dir/DOWNLOADED_AT" 2>/dev/null || echo '?')) : rien à faire."
  exit 0
fi

rm -f "$tmp" "$tmp.md5"
echo "Téléchargement de l'extrait OSM : $url"
curl --fail --location --silent --show-error \
  --connect-timeout 30 --max-time 1800 \
  --retry 5 --retry-delay 15 --retry-all-errors \
  --output "$tmp" "$url"

# Geofabrik publie une somme MD5 à côté de chaque extrait : on la vérifie quand elle existe.
if curl --fail --location --silent --show-error --connect-timeout 30 --max-time 120 \
  --retry 3 --retry-delay 10 --output "$tmp.md5" "$url.md5"; then
  expected="$(cut -d ' ' -f 1 "$tmp.md5")"
  actual="$(md5sum "$tmp" | cut -d ' ' -f 1)"
  if [ "$expected" != "$actual" ]; then
    echo "Somme MD5 incorrecte (attendue $expected, obtenue $actual) : extrait rejeté." >&2
    rm -f "$tmp" "$tmp.md5"
    exit 1
  fi
  echo "Somme MD5 vérifiée : $actual"
else
  echo "Attention : pas de somme MD5 publiée pour cette adresse, extrait non vérifié." >&2
fi

mv "$tmp" "$pbf"
rm -f "$tmp.md5"
printf '%s\n' "$url" > "$dir/SOURCE_URL"
date -u +%Y-%m-%dT%H:%M:%SZ > "$dir/DOWNLOADED_AT"
echo "Extrait enregistré : $pbf ($(wc -c < "$pbf") octets)."
