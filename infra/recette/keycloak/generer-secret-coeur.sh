#!/usr/bin/env bash
# Pose, SUR LE SERVEUR DE RECETTE, le secret du client `fidju-backend` du cœur (C22, #52, #702), puis fait
# prendre le client par Keycloak et le secret par le cœur. Geste humain :
# docs/backlog/actions/recette-secret-coeur-keycloak.md.
#
# Usage, sur le serveur, par le compte `deploy` (propriétaire du dossier des secrets) :
#   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh [--remplacer | --fermer]
#
#   (sans option)  génère un secret (256 bits tirés par openssl) s'il n'y en a pas, ou si le fichier est fermé. Un
#                  secret déjà posé n'est JAMAIS remplacé en silence ; mais le script ne s'arrête pas là : il
#                  CONTRÔLE l'état (ligne « réglé » de Keycloak, mode du cœur, vrai jeton) et, si un contrôle échoue
#                  (relance après un échec, SSH coupé, Keycloak en ATTENTION), refait les redémarrages ;
#   --remplacer    rotation : génère un nouveau secret et remplace l'ancien (secret soupçonné, ou changement
#                  prévu). L'ancien cesse de valoir dès le redémarrage de Keycloak, et le script le PROUVE (un jeton
#                  demandé avec l'ancien secret doit être refusé) ;
#   --fermer       geste d'urgence : écrit la valeur réservée FERME dans le fichier. Keycloak désactive le client et
#                  remplace son secret ; le cœur RESTE en mode Keycloak (le faux annuaire répondrait « réussi » au
#                  retrait d'un rôle que Keycloak garde) et chaque administration de compte échoue. Refait TOUJOURS
#                  les redémarrages et les contrôles, même si le fichier est déjà fermé (relance après un échec), et
#                  finit par une preuve : le client refuse un jeton, et l'ancien secret aussi. Relancer sans option
#                  pour poser un nouveau secret.
#
# Le secret est écrit SUR PLACE dans <secrets>/fidju_backend_client_secret (même fichier, donc même inode : il est
# monté dans Keycloak et dans le cœur), 0444 comme les autres secrets (le dossier est en 0700). Il n'est jamais
# affiché, jamais passé en argument d'une commande, jamais copié ailleurs que dans ce fichier ; la seule autre copie,
# l'ancien secret gardé le temps de prouver qu'il est refusé, vit dans /dev/shm (mémoire) en 0600 et est effacée à la
# sortie.
# Puis : redémarrage de Keycloak (qui règle ou ferme le client, keycloak/demarrer.sh), attente de la ligne
# `client fidju-backend : …` attendue, redémarrage du cœur (qui relit le fichier et choisit son mode,
# coeur/demarrer.sh), attente de sa santé, et contrôles (verifier-client-coeur.sh).
# FIDJU_RACINE (défaut /opt/fidju), FIDJU_ATTENTE (secondes entre deux relevés, défaut 5) et FIDJU_DELAI (secondes
# d'attente au plus, défaut 300) ne servent qu'aux essais (infra/scripts/tester-generer-secret-coeur.sh).
set -euo pipefail

racine="${FIDJU_RACINE:-/opt/fidju}"
secrets="$racine/secrets"
pile="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
fichier="$secrets/fidju_backend_client_secret"
attente="${FIDJU_ATTENTE:-5}"
delai="${FIDJU_DELAI:-300}"
reserve=FERME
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

# État du fichier : absent (vide ou blancs), ferme, pose, illisible.
etat_fichier() {
  local brut
  brut="$(cat "$fichier"; printf x)"
  brut="${brut%x}"
  if [ -z "${brut//[[:space:]]/}" ]; then echo absent
  elif [ "$brut" = "$reserve" ]; then echo ferme
  elif [[ "$brut" =~ ^[A-Za-z0-9_-]{32,128}$ ]]; then echo pose
  else echo illisible
  fi
}

# Ancien secret : copie en mémoire, pour prouver ensuite qu'il est refusé. Jamais affichée.
ancien=""
trap '[ -z "$ancien" ] || rm -f "$ancien"' EXIT
garder_ancien() {
  [ "$(etat_fichier)" = pose ] || return 0
  ancien="$(mktemp -p /dev/shm fidju-ancien.XXXXXX 2>/dev/null || mktemp)"
  chmod 0600 "$ancien"
  cat "$fichier" >"$ancien"
}

