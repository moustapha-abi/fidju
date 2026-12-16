#!/usr/bin/env bash
# Fabrication de tickets ES256 pour les essais de l'extension « ticket passager » (L1-ACC-01, ADR 0077 et 0086).
# Bibliothèque À SOURCER (ne s'exécute pas seule), commune à essai/essayer-ticket.sh et à
# infra/scripts/essayer-connexion-passager.sh : une seule fabrication de ticket, jamais copiée.
#
# Variables à poser avant d'appeler les fonctions :
#   WORK    dossier de travail jetable (0700) : cle-X.pem (privée), cle-X.pub.pem (publique) ; tickets.txt reçoit
#           chaque ticket fabriqué (pour les chercher ensuite dans les journaux) ;
#   ISSUER  valeur de iss attendue par l'extension ; AUD valeur de aud.
# Dépendances : openssl, perl, jq.
# shellcheck shell=bash

nouvel_id() { cat /proc/sys/kernel/random/uuid; }
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
b64url_decode() {
  local s="${1//-/+}"; s="${s//_//}"
  while [ $(( ${#s} % 4 )) -ne 0 ]; do s="${s}="; done
  printf '%s' "$s" | openssl base64 -d -A 2>/dev/null
}
maintenant() { date +%s; }

# nouvelle_cle_ec NOM : paire P-256 jetable dans $WORK/NOM.pem (privée) et $WORK/NOM.pub.pem (publique).
nouvelle_cle_ec() { openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$WORK/$1.pem" 2>/dev/null; openssl pkey -in "$WORK/$1.pem" -pubout -out "$WORK/$1.pub.pem"; chmod 0600 "$WORK/$1.pem"; }

# spki_b64 NOM : clé publique en X.509 SubjectPublicKeyInfo DER, Base64 standard (valeur de public_keys).
spki_b64() { openssl pkey -pubin -in "$WORK/$1.pub.pem" -outform DER | openssl base64 -A; }
# Empreinte RFC 7638 calculée ici, à part du code Java : SHA-256 de {"crv","kty","x","y"}.
kid_de() {
  local xy x y
  xy="$(openssl pkey -pubin -in "$WORK/$1.pub.pem" -outform DER | tail -c 64 | openssl base64 -A)"
  x="$(printf '%s' "$xy" | openssl base64 -d -A | head -c 32 | b64url)"
  y="$(printf '%s' "$xy" | openssl base64 -d -A | tail -c 32 | b64url)"
  printf '{"crv":"P-256","kty":"EC","x":"%s","y":"%s"}' "$x" "$y" | openssl dgst -sha256 -binary | b64url
}

# champ_jwt JETON FILTRE_JQ : lit une valeur de la charge utile d'un JWT.
champ_jwt() { b64url_decode "$(printf '%s' "$1" | cut -d. -f2)" | jq -r "$2"; }

# sig_der_vers_brute et fabriquer : tickets ES256 faits avec openssl, filtres jq sur les revendications et l'en-tête.
sig_der_vers_brute() { # DER (entrée) -> R||S sur 64 octets (sortie), format JWS
  local ints r s
  mapfile -t ints < <(openssl asn1parse -inform DER | sed -n 's/.*INTEGER *:\([0-9A-Fa-f]*\)$/\1/p')
  r="${ints[0]}"; s="${ints[1]}"
  while [ "${#r}" -gt 64 ]; do r="${r:2}"; done
  while [ "${#s}" -gt 64 ]; do s="${s:2}"; done
  printf '%064s%064s' "$r" "$s" | tr ' ' 0 | perl -pe '$_=pack("H*",$_)'
}
# fabriquer CLE KID SUB [FILTRE_REVENDICATIONS [FILTRE_ENTETE]] : écrit le ticket sur la sortie standard.
fabriquer() {
  local cle="$1" kid="$2" sub="$3" fc="${4:-.}" fh="${5:-.}" iat claims entete entree ticket
  iat="$(maintenant)"
  claims="$(jq -nc --arg iss "$ISSUER" --arg aud "$AUD" --arg sub "$sub" --arg jti "$(nouvel_id)" --argjson iat "$iat" \
    '{iss:$iss,aud:$aud,sub:$sub,iat:$iat,exp:($iat+60),jti:$jti}' | jq -c "$fc")"
  entete="$(jq -nc --arg kid "$kid" '{alg:"ES256",kid:$kid,typ:"JWT"}' | jq -c "$fh")"
  entree="$(printf '%s' "$entete" | b64url).$(printf '%s' "$claims" | b64url)"
  ticket="$entree.$(printf '%s' "$entree" | openssl dgst -sha256 -sign "$WORK/$cle.pem" | sig_der_vers_brute | b64url)"
  printf '%s\n' "$ticket" >> "$WORK/tickets.txt"
  printf '%s' "$ticket"
}
