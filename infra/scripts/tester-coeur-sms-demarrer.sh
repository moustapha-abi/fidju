#!/usr/bin/env bash
# Essai, sans Docker en marche et sans réseau, du choix du fournisseur de SMS par infra/recette/coeur/demarrer.sh
# (#353, ADR 0062) : le VRAI script est joué contre des fichiers de secrets FICTIFS, dans tous les états (absents, vides,
# un seul identifiant, complets, liste ou plafond absents ou mal formés). Prouve le fournisseur retenu (jamais le faux fournisseur une fois les identifiants posés : liste ou plafond mal formés sont neutralisés), l'adresse de l'API
# et l'expéditeur (« Fidju », casse exacte), que rien de sensible ne sort ni sur la sortie ni dans l'environnement du
# cœur, et que la commande du cœur est bien lancée. Si `docker compose` et `jq` sont là, contrôle aussi compose.yaml
# (secrets montés sous les noms des propriétés Spring, ancienne variable sans effet retirée). N'appelle jamais LAfricaMobile.
# Usage : infra/scripts/tester-coeur-sms-demarrer.sh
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

# Valeurs FICTIVES évidentes : aucune ne vaut pour LAfricaMobile.
id_fictif=ESSAI-IDENTIFIANT-FICTIF
mdp_fictif=essai-mot-de-passe-fictif
num1=+221000000001
num2=+221000000002
p=fidju.notification.sms

# Pose un état : $1 id, $2 mot de passe, $3 liste, $4 plafond ("-" : fichier absent ; sinon contenu, interprété par printf %b).
etat() {
  rm -rf "$d"
  mkdir -p "$d"
  local f
  for f in "$p.lafricamobile.account-id:$1" "$p.lafricamobile.password:$2" "$p.allowed-numbers:$3" "$p.daily-cap:$4"; do
    [ "${f#*:}" = "-" ] || printf '%b' "${f#*:}" >"$d/${f%%:*}"
  done
}
# Joue le vrai script ; sortie : annonce [fidju-coeur] SMS, puis « fournisseur | adresse | expéditeur | arguments ».
# L'environnement hérité porte déjà une valeur trompeuse, qui doit être écrasée.
jouer() {
  FIDJU_SECRETS_SMS="$d" FIDJU_SECRETS_TICKET="$tmp/sans-cle" FIDJU_SECRET_COEUR="$tmp/absent" \
    FIDJU_NOTIFICATION_SMS_PROVIDER=heritee FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL=heritee FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER=heritee \
    bash "$coeur" bash -c 'echo "FINAL ${FIDJU_NOTIFICATION_SMS_PROVIDER-sans} ${FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL-sans} ${FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER-sans} $0${1:+ $*}"; env' arg1 >"$tmp/sortie" 2>&1
}
ligne_sms() { grep -F -m1 '[fidju-coeur] SMS :' "$tmp/sortie"; }
# oui si l'annonce contient l'expression régulière $1 (et, si $2 est donné, si la ligne FINAL est exactement $2).
annonce() {
  local ligne
  ligne="$(ligne_sms)"
  [[ "$ligne" =~ $1 ]] && { [ -z "${2:-}" ] || [ "$(final)" = "$2" ]; } && echo oui || echo non
}
final() { sed -n 's/^FINAL //p' "$tmp/sortie" | head -n 1; }
sans_fuite() { # aucune valeur fictive dans ce que le script a écrit, ni dans l'environnement du cœur
  grep -qE "$id_fictif|$mdp_fictif|\+221000000" "$tmp/sortie" && echo fuite || echo propre
}

adresse=https://lamsms.lafricamobile.com/api
# Sans clé de signature du ticket (aucun fichier dans /run/secrets ici), le script ajoute en dernier l'argument qui garde
# la connexion du passager fermée (tester-coeur-ticket-demarrer.sh) : il ne change rien aux SMS.
ticket="--fidju.account.passenger-ticket.private-key="
fournisseur_fake="fake sans sans arg1 $ticket"
fournisseur_reel="lafricamobile $adresse Fidju arg1 $ticket"
# Liste et plafond mal formés : lafricamobile, les deux neutralisés par deux arguments vides (refus par défaut).
fournisseur_neutre="lafricamobile $adresse Fidju arg1 --fidju.notification.sms.allowed-numbers= --fidju.notification.sms.daily-cap= $ticket"