umask 077
cd "$pile"
dc() { docker compose -f compose.yaml "$@"; }
# Instant de démarrage (RFC 3339) du processus en cours du service $1 ; vide s'il est introuvable.
demarre_a() {
  local id
  id="$(dc ps -q "$1" 2>/dev/null || true)"
  [ -z "$id" ] || docker inspect -f '{{.State.StartedAt}}' "$id" 2>/dev/null || true
}

# Redémarre Keycloak et attend qu'il ait réglé (ou fermé) le client : ligne $1 attendue dans son journal.
redemarrer_keycloak() {
  local attendu="$1" debut journal fin
  log "redémarrage de Keycloak (environ une minute) : il règle ou ferme le client fidju-backend."
  dc restart keycloak >/dev/null
  # Journal lu depuis le démarrage du nouveau processus : les dernières lignes de l'ancien ne comptent pas.
  debut="$(demarre_a keycloak)"
  [ -n "$debut" ] || die "heure de démarrage de Keycloak introuvable. Le script peut être relancé tel quel."
  fin=$((SECONDS + delai))
  while :; do
    journal="$(dc logs --no-color --since "$debut" keycloak 2>/dev/null | grep -F '[fidju-keycloak]' || true)"
    if grep -qF 'réglages terminés' <<<"$journal"; then break; fi
    if grep -qF 'ATTENTION' <<<"$journal" || [ "$SECONDS" -ge "$fin" ]; then
      printf '%s\n' "$journal"
      die "les réglages de Keycloak ne sont pas terminés (lignes ci-dessus). Le script peut être relancé tel quel."
    fi
    sleep "$attente"
  done
  grep -F '[fidju-keycloak] client fidju-backend' <<<"$journal" || true
  grep -qF "$attendu" <<<"$journal" || die "Keycloak n'a pas écrit la ligne « $attendu » (lignes ci-dessus). Le script peut être relancé tel quel."
}

redemarrer_coeur() {
  local debut id fin
  log "redémarrage du cœur : il relit le fichier et choisit son mode d'administration des comptes."
  debut="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  dc restart coeur >/dev/null
  fin=$((SECONDS + delai))
  id="$(dc ps -q coeur)"
  [ -n "$id" ] || die "le service coeur n'existe pas."
  until [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null)" = healthy ]; do
    if [ "$SECONDS" -ge "$fin" ]; then
      dc logs --no-color --tail 40 coeur || true
      die "le cœur n'est pas en bonne santé après son redémarrage (journal ci-dessus). Le script peut être relancé tel quel."
    fi
    sleep "$attente"
  done
  dc logs --no-color --since "$debut" coeur 2>/dev/null | grep -F '[fidju-coeur] administration des comptes' | tail -n 1 || true
}

