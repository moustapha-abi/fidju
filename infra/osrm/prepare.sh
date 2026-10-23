#!/bin/sh
# Service `osrm-prepare` : prépare les données de routage OSRM (algorithme MLD) à partir de
# l'extrait OSM et du profil tricycle.
#
# Ne refait le travail que si l'extrait, le profil ou la version d'OSRM ont changé : une empreinte
# de ces entrées est gardée dans /data/routing/STAMP. La préparation se fait dans un dossier
# temporaire, puis remplace /data/routing d'un coup : une préparation interrompue ne laisse pas
# de données à moitié écrites.
# Shell POSIX : l'image OSRM publiée peut être basée sur Debian ou sur Alpine.
set -eu

pbf=/data/extract/region.osm.pbf
profile=/profiles/tricycle.lua
out=/data/routing
work=/data/routing.tmp

if [ ! -s "$pbf" ]; then
  echo "Extrait OSM absent ($pbf) : le service osrm-download doit d'abord réussir." >&2
  exit 1
fi

stamp="$(
  {
    sha256sum "$pbf" "$profile" /opt/car.lua /opt/lib/*.lua
    cat /opt/OSRM_GITSHA 2>/dev/null || true
  } | sha256sum | cut -d ' ' -f 1
)"

if [ -f "$out/STAMP" ] && [ "$(cat "$out/STAMP")" = "$stamp" ]; then
  echo "Données OSRM à jour (empreinte $stamp) : rien à faire."
  exit 0
fi

echo "Préparation des données OSRM (profil tricycle). Compter quelques minutes."
rm -rf "$work"
mkdir -p "$work"
ln -s "$pbf" "$work/fidju.osm.pbf"

osrm-extract -p "$profile" "$work/fidju.osm.pbf"
osrm-partition "$work/fidju.osrm"
osrm-customize "$work/fidju.osrm"

rm -f "$work/fidju.osm.pbf"
printf '%s\n' "$stamp" > "$work/STAMP"
rm -rf "$out"
mv "$work" "$out"
echo "Données OSRM prêtes dans $out (empreinte $stamp)."
