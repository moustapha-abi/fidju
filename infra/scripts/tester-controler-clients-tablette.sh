#!/usr/bin/env bash
# Essais du contrôle des clients fidju-tablette-* du royaume déployé
# (infra/scripts/controler-clients-tablette.sh), sans Keycloak : listes JSON fournies.
# Lancé par la CI (job « Pile de recette »). Usage : infra/scripts/tester-controler-clients-tablette.sh (outil : jq)
set -uo pipefail
outil="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/controler-clients-tablette.sh"
echecs=0

# essai <nom> <code attendu> <motif attendu dans la sortie d'erreur, ou vide> <liste JSON>
essai() {
  local nom="$1" attendu="$2" motif="$3" liste="$4" sortie code
  sortie="$("$outil" <<<"$liste" 2>&1 >/dev/null)"
  code=$?
  if [ "$code" = "$attendu" ] && { [ -z "$motif" ] || grep -qF -- "$motif" <<<"$sortie"; }; then
    printf '  [ok]     %s\n' "$nom"
  else
    printf '  [ÉCHEC]  %s (code %s, attendu %s ; sortie : %s)\n' "$nom" "$code" "$attendu" "$sortie"
    echecs=$((echecs + 1))
  fi
}

bon='{"clientId":"fidju-tablette-aaa","publicClient":false,"directAccessGrantsEnabled":false,"fullScopeAllowed":false}'
essai "client conforme accepté" 0 "" "[$bon]"
essai "aucun client de tablette accepté" 0 "" '[]'
essai "client public refusé, client nommé" 1 "fidju-tablette-bbb public" \
  "[$bon,{\"clientId\":\"fidju-tablette-bbb\",\"publicClient\":true,\"directAccessGrantsEnabled\":false,\"fullScopeAllowed\":false}]"
essai "connexion directe refusée, client nommé" 1 "fidju-tablette-ccc à connexion directe" \
  '[{"clientId":"fidju-tablette-ccc","publicClient":false,"directAccessGrantsEnabled":true,"fullScopeAllowed":false}]'
essai "fullScopeAllowed: true refusé, client nommé" 1 "fidju-tablette-ddd à portée de rôles complète" \
  '[{"clientId":"fidju-tablette-ddd","publicClient":false,"directAccessGrantsEnabled":false,"fullScopeAllowed":true}]'
essai "fullScopeAllowed absent refusé (défaut Keycloak : true)" 1 "fidju-tablette-eee" \
  '[{"clientId":"fidju-tablette-eee","publicClient":false,"directAccessGrantsEnabled":false}]'
essai "client hors préfixe ignoré" 0 "" \
  '[{"clientId":"fidju-backoffice","publicClient":true,"directAccessGrantsEnabled":true,"fullScopeAllowed":true},{"clientId":"xfidju-tablette-z","publicClient":true}]'
essai "plusieurs écarts : tous signalés" 1 "fidju-tablette-fff à connexion directe" \
  '[{"clientId":"fidju-tablette-fff","publicClient":true,"directAccessGrantsEnabled":true,"fullScopeAllowed":true}]'
essai "entrée qui n'est pas une liste refusée" 2 "liste JSON" '{"error":"HTTP 401 Unauthorized"}'
essai "entrée illisible refusée" 2 "liste JSON" 'pas du json'
essai "entrée vide refusée" 2 "liste JSON" ''
essai "null refusé" 2 "liste JSON" 'null'
essai "deux listes refusées" 2 "liste JSON" "[$bon] [$bon]"
gros() { jq -nc --argjson n "$1" '[range($n) | {clientId: "fidju-tablette-\(.)", publicClient: false, directAccessGrantsEnabled: false, fullScopeAllowed: false}]'; }
essai "liste de 1000 clients (peut-être tronquée) refusée" 2 "liste JSON" "$(gros 1000)"
essai "liste de 999 clients conformes acceptée" 0 "" "$(gros 999)"

[ "$echecs" -eq 0 ] || { printf '%d essai(s) en échec.\n' "$echecs"; exit 1; }
echo "Contrôle des clients de tablette : tous les essais passent."
