#!/usr/bin/env bash
# Essai de infra/scripts/signer-apk-recette.sh avec une clé JETABLE, fabriquée ici et détruite en
# fin d'essai : aucune vraie clé, aucun secret, aucun réseau, aucun Docker.
#
# Outils requis : keytool (JDK), apksigner, zipalign, aapt (version 1, qui sait assembler un APK
# minimal) et un android.jar. Sur Ubuntu : paquets apksigner, aapt, zipalign, libandroid-23-java
# (android.jar dans /usr/lib/android-sdk/platforms/android-23/). Remplacements possibles :
# FIDJU_TEST_ANDROID_JAR, FIDJU_TEST_APKSIGNER, FIDJU_TEST_ZIPALIGN, FIDJU_TEST_AAPT.
#
# Deux modes pour le script essayé : par défaut les outils du PATH ; avec FIDJU_BUILD_TOOLS_VERSION (ou
# FIDJU_BUILD_TOOLS_DIR) posé, les build-tools du SDK Android, dont aapt2, comme en vraie signature.
set -euo pipefail

ici="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
script="$ici/signer-apk-recette.sh"
essai="$(mktemp -d)"
trap 'rm -rf "$essai"' EXIT

# Outils de l'essai lui-même (fabriquer de faux APK, lire leurs signatures) : toujours ceux du PATH.
T_APKSIGNER="${FIDJU_TEST_APKSIGNER:-$(command -v apksigner || true)}"
T_ZIPALIGN="${FIDJU_TEST_ZIPALIGN:-$(command -v zipalign || true)}"
T_AAPT="${FIDJU_TEST_AAPT:-$(command -v aapt || true)}"
jar="${FIDJU_TEST_ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
for o in "$T_APKSIGNER" "$T_ZIPALIGN" "$T_AAPT" "$jar" "$(command -v keytool || true)"; do
  if [ -z "$o" ] || [ ! -e "$o" ]; then echo "Outil manquant pour l'essai (voir l'en-tête du script)." >&2; exit 2; fi
done
[ "$(basename "$T_AAPT")" != aapt2 ] || { echo "aapt (version 1) requis pour fabriquer les APK d'essai." >&2; exit 2; }
# Outils du script essayé : ceux du SDK si FIDJU_BUILD_TOOLS_VERSION ou FIDJU_BUILD_TOOLS_DIR est posé
# (comme dans apk-recette.yml : apksigner, zipalign et aapt2 des build-tools), sinon ceux du PATH.
if [ -n "${FIDJU_BUILD_TOOLS_VERSION:-}" ] || [ -n "${FIDJU_BUILD_TOOLS_DIR:-}" ]; then
  unset FIDJU_APKSIGNER FIDJU_ZIPALIGN FIDJU_AAPT
  echo "Mode outils du SDK : build-tools ${FIDJU_BUILD_TOOLS_DIR:-$FIDJU_BUILD_TOOLS_VERSION}."
else
  export FIDJU_APKSIGNER="$T_APKSIGNER" FIDJU_ZIPALIGN="$T_ZIPALIGN" FIDJU_AAPT="$T_AAPT"
  echo "Mode outils du PATH (apksigner, zipalign, aapt)."
fi

mdp="Essai-$(openssl rand -hex 8)"      # mot de passe jetable, cherché ensuite dans toutes les sorties
export FIDJU_SIGNATURE_KEYSTORE_PASSWORD="$mdp"

# --- Fabrication : une clé de recette jetable, une clé « de débogage » et un faux APK -----------------
cle() { # cle <fichier> <mot de passe> ; alias fidju-recette, mêmes choix que la fiche
  keytool -genkeypair -keystore "$1" -storetype PKCS12 -alias fidju-recette -keyalg RSA -keysize 2048 \
    -sigalg SHA256withRSA -validity 30 -dname "CN=FIDJU essai jetable" -storepass "$2" -keypass "$2" >/dev/null 2>&1
}
cle "$essai/recette.p12" "$mdp"
cle "$essai/autre.p12" "$mdp"
cle "$essai/debug.p12" "$mdp"
b64_recette="$(base64 -w0 "$essai/recette.p12")"
b64_autre="$(base64 -w0 "$essai/autre.p12")"
empreinte() { # empreinte d'un APK signé, lue par apksigner
  "$T_APKSIGNER" verify --print-certs "$1" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}
