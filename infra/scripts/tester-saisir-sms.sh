#!/usr/bin/env bash
# Essai, sans Docker en marche et sans réseau, de infra/recette/coeur/saisir-sms.sh (#353, ADR 0062) : le VRAI script est
# joué dans un dossier de secrets jetable, avec un faux `docker` qui enregistre ses appels et rejoue le VRAI
# coeur/demarrer.sh pour son annonce. Valeurs FICTIVES évidentes ; LAfricaMobile n'est jamais appelé et aucun SMS n'est envoyé.
# Prouve : saisie complète, saisie partielle, rotation, valeurs refusées (rien n'est écrit), écriture par renommage avec
# droits 0444 et sans reste, suppression de la liste, coupure d'urgence, échec de l'application annoncé, et qu'aucune valeur
# ne figure ni dans la sortie, ni dans les arguments des commandes lancées.
# Usage : infra/scripts/tester-saisir-sms.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
script="$racine/infra/recette/coeur/saisir-sms.sh"
coeur="$racine/infra/recette/coeur/demarrer.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
secrets="$tmp/secrets"
etat="$tmp/etat"
bin="$tmp/bin"
mkdir -p "$etat" "$bin"
f_id="$secrets/fidju_sms_account_id"
f_mdp="$secrets/fidju_sms_password"
f_liste="$secrets/fidju_sms_allowed_numbers"
f_plafond="$secrets/fidju_sms_daily_cap"
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi; }

id1=ESSAI-IDENTIFIANT-FICTIF
mdp1=essai-mot-de-passe-fictif
mdp2=essai-autre-mot-de-passe
n1=+221000000001
n2=+221000000002
n3=+221000000003

# Faux docker : enregistre les arguments ; « logs » rejoue le vrai demarrer.sh sur les fichiers du moment.
cat >"$bin/docker" <<'DOCKER'
#!/usr/bin/env bash
printf '%s\n' "$*" >>"$FAUX_ETAT/appels"
case "$*" in
  *"up -d --no-deps --force-recreate coeur"*) [ ! -e "$FAUX_ETAT/echec-up" ] || { echo "faux docker : échec" >&2; exit 1; } ;;
  *"ps -q coeur"*) echo coeur-id ;;
  inspect*) echo healthy ;;
  *"logs"*"coeur"*)
    # Montage du conteneur : chaque secret sous le nom de la propriété Spring (cible du secret dans compose.yaml).
    m="$FAUX_ETAT/montage"; rm -rf "$m"; mkdir -p "$m"
    for c in account_id:lafricamobile.account-id password:lafricamobile.password allowed_numbers:allowed-numbers daily_cap:daily-cap; do
      cp "$FAUX_SECRETS/fidju_sms_${c%%:*}" "$m/fidju.notification.sms.${c#*:}"
    done
    FIDJU_SECRETS_SMS="$m" FIDJU_SECRET_COEUR="$FAUX_ETAT/absent" bash "$FAUX_COEUR" echo demarre 2>&1 | grep -F '[fidju-coeur] SMS :' ;;
  *) echo "faux docker : commande inattendue : $*" >&2; exit 1 ;;
esac
DOCKER
chmod +x "$bin/docker"

remise_a_zero() { # fichiers vides, comme les crée deployer.sh
  rm -rf "$secrets" "$etat"
  mkdir -p "$secrets" "$etat"
  chmod 0700 "$secrets"
  local f
  for f in "$f_id" "$f_mdp" "$f_liste" "$f_plafond"; do install -m 0444 /dev/null "$f"; done
}
# lancer <entrée standard> [options] : sortie dans $tmp/sortie, code dans $code. Entrée : lignes séparées par des \n.
lancer() {
  local entree="$1"
  shift
  printf '%b' "$entree" | PATH="$bin:$PATH" FAUX_ETAT="$etat" FAUX_SECRETS="$secrets" FAUX_COEUR="$coeur" \
    FIDJU_RACINE="$tmp" FIDJU_ATTENTE=0 FIDJU_DELAI=3 FIDJU_SAISIE_SANS_TERMINAL=1 bash "$script" "$@" >"$tmp/sortie" 2>&1
  code=$?
}
# Tout ce qui a été écrit ou lancé, à la recherche d'une valeur fictive.
fuite() { cat "$tmp/sortie" "$etat/appels" 2>/dev/null | grep -cE "$id1|$mdp1|$mdp2|\+221000000" || true; }
contenu() { cat "$1"; }
empreinte() { printf '%s|%s|%s|%s' "$(contenu "$f_id")" "$(contenu "$f_mdp")" "$(contenu "$f_liste")" "$(contenu "$f_plafond")"; }
appels() { cat "$etat/appels" 2>/dev/null | wc -l; }
sortie_a() { grep -qF -- "$1" "$tmp/sortie" && echo oui || echo non; }
# Ce que le VRAI demarrer.sh annonce pour les fichiers du moment : oui si la ligne contient $1.
annonce_coeur() {
  local sortie m="$tmp/montage" c
  rm -rf "$m"
  mkdir -p "$m"
  for c in account_id:lafricamobile.account-id password:lafricamobile.password allowed_numbers:allowed-numbers daily_cap:daily-cap; do
    cp "$secrets/fidju_sms_${c%%:*}" "$m/fidju.notification.sms.${c#*:}"
  done
  sortie="$(FIDJU_SECRETS_SMS="$m" FIDJU_SECRET_COEUR="$tmp/absent" bash "$coeur" echo x 2>&1)"
  case "$sortie" in *"$1"*) echo oui ;; *) echo non ;; esac
}
sans_reste() { find "$secrets" -name '.fidju-sms.*' | wc -l; }