echo "Cœur : choix du fournisseur de SMS d'après les fichiers"
etat - - - -; jouer
verifie "aucun fichier : faux fournisseur, valeurs héritées effacées" "$fournisseur_fake" "$(final)"
etat '' '' '' ''; jouer
verifie "fichiers vides (comme les crée deployer.sh) : faux fournisseur" "$fournisseur_fake" "$(final)"
verifie "  … annonce « faux fournisseur », sans ATTENTION" "oui" "$(annonce '^\[fidju-coeur\] SMS : faux fournisseur \(identifiants LAfricaMobile non posés')"
etat ' \n\n' '  ' '\n' ' '; jouer
verifie "fichiers faits de blancs : faux fournisseur" "$fournisseur_fake" "$(final)"

etat "$id_fictif" '' '' ''; jouer
verifie "identifiant seul : faux fournisseur (jamais un basculement partiel)" "$fournisseur_fake" "$(final)"
verifie "  … ATTENTION nomme le mot de passe manquant" "oui" "$(annonce 'ATTENTION.*identifiant : pose, mot de passe : absent')"
etat '' "$mdp_fictif" '' ''; jouer
verifie "mot de passe seul : faux fournisseur" "$fournisseur_fake" "$(final)"
verifie "  … ATTENTION nomme l'identifiant manquant" "oui" "$(annonce 'ATTENTION.*identifiant : absent, mot de passe : pose')"
etat "$id_fictif" "$mdp_fictif" "$num1" '5'; jouer
verifie "identifiants, liste et plafond posés : lafricamobile, adresse https de l'ADR 0062, expéditeur « Fidju »" "$fournisseur_reel" "$(final)"
verifie "  … annonce liste et plafond posés" "oui" "$(annonce 'Liste fermée : posée. Plafond quotidien : posé')"
verifie "  … rien de sensible ni dans la sortie ni dans l'environnement du cœur" "propre" "$(sans_fuite)"

etat "$id_fictif" "$mdp_fictif" '' ''; jouer
verifie "identifiants posés, liste et plafond absents : lafricamobile (refus par défaut côté cœur)" "$fournisseur_reel" "$(final)"
verifie "  … annonce qu'AUCUN SMS RÉEL ne partira" "oui" "$(annonce 'Liste fermée : ABSENTE. Plafond quotidien : ABSENT. AUCUN SMS RÉEL')"
etat "$id_fictif" "$mdp_fictif" "$num1" ''; jouer
verifie "liste posée, plafond absent : lafricamobile, annonce AUCUN SMS RÉEL" "oui" "$(annonce 'Plafond quotidien : ABSENT. AUCUN SMS RÉEL' "$fournisseur_reel")"
etat "$id_fictif" "$mdp_fictif" '' '3'; jouer
verifie "plafond posé, liste absente : lafricamobile, annonce AUCUN SMS RÉEL" "oui" "$(annonce 'Liste fermée : ABSENTE. Plafond quotidien : posé. AUCUN SMS RÉEL' "$fournisseur_reel")"

# Formes admises par le cœur : blancs et virgule finale pour la liste ; retour à la ligne final pour le plafond.
etat "$id_fictif" "$mdp_fictif" "$num1, $num2,\n" '12\n'; jouer
verifie "liste avec espace, virgule et retour à la ligne finaux, plafond avec retour à la ligne : acceptés" "$fournisseur_reel" "$(final)"

# Formes refusées par le cœur au démarrage : PAS de retour au faux fournisseur (ADR 0062, décision 4) ; liste et plafond
# sont tous deux neutralisés, donc refus par défaut.
neutralise() { annonce 'ATTENTION, liste fermée ou plafond quotidien mal formé ou illisible : les deux sont NEUTRALISÉS, AUCUN SMS RÉEL' "$fournisseur_neutre"; }
for liste in '0612345678' "$num1 $num2" "$num1;$num2" '+22177123456' '+2217712345678' "$num1,,$num2" 'abc' '   ' ' \n'; do
  etat "$id_fictif" "$mdp_fictif" "$liste" '5'; jouer
  verifie "liste mal formée (« ${liste//[0-9]/9} ») : lafricamobile, liste et plafond neutralisés" "oui" "$(neutralise)"