cert_de() { # empreinte du certificat d'un magasin
  keytool -list -keystore "$1" -storepass "$mdp" 2>/dev/null | sed -n 's/^Certificate fingerprint (SHA-256): //p' | tr -d ':' | tr 'A-F' 'a-f'
}
attendue="$(cert_de "$essai/recette.p12")"
[[ "$attendue" =~ ^[0-9a-f]{64}$ ]] || { echo "ÉCHEC : empreinte du magasin jetable illisible." >&2; exit 1; }

SERVICE_ORIGINE="service original"
command -v zip >/dev/null || { echo "zip requis pour fabriquer les APK d'essai." >&2; exit 2; }
faux_apk() { # faux_apk <sortie> <paquet> <contenu> [<service> [<nom de ressource>]] : APK signé par la clé de « débogage », comme celui de Mobile
  local sortie="$1" paquet="$2" contenu="$3" service="${4:-$SERVICE_ORIGINE}" ressource="${5:-nom avec espace.txt}" d
  d="$(mktemp -d -p "$essai")"
  mkdir "$d/assets"
  printf '%s' "$contenu" >"$d/assets/donnee.txt"
  printf '%s' "$contenu" >"$d/assets/$ressource"
  mkdir -p "$d/META-INF/services"
  printf '%s' "$service" >"$d/META-INF/services/x.Y"
  cat >"$d/AndroidManifest.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$paquet" android:versionCode="1" android:versionName="1">
<uses-sdk android:minSdkVersion="23" android:targetSdkVersion="23"/>
<application android:label="essai" android:debuggable="true"/>
</manifest>
XML
  "$T_AAPT" package -f -M "$d/AndroidManifest.xml" -A "$d/assets" -I "$jar" -F "$d/brut.apk" >/dev/null
  (cd "$d" && zip -q "brut.apk" META-INF/services/x.Y) # fichier de META-INF autre qu'une signature
  "$T_APKSIGNER" sign --ks "$essai/debug.p12" --ks-pass "env:FIDJU_SIGNATURE_KEYSTORE_PASSWORD" \
    --ks-key-alias fidju-recette --key-pass "env:FIDJU_SIGNATURE_KEYSTORE_PASSWORD" --out "$sortie" "$d/brut.apk" >/dev/null 2>&1
}
faux_apk "$essai/chauffeur-v1.apk" sn.fidju.chauffeur "version 1"
faux_apk "$essai/chauffeur-v2.apk" sn.fidju.chauffeur "version 2, autre contenu"
faux_apk "$essai/passager.apk" sn.fidju.passager "version 1"
faux_apk "$essai/chauffeur-service.apk" sn.fidju.chauffeur "version 1" "service MODIFIÉ"
faux_apk "$essai/chauffeur-nom.apk" sn.fidju.chauffeur "version 1" "$SERVICE_ORIGINE" "nom autre espace.txt"

# --- Outils d'essai -----------------------------------------------------------------------------------
journal="$essai/journal.txt"
lancer() { # lancer <env...> -- <commande...> : sortie complète gardée dans $journal
  env "$@" >"$journal" 2>&1
}
signer_avec() { # signer_avec <b64> <empreinte> <entrée> <sortie> [variables supplémentaires]
  local b64="$1" emp="$2" entree="$3" sortie="$4"; shift 4
  mkdir -p "$essai/tmp"
  lancer FIDJU_SIGNATURE_KEYSTORE_B64="$b64" FIDJU_SIGNATURE_CERT_SHA256="$emp" FIDJU_SIGNATURE_TMP="$essai/tmp" \
    "$@" "$script" signer "$entree" "$sortie"
}
pas_de_secret_dans_la_sortie() {
  if grep -qF -- "$mdp" "$journal" || grep -qF -- "${b64_recette:0:40}" "$journal"; then
    echo "ÉCHEC : un secret figure dans la sortie ($1)." >&2; exit 1
  fi
}
doit_reussir() {
  local nom="$1"; shift
  "$@" || { echo "ÉCHEC : $nom (code de sortie non nul)" >&2; cat "$journal" >&2; exit 1; }
  pas_de_secret_dans_la_sortie "$nom"
  echo "ok : $nom"
}
doit_echouer() { # doit_echouer <nom> <message attendu dans la sortie> <commande...> ; rien n'est écrit
  local nom="$1" motif="$2"; shift 2
  rm -f "$essai/sortie.apk"
  if "$@"; then echo "ÉCHEC : $nom (accepté à tort)" >&2; exit 1; fi
  grep -q -- "$motif" "$journal" || { echo "ÉCHEC : $nom (message attendu « $motif » absent)" >&2; cat "$journal" >&2; exit 1; }
  [ ! -e "$essai/sortie.apk" ] || { echo "ÉCHEC : $nom (APK écrit malgré l'échec)" >&2; exit 1; }
  pas_de_secret_dans_la_sortie "$nom"
  echo "ok : $nom"
}
sans_reste() { # le dossier de travail ne garde ni magasin ni intermédiaire
  [ -z "$(ls -A "$essai/tmp")" ] || { echo "ÉCHEC : fichiers laissés dans le dossier de travail : $(ls "$essai/tmp")" >&2; exit 1; }
}