# Contrôles de l'état courant, SANS rien redémarrer. $1 : pose ou ferme. Code 0 si tout est conforme ; sinon le motif
# est écrit et le code est 1. Dernière ligne du journal de Keycloak, dernière annonce du cœur, cœur démarré APRÈS
# l'écriture du fichier (il ne lit le secret qu'à son démarrage), vrai jeton demandé, et, s'il y en a un, ancien
# secret refusé.
controler() {
  local voulu="$1" ligne_kc ligne_coeur id sante debut_coeur ecrit
  ligne_kc="$(dc logs --no-color keycloak 2>/dev/null | grep -F '[fidju-keycloak] client fidju-backend :' | tail -n 1 || true)"
  ligne_coeur="$(dc logs --no-color coeur 2>/dev/null | grep -F '[fidju-coeur] administration des comptes' | tail -n 1 || true)"
  if [ "$voulu" = pose ]; then
    grep -qF 'client fidju-backend : réglé' <<<"$ligne_kc" || { log "contrôle : Keycloak n'a pas réglé le client (dernière ligne : ${ligne_kc:-aucune})."; return 1; }
    grep -qF 'Keycloak (secret du client fidju-backend posé)' <<<"$ligne_coeur" || { log "contrôle : le cœur n'est pas en mode Keycloak avec le secret posé (${ligne_coeur:-aucune annonce})."; return 1; }
  else
    grep -qF 'client fidju-backend : fermé' <<<"$ligne_kc" || { log "contrôle : Keycloak n'a pas fermé le client (dernière ligne : ${ligne_kc:-aucune})."; return 1; }
    grep -qF 'FERMÉ' <<<"$ligne_coeur" || { log "contrôle : le cœur n'a pas annoncé le client fermé (${ligne_coeur:-aucune annonce})."; return 1; }
  fi
  # Rotation interrompue avant le redémarrage du cœur : Keycloak accepte le nouveau secret, le cœur garde l'ancien.
  # Une heure illisible vaut un échec, jamais un contrôle sauté.
  debut_coeur="$(demarre_a coeur)"
  [ -z "$debut_coeur" ] || debut_coeur="$(date -d "$debut_coeur" +%s%N 2>/dev/null || true)"
  ecrit="$(date -r "$fichier" +%s%N 2>/dev/null || true)"
  if ! [[ "$debut_coeur" =~ ^[0-9]+$ && "$ecrit" =~ ^[0-9]+$ ]] || [ "$debut_coeur" -le "$ecrit" ]; then
    log "contrôle : le cœur n'a pas redémarré depuis l'écriture du fichier du secret."
    return 1
  fi
  id="$(dc ps -q coeur)"
  sante="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || true)"
  [ "$sante" = healthy ] || { log "contrôle : le cœur n'est pas en bonne santé ($sante)."; return 1; }
  bash "$pile/verifier-client-coeur.sh" "$secrets" || { log "contrôle : le jeton ne se comporte pas comme attendu (message ci-dessus)."; return 1; }
  if [ -n "$ancien" ]; then
    bash "$pile/verifier-client-coeur.sh" --refuse "$ancien" || { log "contrôle : le refus de l'ancien secret n'est pas prouvé (message ci-dessus)."; return 1; }
  fi
}

appliquer() {
  if [ "$1" = pose ]; then redemarrer_keycloak 'client fidju-backend : réglé'; else redemarrer_keycloak 'client fidju-backend : fermé'; fi
  redemarrer_coeur
}

nouveau_secret() {
  local nouveau
  nouveau="$(openssl rand -hex 32)"
  [[ "$nouveau" =~ ^[0-9a-f]{64}$ ]] || die "génération du secret impossible."
  # Écriture sur place : le fichier est monté dans les conteneurs, un remplacement par renommage les en couperait.
  printf '%s' "$nouveau" >"$fichier"
  chmod 0444 "$fichier"
  log "secret écrit dans $fichier (jamais affiché)."
}

case "$mode" in
  fermer)
    garder_ancien
    printf '%s' "$reserve" >"$fichier"
    chmod 0444 "$fichier"
    log "client fermé dans le fichier : Keycloak désactivera le client, le cœur reste en mode Keycloak et ses appels échoueront."
    appliquer ferme
    controler ferme || die "la fermeture n'est pas prouvée (message ci-dessus). Le script peut être relancé tel quel : il refait les redémarrages et les contrôles."
    log "terminé : client FERMÉ et prouvé (jeton refusé${ancien:+, ancien secret refusé}). Fermer ne défait pas ce qu'un voleur a pu faire : lire la fiche, « Après un vol de secret ». Poser un nouveau secret : $0"
    ;;
  remplacer)
    garder_ancien
    nouveau_secret
    appliquer pose
    controler pose || die "la rotation n'est pas prouvée (message ci-dessus). Le script peut être relancé : « $0 » sans option reprend les redémarrages et les contrôles."
    log "terminé : nouveau secret accepté${ancien:+, ancien secret refusé}."
    ;;
  poser)
    etat="$(etat_fichier)"
    case "$etat" in
      illisible) die "le contenu du fichier n'est ni un secret ni la valeur réservée : utiliser $0 --remplacer pour le remplacer." ;;
      pose)
        log "secret déjà posé : gardé (jamais remplacé en silence). Contrôle de l'état en cours. Pour une rotation : $0 --remplacer ; pour fermer en urgence : $0 --fermer."
        if controler pose; then
          log "terminé : rien à refaire, le cœur administre les comptes de Keycloak par le client fidju-backend."
          exit 0
        fi
        log "l'état n'est pas conforme : redémarrages repris."
        ;;
      *) nouveau_secret ;;
    esac
    appliquer pose
    controler pose || die "Keycloak n'accepte pas le secret posé ou le cœur n'est pas branché (message ci-dessus). Le script peut être relancé tel quel."
    log "terminé : le cœur administre les comptes de Keycloak par le client fidju-backend."
    ;;
esac
