#!/usr/bin/env bash
# Essai, sans Docker en marche et sans réseau, de l'ouverture de la connexion du passager par
# infra/recette/coeur/demarrer.sh (L1-ACC-01, #671 ; ADR 0078, 0086 et 0090) : le VRAI script est joué contre des fichiers
# de secrets FICTIFS et des clés JETABLES (openssl), dans tous les états de la clé de signature du ticket et de
# l'administration des comptes. Prouve que :
#   - les deux routes (requestOtp, verifyOtp) s'ouvrent ENSEMBLE, seulement avec une clé EC P-256 PKCS#8 bien formée, le
#     secret du client fidju-backend posé ET l'interrupteur passenger_login_open égal à OUVERT ; sinon elles restent fermées ensemble (aucune limite de requestOtp transmise,
#     clé neutralisée par un argument vide) ;
#   - ouvert, le cœur reçoit l'adresse interne de Keycloak, l'émetteur et l'audience de compose.yaml, et exactement les
#     limites de l'ADR 0078 (20 par 15m, 100 par 1h, 2s) ;
#   - une clé absente, vide, faite de blancs, illisible, mal formée (autre courbe, autre type, tronquée, pas du Base64) ne
#     fait jamais tomber le démarrage et n'est jamais écrite, ni sur la sortie ni dans l'environnement du cœur ;
#   - les valeurs héritées de l'environnement ne s'imposent pas.
# Si `docker compose` et `jq` sont là, contrôle aussi compose.yaml (secret monté sous le nom de la propriété Spring).
# Usage : infra/scripts/tester-coeur-ticket-demarrer.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
coeur="$racine/infra/recette/coeur/demarrer.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
d="$tmp/secrets"
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi; }
command -v openssl >/dev/null || { echo "openssl est requis." >&2; exit 2; }

cle=fidju.account.passenger-ticket.private-key
admin="$tmp/admin-secret"
neutre="--fidju.account.passenger-ticket.private-key="
limites="20 15m 100 1h 2s"
ferme_final="sans sans sans sans sans sans sans"

# Clés jetables. PEM d'OpenSSL (avec la clé publique), Base64 nu, PKCS#8 sans clé publique ; puis les mauvaises.
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$tmp/p256.pem" 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -in "$tmp/p256.pem" -outform DER | openssl base64 -A >"$tmp/p256.b64"
openssl ecparam -name prime256v1 -genkey -noout -out "$tmp/sec1.pem" 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -in "$tmp/sec1.pem" -out "$tmp/p256-court.pem" 2>/dev/null
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-384 -out "$tmp/p384.pem" 2>/dev/null
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$tmp/rsa.pem" 2>/dev/null
openssl genpkey -algorithm ED25519 -out "$tmp/ed25519.pem" 2>/dev/null
openssl pkey -in "$tmp/p256.pem" -aes256 -passout pass:essai -out "$tmp/chiffree.pem" 2>/dev/null
for f in p256.pem p256.b64 p256-court.pem p384.pem rsa.pem ed25519.pem chiffree.pem sec1.pem; do
  [ -s "$tmp/$f" ] || { echo "clé jetable $f non générée (openssl) : essai impossible." >&2; exit 2; }
done
# Un morceau reconnaissable de la clé (Base64 de la 2e ligne du PEM), pour prouver qu'elle ne sort nulle part.
morceau="$(sed -n 2p "$tmp/p256.pem")"
[ "${#morceau}" -ge 40 ] || { echo "clé jetable inattendue." >&2; exit 2; }

