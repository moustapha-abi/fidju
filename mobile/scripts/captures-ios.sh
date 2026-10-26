#!/usr/bin/env bash
# FIDJU — capture de l'écran d'accueil de l'app passager sur un simulateur
# iPhone (issue #55). Lancé par .github/workflows/mobile-captures.yml sur
# macOS ; utilisable en local sur un Mac avec Xcode, après
# `flutter build ios --simulator --debug`.
#
# Usage : captures-ios.sh <Runner.app> <sortie.png>
#   exemple : captures-ios.sh mobile/passager/build/ios/iphonesimulator/Runner.app \
#     captures/passager-ios.png
#
# Étapes : choix d'un simulateur iPhone disponible (runtime iOS le plus récent,
# lu dans `xcrun simctl list -j`), démarrage, langue en français, installation,
# lancement, attente d'un écran stable, capture (simctl io screenshot), puis
# contrôle du PNG (non vide, signature, portrait).
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "Usage : $0 <Runner.app> <sortie.png>" >&2
  exit 2
fi

app="$1"
sortie="$2"
attente_min=15 # secondes après le lancement avant d'accepter une capture
attente_max=180
intervalle=3

if [ ! -d "$app" ] || [ ! -f "$app/Info.plist" ]; then
  echo "::error::Application introuvable : $app (lancer flutter build ios --simulator --debug)."
  exit 1
fi
bundle="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Info.plist")"
echo "Identifiant de l'app : $bundle"

travail="$(mktemp -d)"
trap 'rm -rf "$travail"' EXIT

# Choix du simulateur : un iPhone disponible du runtime iOS le plus récent ;
# de préférence le modèle de base (« iPhone 16 » plutôt que « iPhone 16 Pro Max »).
xcrun simctl list -j devices available >"$travail/simulateurs.json"
choix="$(python3 - "$travail/simulateurs.json" <<'PY'
import json
import re
import sys

with open(sys.argv[1], encoding="utf-8") as f:
    runtimes = json.load(f)["devices"]

def version(runtime):
    m = re.search(r"\.iOS-(\d+)-(\d+)(?:-(\d+))?$", runtime)
    return tuple(int(x or 0) for x in m.groups()) if m else None

candidats = []
for runtime, appareils in runtimes.items():
    v = version(runtime)
    if v is None or v < (15, 0, 0):
        continue
    for a in appareils:
        if a.get("isAvailable", True) and a["name"].startswith("iPhone"):
            base = re.fullmatch(r"iPhone \d+", a["name"]) is not None
            candidats.append((v, base, a["name"], a["udid"]))

if not candidats:
    sys.exit(1)
# Runtime le plus récent, puis modèle de base, puis ordre alphabétique.
candidats.sort(key=lambda c: (tuple(-x for x in c[0]), not c[1], c[2]))
v, _, nom, udid = candidats[0]
print(udid, ".".join(str(x) for x in v[:2]), nom)
PY
)" || {
  echo "::error::Aucun simulateur iPhone disponible (iOS 15 ou plus) dans xcrun simctl list."
  cat "$travail/simulateurs.json"
  exit 1
}
read -r udid version_ios nom <<<"$choix"
echo "Simulateur : $nom (iOS $version_ios), $udid"

# Démarrage (sans erreur s'il tourne déjà), puis attente de la fin du démarrage.
xcrun simctl boot "$udid" 2>/dev/null || true
xcrun simctl bootstatus "$udid" -b

# Langue et région françaises pour tout le simulateur, et à nouveau en
# arguments de lancement de l'app (pris en compte sans redémarrage).
xcrun simctl spawn "$udid" defaults write -g AppleLanguages -array fr-FR
xcrun simctl spawn "$udid" defaults write -g AppleLocale -string fr_FR

# Barre d'état figée pour des captures propres (facultatif).
xcrun simctl status_bar "$udid" override --time 12:00 --batteryState charged \
  --batteryLevel 100 >/dev/null 2>&1 \
  || echo "::warning::Barre d'état du simulateur non figée."

echo "Installation de $app"
xcrun simctl install "$udid" "$app"
echo "Lancement de $bundle"
lancement="$(xcrun simctl launch "$udid" "$bundle" -AppleLanguages "(fr-FR)" -AppleLocale fr_FR)"
echo "$lancement"
# simctl launch répond « <identifiant>: <pid> » ; le processus de l'app tourne
# sur le Mac lui-même, ce qui permet de vérifier qu'il reste en vie.
pid="${lancement##*: }"
case "$pid" in
  '' | *[!0-9]*)
    echo "::error::Numéro de processus illisible dans la réponse de simctl launch : $lancement"
    exit 1
    ;;
esac

# Pas de signal de premier rendu côté simulateur : on attend au moins
# ${attente_min} s, puis trois captures identiques d'affilée (écran stable).
courante="$travail/courante.png"
debut=$SECONDS
precedente=""
stables=0
while :; do
  ecoule=$((SECONDS - debut))
  if ! kill -0 "$pid" 2>/dev/null; then
    echo "::error::L'app $bundle (processus $pid) s'est arrêtée après le lancement."
    xcrun simctl spawn "$udid" log show --last 3m --style compact \
      --predicate 'process == "Runner"' >"$travail/journal.txt" 2>&1 || true
    tail -n 200 "$travail/journal.txt"
    exit 1
  fi
  xcrun simctl io "$udid" screenshot --type=png "$courante" >/dev/null 2>&1 || {
    echo "::error::Capture du simulateur en échec."
    exit 1
  }
  empreinte="$(cksum <"$courante")"
  if [ -n "$precedente" ] && [ "$empreinte" = "$precedente" ]; then
    stables=$((stables + 1))
  else
    stables=0
  fi
  precedente="$empreinte"
  if [ "$ecoule" -ge "$attente_min" ] && [ "$stables" -ge 2 ]; then
    break
  fi
  if [ "$ecoule" -ge "$attente_max" ]; then
    echo "::error::Pas d'écran stable de $bundle après ${attente_max} s."
    exit 1
  fi
  sleep "$intervalle"
done

mkdir -p "$(dirname "$sortie")"
mv "$courante" "$sortie"

# Contrôles du fichier : non vide, signature PNG, portrait (largeur et hauteur
# lues dans l'en-tête IHDR, octets 16 à 23).
if [ ! -s "$sortie" ]; then
  echo "::error::Capture vide : $sortie"
  exit 1
fi
signature="$(od -An -tx1 -N8 "$sortie" | tr -d ' \n')"
if [ "$signature" != "89504e470d0a1a0a" ]; then
  echo "::error::$sortie n'est pas un PNG (signature $signature)."
  exit 1
fi
read -r -a o < <(od -An -tu1 -j16 -N8 "$sortie")
if [ "${#o[@]}" -ne 8 ]; then
  echo "::error::En-tête PNG illisible dans $sortie."
  exit 1
fi
largeur=$(((o[0] << 24) | (o[1] << 16) | (o[2] << 8) | o[3]))
hauteur=$(((o[4] << 24) | (o[5] << 16) | (o[6] << 8) | o[7]))
if [ "$largeur" -ge "$hauteur" ]; then
  echo "::error::$sortie en ${largeur}x${hauteur} : portrait attendu."
  exit 1
fi
echo "Capture : $sortie (${largeur}x${hauteur}, $(wc -c <"$sortie") octets)."
