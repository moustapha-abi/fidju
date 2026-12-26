#!/usr/bin/env bash
# Contrôle de l'intervalle de relecture des réglages saisi au lancement de l'APK chauffeur d'essai
# des positions (issue #762). Lancé avant toute compilation par
# .github/workflows/apk-chauffeur-essai-positions.yml.
#
# Entrée : variable d'environnement INTERVALLE_SECONDES (jamais un argument, jamais interpolée dans
# une commande). Acceptée : un entier décimal strictement positif, sans signe, espace, point, unité
# ni zéro en tête, de 9 chiffres au plus (borne technique, sous celle de l'app). Aucune valeur par
# défaut.
set -euo pipefail

valeur="${INTERVALLE_SECONDES:-}"
if [[ ! "$valeur" =~ ^[1-9][0-9]{0,8}$ ]]; then
  echo "ÉCHEC : intervalle refusé. Attendu : un nombre entier de secondes strictement positif (chiffres seuls, 9 au plus, sans zéro en tête)." >&2
  exit 1
fi
echo "Intervalle accepté : ${valeur} seconde(s)."
