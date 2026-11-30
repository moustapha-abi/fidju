#!/usr/bin/env bash
# Mise en ligne de la pile de recette, sur le serveur, par le compte `deploy`.
#
# Lancé par le workflow « Recette » (.github/workflows/recette.yml), par l'opération
# « deployer <compte-ghcr> » de la commande imposée de la clé (infra/scripts/fidju-deploiement.sh),
# après l'opération « recevoir » qui a placé la nouvelle version dans /opt/fidju/infra.nouveau :
#   printf '%s' "$JETON_GHCR" | ssh recette "deployer <compte-ghcr>"
#
# Étapes :
#   1. contrôles : secrets présents, .env écrit par le workflow, images du cœur, du back-office et
#      du fond de carte épinglées par empreinte, configuration docker compose valide ;
#   2. téléchargement des images (connexion à GHCR avec le jeton éphémère du workflow, lu sur
#      l'entrée standard, dans un dossier de configuration Docker temporaire supprimé aussitôt) ;
#   3. bascule : la version en service devient /opt/fidju/infra.precedent, la nouvelle
#      /opt/fidju/infra ;
#   4. `docker compose up -d --force-recreate` : chaque conteneur est recréé, pour qu'il monte les
#      fichiers de configuration de la nouvelle version (premier démarrage : téléchargement et
#      préparation des données OSRM, quelques minutes). Le service ponctuel `postgres-roles`
#      remet à jour les rôles du cœur dans la base (postgres/roles-coeur.sh) avant le démarrage
#      du cœur ;
#   5. attente de la santé de chaque service, puis de la fin des réglages des royaumes Keycloak
#      (keycloak/demarrer.sh), contrôle local de la console Keycloak (tunnel) ;
#   6. nettoyage des images (nettoyer-images.sh) : celles de la version en service et de
#      /opt/fidju/infra.precedent restent sur le serveur, comparées par empreinte.
#
# Retour à la version précédente, à la main (compte d'administration), sans téléchargement :
#   sudo -u deploy bash -c 'cd /opt/fidju/infra.precedent/recette && docker compose up -d --force-recreate'
set -euo pipefail

readonly racine=/opt/fidju
readonly nouveau="$racine/infra.nouveau"
readonly actuel="$racine/infra"
readonly precedent="$racine/infra.precedent"
readonly secrets_requis=(postgres_password keycloak_db_password keycloak_admin_password
  fidju_db_migration_password fidju_db_app_password)
readonly services_sante=(postgres keycloak coeur backoffice carte osrm)
readonly delai_sante="${FIDJU_DELAI_SANTE:-900}"

log() { printf '[deployer] %s\n' "$*"; }
die() {
  printf '[deployer] ERREUR : %s\n' "$*" >&2
  exit 1
}

compte_ghcr="${1:-}"
[[ "$compte_ghcr" =~ ^[A-Za-z0-9][A-Za-z0-9-]{0,38}$ ]] || die "compte GHCR attendu en argument."
[ -d "$nouveau/recette" ] || die "nouvelle version absente : $nouveau/recette."
[ -f "$nouveau/recette/.env" ] || die "$nouveau/recette/.env absent (écrit par le workflow)."

# Lecture de .env sans l'exécuter : seules les valeurs utiles aux contrôles.
valeur_env() {
  sed -n "s/^$1=//p" "$nouveau/recette/.env" | tail -n 1
}

log "1. Contrôles"
secrets_dir="$(valeur_env FIDJU_SECRETS_DIR)"
[ -n "$secrets_dir" ] || die "FIDJU_SECRETS_DIR absent de .env."
for s in "${secrets_requis[@]}"; do
  [ -s "$secrets_dir/$s" ] || die "secret manquant : $secrets_dir/$s. Lancer infra/scripts/preparer-deploiement.sh (compte d'administration)."
done
for v in FIDJU_CORE_IMAGE FIDJU_BACKOFFICE_IMAGE FIDJU_CARTE_IMAGE; do
  [[ "$(valeur_env "$v")" =~ ^ghcr\.io/[a-z0-9._/-]+@sha256:[0-9a-f]{64}$ ]] ||
    die "$v doit désigner une image GHCR par empreinte (…@sha256:…)."
done

# Page des APK de test (L1-OPS-02a, partie 2) : le frontal monte /opt/fidju/apk et le secret
# apk_basic_auth_hash. Créés ici s'ils manquent (premier déploiement après cette version), sans
# quoi Docker créerait le dossier au nom de root. Le secret commence verrouillé : empreinte d'un
# mot de passe que personne ne connaît (apk/acces-verrouille.hash), donc /apk/ refuse tout le
# monde jusqu'à la première publication (opération « publier-apk »), qui écrit la vraie empreinte.
apk_dir="$(valeur_env FIDJU_APK_DIR)"
[ "$apk_dir" = /opt/fidju/apk ] || die "FIDJU_APK_DIR doit valoir /opt/fidju/apk dans .env."
mkdir -p "$apk_dir/versions"
chmod 0755 "$apk_dir" "$apk_dir/versions"  # lisible par le frontal (sans CAP_DAC_OVERRIDE)
if [ ! -s "$secrets_dir/apk_basic_auth_hash" ]; then
  install -m 0444 "$nouveau/recette/apk/acces-verrouille.hash" "$secrets_dir/apk_basic_auth_hash"
  log "   secret apk_basic_auth_hash créé, verrouillé (aucun mot de passe valable)"
