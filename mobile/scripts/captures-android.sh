#!/usr/bin/env bash
# FIDJU — capture de l'écran d'accueil d'une app sur un émulateur Android déjà
# démarré (issue #55). Lancé par .github/workflows/mobile-captures.yml, dans
# l'étape reactivecircus/android-emulator-runner ; utilisable en local avec un
# émulateur ouvert et l'APK de débogage compilé.
#
# Usage : captures-android.sh <paquet> <apk> <sortie.png> <portrait|paysage>
#   exemple : captures-android.sh sn.fidju.passager \
#     mobile/passager/build/app/outputs/flutter-apk/app-debug.apk \
#     captures/passager-android.png portrait
#
# Étapes : installation de l'APK, langue de l'app en français, lancement de
# l'activité principale, attente du premier rendu Flutter, capture
# (adb exec-out screencap -p), puis contrôle du PNG (non vide, signature,
# orientation).
set -euo pipefail

if [ "$#" -ne 4 ]; then
  echo "Usage : $0 <paquet> <apk> <sortie.png> <portrait|paysage>" >&2
  exit 2
fi

paquet="$1"
apk="$2"
sortie="$3"
orientation="$4"
activite="$paquet/.MainActivity"
attente_signal=60 # secondes d'attente du signal de premier rendu
attente_max=180   # secondes d'attente au plus avant l'échec
intervalle=2      # secondes entre deux captures pendant l'attente

case "$orientation" in
  portrait | paysage) ;;
  *)
    echo "::error::Orientation inconnue : $orientation (portrait ou paysage)."
    exit 2
    ;;
esac

if [ ! -s "$apk" ]; then
  echo "::error::APK introuvable ou vide : $apk"
  exit 1
fi

if command -v adb >/dev/null 2>&1; then
  adb="adb"
elif [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
  adb="$ANDROID_HOME/platform-tools/adb"
else
  echo "::error::adb introuvable (PATH ou \$ANDROID_HOME/platform-tools)."
  exit 1
fi

travail="$(mktemp -d)"
trap 'rm -rf "$travail"' EXIT

echec() {
  echo "::error::$1"
  echo "----- journal de l'appareil (logcat, 400 dernières lignes) -----"
  "$adb" logcat -d -t 400 || true
  exit 1
}

propriete() {
  "$adb" shell getprop "$1" | tr -d '\r'
}

"$adb" wait-for-device
until [ "$(propriete sys.boot_completed)" = "1" ]; do
  sleep 2
done
echo "Appareil : $(propriete ro.product.model), Android $(propriete ro.build.version.release) (API $(propriete ro.build.version.sdk))."

# Écran allumé et déverrouillé ; barre d'état figée (mode démo) pour des
# captures propres. Facultatif : un échec ne bloque pas la capture.
"$adb" shell input keyevent KEYCODE_WAKEUP || true
"$adb" shell wm dismiss-keyguard || true
if ! {
  "$adb" shell settings put global sysui_demo_allowed 1 \
    && "$adb" shell am broadcast -a com.android.systemui.demo -e command enter \
    && "$adb" shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200 \
    && "$adb" shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false \
    && "$adb" shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
} >/dev/null 2>&1; then
  echo "::warning::Mode démo de la barre d'état indisponible : barre d'état réelle sur la capture."
fi

# Dialogues d'erreur du système (« System UI isn't responding », etc.) :
# fréquents juste après le démarrage d'un émulateur logiciel ; ils se
# superposeraient à la capture. On les masque quand Android le permet, et la
# boucle de capture vérifie de toute façon que l'app a le focus.
"$adb" shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true

echo "Installation de $apk"
"$adb" install -r -t -g "$apk"

# Langue de l'app en français (langue par app, Android 13 et plus). Sans ce
# réglage, l'app suit la langue de l'appareil, avec repli sur le français.
if "$adb" shell cmd locale set-app-locales "$paquet" --locales fr-FR >/dev/null 2>&1; then
  echo "Langue de l'app : $("$adb" shell cmd locale get-app-locales "$paquet" 2>/dev/null | tr -d '\r')"
else
  echo "::warning::Langue par app non réglée : l'app suit la langue de l'appareil, avec repli sur le français."
fi

"$adb" logcat -c || true
echo "Lancement de $activite"
lancement="$("$adb" shell am start -W -n "$activite" | tr -d '\r')" || true
echo "$lancement"
# « Status: timeout » : l'activité a démarré mais n'a pas signalé son premier
# affichage dans le délai d'« am start -W » (premier rendu lent sous
# l'émulateur logiciel). Ce n'est pas un échec : la boucle ci-dessous vérifie
# que l'app tourne et attend son premier rendu.
case "$lancement" in
  *"Status: ok"*) ;;
  *"Status: timeout"*)
    echo "::warning::Lancement de $activite plus lent que le délai d'am start -W : attente du premier rendu." ;;
  *) echec "Lancement de $activite en échec." ;;
