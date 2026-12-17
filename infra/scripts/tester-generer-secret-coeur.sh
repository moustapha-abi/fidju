#!/usr/bin/env bash
# Essai, sans Docker ni Keycloak, de infra/recette/keycloak/generer-secret-coeur.sh (C22, #702) : faux `docker` et
# faux `curl` qui imitent Keycloak (journal de keycloak/demarrer.sh, acceptation du secret) et le cœur (le VRAI
# coeur/demarrer.sh est exécuté pour son annonce). Prouve que la pose, la rotation et la fermeture sont rejouables
# après un échec, que l'état « fermé » garde le cœur en mode Keycloak, et que le script échoue quand la preuve manque.
# Usage : infra/scripts/tester-generer-secret-coeur.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
script="$racine/infra/recette/keycloak/generer-secret-coeur.sh"
coeur="$racine/infra/recette/coeur/demarrer.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
etat="$tmp/etat"; bin="$tmp/bin"; secrets="$tmp/secrets"
mkdir -p "$etat" "$bin" "$secrets"
fichier="$secrets/fidju_backend_client_secret"
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi; }

# Faux docker : restart keycloak (comme keycloak/demarrer.sh), restart coeur (vrai coeur/demarrer.sh), journaux, santé.
cat >"$bin/docker" <<'DOCKER'
#!/usr/bin/env bash
etat="$FAUX_ETAT"
args="$*"
horodate() { date -u +%s; }
case "$args" in
  *"restart keycloak"*)
    echo x >>"$etat/redemarrages-keycloak"
    date -u +%Y-%m-%dT%H:%M:%S.%NZ >"$etat/kc-demarre"
    : >"$etat/kc-dernier"
    if [ -e "$etat/panne-keycloak" ]; then
      echo '[fidju-keycloak] ATTENTION : réglage du royaume fidju incomplet.' >>"$etat/kc-dernier"
    else
      contenu="$(cat "$FAUX_FICHIER")"
      if [ -z "${contenu//[[:space:]]/}" ]; then
        echo '[fidju-keycloak] client fidju-backend : secret absent, client non créé (le cœur garde le faux annuaire).' >>"$etat/kc-dernier"
        : >"$etat/accepte"
      elif [ "$contenu" = FERME ]; then
        echo '[fidju-keycloak] client fidju-backend : fermé, client désactivé et son secret remplacé (le cœur reste en mode Keycloak).' >>"$etat/kc-dernier"
        [ -e "$etat/fermeture-sans-effet" ] || : >"$etat/accepte"
      else
        echo '[fidju-keycloak] client fidju-backend : réglé (confidentiel, droits relus).' >>"$etat/kc-dernier"
        if [ -e "$etat/ancien-reste-valide" ]; then printf '%s\n' "$contenu" >>"$etat/accepte"; else printf '%s\n' "$contenu" >"$etat/accepte"; fi
      fi
      echo '[fidju-keycloak] réglages terminés.' >>"$etat/kc-dernier"
    fi
    cat "$etat/kc-dernier" >>"$etat/kc"
    ;;
  *"restart coeur"*)
    if [ -e "$etat/coupure-avant-coeur" ]; then echo 'faux docker : coupure' >&2; exit 1; fi
    echo x >>"$etat/redemarrages-coeur"
    date -u +%Y-%m-%dT%H:%M:%S.%NZ >"$etat/coeur-demarre"
    FIDJU_SECRET_COEUR="$FAUX_FICHIER" bash "$FAUX_COEUR" echo demarre >"$etat/coeur-dernier" 2>&1
    cat "$etat/coeur-dernier" >>"$etat/coeur"
    ;;
  *"logs"*"keycloak"*)
    if [[ "$args" == *"--since"* ]]; then cat "$etat/kc-dernier" 2>/dev/null; else cat "$etat/kc" 2>/dev/null; fi ;;
  *"logs"*"coeur"*)
    if [[ "$args" == *"--since"* ]]; then cat "$etat/coeur-dernier" 2>/dev/null; else cat "$etat/coeur" 2>/dev/null; fi ;;
  *"ps -q coeur"*) echo coeur-id ;;
  *"ps -q keycloak"*) echo keycloak-id ;;
  inspect*StartedAt*coeur-id) cat "$etat/coeur-demarre" ;;
  inspect*StartedAt*keycloak-id) cat "$etat/kc-demarre" ;;
  inspect*)
    if [ -e "$etat/coeur-malade" ]; then echo starting; else echo healthy; fi ;;
  *) echo "faux docker : commande inattendue : $args" >&2; exit 1 ;;