fi
compose_nouveau=(docker compose --project-directory "$nouveau/recette" -f "$nouveau/recette/compose.yaml")
"${compose_nouveau[@]}" config --quiet

log "2. Téléchargement des images"
DOCKER_CONFIG="$(mktemp -d)"
export DOCKER_CONFIG
trap 'rm -rf "$DOCKER_CONFIG"' EXIT
docker login ghcr.io --username "$compte_ghcr" --password-stdin >/dev/null
"${compose_nouveau[@]}" pull --quiet
docker logout ghcr.io >/dev/null 2>&1 || true
rm -rf "$DOCKER_CONFIG"
unset DOCKER_CONFIG
trap - EXIT

log "3. Bascule vers la nouvelle version"
rm -rf "$precedent"
if [ -d "$actuel" ]; then
  mv "$actuel" "$precedent"
fi
mv "$nouveau" "$actuel"
cd "$actuel/recette"

log "4. Démarrage de la pile"
# Début du démarrage, pour ne lire que les journaux de Keycloak de cette mise en ligne (étape 5).
debut_demarrage="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
if ! docker compose up -d --force-recreate --remove-orphans; then
  docker compose ps -a
  # Rôles du cœur : journal sans secret (les mots de passe ne sont jamais affichés).
  docker compose logs --no-color --tail 40 postgres-roles || true
  die "démarrage de la pile interrompu (voir l'état des services ci-dessus)."
fi
log "   rôles du cœur dans la base : à jour (postgres-roles)"

log "5. Santé des services (jusqu'à ${delai_sante} s)"
etat() {
  local id
  id="$(docker compose ps -q "$1" 2>/dev/null)"
  [ -n "$id" ] || return 0
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null
}
fin=$((SECONDS + delai_sante))
for service in "${services_sante[@]}"; do
  until [ "$(etat "$service")" = healthy ]; do
    if [ "$SECONDS" -ge "$fin" ]; then
      docker compose ps -a
      # Journaux du seul service en cause (pas ceux du frontal, qui contiennent les adresses IP
      # des visiteurs).
      docker compose logs --no-color --tail 80 "$service" || true
      die "$service n'est pas en bonne santé (état : $(etat "$service"))."
    fi
    sleep 5
  done
  log "   $service : en bonne santé"
done
[ "$(etat frontal)" = running ] || die "le frontal ne tourne pas."
log "   frontal : en service"

# Réglages des royaumes par keycloak/demarrer.sh (fidju : double facteur du back-office et client
# fidju-backoffice ; puis master), faits en arrière-plan une fois Keycloak prêt. Leur fin est inscrite au
# journal du service, sans aucun secret : « réglages terminés », ou une ligne « ATTENTION ».
reglages() {
  docker compose logs --no-color --since "$debut_demarrage" keycloak 2>/dev/null | grep -F '[fidju-keycloak]'
}
fin=$((SECONDS + 300))
until reglages | grep -qF 'réglages terminés'; do
  if reglages | grep -qF 'ATTENTION' || [ "$SECONDS" -ge "$fin" ]; then
    reglages || true
    die "réglages des royaumes Keycloak incomplets (voir les lignes [fidju-keycloak] ci-dessus et infra/recette/README.md)."
  fi
  sleep 5
done
log "   Keycloak : royaumes master et fidju réglés (double facteur du back-office, client fidju-backoffice)"

# Console d'administration Keycloak : servie sur 127.0.0.1:8180 (tunnel SSH), jamais publique.
# Le royaume master doit annoncer l'adresse du tunnel (réglage de keycloak/demarrer.sh), sinon la
# connexion à la console échoue. Contrôle sans mot de passe : découverte OIDC du royaume master.
emetteur_attendu=http://localhost:8180/auth/realms/master
fin=$((SECONDS + 180))
until [ "$(curl --silent --max-time 20 --noproxy '*' \
  http://127.0.0.1:8180/auth/realms/master/.well-known/openid-configuration |
  sed -n 's/.*"issuer":"\([^"]*\)".*/\1/p')" = "$emetteur_attendu" ]; do
  if [ "$SECONDS" -ge "$fin" ]; then
    docker compose logs --no-color --tail 40 keycloak | grep -F '[fidju-keycloak]' || true
    die "le royaume master n'annonce pas l'adresse du tunnel ($emetteur_attendu) : connexion à la console impossible."
  fi
  sleep 5
done
log "   console d'administration Keycloak : royaume master servi à l'adresse du tunnel"

# Les images de la version précédente sont gardées : le retour arrière ne doit rien télécharger,
# les identifiants GHCR ayant été effacés à l'étape 2 (revue PR #75, fil 4377192699).
log "6. Nettoyage des images (version en service et version précédente conservées)"
versions_gardees=("$actuel/recette")
if [ -d "$precedent" ]; then
  versions_gardees+=("$precedent/recette")
fi
bash "$actuel/recette/nettoyer-images.sh" "${versions_gardees[@]}" ||
  log "   avertissement : nettoyage des images interrompu (sans effet sur la mise en ligne)."

docker compose ps
log "Recette mise en ligne."
