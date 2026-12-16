#!/usr/bin/env bash
# Signature de l'APK chauffeur de recette avec la clé stable de recette (L1-OPS-02a, ADR 0087,
# décision 2). Jamais la clé des stores. Documentation : infra/docs/diffusion-apk-recette.md ;
# mise en service par le titulaire : docs/backlog/actions/recette-signature-apk-chauffeur.md.
#
# Deux commandes :
#   signer-apk-recette.sh signer <apk-entrée> <apk-sortie>
#       re-signe l'APK de débogage compilé par « Mobile » : alignement (zipalign), signature
#       (apksigner), puis contrôle du résultat, comme « verifier ». Sans succès complet, rien n'est
#       écrit à <apk-sortie>.
#   signer-apk-recette.sh verifier <apk> [<apk-source>]
#       contrôle un APK déjà signé : une seule signature valide, certificat à l'empreinte attendue,
#       paquet sn.fidju.chauffeur ; avec <apk-source>, contenu identique à celui de la source
#       (seuls les fichiers de signature à la racine de META-INF/ peuvent différer : MANIFEST.MF, *.SF, *.RSA, *.DSA, *.EC).
#
# Entrées (variables d'environnement, jamais des arguments de commande) :
#   FIDJU_SIGNATURE_CERT_SHA256   empreinte SHA-256 publique attendue du certificat : 64 caractères
#                                 hexadécimaux, avec ou sans « : » (sortie de keytool acceptée).
#   FIDJU_SIGNATURE_KEYSTORE_B64  (signer seulement) magasin de clés PKCS12 encodé en base64. SECRET.
#   FIDJU_SIGNATURE_KEYSTORE_PASSWORD  (signer seulement) mot de passe du magasin et de la clé. SECRET.
#   FIDJU_SIGNATURE_KEY_ALIAS     (optionnel) alias de la clé, « fidju-recette » par défaut.
#   FIDJU_BUILD_TOOLS_DIR         dossier build-tools du SDK Android, choisi explicitement (par
#                                 exemple $ANDROID_HOME/build-tools/35.0.0). Les outils apksigner et
#                                 zipalign, et aapt2 (ou aapt) pour lire le paquet, y sont cherchés.
#                                 À défaut, FIDJU_BUILD_TOOLS_VERSION (par exemple 35.0.0) nomme la
#                                 version à prendre dans $ANDROID_HOME/build-tools.
#                                 FIDJU_APKSIGNER, FIDJU_ZIPALIGN et FIDJU_AAPT remplacent chaque outil
#                                 (essais sur un poste où le SDK complet n'est pas installé).
#   FIDJU_SIGNATURE_TMP           (optionnel) dossier de travail, créé avant l'appel ; sinon mktemp.
#
# Les secrets ne passent que par l'environnement (apksigner les lit par « env: ») : ni argument, ni
# fichier de mot de passe, ni écho. Le magasin déchiffré est écrit en umask 077 et effacé en sortie.
set -euo pipefail

PAQUET_ATTENDU="sn.fidju.chauffeur"
ALIAS="${FIDJU_SIGNATURE_KEY_ALIAS:-fidju-recette}"

echec() { echo "ÉCHEC : $*" >&2; exit 1; }
usage() {
  echo "usage : $0 signer <apk-entrée> <apk-sortie> | $0 verifier <apk> [<apk-source>]" >&2
  exit 2
}

# --- Outils -------------------------------------------------------------------------------------
# Sans FIDJU_BUILD_TOOLS_DIR, la version choisie (FIDJU_BUILD_TOOLS_VERSION, par exemple 35.0.0) est
# cherchée dans le SDK du poste d'exécution : jamais « la plus récente », toujours une version nommée.
if [ -z "${FIDJU_BUILD_TOOLS_DIR:-}" ] && [ -n "${FIDJU_BUILD_TOOLS_VERSION:-}" ]; then
  sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  FIDJU_BUILD_TOOLS_DIR="$sdk/build-tools/$FIDJU_BUILD_TOOLS_VERSION"
  [ -d "$FIDJU_BUILD_TOOLS_DIR" ] ||
    echec "build-tools $FIDJU_BUILD_TOOLS_VERSION absent du SDK ($sdk). Versions présentes : $(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -printf '%f ' 2>/dev/null)."