esac

# Premier rendu : FlutterActivity appelle reportFullyDrawn() au premier rendu
# de l'interface Flutter (Android 10 et plus), ce qui écrit « Fully drawn » dans
# le journal du système. On attend ce signal puis deux captures identiques
# d'affilée (écran stable). Repli, si le signal n'arrive pas dans les
# ${attente_signal} s : trois captures identiques d'affilée, avec un
# avertissement.
courante="$travail/courante.png"
debut=$SECONDS
rendu=false
precedente=""
stables=0
derniere_relance=$SECONDS
while :; do
  ecoule=$((SECONDS - debut))
  if [ -z "$("$adb" shell pidof "$paquet" | tr -d '\r')" ]; then
    echec "L'app $paquet s'est arrêtée après le lancement."
  fi
  # Fenêtre au premier plan : si ce n'est pas l'app (dialogue « … isn't
  # responding », panneau du système), on le ferme et on recommence le
  # décompte des captures identiques.
  focus="$("$adb" shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus' || true)"
  if [[ "$focus" != *"$paquet"* ]]; then
    echo "Fenêtre au premier plan autre que l'app : ${focus:-inconnue}."
    "$adb" shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
    # Retour seulement sur un dialogue « ne répond pas » (équivaut à
    # « Attendre ») : sur une autre fenêtre, il pourrait fermer l'app.
    if [[ "$focus" == *"Not Responding"* ]]; then
      "$adb" shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
    else
      # Autre fenêtre (lanceur, panneau du système) : l'activité, lancée
      # pendant que le système se stabilisait, n'est pas passée au premier
      # plan. On la relance, au plus toutes les 10 s.
      if [ $((SECONDS - derniere_relance)) -ge 10 ]; then
        echo "Relance de $activite."
        "$adb" shell am start -n "$activite" >/dev/null 2>&1 || true
        derniere_relance=$SECONDS
      fi
    fi
    precedente=""
    stables=0
    if [ "$ecoule" -ge "$attente_max" ]; then
      echec "L'app $paquet n'a pas le focus après ${attente_max} s."
    fi
    sleep "$intervalle"
    continue
  fi
  if [ "$rendu" = false ]; then
    "$adb" logcat -d >"$travail/logcat.txt" 2>/dev/null || true
    if grep -q "Fully drawn $paquet" "$travail/logcat.txt"; then
      rendu=true
      precedente=""
      stables=0
      echo "Premier rendu Flutter signalé après ${ecoule} s."
    fi
  fi
  "$adb" exec-out screencap -p >"$courante" || echec "screencap en échec."
  empreinte="$(cksum <"$courante")"
  if [ -n "$precedente" ] && [ "$empreinte" = "$precedente" ]; then
    stables=$((stables + 1))
  else
    stables=0
  fi
  precedente="$empreinte"
  if [ "$rendu" = true ] && [ "$stables" -ge 1 ]; then
    break
  fi
  if [ "$rendu" = false ] && [ "$ecoule" -ge "$attente_signal" ] && [ "$stables" -ge 2 ]; then
    echo "::warning::Signal « Fully drawn » absent après ${ecoule} s : capture prise sur écran stable, à vérifier à l'œil."
    break
  fi
  if [ "$ecoule" -ge "$attente_max" ]; then
    echec "Pas d'écran stable de $paquet après ${attente_max} s."
  fi
  sleep "$intervalle"
done

mkdir -p "$(dirname "$sortie")"
mv "$courante" "$sortie"

# Contrôles du fichier : non vide, signature PNG, orientation attendue
# (largeur et hauteur lues dans l'en-tête IHDR, octets 16 à 23).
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
if [ "$orientation" = paysage ] && [ "$largeur" -le "$hauteur" ]; then
  echo "::error::$sortie en ${largeur}x${hauteur} : paysage attendu."
  exit 1
fi
if [ "$orientation" = portrait ] && [ "$largeur" -ge "$hauteur" ]; then
  echo "::error::$sortie en ${largeur}x${hauteur} : portrait attendu."
  exit 1
fi
echo "Capture : $sortie (${largeur}x${hauteur}, $(wc -c <"$sortie") octets)."

# App passager : après la capture d'accueil (pour ne pas charger l'émulateur
# pendant qu'elle est prise), le même passage produit les captures de la galerie
# de composants du socle (mobile/shared, issue #281), en fichiers galerie-*.png
# à côté de la capture d'accueil (artefact captures-accueil).
if [ "$paquet" = "sn.fidju.passager" ] && [ -f mobile/shared/test/fidju_gallery_test.dart ]; then
  bash "$(dirname "$0")/captures-galerie.sh" docs/design/captures/2026-11-22-mobile-socle-charte "$(dirname "$sortie")"
fi
