#!/usr/bin/env bash
# Essais du nettoyage des images de la recette (infra/recette/nettoyer-images.sh), sans Docker :
# un faux `docker` placé en tête du PATH simule les images, les conteneurs et les versions de la
# pile. Lancé par la CI (job « Pile de recette »).
#
# Usage : infra/scripts/tester-nettoyer-images.sh       (outils : bash 4 ou plus)
set -uo pipefail

nettoyeur="$(cd "$(dirname "${BASH_SOURCE[0]}")/../recette" && pwd)/nettoyer-images.sh"
essai="$(mktemp -d)"
trap 'rm -rf "$essai"' EXIT
mkdir -p "$essai/bin"

# Faux docker. État dans $FAUX_DOCKER :
#   images      une ligne par image : <id> [<dépôt>@<empreinte>…]
#   conteneurs  une ligne par conteneur : <id-conteneur> <id-image>
#   refus       identifiants d'images dont la suppression échoue
#   supprimees  journal des suppressions
# Une version de la pile est un dossier avec compose.yaml et images.txt (sortie de
# `config --images`) ; un fichier `illisible` y fait échouer la lecture de la configuration.
cat >"$essai/bin/docker" <<'EOF'
#!/usr/bin/env bash
e="$FAUX_DOCKER"
case "$*" in
  "compose --project-directory "*" config --images")
    [ ! -e "$3/illisible" ] || { echo "configuration invalide" >&2; exit 1; }
    cat "$3/images.txt" ;;
  "container ls --all --quiet --no-trunc")
    cut -d' ' -f1 "$e/conteneurs" ;;
  "container inspect --format {{.Image}} "*)
    awk -v c="$5" '$1 == c { print $2; found = 1 } END { exit !found }' "$e/conteneurs" ;;
  "image ls --quiet --no-trunc")
    cut -d' ' -f1 "$e/images" ;;
  "image inspect --format {{.Id}}{{range .RepoDigests}} {{.}}{{end}} "*)
    awk -v i="$5" '$1 == i { print; found = 1 } END { exit !found }' "$e/images" ;;
  "image rm "*)
    if grep -qxF "$3" "$e/refus"; then echo "conflict" >&2; exit 1; fi
    echo "$3" >>"$e/supprimees"
    awk -v i="$3" '$1 != i' "$e/images" >"$e/images.tmp" && mv "$e/images.tmp" "$e/images" ;;
  *)
    echo "faux docker : appel inattendu : $*" >&2; exit 99 ;;
esac
EOF
chmod +x "$essai/bin/docker"
export PATH="$essai/bin:$PATH"

e() { printf 'sha256:%064d' "$1"; } # empreinte fictive n° $1

echecs=0
# À appeler juste après la condition : `condition; verifier "description"`.
verifier() {
  if [ "$?" -eq 0 ]; then
    printf '  [ok]     %s\n' "$1"
  else
    printf '  [ÉCHEC]  %s\n' "$1"
    sed 's/^/           /' "$essai/sortie"
    echecs=$((echecs + 1))
  fi
}
supprimee() { grep -qxF "$1" "$FAUX_DOCKER/supprimees"; }
aucune_suppression() { [ ! -s "$FAUX_DOCKER/supprimees" ]; }

