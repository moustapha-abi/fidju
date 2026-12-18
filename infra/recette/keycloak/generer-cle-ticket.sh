#!/usr/bin/env bash
# Génère, SUR LE SERVEUR DE RECETTE, la paire de clés du ticket de connexion du passager (L1-ACC-01, ADR 0077
# et 0086), puis redémarre Keycloak pour qu'il l'accepte, puis le cœur pour qu'il la signe. Geste humain :
# docs/backlog/actions/recette-cle-ticket-passager.md.
#
# Usage, sur le serveur, par le compte `deploy` (propriétaire du dossier des secrets) :
#   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-cle-ticket.sh [--sans-redemarrage]
#
#   - clé PRIVÉE : EC P-256, PKCS#8, PEM, dans <secrets>/passenger_ticket_private_key (0444, comme les autres
#     secrets : le dossier est en 0700, donc illisible pour les autres comptes). Elle ne quitte jamais le serveur
#     et n'est jamais affichée. Elle est destinée au cœur seul, qui la lit dans ce fichier (secret monté, propriété
#     fidju.account.passenger-ticket.private-key) : Keycloak n'en a pas besoin. deployer.sh crée ce fichier VIDE : un
#     fichier vide ou fait de blancs compte comme une clé ABSENTE, et la clé est alors écrite SUR PLACE (même fichier,
#     donc même inode : le cœur le voit sans être recréé) ;
#   - clé PUBLIQUE : X.509 SubjectPublicKeyInfo en Base64, écrite SUR PLACE (même fichier, donc même inode : le
#     secret est un montage de fichier) dans <secrets>/passenger_ticket_public_keys. Keycloak la lit à son démarrage ;
#   - une clé privée déjà présente n'est JAMAIS remplacée : le script ne fait alors que remettre la clé publique
#     qui en découle. Pas de rotation ici (elle demande deux clés à la fois : ADR 0086, rotation annuelle) ;
#   - interrupteur d'ouverture <secrets>/passenger_login_open : le script le VIDE SUR PLACE dès son début (donc aussi avec
#     --sans-redemarrage), puis y écrit OUVERT (même inode, 0444) une fois Keycloak ayant accepté la clé, juste avant de
#     redémarrer le cœur. Il le vide de nouveau dès que la fin du script n'est pas « OUVERTE » (fin FERMÉE, erreur, interruption) :
#     poser ensuite le secret fidju-backend n'ouvre donc jamais les routes sans un nouveau passage complet de ce script.
#     Sans le contenu exact OUVERT, le cœur garde les deux routes fermées (coeur/demarrer.sh). Le cœur ne décide qu'à son
#     démarrage : si l'interrupteur était OUVERT au début, ou si le cœur a pu démarrer ouvert, le script le redémarre
#     une fois l'interrupteur vidé (ou, avec --sans-redemarrage, affiche la commande qui le ferme) ;
#   - avec --sans-redemarrage, le script pose seulement la paire de clés : Keycloak et le cœur ne sont pas redémarrés et
#     l'interrupteur reste vide. La connexion du passager ne s'ouvre qu'à un passage complet (sans cette option) ;
#   - redémarrage de Keycloak (sauf --sans-redemarrage), puis attente de la ligne « clé(s) publique(s) réglée(s) » (son absence fait
#     échouer le script) ; PUIS redémarrage du cœur, qui relit la clé et décide d'ouvrir ou non la connexion du passager
#     (coeur/demarrer.sh : requestOtp et verifyOtp s'ouvrent ensemble, seulement si le client fidju-backend est posé).
#     Le cœur n'est redémarré qu'après Keycloak : il ne signe jamais avant que Keycloak accepte la clé. Le script écrit la ligne
#     « connexion du passager » du cœur : OUVERTE, ou FERMÉE avec sa cause (ce n'est pas une erreur du script) ;
# Écrit seulement l'empreinte (kid) de la clé publique : pas un secret, utile pour reconnaître la clé.
# FIDJU_RACINE (défaut /opt/fidju), FIDJU_ATTENTE (secondes entre deux relevés, défaut 5) et FIDJU_DELAI (secondes
# d'attente au plus, défaut 300) ne servent qu'aux essais.
set -euo pipefail

racine="${FIDJU_RACINE:-/opt/fidju}"
secrets="$racine/secrets"
pile="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
privee="$secrets/passenger_ticket_private_key"
publique="$secrets/passenger_ticket_public_keys"
interrupteur="$secrets/passenger_login_open"
redemarrer=1
attente="${FIDJU_ATTENTE:-5}"
delai="${FIDJU_DELAI:-300}"
case "${1:-}" in
  '') ;;
  --sans-redemarrage) redemarrer=0 ;;
  *) echo "usage : $0 [--sans-redemarrage]" >&2; exit 2 ;;
esac
log() { printf '[cle-ticket] %s\n' "$*"; }
die() { printf '[cle-ticket] ERREUR : %s\n' "$*" >&2; exit 1; }