# Pose un état. $1 : fichier de la clé ("-" absent ; sinon chemin d'un fichier à copier, ou « = » suivi du contenu, interprété
# par printf %b) ; $2 : secret du client fidju-backend ("-" absent, « pose », « ferme » ou contenu brut).
interr=OUVERT # contenu de l'interrupteur passenger_login_open posé par etat ("-" : fichier absent)
etat() {
  rm -rf "$d" "$admin"
  mkdir -p "$d"
  [ "$interr" = "-" ] || printf '%b' "$interr" >"$d/passenger_login_open"
  case "$1" in
    -) ;;
    =*) printf '%b' "${1#=}" >"$d/$cle" ;;
    *) cp "$1" "$d/$cle" ;;
  esac
  case "$2" in
    -) ;;
    pose) printf '%s' 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef >"$admin" ;;
    ferme) printf 'FERME' >"$admin" ;;
    *) printf '%b' "$2" >"$admin" ;;
  esac
}
# Joue le vrai script ; l'environnement hérité porte des valeurs trompeuses, qui doivent être écrasées ou effacées.
# La ligne FINAL donne : adresse Keycloak du ticket, quatre limites, durée minimale, puis les arguments reçus par le cœur.
jouer() {
  FIDJU_SECRETS_TICKET="$d" FIDJU_SECRETS_SMS="$tmp/sms" FIDJU_SECRET_COEUR="$admin" \
    FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER="${emetteur-fidju-coeur-recette}" FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE="${audience-fidju-keycloak-passager-recette}" \
    FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY=heritee FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL=heritee \
    FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT=heritee FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW=heritee \
    FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT=heritee FIDJU_ACCOUNT_OTP_GLOBAL_SMS_WINDOW=heritee FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME=heritee \
    bash "$coeur" bash -c 'echo "FINAL ${FIDJU_ACCOUNT_PASSENGER_TICKET_SERVER_URL-sans} ${FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT-sans} ${FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_WINDOW-sans} ${FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT-sans} ${FIDJU_ACCOUNT_OTP_GLOBAL_SMS_WINDOW-sans} ${FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME-sans} ${FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY-sans}"; echo "ARGS $*"; env' _ >"$tmp/sortie" 2>&1
}
final() { sed -n 's/^FINAL //p' "$tmp/sortie" | head -n 1; }
args() { sed -n 's/^ARGS //p' "$tmp/sortie" | head -n 1; }
ligne() { grep -F -m1 '[fidju-coeur] connexion du passager :' "$tmp/sortie"; }
adresse=http://keycloak:8080/auth
# Vue complète d'un état : « ouverte » ou « fermee », avec ce que le cœur reçoit.
ouverte() { [ "$(final)" = "$adresse $limites sans" ] && [ "$(args)" = "" ] && [[ "$(ligne)" == *"connexion du passager : OUVERTE"* ]] && echo oui || echo non; }
# Fermée : aucune limite de requestOtp, aucune adresse, clé neutralisée, ligne FERMÉE contenant $1.
fermee() { [ "$(final)" = "$ferme_final" ] && [ "$(args)" = "$neutre" ] && [[ "$(ligne)" == *"connexion du passager : FERMÉE, "*"$1"*"requestOtp et verifyOtp répondent 401"* ]] && echo oui || echo non; }
sans_fuite() { grep -qF -e "$morceau" -e "$(cat "$tmp/p256.b64")" "$tmp/sortie" && echo fuite || echo propre; }
cmd_cle() { # le contenu de la clé ne figure ni dans la sortie ni dans l'environnement du cœur
  sans_fuite
}

echo "Connexion du passager : ouverte seulement avec une clé bien formée, le vrai Keycloak et l'interrupteur OUVERT"
etat "$tmp/p256.pem" pose; jouer
verifie "clé PEM d'OpenSSL et secret fidju-backend posé : OUVERTE, adresse de Keycloak et limites de l'ADR 0078" "oui" "$(ouverte)"
verifie "  … la clé n'est ni dans la sortie ni dans l'environnement du cœur (ni argument ni variable)" "propre" "$(cmd_cle)"
verifie "  … l'environnement hérité de la clé est effacé (le cœur la lit dans le fichier, configtree)" "sans" "$(final | awk '{print $NF}')"
etat "$tmp/p256.b64" pose; jouer
verifie "clé en Base64 nu (sans enveloppe PEM) : OUVERTE" "oui" "$(ouverte)"
etat "$tmp/p256-court.pem" pose; jouer
verifie "clé PKCS#8 sans clé publique : OUVERTE" "oui" "$(ouverte)"
{ cat "$tmp/p256.pem"; printf '\n\n'; } | sed 's/$/\r/' >"$tmp/crlf.pem"
etat "$tmp/crlf.pem" pose; jouer
verifie "clé PEM avec fins de ligne Windows et lignes vides : OUVERTE" "oui" "$(ouverte)"
{ printf '\n  '; cat "$tmp/p256.pem"; printf '  \n'; } >"$tmp/espaces.pem"
etat "$tmp/espaces.pem" pose; jouer
verifie "clé PEM entourée de blancs : OUVERTE" "oui" "$(ouverte)"

