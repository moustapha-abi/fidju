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
#      (keycloak/demarrer.sh), annonce de l'état de la clé du ticket passager (absente : avertissement,
#      jamais un échec), état du client `fidju-backend` du cœur (secret absent : avertissement, le cœur garde
#      le faux annuaire des comptes, jamais un échec ; secret posé : un vrai jeton de service est demandé à
#      Keycloak, et un refus fait échouer le déploiement avec sa cause), fournisseur de SMS du cœur (identifiants
#      LAfricaMobile absents : faux fournisseur, avertissement, jamais un échec ; aucun appel à LAfricaMobile),
#      état de la connexion du passager (routes requestOtp et verifyOtp ouvertes ou fermées ensemble, d'après la clé
#      privée de signature du ticket ; jamais un échec),
#      contrôle local de la console Keycloak (tunnel) ;
#   5b. sauvegardes (ADR 0074) : si la phrase de chiffrement pgbackrest_cipher_pass est posée sur le
#      serveur (geste humain), l'extension compose.sauvegarde.yaml est chargée (conservation de
#      FIDJU_BACKUP_RETENTION_DAYS jours, archive_timeout de 5 minutes), la stanza pgBackRest est
#      créée si elle manque (base déjà initialisée : sans effet si elle existe) et l'archivage est
#      contrôlé ; l'absence de la minuterie nocturne est signalée (sans échec). Sans la phrase, la pile reste celle d'avant, sans sauvegarde, avec un avertissement
#      (choisir-fichiers-compose.sh) ; le déploiement n'échoue pas pour autant ;
#   6. nettoyage des images (nettoyer-images.sh) : celles de la version en service et de
#      /opt/fidju/infra.precedent restent sur le serveur, comparées par empreinte.
#
# Retour à la version précédente, à la main (compte d'administration), sans téléchargement :
#   sudo -u deploy bash -c 'cd /opt/fidju/infra.precedent/recette && docker compose up -d --force-recreate'
# Si les sauvegardes sont activées, ajouter COMPOSE_FILE=compose.yaml:compose.sauvegarde.yaml devant
# `docker compose` (sans cela, la base repart sans archivage des WAL) ; une version précédente qui n'a pas
# le fichier compose.sauvegarde.yaml revient sans sauvegarde.
# Client `fidju-backend` du cœur (#702) : une version précédente qui ne connaît pas ce client ne le règle ni ne le
# ferme plus, et son cœur n'y est plus branché (faux annuaire). Le client RESTE donc actif dans Keycloak avec son
# secret si on ne l'a pas fermé. AVANT un retour vers une telle version, lancer
#   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh --fermer
# (le client désactivé le reste : la version précédente ne le rouvre pas), ou, si le script n'est plus utilisable, la
# fermeture à la main de la fiche docs/backlog/actions/recette-secret-coeur-keycloak.md, « Secours par la console ».
set -euo pipefail

readonly racine=/opt/fidju
readonly nouveau="$racine/infra.nouveau"
readonly actuel="$racine/infra"
readonly precedent="$racine/infra.precedent"
readonly secrets_requis=(postgres_password keycloak_db_password keycloak_admin_password
  fidju_db_migration_password fidju_db_app_password)
readonly services_sante=(postgres keycloak coeur backoffice carte osrm prometheus)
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
for v in FIDJU_CORE_IMAGE FIDJU_BACKOFFICE_IMAGE FIDJU_CARTE_IMAGE FIDJU_KEYCLOAK_IMAGE; do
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

# Clé PUBLIQUE du ticket de connexion du passager (L1-ACC-01) : montée dans Keycloak (secret
# passenger_ticket_public_keys). Créée VIDE si elle manque : un fichier absent ferait échouer le démarrage de
# la pile. Vide, aucun ticket n'est accepté et le déploiement réussit ; le geste humain qui la remplit est
# docs/backlog/actions/recette-cle-ticket-passager.md. Un fichier déjà rempli n'est jamais touché.
if [ ! -e "$secrets_dir/passenger_ticket_public_keys" ]; then
  install -m 0444 /dev/null "$secrets_dir/passenger_ticket_public_keys"
  log "   secret passenger_ticket_public_keys créé, vide (aucun ticket passager accepté tant qu'il est vide)"
fi

