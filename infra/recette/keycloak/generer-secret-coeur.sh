#!/usr/bin/env bash
# Pose, SUR LE SERVEUR DE RECETTE, le secret du client `fidju-backend` du cœur (C22, #52, #702), puis fait
# prendre le client par Keycloak et le secret par le cœur. Geste humain :
# docs/backlog/actions/recette-secret-coeur-keycloak.md.
#
# Usage, sur le serveur, par le compte `deploy` (propriétaire du dossier des secrets) :
#   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh [--remplacer | --fermer]
#
#   (sans option)  génère un secret (256 bits tirés par openssl) s'il n'y en a pas ; un secret déjà posé n'est
#                  JAMAIS remplacé en silence : le script le dit et s'arrête ;
#   --remplacer    rotation : génère un nouveau secret et remplace l'ancien (secret soupçonné, ou changement
#                  prévu). L'ancien cesse de valoir dès le redémarrage de Keycloak ;
#   --fermer       geste d'urgence : vide le fichier. Keycloak désactive le client et remplace son secret, le cœur
#                  revient au faux annuaire. Aucun secret n'est généré ; relancer sans option pour en poser un autre.
#
# Le secret est écrit SUR PLACE dans <secrets>/fidju_backend_client_secret (même fichier, donc même inode : il est
# monté dans Keycloak et dans le cœur), 0444 comme les autres secrets (le dossier est en 0700). Il n'est jamais
# affiché, jamais passé en argument d'une commande, jamais copié ailleurs que dans ce fichier.
# Puis : redémarrage de Keycloak (qui règle le client, keycloak/demarrer.sh), attente de la ligne
# `client fidju-backend : …` attendue, redémarrage du cœur (qui relit le fichier et choisit son annuaire,
# coeur/demarrer.sh), attente de sa santé, et contrôle d'un vrai jeton de service (verifier-client-coeur.sh).
# FIDJU_RACINE (défaut /opt/fidju) ne sert qu'aux essais.
set -euo pipefail

racine="${FIDJU_RACINE:-/opt/fidju}"
secrets="$racine/secrets"
pile="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
fichier="$secrets/fidju_backend_client_secret"
mode=poser
case "${1:-}" in
  '') ;;
  --remplacer) mode=remplacer ;;
  --fermer) mode=fermer ;;
  *) echo "usage : $0 [--remplacer | --fermer]" >&2; exit 2 ;;
esac
log() { printf '[secret-coeur] %s\n' "$*"; }
die() { printf '[secret-coeur] ERREUR : %s\n' "$*" >&2; exit 1; }

command -v openssl >/dev/null || die "openssl est absent."
[ -d "$secrets" ] || die "dossier des secrets introuvable : $secrets (le serveur est-il préparé ?)."
[ -e "$fichier" ] || die "$fichier absent : lancer d'abord un déploiement de cette version (il crée le fichier, vide)."
[ -w "$secrets" ] || die "dossier des secrets non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."
[ -w "$fichier" ] || chmod u+w "$fichier" 2>/dev/null || die "$fichier non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."

secret_pose() { grep -q '[^[:space:]]' "$fichier"; }

umask 077
case "$mode" in
  poser)
    if [ -s "$fichier" ] && secret_pose; then
      log "secret déjà posé : gardé (jamais remplacé en silence). Pour une rotation : $0 --remplacer ; pour fermer en urgence : $0 --fermer."
      exit 0
    fi
    ;;
  fermer)
    if [ ! -s "$fichier" ] || ! secret_pose; then
      log "aucun secret posé : rien à fermer."
      exit 0
    fi
    ;;
esac

if [ "$mode" = fermer ]; then
  : >"$fichier"
  chmod 0444 "$fichier"
  log "secret retiré du fichier : le client sera désactivé par Keycloak, le cœur reviendra au faux annuaire."
else
  nouveau="$(openssl rand -hex 32)"
  [[ "$nouveau" =~ ^[0-9a-f]{64}$ ]] || die "génération du secret impossible."
  # Écriture sur place : le fichier est monté dans les conteneurs, un remplacement par renommage les en couperait.
  printf '%s' "$nouveau" >"$fichier"
  unset nouveau
  chmod 0444 "$fichier"
  log "secret écrit dans $fichier (jamais affiché)."
fi

cd "$pile"
debut="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
log "redémarrage de Keycloak (environ une minute) : il règle le client fidju-backend."
docker compose -f compose.yaml restart keycloak >/dev/null
attendu='client fidju-backend : réglé'
[ "$mode" != fermer ] || attendu='client fidju-backend : secret absent'
fin=$((SECONDS + 300))
while :; do
  journal="$(docker compose -f compose.yaml logs --no-color --since "$debut" keycloak 2>/dev/null | grep -F '[fidju-keycloak]' || true)"
  if grep -qF 'réglages terminés' <<<"$journal"; then break; fi
  if grep -qF 'ATTENTION' <<<"$journal" || [ "$SECONDS" -ge "$fin" ]; then
    printf '%s\n' "$journal"
    die "les réglages de Keycloak ne sont pas terminés (lignes ci-dessus)."
  fi
  sleep 5
done
grep -F '[fidju-keycloak] client fidju-backend' <<<"$journal" || true
grep -qF "$attendu" <<<"$journal" || die "Keycloak n'a pas écrit la ligne « $attendu » (lignes ci-dessus)."

log "redémarrage du cœur : il relit le fichier et choisit son annuaire des comptes."
debut_coeur="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
docker compose -f compose.yaml restart coeur >/dev/null
fin=$((SECONDS + 300))
id_coeur="$(docker compose -f compose.yaml ps -q coeur)"
[ -n "$id_coeur" ] || die "le service coeur n'existe pas."
until [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id_coeur" 2>/dev/null)" = healthy ]; do
  if [ "$SECONDS" -ge "$fin" ]; then
    docker compose -f compose.yaml logs --no-color --tail 40 coeur || true
    die "le cœur n'est pas en bonne santé après son redémarrage (journal ci-dessus)."
  fi
  sleep 5
done
docker compose -f compose.yaml logs --no-color --since "$debut_coeur" coeur 2>/dev/null | grep -F '[fidju-coeur] administration des comptes' | tail -n 1 || true

if [ "$mode" = fermer ]; then
  log "terminé : client désactivé, cœur revenu au faux annuaire. Poser un nouveau secret : $0"
  exit 0
fi
bash "$pile/verifier-client-coeur.sh" "$secrets" || die "Keycloak n'accepte pas le secret posé (message ci-dessus)."
log "terminé : le cœur administre les comptes de Keycloak par le client fidju-backend."
