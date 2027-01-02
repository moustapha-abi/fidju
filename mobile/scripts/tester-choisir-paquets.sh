#!/usr/bin/env bash
# Test de mobile/scripts/choisir-paquets.sh, sans Flutter ni autre outil :
#   mobile/scripts/tester-choisir-paquets.sh
# Lancé aussi par le job « périmètre » de .github/workflows/mobile.yml.
set -euo pipefail

ici="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
script="$ici/choisir-paquets.sh"
echecs=0
total=0

TOUS='paquets=["shared","passager","chauffeur"]'

# verifier <nom> <paquets attendus> <ios attendu> <fichiers…> (sans fichier : liste vide)
verifier() {
  local nom="$1" paquets="$2" ios="$3"
  shift 3
  local attendu obtenu
  attendu="$(printf '%s\nios=%s\n' "$paquets" "$ios")"
  if [ "$#" -eq 0 ]; then
    obtenu="$("$script" --fichiers </dev/null 2>/dev/null)"
  else
    obtenu="$(printf '%s\n' "$@" | "$script" --fichiers 2>/dev/null)"
  fi
  total=$((total + 1))
  if [ "$obtenu" = "$attendu" ]; then
    echo "ok    $nom"
  else
    echo "ECHEC $nom"
    printf '  attendu : %s\n  obtenu  : %s\n' "${attendu//$'\n'/ | }" "${obtenu//$'\n'/ | }"
    echecs=$((echecs + 1))
  fi
}

verifier "chauffeur seul" 'paquets=["chauffeur"]' false \
  mobile/chauffeur/lib/main.dart mobile/chauffeur/pubspec.lock
verifier "passager seul" 'paquets=["passager"]' true \
  mobile/passager/lib/main.dart
verifier "shared" "$TOUS" true \
  mobile/shared/lib/src/api/api_client.dart
verifier "shared, ressource" "$TOUS" true \
  mobile/shared/assets/map/fidju-carte.json
verifier "workflow Mobile" "$TOUS" true \
  .github/workflows/mobile.yml
verifier "scripts" "$TOUS" false \
  mobile/scripts/verifier-dossiers-plateforme.sh
verifier "Markdown seul (mobile/, paquets, captures)" 'paquets=[]' false \
  mobile/README.md mobile/passager/README.md mobile/shared/README.md mobile/captures/accueil/README.md
verifier "captures d'accueil (PNG)" 'paquets=[]' false \
  mobile/captures/accueil/passager-ios.png
verifier "mélange passager et chauffeur" 'paquets=["passager","chauffeur"]' true \
  mobile/chauffeur/lib/main.dart mobile/passager/lib/main.dart
verifier "Markdown et chauffeur" 'paquets=["chauffeur"]' false \
  mobile/README.md mobile/chauffeur/lib/main.dart
verifier "Markdown de passager seul : pas d'iOS" 'paquets=[]' false \
  mobile/passager/README.md
verifier "chemin inconnu sous mobile/" "$TOUS" false \
  mobile/nouveau/fichier.txt
verifier "chemin hors de mobile/" "$TOUS" false \
  docs/api/openapi.yaml
verifier "PR d'écran chauffeur avec ses captures et la documentation" 'paquets=["chauffeur"]' false \
  mobile/chauffeur/lib/main.dart docs/design/README.md \
  docs/design/captures/2026-12-05-chauffeur-course-vers-passager/01.png \
  docs/design/captures/2026-12-07-mobile-chauffeur-position/01.png
verifier "captures du passager seules : pas d'iOS" 'paquets=["passager"]' false \
  docs/design/captures/2026-12-10-passager-attente-dispatch-operateur/01.png
verifier "captures du back-office" 'paquets=["chauffeur"]' false \
  mobile/chauffeur/lib/main.dart docs/design/captures/2026-12-01-backoffice-courses/01.png
verifier "captures du socle partagé, lues par shared" "$TOUS" false \
  docs/design/captures/2026-11-22-mobile-socle-charte/galerie.png
verifier "captures au nom sans app" "$TOUS" false \
  docs/design/captures/2026-12-06-mobile-suivi-course/01.png
verifier "logo, lu par shared" "$TOUS" false \
  docs/design/logo/logo-fidju-x.png
verifier "autre workflow" "$TOUS" false \
  .github/workflows/mobile-captures.yml
verifier "nom de fichier avec espace" 'paquets=["chauffeur"]' false \
  "mobile/chauffeur/test/un fichier.dart"
verifier "préfixe trompeur (mobile/passager-ancien)" "$TOUS" false \
  mobile/passager-ancien/x.dart
verifier "liste vide : prudence" "$TOUS" true

# --tout
total=$((total + 1))
if [ "$("$script" --tout)" = "$(printf '%s\nios=true\n' "$TOUS")" ]; then
  echo "ok    --tout"
else
  echo "ECHEC --tout"
  echecs=$((echecs + 1))
fi

# --branche (workflow_dispatch hors main) : dépôt jetable avec une « main » qui avance après la
# création de la branche ; seuls les fichiers de la branche comptent.
depot="$(mktemp -d)"
trap 'rm -rf "$depot"' EXIT
g() { git -C "$depot" -c user.name=essai -c user.email=essai@example.invalid -c commit.gpgsign=false "$@"; }
ecrire() {
  mkdir -p "$depot/$(dirname "$1")"
  echo "$2" >"$depot/$1"
  g add -- "$1"
  g commit -q -m "$1"
}
branche() { # <nom attendu> <paquets> <ios> <base>
  total=$((total + 1))
  local obtenu
  obtenu="$(cd "$depot" && "$script" --branche "$4" 2>/dev/null)"
  if [ "$obtenu" = "$(printf '%s\nios=%s\n' "$2" "$3")" ]; then
    echo "ok    $1"
  else
    echo "ECHEC $1 (obtenu : ${obtenu//$'\n'/ | })"
    echecs=$((echecs + 1))
  fi
}
g init -q -b main
ecrire README.md base
g checkout -q -b travail
ecrire mobile/chauffeur/lib/a.dart un
g checkout -q main
ecrire mobile/shared/lib/b.dart main-avance
g checkout -q travail
branche "branche : seulement ses fichiers, pas ceux de main" 'paquets=["chauffeur"]' false main
g checkout -q -b vide main
branche "branche sans écart avec main : prudence" "$TOUS" true main
total=$((total + 1))
if (cd "$depot" && "$script" --branche inexistante >/dev/null 2>&1); then
  echo "ECHEC base illisible acceptée"
  echecs=$((echecs + 1))
else
  echo "ok    base illisible : échec"
fi

# Option absente ou inconnue : sortie non nulle.
for args in "" "--inconnue" "--tout --fichiers" "--branche"; do
  total=$((total + 1))
  # shellcheck disable=SC2086  # découpage voulu des options
  if "$script" $args >/dev/null 2>&1 </dev/null; then
    echo "ECHEC arguments « $args » acceptés"
    echecs=$((echecs + 1))
  else
    echo "ok    arguments « $args » refusés"
  fi
done

echo "$((total - echecs))/$total cas réussis."
[ "$echecs" -eq 0 ]