# Clé PRIVÉE du ticket de connexion du passager : montée dans le cœur seul (secret passenger_ticket_private_key, lu par
# configtree). Créée VIDE si elle manque : un fichier absent ferait échouer le démarrage de la pile. Vide, le cœur garde
# FERMÉES les deux routes de connexion du passager (requestOtp et verifyOtp, coeur/demarrer.sh) et le déploiement
# réussit. Un fichier déjà rempli n'est jamais touché, et ce script ne le lit pas. Le geste humain qui la remplit,
# SUR PLACE, est docs/backlog/actions/recette-cle-ticket-passager.md (keycloak/generer-cle-ticket.sh, qui traite un fichier
# vide comme une clé absente).
if [ ! -e "$secrets_dir/passenger_ticket_private_key" ]; then
  install -m 0444 /dev/null "$secrets_dir/passenger_ticket_private_key"
  log "   secret passenger_ticket_private_key créé, vide (connexion du passager fermée tant qu'il est vide)"
fi

# Interrupteur d'ouverture de la connexion du passager : créé VIDE s'il manque, jamais touché s'il existe. Seul le geste du
# titulaire (keycloak/generer-cle-ticket.sh) y écrit OUVERT : une clé déjà présente sur le serveur n'ouvre rien sans lui.
if [ ! -e "$secrets_dir/passenger_login_open" ]; then
  install -m 0444 /dev/null "$secrets_dir/passenger_login_open"
  log "   secret passenger_login_open créé, vide (connexion du passager fermée tant qu'il n'est pas écrit par le geste du titulaire)"
fi

# Secret du client `fidju-backend` du cœur (C22, #702) : monté dans Keycloak (qui règle le client) et dans le cœur
# (qui le lit par configtree). Créé VIDE s'il manque : un fichier absent ferait échouer le démarrage de la pile. Vide,
# aucun client actif et le cœur garde le faux annuaire des comptes (coeur/demarrer.sh) ; le déploiement réussit. Le
# geste humain qui le remplit est docs/backlog/actions/recette-secret-coeur-keycloak.md. Un fichier déjà rempli
# n'est jamais touché.
if [ ! -e "$secrets_dir/fidju_backend_client_secret" ]; then
  install -m 0444 /dev/null "$secrets_dir/fidju_backend_client_secret"
  log "   secret fidju_backend_client_secret créé, vide (le cœur garde le faux annuaire des comptes tant qu'il est vide)"
fi

# SMS LAfricaMobile du cœur (#353, ADR 0062) : identifiants, liste fermée des numéros de test et plafond quotidien, lus
# par le cœur (configtree). Créés VIDES s'ils manquent (un fichier absent ferait échouer le démarrage de la pile). Vides,
# le cœur garde le faux fournisseur de SMS et le déploiement réussit ; le geste humain qui les remplit est
# docs/backlog/actions/recette-sms-lafricamobile.md (infra/recette/coeur/saisir-sms.sh). Un fichier déjà rempli n'est
# jamais touché, et ce script n'en lit aucun.
for s in fidju_sms_account_id fidju_sms_password fidju_sms_allowed_numbers fidju_sms_daily_cap; do
  if [ ! -e "$secrets_dir/$s" ]; then
    install -m 0444 /dev/null "$secrets_dir/$s"
    log "   secret $s créé, vide (le cœur garde le faux fournisseur de SMS tant que les identifiants ne sont pas posés)"
  fi
done

# Fichiers compose : avec l'extension de sauvegarde si la phrase de chiffrement est posée (ADR 0074).
# Les messages (état, avertissement) vont sur la sortie d'erreur, le choix sur la sortie standard.
# Les messages du script de choix (état, annotation ::warning) sont réémis sur la sortie standard : le
# workflow ne garde que celle-ci pour son résumé, et GitHub n'y lit les annotations que là. Ses erreurs
# (qui arrêtent le déploiement) restent sur la sortie d'erreur.
messages_choix="$(mktemp)"
if ! choix="$(bash "$nouveau/recette/choisir-fichiers-compose.sh" "$nouveau/recette" "$secrets_dir" 2>"$messages_choix")"; then
  cat "$messages_choix" >&2
  rm -f "$messages_choix"
  die "choix des fichiers compose impossible."
