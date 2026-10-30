#!/usr/bin/env bash
# Contrôle du site public en ligne, après le réglage du domaine (story L0-08, issue #81).
#
# Usage :
#   infra/site/verifier-en-ligne.sh                 # https://fidju.sn
#   infra/site/verifier-en-ligne.sh fidju.sn
#
# Contrôles (critères de L0-08) :
#   - https://<domaine>/ répond 200 avec un certificat valide (curl vérifie le certificat) ;
#   - https://<domaine>/confidentialite (sans .html) répond 200 et donne la politique ;
#   - la politique en ligne n'est plus la version de travail (bandeau « Version de travail ») :
#     tant qu'elle l'est, ne pas transmettre son adresse à Apple, Google Play ni Wave (R13) ;
#   - http://<domaine>/ redirige vers https:// (« Enforce HTTPS ») ;
#   - https://www.<domaine>/ redirige vers https://<domaine>/ ;
#   - une adresse inconnue répond 404 avec la page « Page introuvable » ;
#   - aucun en-tête Set-Cookie.
# Outil : curl. Tous les contrôles sont joués ; code de sortie 1 si l'un d'eux est en échec.
set -uo pipefail

domaine="${1:-fidju.sn}"
[[ "$domaine" =~ ^[a-z0-9.-]+$ ]] || { echo "usage : $0 [domaine]" >&2; exit 2; }
echecs=0
corps="$(mktemp)"
entetes="$(mktemp)"
trap 'rm -f "$corps" "$entetes"' EXIT

ok() { printf '  ok      %s\n' "$1"; }
ko() { printf '  ÉCHEC   %s\n' "$1"; echecs=$((echecs + 1)); }

# statut, adresse de redirection et corps d'une adresse ; erreurs TLS comprises (code 000)
lire() {
  local url="$1"
  : > "$corps"
  : > "$entetes"
  statut="$(curl -sS --max-time 20 -o "$corps" -D "$entetes" -w '%{http_code}' "$url" 2>/dev/null || true)"
  redirection="$(grep -i '^location:' "$entetes" | tail -1 | tr -d '\r' | cut -d' ' -f2-)"
  if grep -qi '^set-cookie:' "$entetes"; then ko "$url dépose un cookie"; fi
}

echo "Site public : https://$domaine"

lire "https://$domaine/"
if [ "$statut" = 200 ] && grep -q 'FIDJU' "$corps"; then ok "accueil en HTTPS, certificat valide"
else ko "accueil https://$domaine/ : statut $statut (000 = certificat ou DNS en défaut)"; fi

lire "https://$domaine/confidentialite"
if [ "$statut" = 200 ] && grep -q 'Politique de confidentialité' "$corps"; then ok "/confidentialite sans .html"
else ko "/confidentialite : statut $statut"; fi
if grep -q 'Version de travail' "$corps"; then
  ko "/confidentialite est la version de travail : ne pas transmettre son adresse à Apple, Google Play ni Wave"
else ok "/confidentialite n'est pas la version de travail"; fi

lire "http://$domaine/"
if [[ "$statut" =~ ^30[178]$ ]] && [[ "$redirection" == https://$domaine/* ]]; then ok "HTTP redirige vers HTTPS"
else ko "HTTP : statut $statut, redirection « $redirection » (Enforce HTTPS coché ?)"; fi

lire "https://www.$domaine/"
if [[ "$statut" =~ ^30[178]$ ]] && [[ "$redirection" == https://$domaine/* ]]; then ok "www redirige vers https://$domaine/"
else ko "www : statut $statut, redirection « $redirection » (enregistrement CNAME www ?)"; fi

lire "https://$domaine/adresse-inexistante-$$"
if [ "$statut" = 404 ] && grep -q 'Page introuvable' "$corps"; then ok "page 404 du site"
else ko "adresse inconnue : statut $statut"; fi

if [ "$echecs" -gt 0 ]; then echo "$echecs contrôle(s) en échec."; exit 1; fi
echo "Tous les contrôles sont passés."