fi
outil() { # outil <nom> <variable de remplacement>
  local nom="$1" remplacement="${!2:-}"
  if [ -n "$remplacement" ]; then
    printf '%s' "$remplacement"
  elif [ -n "${FIDJU_BUILD_TOOLS_DIR:-}" ]; then
    printf '%s' "${FIDJU_BUILD_TOOLS_DIR}/${nom}"
  else
    echec "FIDJU_BUILD_TOOLS_DIR non défini : le dossier build-tools du SDK doit être choisi explicitement."
  fi
}
APKSIGNER="$(outil apksigner FIDJU_APKSIGNER)"
ZIPALIGN="$(outil zipalign FIDJU_ZIPALIGN)"
if [ -n "${FIDJU_AAPT:-}" ]; then
  AAPT="$FIDJU_AAPT"
elif [ -n "${FIDJU_BUILD_TOOLS_DIR:-}" ]; then
  AAPT="${FIDJU_BUILD_TOOLS_DIR}/aapt2"
else
  AAPT=""
fi
for o in "$APKSIGNER" "$ZIPALIGN" "$AAPT"; do
  [ -x "$o" ] || echec "outil introuvable ou non exécutable : ${o:-aapt2}."
done

# --- Empreinte attendue --------------------------------------------------------------------------
empreinte_attendue() {
  local brute="${FIDJU_SIGNATURE_CERT_SHA256:-}" nette
  [ -n "$brute" ] || echec "FIDJU_SIGNATURE_CERT_SHA256 absente : l'empreinte attendue est obligatoire."
  nette="$(printf '%s' "$brute" | tr -d ':' | tr 'A-F' 'a-f')"
  [[ "$nette" =~ ^[0-9a-f]{64}$ ]] ||
    echec "empreinte attendue illisible : 64 caractères hexadécimaux attendus (SHA-256), avec ou sans « : »."
  printf '%s' "$nette"
}

# --- Lecture d'un APK ----------------------------------------------------------------------------
paquet_de() {
  local sortie
  if [ "$(basename "$AAPT")" = aapt2 ]; then
    sortie="$("$AAPT" dump packagename "$1" 2>/dev/null)" || return 1
    printf '%s' "$sortie" | tail -n 1
  else
    "$AAPT" dump badging "$1" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | sed -n '1p'
  fi
}

# Contenu : CRC et nom COMPLET (espaces compris) de chaque entrée, hors fichiers de signature de la
# RACINE de META-INF/ (MANIFEST.MF, *.SF, *.RSA, *.DSA, *.EC) que la re-signature réécrit. Tout autre
# fichier, dont META-INF/services/*, doit rester identique.
contenu_de() {
  unzip -v "$1" | awk '
    NR > 3 {
      crc = $7; nom = $0
      for (i = 0; i < 7; i++) sub(/^ *[^ ]+ +/, "", nom)
      if (NF < 8 || nom == "") next
      if (nom ~ /^META-INF\/MANIFEST\.MF$/ || nom ~ /^META-INF\/[^\/]+\.(SF|RSA|DSA|EC)$/) next
      print crc, nom
    }' | LC_ALL=C sort
}

verifier() {
  local apk="$1" source="${2:-}" attendue sortie lignes paquet
  [ -s "$apk" ] || echec "APK absent ou vide : $apk."
  attendue="$(empreinte_attendue)"
  paquet="$(paquet_de "$apk")" || paquet=""
  [ "$paquet" = "$PAQUET_ATTENDU" ] || echec "paquet « ${paquet:-illisible} » au lieu de « $PAQUET_ATTENDU »."
  sortie="$("$APKSIGNER" verify --print-certs "$apk" 2>&1)" || {
    echo "$sortie" | sed -n '1,5p' >&2
    echec "signature de l'APK invalide."
  }
  lignes="$(printf '%s\n' "$sortie" | sed -n 's/^Signer #[0-9][0-9]* certificate SHA-256 digest: \([0-9a-f]\{64\}\)$/\1/p')"
  [ "$(printf '%s\n' "$lignes" | grep -c .)" = 1 ] || echec "un seul signataire est attendu, trouvé : $(printf '%s\n' "$lignes" | grep -c .)."
  [ "$lignes" = "$attendue" ] || echec "empreinte du certificat $lignes, attendue $attendue."
  if [ -n "$source" ]; then
    [ "$(contenu_de "$apk")" = "$(contenu_de "$source")" ] ||
      echec "le contenu de l'APK signé diffère de celui de l'APK compilé par Mobile."
  fi
  echo "APK $(basename "$apk") : paquet $PAQUET_ATTENDU, une signature valide, certificat SHA-256 $lignes."
}