echo "Saisie complète"
remise_a_zero
inodes_avant="$(stat -c %i "$f_id" "$f_mdp" "$f_liste" "$f_plafond" | tr '\n' ' ')"
lancer "$id1\n$id1\n$mdp1\n$mdp1\n$n1 $n2;$n1,$n3\n$n1 $n2;$n1,$n3\n40\n"
verifie "code 0" "0" "$code"
verifie "fichiers écrits : identifiant, mot de passe, liste dédoublonnée et normalisée, plafond" "$id1|$mdp1|$n1,$n2,$n3|40" "$(empreinte)"
verifie "aucun retour à la ligne dans les fichiers" "0" "$(cat "$f_id" "$f_mdp" "$f_liste" "$f_plafond" | wc -l)"
verifie "droits 0444 sur les quatre fichiers" "444 444 444 444" "$(stat -c %a "$f_id" "$f_mdp" "$f_liste" "$f_plafond" | tr '\n' ' ' | sed 's/ $//')"
verifie "écriture par renommage (nouveaux fichiers, jamais écrits sur place)" "oui" "$([ "$(stat -c %i "$f_id" "$f_mdp" "$f_liste" "$f_plafond" | tr '\n' ' ')" != "$inodes_avant" ] && echo oui || echo non)"
verifie "aucun fichier temporaire laissé" "0" "$(sans_reste)"
verifie "ni valeur ni numéro dans la sortie" "0" "$(fuite)"
verifie "l'état est annoncé sans valeur (3 numéros, plafond 40)" "oui" "$(grep -qF '3 numéro(s)' "$tmp/sortie" && grep -qF '40 par jour' "$tmp/sortie" && echo oui || echo non)"
verifie "rien n'est appliqué par la saisie (aucune commande docker)" "0" "$(appels)"
verifie "le démarrage du cœur lit ces fichiers et choisit LAfricaMobile avec liste et plafond posés" "oui" \
  "$(annonce_coeur 'LAfricaMobile, expéditeur Fidju (identifiants posés). Liste fermée : posée. Plafond quotidien : posé')"

echo "Rotation et changements partiels"
avant="$(empreinte)"
lancer "\n$mdp2\n$mdp2\n\n\n"
verifie "nouveau mot de passe seul : le reste est inchangé" "$id1|$mdp2|$n1,$n2,$n3|40" "$(empreinte)"
lancer "\n\n$n3\n$n3\n\n"
verifie "liste remplacée (et non complétée)" "$id1|$mdp2|$n3|40" "$(empreinte)"
lancer "\n\n\n7\n"
verifie "plafond seul" "$id1|$mdp2|$n3|7" "$(empreinte)"
lancer "\n\n\n\n"
verifie "tout vide : rien n'est changé, et c'est dit" "oui" "$(sortie_a 'rien n'"'"'a été saisi')"
lancer "\n\n\n100\n"
verifie "plafond au-dessus de 80 : accepté, avec la mention du crédit d'essai" "oui" "$([ "$(contenu "$f_plafond")" = 100 ] && sortie_a 'crédit d'"'"'essai de LAfricaMobile est de 80 SMS' || echo non)"
lancer "\n\n\n7\n"
verifie "0 fuite après toutes ces saisies" "0" "$(fuite)"
[ -n "$avant" ] || ko "empreinte vide"