# Vide l'interrupteur SUR PLACE (même inode : le cœur le voit sans être recréé), le crée vide s'il manque.
vider_interrupteur() {
  if [ ! -e "$interrupteur" ]; then
    install -m 0444 /dev/null "$interrupteur" || return 1
    return 0
  fi
  [ -w "$interrupteur" ] || chmod u+w "$interrupteur" 2>/dev/null || return 1
  : >"$interrupteur" || return 1
  chmod 0444 "$interrupteur"
}

# État de sortie : etat_final=1 seulement quand le cœur a annoncé OUVERTE. coeur_peut_etre_ouvert=1 tant que le cœur
# en marche a pu démarrer ouvert (il ne relit l'interrupteur qu'à son démarrage).
tmp=''
etat_final=0
coeur_peut_etre_ouvert=0
commande_fermeture="cd $pile && docker compose -f compose.yaml restart coeur"
sortie() {
  code=$?
  trap - EXIT
  [ -z "$tmp" ] || rm -f "$tmp"
  if [ "$etat_final" != 1 ]; then
    if vider_interrupteur; then
      [ "$code" -eq 0 ] || log "interrupteur d'ouverture vidé : les routes ne s'ouvriront pas sans un nouveau passage complet de ce script."
    else
      printf '[cle-ticket] ATTENTION : interrupteur %s impossible à vider ; le vider à la main (: > fichier) avant toute pose du secret fidju-backend.\n' "$interrupteur" >&2
    fi
    if [ "$coeur_peut_etre_ouvert" = 1 ]; then
      if [ "$redemarrer" = 1 ] && (cd "$pile" && docker compose -f compose.yaml restart coeur >/dev/null 2>&1); then
        log "cœur redémarré une fois l'interrupteur vidé : les routes du passager sont fermées."
      else
        printf '[cle-ticket] ATTENTION : le cœur en marche a pu démarrer ouvert. Pour fermer les routes du passager, lancer : %s\n' "$commande_fermeture" >&2
      fi
    fi
  fi
  exit "$code"
}
trap sortie EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

command -v openssl >/dev/null || die "openssl est absent."
[ -d "$secrets" ] || die "dossier des secrets introuvable : $secrets (le serveur est-il préparé ?)."
[ -e "$publique" ] || die "$publique absent : lancer d'abord un déploiement de cette version (il crée le fichier)."
[ -w "$secrets" ] || die "dossier des secrets non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."

# Interrupteur vidé AU DÉBUT, avant toute autre opération : jamais ouvert par un script qui n'est pas allé au bout.
if [ -e "$interrupteur" ] && [ "$(cat "$interrupteur" 2>/dev/null || true)" = OUVERT ]; then
  coeur_peut_etre_ouvert=1
fi
vider_interrupteur || die "$interrupteur non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."
log "interrupteur d'ouverture vidé : $interrupteur (il n'est réécrit qu'après l'acceptation de la clé par Keycloak)."
if [ "$coeur_peut_etre_ouvert" = 1 ] && [ "$redemarrer" = 0 ]; then
  log "le cœur en marche avait été ouvert : il le reste jusqu'à son redémarrage (commande de fermeture : $commande_fermeture)."
fi

umask 077
# Une clé privée existe si le fichier a un contenu autre que des blancs : le fichier VIDE créé par deployer.sh n'est pas une clé.
if [ -e "$privee" ] && [ -n "$(tr -d '[:space:]' <"$privee")" ]; then
  log "clé privée déjà présente : gardée (jamais remplacée par ce script)."
else
  tmp="$(mktemp "$secrets/.cle-ticket.XXXXXX")"
  openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$tmp" 2>/dev/null
  [ -s "$tmp" ] || die "génération de la clé impossible."
  if [ -e "$privee" ]; then
    # Fichier vide déjà monté dans le cœur : écriture sur place, un renommage ne serait vu que par un conteneur recréé.
    [ -w "$privee" ] || chmod u+w "$privee" 2>/dev/null || die "$privee non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."
    cat "$tmp" >"$privee"
    chmod 0444 "$privee"
    rm -f "$tmp"
  else
    chmod 0444 "$tmp"
    mv "$tmp" "$privee"
  fi
  tmp=''
  log "clé privée générée : $privee (jamais affichée)."
fi
openssl pkey -in "$privee" -noout -text 2>/dev/null | grep -q 'prime256v1\|P-256' || die "$privee n'est pas une clé EC P-256."

cle="$(openssl pkey -in "$privee" -pubout -outform DER | openssl base64 -A)"
[[ "$cle" =~ ^[A-Za-z0-9+/]{40,}={0,2}$ ]] || die "clé publique illisible."
# Écriture sur place : le fichier est monté dans le conteneur, un remplacement par renommage le couperait de Keycloak.
[ ! -e "$publique" ] || chmod u+w "$publique"
printf '%s' "$cle" >"$publique"
chmod 0444 "$publique"
# Empreinte RFC 7638 (kid du ticket) : SHA-256 de {"crv","kty","x","y"}, les 64 derniers octets de la clé DER étant x puis y.
xy="$(openssl pkey -in "$privee" -pubout -outform DER | tail -c 64 | openssl base64 -A)"
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
x="$(printf '%s' "$xy" | openssl base64 -d -A | head -c 32 | b64url)"
y="$(printf '%s' "$xy" | openssl base64 -d -A | tail -c 32 | b64url)"
kid="$(printf '{"crv":"P-256","kty":"EC","x":"%s","y":"%s"}' "$x" "$y" | openssl dgst -sha256 -binary | b64url)"
log "clé publique écrite : $publique. Empreinte de la clé (kid) : $kid"