esac
exit 0
DOCKER
# Faux curl : jeton accordé si le secret est l'un de ceux que « Keycloak » accepte.
cat >"$bin/curl" <<'CURL'
#!/usr/bin/env bash
sortie="" secret=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --output) sortie="$2"; shift ;;
    --data-urlencode) case "$2" in client_secret@*) secret="${2#client_secret@}" ;; esac; shift ;;
  esac
  shift
done
valeur="$(cat "$secret")"
if [ -e "$FAUX_ETAT/jetons-en-panne" ]; then
  echo '{"error":"temporarily_unavailable"}' >"$sortie"; printf 503
elif [ -n "$valeur" ] && grep -qxF -- "$valeur" "$FAUX_ETAT/accepte" 2>/dev/null; then
  echo '{"access_token":"x"}' >"$sortie"; printf 200
elif [ ! -s "$FAUX_ETAT/accepte" ]; then # client désactivé ou absent
  echo '{"error":"invalid_client"}' >"$sortie"; printf 401
else
  echo '{"error":"unauthorized_client"}' >"$sortie"; printf 401
fi
CURL
chmod +x "$bin/docker" "$bin/curl"

lancer() { # arguments du script ; sortie dans $tmp/sortie, code dans $code
  : >"$tmp/sortie"
  PATH="$bin:$PATH" FAUX_ETAT="$etat" FAUX_FICHIER="$fichier" FAUX_COEUR="$coeur" \
    FIDJU_RACINE="$tmp" FIDJU_ATTENTE=0 FIDJU_DELAI="${delai:-3}" bash "$script" "$@" >"$tmp/sortie" 2>&1
  code=$?
}
redemarrages() { wc -l <"$etat/redemarrages-keycloak" 2>/dev/null || echo 0; }
contient() { grep -qF -- "$1" "$tmp/sortie" && echo oui || echo non; }
install -m 0444 /dev/null "$fichier"
: >"$etat/kc"; : >"$etat/coeur"; : >"$etat/accepte"

echo "Pose, puis contrôle sans rien redémarrer"
lancer
verifie "pose initiale : code 0, secret de 64 caractères hexadécimaux, 0444" "0 oui 444" "$code $([[ "$(cat "$fichier")" =~ ^[0-9a-f]{64}$ ]] && echo oui || echo non) $(stat -c %a "$fichier")"
verifie "  … jamais affiché" "0" "$(grep -c "$(cat "$fichier")" "$tmp/sortie")"
verifie "  … un redémarrage de Keycloak" "1" "$(redemarrages)"
lancer
verifie "relance d'un état conforme : code 0, « rien à refaire », aucun redémarrage de plus" "0 oui 1" "$code $(contient 'rien à refaire') $(redemarrages)"

echo "Pose rejouable : secret écrit, Keycloak pas redémarré (script interrompu)"
chmod u+w "$fichier"; printf '%s' "$(openssl rand -hex 32)" >"$fichier"; chmod 0444 "$fichier"; cp "$fichier" "$tmp/interrompu"
lancer
verifie "relance : secret gardé, contrôle en échec, redémarrages repris, code 0" "0 oui oui" "$code $(contient 'secret déjà posé : gardé') $(contient 'redémarrages repris')"
verifie "  … le secret n'a pas été remplacé" "oui" "$(cmp -s "$fichier" "$tmp/interrompu" && echo oui || echo non)"
verifie "  … Keycloak accepte maintenant ce secret" "oui" "$(grep -qxF "$(cat "$fichier")" "$etat/accepte" && echo oui || echo non)"

echo "Fermeture : preuve, état « fermé », cœur resté en mode Keycloak"
cp "$fichier" "$tmp/ancien"
lancer --fermer
verifie "fermeture : code 0, fichier = valeur réservée" "0 FERME" "$code $(cat "$fichier")"
verifie "  … preuve : client fermé et ancien secret refusé" "oui oui" "$(contient 'client FERMÉ et prouvé') $(contient "l'ancien secret est refusé")"
verifie "  … le cœur annonce le mode Keycloak, client FERMÉ, jamais le faux annuaire" "oui non" "$(grep -q 'Keycloak, client fidju-backend FERMÉ' "$etat/coeur-dernier" && echo oui || echo non) $(grep -q 'faux annuaire' "$etat/coeur-dernier" && echo oui || echo non)"
verifie "  … la valeur réservée n'est acceptée par personne" "0" "$(grep -cx 'FERME' "$etat/accepte")"