# --- Cas ----------------------------------------------------------------------------------------------
doit_reussir "signature réussie" signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
[ "$(empreinte "$essai/sortie.apk")" = "$attendue" ] || { echo "ÉCHEC : l'APK signé n'a pas le certificat attendu." >&2; exit 1; }
[ "$(empreinte "$essai/chauffeur-v1.apk")" != "$attendue" ] || { echo "ÉCHEC : l'entrée avait déjà la clé de recette." >&2; exit 1; }
"$T_ZIPALIGN" -c 4 "$essai/sortie.apk" || { echo "ÉCHEC : APK signé non aligné." >&2; exit 1; }
sans_reste
echo "ok : certificat attendu, APK aligné, aucun reste dans le dossier de travail"

doit_reussir "empreinte saisie avec « : » et en majuscules" \
  signer_avec "$b64_recette" "$(printf '%s' "$attendue" | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//')" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"

mauvaise="$(printf '%064d' 0)"
doit_echouer "empreinte différente refusée" "empreinte du certificat" \
  signer_avec "$b64_recette" "$mauvaise" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
sans_reste
doit_echouer "empreinte d'une autre clé refusée" "empreinte du certificat" \
  signer_avec "$b64_autre" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
doit_echouer "empreinte trop courte refusée" "empreinte attendue illisible" \
  signer_avec "$b64_recette" "${attendue:0:63}" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
doit_echouer "empreinte non hexadécimale refusée" "empreinte attendue illisible" \
  signer_avec "$b64_recette" "${attendue:0:60}ZZZZ" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
doit_echouer "empreinte absente refusée" "empreinte attendue illisible\|absente" \
  signer_avec "$b64_recette" "" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"

doit_echouer "magasin de clés absent refusé" "secret du magasin de clés absent" \
  signer_avec "" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
doit_echouer "mot de passe absent refusé" "secret du mot de passe absent" \
  signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk" FIDJU_SIGNATURE_KEYSTORE_PASSWORD=
doit_echouer "base64 invalide refusé" "base64 valide" \
  signer_avec "pas du base64 !!" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk"
doit_echouer "mot de passe faux refusé" "signature refusée" \
  signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk" FIDJU_SIGNATURE_KEYSTORE_PASSWORD=faux-mot-de-passe
sans_reste
doit_echouer "alias inconnu refusé" "signature refusée" \
  signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk" FIDJU_SIGNATURE_KEY_ALIAS=inconnu
doit_echouer "APK d'un autre paquet refusé" "n'est pas le paquet sn.fidju.chauffeur" \
  signer_avec "$b64_recette" "$attendue" "$essai/passager.apk" "$essai/sortie.apk"
doit_echouer "outils non choisis refusés" "FIDJU_BUILD_TOOLS_DIR non défini" \
  signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk" FIDJU_APKSIGNER= FIDJU_ZIPALIGN= FIDJU_AAPT= FIDJU_BUILD_TOOLS_VERSION= FIDJU_BUILD_TOOLS_DIR=
doit_echouer "version de build-tools absente du SDK refusée" "build-tools 0.0.0 absent" \
  signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/sortie.apk" FIDJU_BUILD_TOOLS_DIR= FIDJU_BUILD_TOOLS_VERSION=0.0.0 ANDROID_HOME="$essai"
