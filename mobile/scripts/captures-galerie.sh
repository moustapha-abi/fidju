#!/usr/bin/env bash
# FIDJU — captures de la galerie de composants du socle (issue #281) : rend
# les golden de mobile/shared/test/fidju_gallery_test.dart, les contrôle et les
# copie à plat dans un dossier de sortie (artefact du workflow
# .github/workflows/mobile-captures.yml, fichiers galerie-*.png).
#
# Usage : captures-galerie.sh <dossier des golden, depuis la racine du dépôt> <dossier de sortie>
#   exemple : captures-galerie.sh docs/design/captures/2026-11-22-mobile-socle-charte captures
#
# Le dossier des golden est celui que le test écrit (chemin relatif de
# fidju_gallery_test.dart) ; les PNG produits sont ensuite versés au dépôt, à
# cet endroit, par la pull request du socle.
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "Usage : $0 <dossier des golden> <dossier de sortie>" >&2
  exit 2
fi

racine="$(git rev-parse --show-toplevel)"
golden="$racine/$1"
sortie="$2"
attendus=20 # 2 profils (passager, chauffeur) x 2 échelles x 5 sections

(
  cd "$racine/mobile/shared"
  flutter pub get --enforce-lockfile
  flutter test --update-goldens --dart-define=FIDJU_CAPTURE=true test/fidju_gallery_test.dart
)

mkdir -p "$sortie"
nombre=0
for fichier in "$golden"/*.png; do
  [ -e "$fichier" ] || break
  if [ ! -s "$fichier" ] || [ "$(head -c 8 "$fichier" | od -An -tx1 | tr -d ' \n')" != "89504e470d0a1a0a" ]; then
    echo "::error::Capture vide ou qui n'est pas un PNG : $fichier"
    exit 1
  fi
  cp "$fichier" "$sortie/galerie-$(basename "$fichier")"
  nombre=$((nombre + 1))
done

if [ "$nombre" -ne "$attendus" ]; then
  echo "::error::$nombre captures de galerie au lieu de $attendus dans $golden."
  exit 1
fi
echo "$nombre captures de galerie copiées dans $sortie."
# TEMPORAIRE (#281) : PNG en base64 dans le journal, l'artefact n'étant pas publié
# quand la capture d'accueil échoue.
for fichier in "$golden"/*.png; do
  echo "::group::GALERIE $(basename "$fichier")"
  base64 -w0 "$fichier"; echo
  echo "::endgroup::"
done