# Situation type : la version en service (cœur v2) tourne ; la version précédente (cœur v1) et
# une image tierce remplacée (Keycloak v1) n'ont plus de conteneur ; une ancienne version (cœur v0)
# et une image sans dépôt restent ; la préparation OSRM a laissé un conteneur arrêté.
preparer() {
  export FAUX_DOCKER="$essai/etat-$1"
  rm -rf "$FAUX_DOCKER" "$essai/v-$1"
  mkdir -p "$FAUX_DOCKER" "$essai/v-$1/actuel" "$essai/v-$1/precedent"
  : >"$FAUX_DOCKER/refus"
  : >"$FAUX_DOCKER/supprimees"
  actuel="$essai/v-$1/actuel"
  precedent="$essai/v-$1/precedent"
  touch "$actuel/compose.yaml" "$precedent/compose.yaml"
  cat >"$actuel/images.txt" <<LISTE
ghcr.io/fidju/coeur@$(e 12)
quay.io/keycloak/keycloak:26.7.5@$(e 22)
ghcr.io/project-osrm/osrm-backend:v6.0.0@$(e 32)
LISTE
  cat >"$precedent/images.txt" <<LISTE
ghcr.io/fidju/coeur@$(e 11)
quay.io/keycloak/keycloak:26.7.4@$(e 21)
ghcr.io/project-osrm/osrm-backend:v6.0.0@$(e 32)
LISTE
  # Identifiants d'images (classique) distincts des empreintes de dépôt (manifeste).
  cat >"$FAUX_DOCKER/images" <<LISTE
$(e 102) ghcr.io/fidju/coeur@$(e 12)
$(e 101) ghcr.io/fidju/coeur@$(e 11)
$(e 100) ghcr.io/fidju/coeur@$(e 10)
$(e 202) quay.io/keycloak/keycloak@$(e 22)
$(e 201) quay.io/keycloak/keycloak@$(e 21)
$(e 302) ghcr.io/project-osrm/osrm-backend@$(e 32)
$(e 900)
$(e 901)
LISTE
  cat >"$FAUX_DOCKER/conteneurs" <<LISTE
c-coeur $(e 102)
c-keycloak $(e 202)
c-osrm $(e 302)
c-arrete $(e 901)
LISTE
}
code=0
lancer() {
  bash "$nettoyeur" "$@" >"$essai/sortie" 2>&1
  code=$?
}

printf 'Nettoyage des images de la recette\n'

preparer type
lancer "$actuel" "$precedent"
[ "$code" -eq 0 ]
verifier "code 0"
! supprimee "$(e 101)" && ! supprimee "$(e 201)"
verifier "version précédente conservée (cœur v1, Keycloak v1)"
! supprimee "$(e 102)" && ! supprimee "$(e 202)" && ! supprimee "$(e 302)"
verifier "version en service conservée"
! supprimee "$(e 901)"
verifier "image d'un conteneur arrêté conservée"
supprimee "$(e 100)" && supprimee "$(e 900)"
verifier "ancienne version et image sans dépôt supprimées"
[ "$(wc -l <"$FAUX_DOCKER/supprimees")" -eq 2 ]
verifier "rien d'autre supprimé"

preparer premier
lancer "$actuel"
supprimee "$(e 101)" && supprimee "$(e 201)" && supprimee "$(e 100)" && ! supprimee "$(e 102)" && ! supprimee "$(e 901)"
verifier "premier déploiement (pas de version précédente) : seules les images en service et en conteneur restent"

preparer containerd
# Magasin containerd : l'identifiant de l'image est l'empreinte de l'index, sans empreinte de dépôt.
sed -i "s|^$(e 101) .*|$(e 11)|" "$FAUX_DOCKER/images"
lancer "$actuel" "$precedent"
! supprimee "$(e 11)" && supprimee "$(e 100)"
verifier "image identifiée par son empreinte (magasin containerd) conservée"

preparer illisible
touch "$precedent/illisible"
lancer "$actuel" "$precedent"
aucune_suppression && [ "$code" -eq 0 ]
verifier "version précédente illisible : aucune suppression, code 0"

preparer sans-empreinte
printf 'caddy:2.11.7-alpine\n' >>"$precedent/images.txt"
lancer "$actuel" "$precedent"
aucune_suppression && [ "$code" -eq 0 ]
verifier "image sans empreinte : aucune suppression, code 0"

preparer sans-compose
rm "$precedent/compose.yaml"
lancer "$actuel" "$precedent"
aucune_suppression && [ "$code" -eq 0 ]
verifier "compose.yaml absent : aucune suppression, code 0"

preparer refus
printf '%s\n' "$(e 100)" >"$FAUX_DOCKER/refus"
lancer "$actuel" "$precedent"
grep -q "non supprimée" "$essai/sortie" && supprimee "$(e 900)" && [ "$code" -eq 0 ]
verifier "suppression refusée : signalée, les autres continuent, code 0"

lancer
[ "$code" -eq 2 ]
verifier "sans argument : code 2"

if [ "$echecs" -gt 0 ]; then
  printf '%s essai(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les essais sont passés.\n'