fi
cat "$messages_choix"
rm -f "$messages_choix"
sauvegarde_active=0
[ "$choix" = "compose.yaml:compose.sauvegarde.yaml" ] && sauvegarde_active=1
# Valeur de COMPOSE_FILE pour un dossier de pile (noms du choix préfixés du dossier).
fichiers_compose() {
  printf '%s/%s' "$1" "${choix//:/:$1/}"
}
COMPOSE_FILE="$(fichiers_compose "$nouveau/recette")"
export COMPOSE_FILE
compose_nouveau=(docker compose --project-directory "$nouveau/recette")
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
COMPOSE_FILE="$(fichiers_compose "$actuel/recette")"
export COMPOSE_FILE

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

# Sauvegardes (ADR 0074). La base de la recette existait avant les sauvegardes : le script
# initdb/200-pgbackrest.sh ne tourne qu'à la première initialisation du volume, la stanza se crée
# donc ici. `initialiser` = stanza-create (sans effet si elle existe) puis check (archivage d'un WAL).
# Tant que la stanza manque, l'archivage échoue et PostgreSQL garde ses WAL : ils partent dès qu'elle
# existe. Un échec n'arrête pas la mise en ligne (la pile fonctionne), mais il est écrit et annoncé.
if [ "$sauvegarde_active" = 1 ]; then
  log "5b. Sauvegardes : stanza pgBackRest et contrôle de l'archivage"
  sauvegarde_ok=0
  for essai in 1 2 3; do
    if bash postgres/sauvegarde.sh initialiser; then
      sauvegarde_ok=1
      break
    fi
    log "   essai $essai sur 3 sans succès"
    sleep 10
  done
  if [ "$sauvegarde_ok" = 1 ]; then
    log "SAUVEGARDE : stanza en place, archivage contrôlé. Première sauvegarde complète : minuterie nocturne, ou « postgres/sauvegarde.sh complete » (runbook, sections 5 et 6)."
  else
    log "SAUVEGARDE : ATTENTION, stanza ou archivage en échec, la base n'est pas sauvegardée. Cause : « postgres/sauvegarde.sh verifier » (runbook, section 11)."
    echo "::warning title=Sauvegardes de la recette en échec::La stanza pgBackRest n'a pas pu être créée ou l'archivage ne passe pas le contrôle. Voir infra/runbooks/sauvegarde-restauration.md, section 11."
  fi
  # Minuterie nocturne (geste humain, runbook section 6) : sans elle, aucune sauvegarde complète n'est
  # prise, donc la conservation n'est pas appliquée (les anciennes sauvegardes ne sont jamais expirées).
  # Contrôle sans root ; n'arrête pas la mise en ligne.
  if ! { systemctl is-enabled --quiet fidju-sauvegarde.timer && systemctl is-active --quiet fidju-sauvegarde.timer; } 2>/dev/null; then
    log "SAUVEGARDE : minuterie absente, conservation de $(valeur_env FIDJU_BACKUP_RETENTION_DAYS) jours non appliquée"
    echo "::warning title=Minuterie de sauvegarde absente::fidju-sauvegarde.timer n'est pas activée : aucune sauvegarde nocturne, conservation non appliquée. Voir infra/runbooks/sauvegarde-restauration.md, section 6."
  fi
fi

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
log "   Keycloak : royaumes master et fidju réglés (double facteur du back-office, client fidju-backoffice, connexion du passager)"
# État de la clé du ticket passager, lu dans ces mêmes lignes : sans clé, le déploiement réussit mais aucun
# passager ne peut se connecter. Annoncé, jamais bloquant.
etat_cle="$(reglages | sed -n 's/^.*\[fidju-keycloak\] \(ticket passager : .*\)$/\1/p' | tail -n 1)" || etat_cle=""
log "   ${etat_cle:-ticket passager : état de la clé inconnu}"
case "$etat_cle" in
  *"clé(s) publique(s) réglée(s)"*) ;;
  *) echo "::warning title=Ticket passager : aucune clé acceptée::Aucun passager ne peut se connecter à la recette : la clé publique du ticket n'est pas posée sur le serveur (ou son fichier est illisible). Voir docs/backlog/actions/recette-cle-ticket-passager.md." ;;
esac