if [ "$redemarrer" = 0 ]; then
  log "Keycloak et cœur non redémarrés (--sans-redemarrage) : ils liront la clé à leur prochain démarrage (Keycloak d'abord). L'interrupteur reste vide : la connexion du passager ne s'ouvre qu'à un passage complet de ce script."
  exit 0
fi
cd "$pile"
# Instant à la nanoseconde : à la seconde près, « réglages terminés » d'un démarrage précédent, écrit pendant la même seconde,
# passerait pour celui de ce redémarrage.
debut="$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
log "redémarrage de Keycloak (environ une minute)."
docker compose -f compose.yaml restart keycloak >/dev/null
fin=$((SECONDS + 300))
lire_journal() { docker compose -f compose.yaml logs --no-color --since "$debut" keycloak 2>/dev/null || true; }
while :; do
  journal="$(lire_journal)"   # lu en entier avant tout grep -q : pas de SIGPIPE sous pipefail
  if grep -qF 'réglages terminés' <<<"$journal"; then break; fi
  if grep -qF 'ATTENTION' <<<"$journal" || [ "$SECONDS" -ge "$fin" ]; then
    grep -F '[fidju-keycloak]' <<<"$journal" || true
    die "les réglages de Keycloak ne sont pas terminés (lignes ci-dessus)."
  fi
  sleep 5
done
grep -F '[fidju-keycloak] ticket passager' <<<"$journal" || true
# « réglages terminés » s'écrit aussi quand le fichier est vide ou illisible : seule cette ligne prouve la clé acceptée.
grep -qF 'clé(s) publique(s) réglée(s)' <<<"$journal" ||
  die "Keycloak a démarré mais n'a pas réglé la clé publique (fichier vide ou illisible : voir les lignes « ticket passager » ci-dessus)."
log "Keycloak accepte désormais les tickets signés par la clé privée du serveur."

# Interrupteur d'ouverture, écrit sur place (le fichier est monté dans le cœur) seulement après l'acceptation de la clé.
# Dès cette écriture, le cœur qui démarre peut ouvrir : toute sortie sans OUVERTE le referme (fonction sortie).
chmod u+w "$interrupteur" 2>/dev/null || true
printf 'OUVERT' >"$interrupteur" || die "écriture de l'interrupteur impossible : $interrupteur."
chmod 0444 "$interrupteur"
coeur_peut_etre_ouvert=1
log "interrupteur d'ouverture écrit : $interrupteur."

# Cœur : redémarré seulement maintenant, pour qu'il ne signe pas avant que Keycloak accepte la clé. Même fichier, même
# inode (écriture sur place) : le conteneur le voit sans être recréé.
log "redémarrage du cœur : il relit la clé et décide d'ouvrir ou non la connexion du passager."
debut_coeur="$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
docker compose -f compose.yaml restart coeur >/dev/null
id_coeur="$(docker compose -f compose.yaml ps -q coeur)"
[ -n "$id_coeur" ] || die "le service coeur n'existe pas."
fin=$((SECONDS + delai))
until [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id_coeur" 2>/dev/null)" = healthy ]; do
  if [ "$SECONDS" -ge "$fin" ]; then
    docker compose -f compose.yaml logs --no-color --tail 40 coeur || true
    die "le cœur n'est pas en bonne santé après son redémarrage (journal ci-dessus). Keycloak accepte déjà la clé ; l'interrupteur est vidé et le script peut être relancé tel quel."
  fi
  sleep "$attente"
done
ligne="$(docker compose -f compose.yaml logs --no-color --since "$debut_coeur" coeur 2>/dev/null | grep -F '[fidju-coeur] connexion du passager' | tail -n 1 || true)"
log "${ligne:-[fidju-coeur] connexion du passager : état inconnu (ligne absente du journal du cœur)}"
case "$ligne" in
  *"connexion du passager : OUVERTE"*)
    etat_final=1
    log "terminé : la connexion du passager est OUVERTE sur la recette (requestOtp et verifyOtp ensemble). Sans identifiants SMS posés, l'état est OUVERTE mais aucun code n'arrive. Pour la refermer : fiche, « En cas de soupçon »." ;;
  *"connexion du passager : FERMÉE"*)
    coeur_peut_etre_ouvert=0
    log "terminé : la clé est posée et Keycloak l'accepte, mais la connexion du passager reste FERMÉE (cause ci-dessus ; requestOtp et verifyOtp répondent 401). L'interrupteur est vidé : ce n'est pas une erreur du script. Corriger la cause, puis relancer ce script (passage complet), qui réécrit l'interrupteur et redémarre le cœur." ;;
  *)
    die "le cœur n'a pas annoncé l'état de la connexion du passager. L'interrupteur est vidé ; le script peut être relancé tel quel." ;;
esac