echo "ok : l'APK signé n'a jamais été écrit après un échec"

# Deux versions signées avec la même clé : même certificat, contenus différents.
signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v1.apk" "$essai/signe-v1.apk"
signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-v2.apk" "$essai/signe-v2.apk"
[ "$(empreinte "$essai/signe-v1.apk")" = "$(empreinte "$essai/signe-v2.apk")" ] || { echo "ÉCHEC : deux versions, deux certificats." >&2; exit 1; }
! cmp -s "$essai/signe-v1.apk" "$essai/signe-v2.apk" || { echo "ÉCHEC : les deux versions sont identiques." >&2; exit 1; }
echo "ok : deux versions signées avec la même clé ont le même certificat (mise à jour possible sans désinstaller)"

# Contrôle seul (celui de « publier »).
verifier() { lancer FIDJU_SIGNATURE_CERT_SHA256="$1" "$script" verifier "${@:2}"; }
doit_reussir "contrôle d'un APK signé, contenu identique à la source" verifier "$attendue" "$essai/signe-v1.apk" "$essai/chauffeur-v1.apk"
# META-INF/services/x.Y (hors fichiers de signature de la racine de META-INF/) fait partie du contenu :
# modifié, même signé par la bonne clé, il est refusé ; le cas normal (présent, identique) passe plus haut.
unzip -l "$essai/signe-v1.apk" | grep 'META-INF/services/x.Y' >/dev/null || { echo "ÉCHEC : META-INF/services/x.Y retiré par la signature." >&2; exit 1; }
signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-service.apk" "$essai/signe-service.apk"
doit_echouer "contrôle : META-INF/services modifié refusé" "diffère" verifier "$attendue" "$essai/signe-service.apk" "$essai/chauffeur-v1.apk"
signer_avec "$b64_recette" "$attendue" "$essai/chauffeur-nom.apk" "$essai/signe-nom.apk"
doit_echouer "contrôle : nom d'entrée avec espace différent refusé" "diffère" verifier "$attendue" "$essai/signe-nom.apk" "$essai/chauffeur-v1.apk"
doit_echouer "contrôle : contenu d'une autre version refusé" "diffère" verifier "$attendue" "$essai/signe-v2.apk" "$essai/chauffeur-v1.apk"
doit_echouer "contrôle : APK signé par la clé de débogage refusé" "empreinte du certificat" verifier "$attendue" "$essai/chauffeur-v1.apk"
doit_echouer "contrôle : empreinte différente refusée" "empreinte du certificat" verifier "$mauvaise" "$essai/signe-v1.apk"
cp "$essai/signe-v1.apk" "$essai/abime.apk"
printf 'x' | dd of="$essai/abime.apk" bs=1 seek=300 conv=notrunc 2>/dev/null
doit_echouer "contrôle : APK altéré refusé" "signature de l'APK invalide\|paquet" verifier "$attendue" "$essai/abime.apk"
# Deux signataires : refusé. Fixture à part : mots de passe jetables en clair (« pass: »), car
# apksigner 31 ne lit pas « env: » après --next-signer ; v3 désactivé, qui exige une lignée de clés.
keytool -genkeypair -keystore "$essai/second.p12" -storetype PKCS12 -alias second -keyalg RSA -keysize 2048 \
  -validity 30 -dname "CN=FIDJU essai second" -storepass "$mdp" -keypass "$mdp" >/dev/null 2>&1
"$T_APKSIGNER" sign --ks "$essai/recette.p12" --ks-pass "pass:$mdp" --ks-key-alias fidju-recette --key-pass "pass:$mdp" \
  --next-signer --ks "$essai/second.p12" --ks-pass "pass:$mdp" --ks-key-alias second --key-pass "pass:$mdp" \
  --v3-signing-enabled false --out "$essai/deux.apk" "$essai/chauffeur-v1.apk" >/dev/null 2>&1
doit_echouer "contrôle : deux signataires refusés" "un seul signataire\|signature de l'APK invalide" verifier "$attendue" "$essai/deux.apk"
doit_echouer "contrôle : APK d'un autre paquet refusé" "au lieu de" verifier "$attendue" "$essai/passager.apk"

echo "Tous les essais de signer-apk-recette.sh ont réussi."
