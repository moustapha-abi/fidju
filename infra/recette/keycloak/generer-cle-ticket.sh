#!/usr/bin/env bash
# Génère, SUR LE SERVEUR DE RECETTE, la paire de clés du ticket de connexion du passager (L1-ACC-01, ADR 0077
# et 0086), puis redémarre Keycloak pour qu'il l'accepte. Geste humain : docs/backlog/actions/recette-cle-ticket-passager.md.
#
# Usage, sur le serveur, par le compte `deploy` (propriétaire du dossier des secrets) :
#   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-cle-ticket.sh [--sans-redemarrage]
#
#   - clé PRIVÉE : EC P-256, PKCS#8, PEM, dans <secrets>/passenger_ticket_private_key (0444, comme les autres
#     secrets : le dossier est en 0700, donc illisible pour les autres comptes). Elle ne quitte jamais le serveur
#     et n'est jamais affichée. Elle est destinée au cœur seul (variable FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY
#     ou secret monté, à brancher avec la route verifyOtp, #671) : Keycloak n'en a pas besoin ;
#   - clé PUBLIQUE : X.509 SubjectPublicKeyInfo en Base64, écrite SUR PLACE (même fichier, donc même inode : le
#     secret est un montage de fichier) dans <secrets>/passenger_ticket_public_keys. Keycloak la lit à son démarrage ;
#   - une clé privée déjà présente n'est JAMAIS remplacée : le script ne fait alors que remettre la clé publique
#     qui en découle. Pas de rotation ici (elle demande deux clés à la fois : ADR 0086, rotation annuelle) ;
#   - redémarrage de Keycloak (sauf --sans-redemarrage), puis attente de la ligne « clé(s) publique(s) réglée(s) » (son absence fait échouer le script).
# Écrit seulement l'empreinte (kid) de la clé publique : pas un secret, utile pour reconnaître la clé.
# FIDJU_RACINE (défaut /opt/fidju) ne sert qu'aux essais.
set -euo pipefail

racine="${FIDJU_RACINE:-/opt/fidju}"
secrets="$racine/secrets"
pile="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
privee="$secrets/passenger_ticket_private_key"
publique="$secrets/passenger_ticket_public_keys"
redemarrer=1
case "${1:-}" in
  '') ;;
  --sans-redemarrage) redemarrer=0 ;;
  *) echo "usage : $0 [--sans-redemarrage]" >&2; exit 2 ;;
esac
log() { printf '[cle-ticket] %s\n' "$*"; }
die() { printf '[cle-ticket] ERREUR : %s\n' "$*" >&2; exit 1; }

command -v openssl >/dev/null || die "openssl est absent."
[ -d "$secrets" ] || die "dossier des secrets introuvable : $secrets (le serveur est-il préparé ?)."
[ -e "$publique" ] || die "$publique absent : lancer d'abord un déploiement de cette version (il crée le fichier)."
[ -w "$secrets" ] || die "dossier des secrets non modifiable par ce compte : lancer ce script avec « sudo -u deploy »."

umask 077
if [ -e "$privee" ]; then
  log "clé privée déjà présente : gardée (jamais remplacée par ce script)."
else
  tmp="$(mktemp "$secrets/.cle-ticket.XXXXXX")"
  trap 'rm -f "$tmp"' EXIT
  openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$tmp" 2>/dev/null
  [ -s "$tmp" ] || die "génération de la clé impossible."
  chmod 0444 "$tmp"
  mv "$tmp" "$privee"
  trap - EXIT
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
  log "Keycloak non redémarré (--sans-redemarrage) : il lira la clé à son prochain démarrage."
  exit 0
fi
cd "$pile"
debut="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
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
log "terminé : Keycloak accepte désormais les tickets signés par la clé privée du serveur."