echo "Interrupteur d'ouverture (geste du titulaire) : exigé en plus de la clé"
for i in - '' ' \n' ouvert OUVERT\\n ' OUVERT' oui OUVERTE; do
  interr="$i"; etat "$tmp/p256.pem" pose; jouer
  verifie "clé et secret fidju-backend posés, interrupteur « ${i//\\n/\\n} » : FERMÉE, le geste n'est pas fait" "oui" "$(fermee "le geste d'ouverture n'est pas fait")"
done
interr=-; etat - pose; jouer
verifie "interrupteur sans clé : FERMÉE (clé absente)" "oui" "$(fermee 'clé de signature du ticket absente')"
interr=OUVERT; etat - pose; jouer
verifie "interrupteur OUVERT sans clé : FERMÉE (clé absente)" "oui" "$(fermee 'clé de signature du ticket absente')"
etat "$tmp/p256.pem" -; jouer
verifie "interrupteur OUVERT, clé posée, faux annuaire : FERMÉE" "oui" "$(fermee 'faux compte')"
interr=OUVERT

echo "Clé absente : les deux routes restent fermées, ensemble"
etat - pose; jouer
verifie "aucun fichier : FERMÉE, aucune limite, clé neutralisée, valeurs héritées effacées" "oui" "$(fermee 'clé de signature du ticket absente')"
etat '=' pose; jouer
verifie "fichier vide (comme le crée deployer.sh) : FERMÉE" "oui" "$(fermee 'clé de signature du ticket absente')"
etat '= \n\n  ' pose; jouer
verifie "fichier fait de blancs : FERMÉE" "oui" "$(fermee 'clé de signature du ticket absente')"
etat "=-----BEGIN PRIVATE KEY-----\n-----END PRIVATE KEY-----\n" pose; jouer
verifie "enveloppe PEM sans contenu : FERMÉE comme une clé absente" "oui" "$(fermee 'clé de signature du ticket absente')"

echo "Clé mal formée : le cœur démarre, FERMÉE, avec ATTENTION et sans écrire le contenu"
for mauvaise in p384 rsa ed25519 chiffree sec1; do
  etat "$tmp/$mauvaise.pem" pose; jouer
  verifie "clé « $mauvaise » (pas une clé EC P-256 PKCS#8) : FERMÉE, ATTENTION" "oui" "$(fermee 'ATTENTION, le fichier de la clé de signature du ticket n'"'"'est pas une clé EC P-256')"
done
head -c 60 "$tmp/p256.b64" >"$tmp/tronquee.b64"
etat "$tmp/tronquee.b64" pose; jouer
verifie "clé tronquée (Base64 valide, DER incomplet) : FERMÉE, ATTENTION" "oui" "$(fermee 'ATTENTION')"
sed 's/.$//' "$tmp/p256.b64" >"$tmp/non-multiple.b64"
etat "$tmp/non-multiple.b64" pose; jouer
verifie "clé dont la longueur n'est pas un multiple de 4 : FERMÉE, ATTENTION" "oui" "$(fermee 'ATTENTION')"
for texte in 'ZZ-contenu-fictif' 'ESSAI-CLE-MAL-FORMEE' '-----BEGIN EC PRIVATE KEY-----\nAAAA\n-----END EC PRIVATE KEY-----' 'QUFBQUFBQUFBQUFB'; do
  etat "=$texte" pose; jouer
  verifie "contenu « ${texte:0:22} » : FERMÉE, ATTENTION" "oui" "$(fermee 'ATTENTION')"
  verifie "  … le contenu du fichier n'est pas écrit" "0" "$(grep -c -F -e "${texte:0:12}" "$tmp/sortie" | tr -d ' ')"