# Client `fidju-backend` du cœur (C22, #702), lu dans les mêmes lignes. Sans secret : le déploiement réussit, le cœur
# garde le faux annuaire des comptes (annoncé, jamais bloquant). Avec secret : un vrai jeton de service est demandé à
# Keycloak par la boucle locale ; un refus (secret refusé, client absent ou désactivé) est une erreur du déploiement,
# car le cœur est alors branché sur Keycloak et toute création de compte échouerait. Un secret illisible fait déjà
# échouer l'étape précédente (ligne ATTENTION de keycloak/demarrer.sh).
etat_coeur="$(reglages | sed -n 's/^.*\[fidju-keycloak\] \(client fidju-backend : .*\)$/\1/p' | tail -n 1)" || etat_coeur=""
etat_mode_coeur="$(docker compose logs --no-color --since "$debut_demarrage" coeur 2>/dev/null |
  sed -n 's/^.*\[fidju-coeur\] \(administration des comptes : .*\)$/\1/p' | tail -n 1)" || etat_mode_coeur=""
log "COEUR : ${etat_coeur:-client fidju-backend : état inconnu}"
log "COEUR : ${etat_mode_coeur:-administration des comptes : mode du cœur inconnu}"
case "$etat_coeur" in
  *"client fidju-backend : réglé"*)
    verification="$(bash verifier-client-coeur.sh "$secrets_dir" 2>&1)" || {
      printf '%s\n' "$verification" >&2
      echo "::error title=Cœur : secret du client fidju-backend refusé::Keycloak refuse le jeton de service du cœur : la création de comptes échouerait. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md, « En cas de problème »."
      die "client fidju-backend : le secret posé sur le serveur n'est pas accepté par Keycloak (cause ci-dessus)."
    }
    log "COEUR : $verification"
    ;;
  *"client fidju-backend : fermé"*)
    # Geste d'urgence en vigueur : le déploiement réussit, mais le cœur reste en mode Keycloak et ses appels
    # d'administration échouent (jamais le faux annuaire). La preuve de fermeture est redemandée.
    verification="$(bash verifier-client-coeur.sh "$secrets_dir" 2>&1)" || {
      printf '%s\n' "$verification" >&2
      echo "::error title=Cœur : fermeture du client fidju-backend non prouvée::Le secret est fermé, mais Keycloak ne refuse pas clairement le client (cause dans le journal)."
      die "client fidju-backend : fermeture non prouvée (cause ci-dessus)."
    }
    log "COEUR : $verification"
    case "$etat_mode_coeur" in
      *FERMÉ*) ;;
      *) echo "::warning title=Cœur : mode du cœur inattendu::Le client fidju-backend est fermé mais le cœur n'a pas annoncé le mode fermé." ;;
    esac
    echo "::warning title=Cœur : client fidju-backend fermé::Le geste d'urgence est en vigueur : aucun compte ne peut être créé ni modifié depuis le back-office. Pour reprendre : generer-secret-coeur.sh sans option. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md."
    ;;
  *"client fidju-backend : secret absent"*)
    echo "::warning title=Cœur : faux annuaire des comptes::Le secret du client fidju-backend n'est pas posé sur le serveur : les comptes créés au back-office n'existent pas dans Keycloak et personne ne peut s'y connecter. Voir docs/backlog/actions/recette-secret-coeur-keycloak.md."
    ;;
  *)
    echo "::warning title=Cœur : état du client fidju-backend inconnu::Les lignes de keycloak/demarrer.sh n'indiquent pas l'état du client fidju-backend."
    ;;
esac

# Fournisseur de SMS du cœur (#353), lu dans le journal du cœur (ligne écrite par coeur/demarrer.sh, sans identifiant,
# mot de passe ni numéro). Jamais bloquant : sans identifiants, le déploiement réussit avec le faux fournisseur (accord
# écrit du titulaire du 19 novembre 2026), annoncé en annotation. Ce script n'appelle jamais LAfricaMobile.
etat_sms="$(docker compose logs --no-color --since "$debut_demarrage" coeur 2>/dev/null |
  sed -n 's/^.*\[fidju-coeur\] \(SMS : .*\)$/\1/p' | tail -n 1)" || etat_sms=""
