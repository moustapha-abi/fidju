#!/usr/bin/env bash
# Génère sur le poste la paire de clés du ticket passager (L1-ACC-01, ADR 0077 et 0086), pour le
# DÉVELOPPEMENT SEULEMENT.
#
# Usage, depuis n'importe quel dossier :
#   infra/scripts/generer-cle-ticket.sh [--renouveler] [--dossier DOSSIER] [--env FICHIER]
#
#   - clé PRIVÉE : EC P-256, PKCS#8, PEM, dans DOSSIER/cle-privee.pem (infra/secrets/ticket-passager par défaut,
#     dossier ignoré par git, droits 0600). Elle ne quitte jamais le poste et n'est jamais affichée. C'est la
#     valeur de FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY pour le cœur (voir infra/README.md) ;
#   - clé PUBLIQUE : X.509 SubjectPublicKeyInfo en Base64, écrite dans FICHIER (infra/.env par défaut, ignoré
#     par git) sous la variable FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS, que Keycloak lit à l'import du royaume.
#
# Sans --renouveler, une clé existante est gardée (la variable du fichier .env est seulement remise à jour).
# Avec --renouveler, une nouvelle paire remplace l'ancienne : Keycloak ne relit la variable qu'à l'import
# du royaume, il faut donc réimporter le royaume (infra/README.md, « Réinitialiser »).
# Aucune clé n'est jamais écrite dans le dépôt : ni privée, ni « de développement ».
set -euo pipefail

infra_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dossier="$infra_dir/secrets/ticket-passager"
fichier_env="$infra_dir/.env"
renouveler=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --renouveler) renouveler=1; shift ;;
    --dossier) dossier="${2:?--dossier demande un dossier}"; shift 2 ;;
    --env) fichier_env="${2:?--env demande un fichier}"; shift 2 ;;
    *) echo "Argument inconnu : $1" >&2; exit 2 ;;
  esac
done
command -v openssl >/dev/null || { echo "Outil manquant : openssl" >&2; exit 2; }

umask 077
mkdir -p "$dossier"
chmod 0700 "$dossier"
cle="$dossier/cle-privee.pem"

if [ -e "$cle" ] && [ "$renouveler" = 0 ]; then
  echo "Clé privée déjà présente : $cle (gardée ; --renouveler pour en générer une autre)."
else
  tmp="$(mktemp "$dossier/.cle.XXXXXX")"
  openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$tmp" 2>/dev/null
  chmod 0600 "$tmp"
  mv -f "$tmp" "$cle"
  echo "Clé privée générée : $cle"
fi

# Contrôle : la clé relue est bien une clé EC P-256 (courbe attendue par l'extension et par le cœur).
grep -q 'prime256v1\|P-256' <<<"$(openssl pkey -in "$cle" -noout -text 2>/dev/null)" \
  || { echo "La clé $cle n'est pas une clé EC P-256." >&2; exit 1; }
publique="$(openssl pkey -in "$cle" -pubout -outform DER | openssl base64 -A)"

# Variable de Keycloak : remplace la ligne existante (ou l'ajoute), sans toucher au reste du fichier.
touch "$fichier_env"
chmod 0600 "$fichier_env"
tmp="$(mktemp "$(dirname "$fichier_env")/.env.XXXXXX")"
grep -v '^FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS=' "$fichier_env" > "$tmp" || true
printf 'FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS=%s\n' "$publique" >> "$tmp"
chmod 0600 "$tmp"
mv -f "$tmp" "$fichier_env"
echo "Clé publique écrite dans $fichier_env (FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS)."

cat <<EOF

Suite :
  1. Keycloak ne lit cette variable qu'à l'import du royaume : si le royaume fidju existe déjà, le réimporter
     (infra/README.md, « Réinitialiser »), puis : docker compose up -d keycloak
  2. Cœur sur le poste, profil dev (depuis la racine du dépôt) :
       set -a; . infra/.env.example; [ -f infra/.env ] && . infra/.env; set +a
       export FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY="\$(cat infra/secrets/ticket-passager/cle-privee.pem)"
       export FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=http://localhost:\${FIDJU_KEYCLOAK_PORT:-8180}
EOF
