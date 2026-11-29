#!/usr/bin/env bash
# Produit les captures des golden tests : lance, dans chaque paquet Flutter de
# mobile/ (shared, passager, chauffeur), tous les fichiers test/**/*_captures_test.dart
# avec FIDJU_CAPTURE=true et --update-goldens. Les PNG sont écrits par les tests
# dans docs/design/captures/<dossier>/ (chemin relatif dans chaque test).
#
# Usage, depuis le dépôt (Flutter dans le PATH) :
#   mobile/scripts/captures-tests.sh
#
# Aucun fichier *_captures_test.dart : message clair, sortie 0, rien n'est modifié.
# Un test en échec : sortie non nulle (l'appelant ne doit alors rien committer).
set -euo pipefail

racine="$(git rev-parse --show-toplevel)"
trouves=0

for paquet in shared passager chauffeur; do
  dossier="${racine}/mobile/${paquet}"
  [ -d "${dossier}/test" ] || continue
  mapfile -t fichiers < <(cd "$dossier" && find test -type f -name '*_captures_test.dart' | LC_ALL=C sort)
  if [ "${#fichiers[@]}" -eq 0 ]; then
    echo "mobile/${paquet} : aucun fichier *_captures_test.dart."
    continue
  fi
  trouves=$((trouves + ${#fichiers[@]}))
  echo "::group::mobile/${paquet} (${#fichiers[@]} fichier(s))"
  (
    cd "$dossier"
    # Versions figées par pubspec.lock, comme mobile.yml.
    flutter pub get --enforce-lockfile
    # Les traductions ne sont pas suivies par git (même ordre que mobile.yml).
    if [ -f l10n.yaml ]; then flutter gen-l10n; fi
    flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens "${fichiers[@]}"
  )
  echo "::endgroup::"
done

if [ "$trouves" -eq 0 ]; then
  echo "Aucun fichier test/**/*_captures_test.dart dans mobile/shared, passager ni chauffeur : rien à capturer."
fi