done
# Une clé bien formée dont on change un octet de l'algorithme (courbe inconnue) : refusée avant le cœur.
sed 's/MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEH/MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEI/' "$tmp/p256.b64" >"$tmp/courbe-alteree.b64"
cmp -s "$tmp/p256.b64" "$tmp/courbe-alteree.b64" && { echo "fixture inattendue : la clé jetable n'a pas l'identifiant de courbe attendu." >&2; exit 2; }
etat "$tmp/courbe-alteree.b64" pose; jouer
verifie "identifiant de courbe altéré : FERMÉE, ATTENTION" "oui" "$(fermee 'ATTENTION')"

echo "Clé bien formée mais administration des comptes encore sur le faux annuaire : FERMÉE (ADR 0090)"
etat "$tmp/p256.pem" -; jouer
verifie "secret fidju-backend absent : FERMÉE, la ligne dit « faux compte »" "oui" "$(fermee 'ATTENTION, clé de signature posée mais l'"'"'administration des comptes n'"'"'est pas sur le vrai Keycloak')"
etat "$tmp/p256.pem" ''; jouer
verifie "secret fidju-backend vide (comme le crée deployer.sh) : FERMÉE" "oui" "$(fermee 'faux compte')"
etat "$tmp/p256.pem" ' \n'; jouer
verifie "secret fidju-backend fait de blancs : FERMÉE" "oui" "$(fermee 'faux compte')"
etat "$tmp/p256.pem" ferme; jouer
verifie "client fidju-backend FERMÉ (geste d'urgence) : FERMÉE, la ligne le dit" "oui" "$(fermee 'le client fidju-backend est FERMÉ')"
verifie "  … le cœur reste en mode Keycloak (jamais le faux annuaire)" "keycloak" "$(sed -n 's/^FIDJU_KC_ADMIN_PROVIDER=//p' "$tmp/sortie")"
etat "$tmp/p256.pem" pose; emetteur='' jouer
verifie "émetteur du ticket absent de la configuration : FERMÉE, ATTENTION (jamais un cœur qui refuse de démarrer)" "oui" "$(fermee 'émetteur ou audience du ticket absents')"
etat "$tmp/p256.pem" pose; audience='' jouer
verifie "audience du ticket absente : FERMÉE, ATTENTION" "oui" "$(fermee 'émetteur ou audience du ticket absents')"
unset emetteur audience

if [ "$(id -u)" != 0 ]; then
  etat "$tmp/p256.pem" pose
  chmod 000 "$d/$cle"
  jouer
  verifie "fichier de la clé illisible : FERMÉE, ATTENTION « droits du fichier »" "oui" "$(fermee 'ATTENTION, le fichier de la clé de signature du ticket existe mais n'"'"'est pas lisible')"
else
  echo "  [omis]   fichier illisible : l'essai tourne en root, qui lit tout"
fi

echo "Aucune variable d'environnement ne décide de l'ouverture"
etat "$tmp/p256.pem" pose
FIDJU_PASSENGER_LOGIN=off FIDJU_SECRETS_TICKET="$d" FIDJU_SECRETS_SMS="$tmp/sms" FIDJU_SECRET_COEUR="$admin" \
  FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER=a FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE=b bash "$coeur" bash -c 'echo "FINAL ${FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT-sans}"' >"$tmp/sortie" 2>&1