done
for plafond in 0 00 abc -3 5.5 '2 3' 1234567890 '+4' ' ' '   \n'; do
  etat "$id_fictif" "$mdp_fictif" "$num1" "$plafond"; jouer
  verifie "plafond mal formé (« ${plafond//[0-9]/9} ») : lafricamobile, liste et plafond neutralisés" "oui" "$(neutralise)"
done
verifie "  … rien de sensible dans la dernière sortie (liste ou plafond mal formé)" "propre" "$(sans_fuite)"

if [ "$(id -u)" != 0 ]; then
  etat "$id_fictif" "$mdp_fictif" "$num1" '5'
  chmod 000 "$d/$p.lafricamobile.password"
  jouer
  verifie "mot de passe illisible : faux fournisseur et ATTENTION « illisible »" "oui" "$(annonce 'mot de passe : illisible' "$fournisseur_fake")"
  etat "$id_fictif" "$mdp_fictif" "$num1" '5'
  chmod 000 "$d/$p.allowed-numbers"
  jouer
  verifie "liste illisible : lafricamobile, liste et plafond neutralisés" "oui" "$(neutralise)"
else
  echo "  [omis]   fichier illisible : l'essai tourne en root, qui lit tout"
fi

etat - - - -
sortie_cmd="$(FIDJU_SECRETS_SMS="$d" FIDJU_SECRET_COEUR="$tmp/absent" bash "$coeur" bash -c 'echo "commande lancée : $0"' arg-du-coeur 2>&1 | tail -n 1)"
verifie "la commande du cœur est lancée avec ses arguments" "commande lancée : arg-du-coeur" "$sortie_cmd"

echo "Pile de recette : compose.yaml"
if command -v jq >/dev/null && docker compose version >/dev/null 2>&1; then
  config="$tmp/config.json"
  if FIDJU_SECRETS_DIR="$tmp" FIDJU_DOMAIN=localhost FIDJU_APK_DIR="$tmp" \
    FIDJU_CORE_IMAGE=coeur:essai FIDJU_BACKOFFICE_IMAGE=bo:essai FIDJU_CARTE_IMAGE=carte:essai FIDJU_KEYCLOAK_IMAGE=kc:essai \
    FIDJU_OSRM_EXTRACT_URL=https://exemple.invalid/essai.pbf \
    docker compose -f "$racine/infra/recette/compose.yaml" config --format json >"$config" 2>"$tmp/config.err"; then
    verifie "le cœur monte les quatre fichiers sous le nom des propriétés Spring" \
      "fidju.notification.sms.allowed-numbers fidju.notification.sms.daily-cap fidju.notification.sms.lafricamobile.account-id fidju.notification.sms.lafricamobile.password" \
      "$(jq -r '[.services.coeur.secrets[].target | select(startswith("fidju.notification.sms."))] | sort | join(" ")' "$config")"
    verifie "les quatre fichiers viennent du dossier des secrets du serveur" "4" \
      "$(jq -r '[.secrets | to_entries[] | select(.key | startswith("fidju_sms_")) | select(.value.file | startswith("'"$tmp"'/fidju_sms_"))] | length' "$config")"
    verifie "aucune variable du fournisseur de SMS dans l'environnement du cœur (choisi par demarrer.sh, pas par .env)" "0" \
      "$(jq -r '[.services.coeur.environment | keys[] | select(test("SMS") and (test("^FIDJU_(PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE|NOTIFICATION_SMS_RECEIPT_TEXT_(WAVE|CASH))$") | not))] | length' "$config")"
    verifie "aucun identifiant, mot de passe ni liste dans l'environnement du cœur" "0" \
      "$(jq -r '[.services.coeur.environment | keys[] | select(test("PASSWORD|ACCOUNT_ID|ALLOWED|DAILY_CAP"))] | length' "$config")"
  else
    ko "docker compose config a échoué : $(head -n 3 "$tmp/config.err")"
  fi
else
  echo "  [omis]   docker compose ou jq absent : compose.yaml non contrôlé ici (le job « SMS de recette » de infra.yml le fait)"
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Choix du fournisseur de SMS : conforme."
