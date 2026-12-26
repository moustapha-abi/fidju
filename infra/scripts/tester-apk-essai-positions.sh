#!/usr/bin/env bash
# Essai des deux contrôles de l'APK chauffeur d'essai des positions (issue #762) : validation de
# l'intervalle (valeurs acceptées et refusées), puis controler-apk-essai-positions.py sur le dépôt
# tel quel (doit réussir) et sur des copies altérées (doit échouer). Aucune compilation.
set -euo pipefail

ici="$(cd "$(dirname "$0")" && pwd)"
racine="$(cd "$ici/../.." && pwd)"
valider="$ici/valider-intervalle-positions.sh"
controler="$ici/controler-apk-essai-positions.py"
reglage="FIDJU_DRIVER_POSITION_CONFIG_REFRESH_SECONDS"
echecs=0

attendre() { # attendre <réussite|refus> <libellé> <commande...>
  local voulu="$1" libelle="$2" obtenu=réussite
  shift 2
  "$@" >/dev/null 2>&1 || obtenu=refus
  if [ "$obtenu" = "$voulu" ]; then
    echo "ok : $libelle : $obtenu"
  else
    echo "KO : $libelle : $obtenu, attendu : $voulu"
    echecs=$((echecs + 1))
  fi
}

for v in 1 30 999999999; do
  attendre réussite "intervalle « $v »" env INTERVALLE_SECONDES="$v" "$valider"
done
# shellcheck disable=SC2016 # $(id) est volontairement littéral : valeur hostile à refuser.
for v in "" 0 00 030 -1 +5 1.5 1e3 30s abc " 30" "30 " 1000000000 $'30\n1' '$(id)'; do
  attendre refus "intervalle « ${v//$'\n'/\\n} »" env INTERVALLE_SECONDES="$v" "$valider"
done
attendre refus "intervalle absent" env -u INTERVALLE_SECONDES "$valider"

travail="$(mktemp -d)"
trap 'rm -rf -- "$travail"' EXIT
copie() { # copie <nom> : copie neuve des workflows, rend sa racine
  mkdir -p "$travail/$1/.github"
  cp -R "$racine/.github/workflows" "$travail/$1/.github/workflows"
  printf '%s' "$travail/$1"
}
alterer() { # alterer <fichier> <expression sed> : échoue si rien ne change
  cp "$1" "$1.avant"
  sed -i "$2" "$1"
  if cmp -s "$1" "$1.avant"; then
    echo "KO : altération sans effet sur $(basename "$1")"
    exit 1
  fi
  rm "$1.avant"
}
essai=".github/workflows/apk-chauffeur-essai-positions.yml"

attendre réussite "dépôt tel quel" python3 "$controler" "$racine"

c="$(copie publie)"
alterer "$c/.github/workflows/mobile.yml" "s/--dart-define=FIDJU_RECETTE_MISE_EN_SERVICE=true/&\n              --dart-define=$reglage=30/"
attendre refus "réglage des positions dans l'APK publié" python3 "$controler" "$c"

c="$(copie manque)"
alterer "$c/$essai" '/--dart-define=FIDJU_DRIVER_REDIRECT_URI=/d'
attendre refus "réglage de recette oublié dans l'essai" python3 "$controler" "$c"

c="$(copie derive)"
alterer "$c/.github/workflows/mobile.yml" 's#FIDJU_API_BASE_URL: https://recette.fidju.sn$#FIDJU_API_BASE_URL: https://autre.invalid#'
attendre refus "adresse de recette changée d'un seul côté" python3 "$controler" "$c"

c="$(copie declencheur)"
alterer "$c/.github/workflows/apk-recette.yml" "s/workflows: \[Mobile\]/workflows: [Mobile, \"APK chauffeur d'essai (positions)\"]/"
attendre refus "publication déclenchée par l'essai" python3 "$controler" "$c"

# Listes fermées : chaque altération du workflow d'essai doit être refusée.
refuser_essai() { # refuser_essai <nom> <libellé> <expression sed>
  local c
  c="$(copie "$1")"
  alterer "$c/$essai" "$3"
  attendre refus "$2" python3 "$controler" "$c"
}
refuser_essai environnement "environnement « recette »" 's/^      name: recette-signature$/      name: recette/'
refuser_essai hote "secret RECETTE_HOST" 's/secrets\.SIGNATURE_RECETTE_KEYSTORE_PASSWORD/secrets.RECETTE_HOST/'
refuser_essai crochets "secret lu par secrets['…']" "s/secrets\.SIGNATURE_RECETTE_KEYSTORE_B64/secrets['RECETTE_SSH_KEY']/"
refuser_essai ecriture "permission « contents: write »" 's/^      contents: read$/      contents: write/'
refuser_essai tout "permissions « write-all »" 's/^permissions: {}$/permissions: write-all/'
refuser_essai actions "« actions: write » hors du job de nettoyage" '0,/^      contents: read$/s//      actions: write/'
refuser_essai declencheur2 "second déclencheur (push)" 's/^on:$/on:\n  push:/'

[ "$echecs" -eq 0 ] || { echo "$echecs essai(s) en échec." >&2; exit 1; }
echo "Tous les essais passent."