echo "Fermeture rejouable : échec de Keycloak, puis relance"
touch "$etat/panne-keycloak"
avant="$(redemarrages)"
lancer --fermer
verifie "Keycloak en ATTENTION : échec (code 1), fichier resté fermé" "1 FERME" "$code $(cat "$fichier")"
rm -f "$etat/panne-keycloak"
lancer --fermer
verifie "relance : ne dit pas « rien à fermer », refait les redémarrages, code 0" "0 non oui" "$code $(contient 'rien à fermer') $([ "$(redemarrages)" -gt $((avant + 1)) ] && echo oui || echo non)"
verifie "  … finit par la preuve" "oui" "$(contient 'client FERMÉ et prouvé')"

echo "Fermeture sans effet côté Keycloak : le script échoue"
touch "$etat/fermeture-sans-effet"
chmod u+w "$fichier"; printf '%s' "$(openssl rand -hex 32)" >"$fichier"; chmod 0444 "$fichier"
printf '%s\n' "$(cat "$fichier")" >"$etat/accepte"
lancer --fermer
verifie "client encore actif après la fermeture : code 1, aucune preuve annoncée" "1 non" "$code $(contient 'client FERMÉ et prouvé')"
rm -f "$etat/fermeture-sans-effet"

lancer --fermer
echo unautresecret >"$etat/accepte"; touch "$etat/fermeture-sans-effet"
lancer --fermer
verifie "relance de la fermeture, client encore actif sous un autre secret : code 1, aucune preuve" "1 non" "$code $(contient 'client FERMÉ et prouvé')"
rm -f "$etat/fermeture-sans-effet"

echo "Keycloak répond 503 à la demande de jeton : une panne n'est pas un refus"
touch "$etat/jetons-en-panne"
lancer --fermer
verifie "fermeture : code 1, rien de prouvé" "1 non oui" "$code $(contient 'client FERMÉ et prouvé') $(contient 'RIEN DE PROUVÉ')"
printf x >"$tmp/vieux"
PATH="$bin:$PATH" FAUX_ETAT="$etat" bash "$racine/infra/recette/verifier-client-coeur.sh" --refuse "$tmp/vieux" >/dev/null 2>&1
verifie "ancien secret (--refuse) : code 2, jamais 0" "2" "$?"
rm -f "$etat/jetons-en-panne"

echo "Réouverture après fermeture"
lancer --fermer
lancer
verifie "sans option sur un fichier fermé : nouveau secret posé, code 0" "0 oui" "$code $([[ "$(cat "$fichier")" =~ ^[0-9a-f]{64}$ ]] && echo oui || echo non)"

echo "Rotation : l'ancien secret doit être refusé"
cp "$fichier" "$tmp/avant-rotation"
lancer --remplacer
verifie "rotation : code 0, secret changé, ancien secret refusé (preuve)" "0 oui oui" "$code $(cmp -s "$fichier" "$tmp/avant-rotation" && echo non || echo oui) $(contient "ancien secret refusé")"
touch "$etat/ancien-reste-valide"
lancer --remplacer
verifie "ancien secret encore accepté par Keycloak : code 1" "1" "$code"
rm -f "$etat/ancien-reste-valide"

echo "Rotation interrompue après Keycloak, avant le redémarrage du cœur"
lancer
cp "$fichier" "$tmp/avant-coupure"
touch "$etat/coupure-avant-coeur"
lancer --remplacer
verifie "coupure : échec, nouveau secret déjà accepté par Keycloak" "1 oui oui" "$code $(cmp -s "$fichier" "$tmp/avant-coupure" && echo non || echo oui) $(grep -qxF "$(cat "$fichier")" "$etat/accepte" && echo oui || echo non)"
rm -f "$etat/coupure-avant-coeur"
avant="$(wc -l <"$etat/redemarrages-coeur")"
cp "$fichier" "$tmp/nouveau"
lancer
verifie "relance : jamais « rien à refaire », cœur redémarré, code 0" "0 non oui" "$code $(contient 'rien à refaire') $([ "$(wc -l <"$etat/redemarrages-coeur")" -gt "$avant" ] && echo oui || echo non)"
verifie "  … le secret n'a pas été remplacé" "oui" "$(cmp -s "$fichier" "$tmp/nouveau" && echo oui || echo non)"
lancer
verifie "  … puis état conforme : « rien à refaire »" "0 oui" "$code $(contient 'rien à refaire')"

echo "Cœur qui ne devient pas sain"
touch "$etat/coeur-malade"
delai=1 lancer --fermer
verifie "cœur malade : code 1, message de relance" "1 oui" "$code $(contient 'peut être relancé tel quel')"
rm -f "$etat/coeur-malade"
lancer --fermer
verifie "relance après la panne du cœur : code 0" "0" "$code"

if [ "$echecs" -gt 0 ]; then printf '%d vérification(s) en échec.\n' "$echecs"; exit 1; fi
echo "generer-secret-coeur.sh : conforme."