verifie "une variable d'environnement quelconque ne ferme ni n'ouvre : les fichiers montés décident" "oui" "$(grep -qx 'FINAL 20' "$tmp/sortie" && echo oui || echo non)"
etat - pose
sortie_cmd="$(FIDJU_SECRETS_TICKET="$d" FIDJU_SECRETS_SMS="$tmp/sms" FIDJU_SECRET_COEUR="$admin" bash "$coeur" bash -c 'echo "commande lancée : $0"' arg-du-coeur 2>&1 | tail -n 1)"
verifie "la commande du cœur est lancée avec ses arguments (clé absente)" "commande lancée : arg-du-coeur" "$sortie_cmd"
etat "$tmp/p256.pem" pose
sortie_cmd="$(FIDJU_SECRETS_TICKET="$d" FIDJU_SECRETS_SMS="$tmp/sms" FIDJU_SECRET_COEUR="$admin" FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER=a FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE=b bash "$coeur" bash -c 'echo "commande lancée : $0"' arg-du-coeur 2>&1 | tail -n 1)"
verifie "la commande du cœur est lancée avec ses arguments (connexion ouverte)" "commande lancée : arg-du-coeur" "$sortie_cmd"

echo "Les arguments des SMS et de la clé se cumulent"
etat "$tmp/p384.pem" pose
mkdir -p "$tmp/sms"
printf 'ESSAI-ID' >"$tmp/sms/fidju.notification.sms.lafricamobile.account-id"; printf 'essai-mdp' >"$tmp/sms/fidju.notification.sms.lafricamobile.password"
printf 'mal formée' >"$tmp/sms/fidju.notification.sms.allowed-numbers"; printf '3' >"$tmp/sms/fidju.notification.sms.daily-cap"
jouer
verifie "liste SMS mal formée et clé mal formée : les trois arguments neutralisent, dans cet ordre" \
  "--fidju.notification.sms.allowed-numbers= --fidju.notification.sms.daily-cap= $neutre" "$(args)"

echo "Pile de recette : compose.yaml"
if command -v jq >/dev/null && docker compose version >/dev/null 2>&1; then
  config="$tmp/config.json"
  if FIDJU_SECRETS_DIR="$tmp" FIDJU_DOMAIN=localhost FIDJU_APK_DIR="$tmp" \
    FIDJU_CORE_IMAGE=coeur:essai FIDJU_BACKOFFICE_IMAGE=bo:essai FIDJU_CARTE_IMAGE=carte:essai FIDJU_KEYCLOAK_IMAGE=kc:essai \
    FIDJU_OSRM_EXTRACT_URL=https://exemple.invalid/essai.pbf \
    docker compose -f "$racine/infra/recette/compose.yaml" config --format json >"$config" 2>"$tmp/config.err"; then
    verifie "le cœur monte la clé privée sous le nom de la propriété Spring, depuis le dossier des secrets du serveur" \
      "passenger_ticket_private_key $cle $tmp/passenger_ticket_private_key" \
      "$(jq -r '.services.coeur.secrets[] | select(.target == "'"$cle"'") | .source + " " + .target' "$config") $(jq -r '.secrets.passenger_ticket_private_key.file' "$config")"
    verifie "Keycloak ne monte pas la clé privée (clé publique seulement)" "0" \
      "$(jq -r '[.services.keycloak.secrets[] | select(.source == "passenger_ticket_private_key")] | length' "$config")"
    verifie "aucune variable de la clé, de l'adresse de Keycloak ni des limites de requestOtp dans l'environnement du cœur (décidées par demarrer.sh)" "0" \
      "$(jq -r '[.services.coeur.environment | keys[] | select(test("PASSENGER_?TICKET_(PRIVATE|SERVER)|REQUEST_OTP|ACCOUNT_OTP"; "i"))] | length' "$config")"
    verifie "émetteur et audience du ticket : mêmes valeurs pour le cœur et pour Keycloak, non vides" "oui" \
      "$(jq -r '.services as $s | ["ISSUER","AUDIENCE"] | all(. as $n | ("FIDJU_ACCOUNT_PASSENGER_TICKET_" + $n) as $v | ($s.coeur.environment[$v] // "") != "" and $s.coeur.environment[$v] == $s.keycloak.environment[$v]) | if . then "oui" else "non" end' "$config")"
  else
    ko "docker compose config a échoué : $(head -n 3 "$tmp/config.err")"
  fi
else
  echo "  [omis]   docker compose ou jq absent : compose.yaml non contrôlé ici (le job « Client du cœur en recette » de infra.yml le fait)"
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Connexion du passager : conforme."