echo "Valeurs refusées : rien n'est écrit (pas même ce qui précède dans la même saisie)"
remise_a_zero
refus() { # description, entrée ; vérifie : code ≠ 0, fichiers inchangés (vides), aucune valeur affichée
  lancer "$2"
  verifie "$1" "refus, rien d'écrit, rien d'affiché" "$([ "$code" != 0 ] && [ "$(empreinte)" = "|||" ] && [ "$(fuite)" = 0 ] && echo "refus, rien d'écrit, rien d'affiché" || echo "code $code, fichiers « $(empreinte | tr -c '|' '?') »")"
}
refus "deux saisies différentes du mot de passe" "\n$mdp1\n$mdp2\n\n\n"
refus "identifiant seul (le mot de passe manque)" "$id1\n$id1\n\n\n\n"
refus "mot de passe seul (l'identifiant manque)" "\n$mdp1\n$mdp1\n\n\n"
refus "identifiant avec une espace" "ESSAI IDENTIFIANT\nESSAI IDENTIFIANT\n$mdp1\n$mdp1\n\n\n"
refus "mot de passe avec une espace au début" "$id1\n$id1\n $mdp1\n $mdp1\n\n\n"
refus "numéro sans le +221" "$id1\n$id1\n$mdp1\n$mdp1\n000000001\n000000001\n\n"
refus "numéro trop court" "$id1\n$id1\n$mdp1\n$mdp1\n+22100000001\n+22100000001\n\n"
refus "numéro avec des espaces internes" "$id1\n$id1\n$mdp1\n$mdp1\n+221 00 000 00 01\n+221 00 000 00 01\n\n"
refus "numéro d'un autre pays" "$id1\n$id1\n$mdp1\n$mdp1\n+330000000001\n+330000000001\n\n"
refus "plafond 0" "$id1\n$id1\n$mdp1\n$mdp1\n\n0\n"
refus "plafond négatif" "$id1\n$id1\n$mdp1\n$mdp1\n\n-5\n"
refus "plafond décimal" "$id1\n$id1\n$mdp1\n$mdp1\n\n2.5\n"
refus "plafond non numérique" "$id1\n$id1\n$mdp1\n$mdp1\n\nbeaucoup\n"
verifie "le message d'une entrée refusée donne son rang, jamais sa valeur" "oui" \
  "$(lancer "\n\n$n1,+330000000009\n$n1,+330000000009\n\n"; grep -qF "l'entrée n° 2 de la liste" "$tmp/sortie" && [ "$(fuite)" = 0 ] && echo oui || echo non)"
verifie "sans terminal et sans le réglage d'essai : refus de lire (rien ne passe par un tube)" "oui" \
  "$(if printf '%s\n' "$id1" | PATH="$bin:$PATH" FAUX_ETAT="$etat" FIDJU_RACINE="$tmp" bash "$script" >"$tmp/sortie" 2>&1; then echo non; else sortie_a 'dans un terminal'; fi)"
verifie "  … et rien n'a été lu ni écrit" "|||" "$(empreinte)"

echo "Options"
remise_a_zero
lancer "$id1\n$id1\n$mdp1\n$mdp1\n$n1,$n2\n$n1,$n2\n9\n"
: >"$etat/appels"
lancer "" --etat
verifie "--etat : code 0, rien d'écrit, aucune commande lancée, aucune valeur affichée" "0 0 0" "$code $(fuite) $(appels)"
verifie "  … l'état est lisible" "oui" "$(sortie_a 'liste fermée des numéros de test : 2 numéro(s)')"

lancer "" --appliquer
verifie "--appliquer : le cœur est recréé seul (up -d --no-deps --force-recreate coeur), sans rien écrire" "oui" \
  "$(grep -qF 'up -d --no-deps --force-recreate coeur' "$etat/appels" && [ "$(empreinte)" = "$id1|$mdp1|$n1,$n2|9" ] && echo oui || echo non)"
verifie "  … la ligne d'état du cœur est reprise (LAfricaMobile, expéditeur Fidju)" "oui" "$(sortie_a 'LAfricaMobile, expéditeur Fidju')"
verifie "  … aucune valeur dans la sortie ni dans les arguments des commandes" "0" "$(fuite)"

: >"$etat/appels"
lancer "" --supprimer-liste
verifie "--supprimer-liste : liste vidée, le reste intact, cœur recréé" "oui" \
  "$([ "$(empreinte)" = "$id1|$mdp1||9" ] && grep -qF 'force-recreate coeur' "$etat/appels" && echo oui || echo non)"
verifie "  … le cœur annonce AUCUN SMS RÉEL (refus par défaut)" "oui" "$(sortie_a 'AUCUN SMS RÉEL')"

lancer "$id1\n$id1\n$mdp1\n$mdp1\n$n1\n$n1\n\n"
: >"$etat/appels"
lancer "" --couper
verifie "--couper : identifiant, mot de passe et liste vidés ; plafond conservé" "|||9" "$(empreinte)"
verifie "  … cœur recréé, faux fournisseur annoncé" "oui" "$(grep -qF 'force-recreate coeur' "$etat/appels" && sortie_a 'faux fournisseur' || echo non)"
verifie "  … aucune valeur dans la sortie" "0" "$(fuite)"

echo "Échecs"
lancer "$id1\n$id1\n$mdp1\n$mdp1\n$n1\n$n1\n3\n"
touch "$etat/echec-up"
lancer "" --couper
verifie "--couper quand la recréation échoue : fichiers vidés, échec annoncé, ancien réglage signalé" "oui" \
  "$([ "$code" != 0 ] && [ "$(empreinte)" = "|||3" ] && sortie_a 'ANCIEN réglage' || echo non)"
rm -f "$etat/echec-up"
rm -f "$f_plafond"
lancer "" --etat
verifie "fichier absent : refus, avec la marche à suivre" "oui" "$([ "$code" != 0 ] && sortie_a 'lancer d'"'"'abord un déploiement' || echo non)"
lancer "" --inconnue
verifie "option inconnue : refus (code 2)" "2" "$code"

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Saisie des réglages SMS : conforme."
