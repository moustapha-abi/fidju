#!/usr/bin/env bash
# Essais de la commande imposée de la clé de déploiement (infra/scripts/fidju-deploiement.sh),
# sans serveur : dossier de pile temporaire (FIDJU_RACINE) et faux deployer.sh. Lancé par la CI.
#
# Usage : infra/scripts/tester-fidju-deploiement.sh       (outils : bash, tar, gzip, logger facultatif)
set -uo pipefail

repartiteur="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/fidju-deploiement.sh"
essai="$(mktemp -d)"
trap 'rm -rf "$essai"' EXIT
export FIDJU_RACINE="$essai/pile"
mkdir -p "$FIDJU_RACINE" "$essai/src/recette" "$essai/src/osrm"

# Faux deployer.sh : affiche ses arguments et ce qu'il lit sur l'entrée standard.
cat >"$essai/src/recette/deployer.sh" <<'EOF'
printf 'deployer.sh appelé avec : %s ; entrée : %s\n' "$*" "$(cat)"
EOF
printf 'services: {}\n' >"$essai/src/recette/compose.yaml"
printf 'profil\n' >"$essai/src/osrm/tricycle.lua"
tar -C "$essai/src" -czf "$essai/bonne.tgz" recette osrm

echecs=0
attendu() { # description, code attendu, demande, fichier d'entrée
  local sortie code
  sortie="$(SSH_ORIGINAL_COMMAND="$3" bash "$repartiteur" <"$4" 2>&1)"
  code=$?
  if [ "$code" -eq "$2" ]; then
    printf '  [ok]     %s\n' "$1"
  else
    printf '  [ÉCHEC]  %s (code %s au lieu de %s) : %s\n' "$1" "$code" "$2" "$sortie"
    echecs=$((echecs + 1))
  fi
  printf '%s' "$sortie" >"$essai/derniere-sortie"
}

printf 'Commande imposée de la clé de déploiement\n'

# Cas acceptés.
attendu "recevoir : archive valide extraite" 0 "recevoir" "$essai/bonne.tgz"
if [ -f "$FIDJU_RACINE/infra.nouveau/recette/compose.yaml" ] && [ -f "$FIDJU_RACINE/infra.nouveau/osrm/tricycle.lua" ]; then
  printf '  [ok]     recevoir : fichiers en place dans infra.nouveau\n'
else
  printf '  [ÉCHEC]  recevoir : fichiers absents de infra.nouveau\n'
  echecs=$((echecs + 1))
fi
printf 'jeton-essai' >"$essai/jeton"
attendu "deployer <compte> : deployer.sh lancé" 0 "deployer moustapha-abi" "$essai/jeton"
if grep -q 'appelé avec : moustapha-abi ; entrée : jeton-essai' "$essai/derniere-sortie"; then
  printf '  [ok]     deployer : argument et entrée standard transmis\n'
else
  printf '  [ÉCHEC]  deployer : argument ou entrée standard non transmis\n'
  echecs=$((echecs + 1))
fi

# Cas refusés.
: >"$essai/vide"
attendu "session interactive refusée" 1 "" "$essai/vide"
attendu "commande quelconque refusée" 1 "cat /opt/fidju/secrets/postgres_password" "$essai/vide"
attendu "docker refusé" 1 "docker run -v /:/hote alpine" "$essai/vide"
attendu "enchaînement refusé" 1 "recevoir; id" "$essai/vide"
# shellcheck disable=SC2016 # la substitution doit rester littérale : c'est la demande envoyée.
attendu "substitution refusée" 1 'deployer $(id)' "$essai/vide"
attendu "arguments en trop refusés" 1 "deployer moustapha-abi autre" "$essai/vide"
attendu "deployer sans compte refusé" 1 "deployer" "$essai/vide"
attendu "recevoir avec argument refusé" 1 "recevoir /etc" "$essai/vide"
attendu "compte invalide refusé" 1 "deployer -x" "$essai/vide"

# Archives refusées : lien symbolique, chemin hors de recette/ et osrm/, « .. », taille.
mkdir -p "$essai/lien/recette"
ln -s /opt/fidju/secrets "$essai/lien/recette/secrets"
tar -C "$essai/lien" -czf "$essai/lien.tgz" recette
attendu "archive avec lien symbolique refusée" 1 "recevoir" "$essai/lien.tgz"
mkdir -p "$essai/autre/etc"
printf 'x\n' >"$essai/autre/etc/passwd"
tar -C "$essai/autre" -czf "$essai/autre.tgz" etc
attendu "archive hors de recette/ et osrm/ refusée" 1 "recevoir" "$essai/autre.tgz"
tar -C "$essai/src" -czf "$essai/remonte.tgz" --transform 's,^recette,recette/../../hors,' recette
attendu "archive avec « .. » refusée" 1 "recevoir" "$essai/remonte.tgz"
head -c $((6 * 1024 * 1024)) /dev/urandom >"$essai/grosse.bin"
attendu "archive de plus de 5 Mo refusée" 1 "recevoir" "$essai/grosse.bin"
printf 'pas une archive' >"$essai/texte"
attendu "archive illisible refusée" 1 "recevoir" "$essai/texte"
if [ -e "$essai/hors" ] || [ -e "$FIDJU_RACINE/hors" ] || [ -e "$FIDJU_RACINE/infra.nouveau/etc" ]; then
  printf '  [ÉCHEC]  une archive refusée a écrit sur le disque\n'
  echecs=$((echecs + 1))
else
  printf '  [ok]     aucune archive refusée n'\''a écrit sur le disque\n'
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d essai(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les essais sont passés.\n'