log "COEUR : ${etat_sms:-SMS : fournisseur du cœur inconnu}"
case "$etat_sms" in
  *"SMS : LAfricaMobile"*"AUCUN SMS RÉEL"*)
    echo "::warning title=Cœur : SMS réels refusés, liste ou plafond absent ou mal formé::Le cœur est sur LAfricaMobile, mais la liste fermée ou le plafond quotidien est absent ou mal formé : il refuse tout envoi réel (refus par défaut, refus journalisés). Voir docs/backlog/actions/recette-sms-lafricamobile.md." ;;
  *"SMS : LAfricaMobile"*) ;;
  *"SMS : faux fournisseur"*)
    echo "::warning title=Cœur : faux fournisseur de SMS::Les identifiants LAfricaMobile ne sont pas posés sur le serveur : aucun SMS ne part et personne ne peut se connecter par SMS. Voir docs/backlog/actions/recette-sms-lafricamobile.md." ;;
  *"SMS : ATTENTION"*)
    echo "::warning title=Cœur : identifiants SMS incomplets::L'identifiant ou le mot de passe LAfricaMobile manque ou est illisible : le cœur reste sur le faux fournisseur de SMS (saisie pas finie). La cause est dans la ligne COEUR du journal. Voir docs/backlog/actions/recette-sms-lafricamobile.md." ;;
  *)
    echo "::warning title=Cœur : fournisseur de SMS inconnu::Le journal du cœur n'indique pas le fournisseur de SMS retenu." ;;
esac

# Connexion du passager (L1-ACC-01, #671), lue dans le journal du cœur (ligne écrite par coeur/demarrer.sh, qui ne contient
# jamais la clé). Les deux routes, requestOtp et verifyOtp, sont ouvertes ou fermées ensemble. Jamais bloquant : fermée, le
# déploiement réussit ; ouverte, il l'annonce clairement (elle n'est ouverte que par le geste du titulaire).
etat_passager="$(docker compose logs --no-color --since "$debut_demarrage" coeur 2>/dev/null |
  sed -n 's/^.*\[fidju-coeur\] \(connexion du passager : .*\)$/\1/p' | tail -n 1)" || etat_passager=""
log "COEUR : ${etat_passager:-connexion du passager : état inconnu}"
case "$etat_passager" in
  *"connexion du passager : OUVERTE"*)
    echo "::warning title=Connexion du passager OUVERTE::Les routes requestOtp et verifyOtp sont ouvertes sur la recette (clé de signature du ticket posée et geste d'ouverture fait) : des SMS peuvent partir si les identifiants SMS sont posés. Pour refermer : docs/backlog/actions/recette-cle-ticket-passager.md, « En cas de soupçon »." ;;
  *"connexion du passager : FERMÉE, ATTENTION"*)
    echo "::warning title=Connexion du passager fermée, clé ou administration des comptes en défaut::La clé de signature du ticket est posée mais mal formée, illisible, ou l'administration des comptes n'est pas sur le vrai Keycloak : requestOtp et verifyOtp restent fermées (401). La cause est dans la ligne COEUR du journal. Voir docs/backlog/actions/recette-cle-ticket-passager.md." ;;
  *"connexion du passager : FERMÉE, clé de signature posée mais le geste d'ouverture n'est pas fait"*)
    echo "::notice title=Connexion du passager fermée, clé posée sans geste d'ouverture::La clé de signature du ticket est posée, mais l'interrupteur d'ouverture n'est pas à OUVERT : requestOtp et verifyOtp répondent 401. Le geste du titulaire (generer-cle-ticket.sh, passage complet) l'écrit. Voir docs/backlog/actions/recette-cle-ticket-passager.md." ;;
  *"connexion du passager : FERMÉE"*)
    echo "::notice title=Connexion du passager fermée::La clé de signature du ticket n'est pas posée : requestOtp et verifyOtp répondent 401 (état attendu avant le geste du titulaire). Voir docs/backlog/actions/recette-cle-ticket-passager.md." ;;
  *)
    echo "::warning title=Connexion du passager : état inconnu::Le journal du cœur n'indique pas l'état de la connexion du passager." ;;
esac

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
env -u COMPOSE_FILE bash "$actuel/recette/nettoyer-images.sh" "${versions_gardees[@]}" ||
  log "   avertissement : nettoyage des images interrompu (sans effet sur la mise en ligne)."

docker compose ps
log "Recette mise en ligne."