signer() {
  local entree="$1" sortie="$2" attendue sortie_sign
  travail="" # global : le piège EXIT s'exécute après le retour de la fonction
  [ -s "$entree" ] || echec "APK d'entrée absent ou vide : $entree."
  attendue="$(empreinte_attendue)" # valide le format avant de toucher aux secrets
  [ -n "${FIDJU_SIGNATURE_KEYSTORE_B64:-}" ] || echec "secret du magasin de clés absent (FIDJU_SIGNATURE_KEYSTORE_B64)."
  [ -n "${FIDJU_SIGNATURE_KEYSTORE_PASSWORD:-}" ] || echec "secret du mot de passe absent (FIDJU_SIGNATURE_KEYSTORE_PASSWORD)."
  [ "$(paquet_de "$entree" || true)" = "$PAQUET_ATTENDU" ] ||
    echec "l'APK d'entrée n'est pas le paquet $PAQUET_ATTENDU."

  umask 077
  if [ -n "${FIDJU_SIGNATURE_TMP:-}" ]; then
    travail="$FIDJU_SIGNATURE_TMP"
    [ -d "$travail" ] || echec "dossier de travail absent : $travail."
  else
    travail="$(mktemp -d)"
  fi
  # Le magasin déchiffré et les fichiers intermédiaires disparaissent quoi qu'il arrive.
  trap 'rm -rf -- "$travail/magasin.p12" "$travail/aligne.apk" "$travail/signe.apk" "$travail/signe.apk.idsig"; [ -n "${FIDJU_SIGNATURE_TMP:-}" ] || rmdir "$travail" 2>/dev/null || true' EXIT

  if ! printf '%s' "$FIDJU_SIGNATURE_KEYSTORE_B64" | base64 -d >"$travail/magasin.p12" 2>/dev/null || [ ! -s "$travail/magasin.p12" ]; then
    echec "le secret du magasin de clés n'est pas du base64 valide."
  fi

  "$ZIPALIGN" -p -f 4 "$entree" "$travail/aligne.apk" >/dev/null || echec "alignement (zipalign) impossible."
  # Mot de passe lu dans l'environnement par apksigner (« env: »), jamais en argument. Le message
  # d'apksigner peut citer le fichier, jamais le mot de passe ; on n'en garde que 3 lignes.
  if ! sortie_sign="$("$APKSIGNER" sign \
    --ks "$travail/magasin.p12" --ks-pass env:FIDJU_SIGNATURE_KEYSTORE_PASSWORD \
    --ks-key-alias "$ALIAS" --key-pass env:FIDJU_SIGNATURE_KEYSTORE_PASSWORD \
    --out "$travail/signe.apk" "$travail/aligne.apk" 2>&1)"; then
    printf '%s\n' "$sortie_sign" | grep -v '^Picked up' | sed -n '1,3p' >&2
    echec "signature refusée (mot de passe, alias « $ALIAS » ou magasin incorrects)."
  fi
  verifier "$travail/signe.apk" "$entree"
  cp -- "$travail/signe.apk" "$sortie.partiel"
  mv -f -- "$sortie.partiel" "$sortie"
  echo "Signé avec la clé de recette, certificat SHA-256 $attendue."
}

case "${1:-}" in
  signer) [ "$#" = 3 ] || usage; signer "$2" "$3" ;;
  verifier) [ "$#" = 2 ] || [ "$#" = 3 ] || usage; verifier "$2" "${3:-}" ;;
  *) usage ;;
esac
