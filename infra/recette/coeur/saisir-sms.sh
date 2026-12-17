#!/usr/bin/env bash
# Saisie, SUR LE SERVEUR DE RECETTE, des réglages des SMS réels du cœur (L1-ACC-01, L1-NOT-01, #353 ; ADR 0062).
# Geste humain : docs/backlog/actions/recette-sms-lafricamobile.md. Aucun SMS n'est envoyé par ce script, qui n'appelle
# jamais LAfricaMobile.
#
# Usage, sur le serveur, par le compte `deploy` (propriétaire du dossier des secrets) :
#   sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh [--etat | --appliquer | --supprimer-liste | --couper]
#
#   (sans option)       saisie dans un terminal : identifiant et mot de passe du compte LAfricaMobile, liste fermée des
#                       numéros de test, plafond quotidien. Chaque valeur laissée vide reste inchangée : le même geste
#                       sert à la première saisie et à tout changement ultérieur (rotation du mot de passe, nouveau
#                       testeur, nouveau plafond). Les trois valeurs sensibles sont lues sans écho, deux fois, et ne passent
#                       jamais par une option, une variable exportée ou un fichier temporaire hors du dossier des secrets.
#                       Rien n'est écrit tant que toutes les valeurs ne sont pas valides. N'applique rien : le prochain
#                       déploiement (workflow « Recette ») ou `--appliquer` recrée le cœur, qui relit les fichiers ;
#   --etat              dit ce qui est posé (jamais une valeur), sans rien modifier ;
#   --appliquer         recrée le cœur seul, sans attendre un déploiement, et affiche la ligne d'état des SMS ;
#   --supprimer-liste   fin de recette : vide la liste fermée des numéros de test (donnée personnelle), puis applique ;
#   --couper            urgence : vide l'identifiant, le mot de passe ET la liste, puis applique : le cœur repart sur le
#                       faux fournisseur, aucun SMS réel ne part. Ne défait pas une fuite : voir la fiche.
#
# Écriture : fichier temporaire créé dans le dossier des secrets (0600), complété, passé en 0444 puis RENOMMÉ sur le fichier
# visé : un lecteur ne voit jamais un fichier à moitié écrit, et une coupure laisse l'ancien fichier. 0444 comme les autres
# secrets : le conteneur du cœur n'est pas le compte `deploy`, c'est le dossier des secrets (0700) qui garde les fichiers.
# Un renommage change le fichier : le cœur doit être RECRÉÉ (et non redémarré) pour monter le nouveau, ce que fait `--appliquer`.
# Le contenu est écrit sans retour à la ligne.
#
# FIDJU_RACINE (défaut /opt/fidju), FIDJU_ATTENTE, FIDJU_DELAI (secondes) et FIDJU_SAISIE_SANS_TERMINAL ne servent qu'aux
# essais (infra/scripts/tester-saisir-sms.sh).
set -euo pipefail
export LC_ALL=C
umask 077

racine="${FIDJU_RACINE:-/opt/fidju}"
secrets="$racine/secrets"
pile="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
attente="${FIDJU_ATTENTE:-5}"
delai="${FIDJU_DELAI:-300}"
f_id="$secrets/fidju_sms_account_id"
f_mdp="$secrets/fidju_sms_password"
f_liste="$secrets/fidju_sms_allowed_numbers"
f_plafond="$secrets/fidju_sms_daily_cap"

mode=saisir
case "${1:-}" in
  '') ;;
  --etat) mode=etat ;;
  --appliquer) mode=appliquer ;;
  --supprimer-liste) mode=supprimer ;;
  --couper) mode=couper ;;
  *)
    echo "usage : $0 [--etat | --appliquer | --supprimer-liste | --couper]" >&2
    exit 2
    ;;
esac
log() { printf '[sms] %s\n' "$*"; }
die() {
  printf '[sms] ERREUR : %s\n' "$*" >&2
  exit 1
}

[ "$(id -u)" != 0 ] || [ -n "${FIDJU_RACINE:-}" ] || die "ne pas lancer ce script en root : utiliser « sudo -u deploy bash $0 »."
[ -d "$secrets" ] || die "dossier des secrets introuvable : $secrets (le serveur est-il préparé ?)."
for f in "$f_id" "$f_mdp" "$f_liste" "$f_plafond"; do
  [ -e "$f" ] || die "$f absent : lancer d'abord un déploiement de cette version (il crée les fichiers, vides)."
done
[ "$mode" = etat ] || [ -w "$secrets" ] || die "dossier des secrets non modifiable par ce compte : utiliser « sudo -u deploy »."

# Contenu d'un fichier, sans perdre un éventuel retour à la ligne final.
contenu() {
  local brut
  brut="$(
    cat "$1"
    printf x
  )"
  printf '%s' "${brut%x}"
}
pose() { [ -n "$(contenu "$1" | tr -d '[:space:]')" ]; }
# Texte d'un état, sans valeur (sauf le plafond, qui n'est pas un secret).
etat_texte() {
  local v n
  case "$1" in
    "$f_liste")
      if pose "$1"; then
        v="$(contenu "$1")"
        n="${v//[^,]/}"
        printf '%s numéro(s)' "$((${#n} + 1))"
      else printf 'absente'; fi
      ;;
    "$f_plafond")
      if pose "$1"; then printf '%s par jour' "$(contenu "$1" | tr -d '[:space:]')"; else printf 'absent'; fi
      ;;
    *) if pose "$1"; then printf 'posé'; else printf 'absent'; fi ;;
  esac
}
afficher_etat() {
  log "identifiant LAfricaMobile : $(etat_texte "$f_id")"
  log "mot de passe LAfricaMobile : $(etat_texte "$f_mdp")"
  log "liste fermée des numéros de test : $(etat_texte "$f_liste")"
  log "plafond quotidien d'envois réels : $(etat_texte "$f_plafond")"
}

temporaires=()
nettoyer() {
  local t
  for t in "${temporaires[@]}"; do rm -f "$t"; done
}
trap nettoyer EXIT
# Écriture atomique de $2 dans le fichier $1 (voir l'en-tête).
ecrire() {
  local tmp
  tmp="$(mktemp "$secrets/.fidju-sms.XXXXXX")"
  temporaires+=("$tmp")
  printf '%s' "$2" >"$tmp"
  chmod 0444 "$tmp"
  mv -f "$tmp" "$1"
}

# Recrée le cœur seul (les fichiers sont montés à la création du conteneur), attend sa santé, affiche sa ligne d'état.
appliquer() {
  local fichiers debut id fin
  command -v docker >/dev/null || die "docker est absent."
  fichiers="$(bash "$pile/choisir-fichiers-compose.sh" "$pile" "$secrets" 2>/dev/null)" ||
    die "choix des fichiers compose impossible (lancer un déploiement). Les fichiers sont écrits mais le cœur n'a pas été recréé : il garde l'ancien réglage."
  cd "$pile"
  COMPOSE_FILE="$pile/${fichiers//:/:$pile/}"
  export COMPOSE_FILE
  log "recréation du cœur (environ une minute)."
  debut="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  docker compose up -d --no-deps --force-recreate coeur >/dev/null ||
    die "le cœur n'a pas pu être recréé : il garde l'ANCIEN réglage. Relancer « $0 --appliquer »."
  id="$(docker compose ps -q coeur)"
  [ -n "$id" ] || die "le service coeur n'existe pas."
  fin=$((SECONDS + delai))
  until [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null)" = healthy ]; do
    if [ "$SECONDS" -ge "$fin" ]; then
      die "le cœur n'est pas en bonne santé après sa recréation (voir « docker compose logs coeur »). Relancer « $0 --appliquer »."
    fi
    sleep "$attente"
  done
  docker compose logs --no-color --since "$debut" coeur 2>/dev/null | grep -F '[fidju-coeur] SMS :' | tail -n 1 ||
    die "le cœur n'a pas annoncé son fournisseur de SMS."
}

# Lecture masquée, deux fois ; résultat dans $reponse (vide : ne rien changer). $1 : libellé.
lire_masque() {
  local a b
  IFS= read -r -s -p "$1 (Entrée : ne rien changer) : " a || true
  [ ! -t 0 ] || echo >&2
  reponse=""
  [ -n "$a" ] || return 0
  IFS= read -r -s -p "  Même valeur, une seconde fois : " b || true
  [ ! -t 0 ] || echo >&2
  [ "$a" = "$b" ] || die "les deux saisies de « $1 » sont différentes. Rien n'a été écrit : recommencer."
  reponse="$a"
}

# Liste saisie (virgules ou blancs) vers la forme du cœur : +221 et 9 chiffres, séparés par des virgules, sans doublon.
# Seul le rang de l'entrée fautive est écrit, jamais sa valeur (numéros de testeurs).
normaliser_liste() {
  local v="${1//[[:space:];]/,}" e rang=0 sortie=""
  while [ -n "$v" ]; do
    e="${v%%,*}"
    if [ "$v" = "$e" ]; then v=""; else v="${v#*,}"; fi
    [ -n "$e" ] || continue
    rang=$((rang + 1))
    [[ "$e" =~ ^\+221[0-9]{9}$ ]] || die "l'entrée n° $rang de la liste n'est pas au format +221 suivi de 9 chiffres, collés (ex. : +221 puis les 9 chiffres, sans espace). Rien n'a été écrit."
    case ",$sortie," in *",$e,"*) continue ;; esac
    sortie="${sortie:+$sortie,}$e"
  done
  [ -n "$sortie" ] || die "la liste est vide. Pour la vider : $0 --supprimer-liste."
  printf '%s' "$sortie"
}

saisir() {
  local nouveau_id="" nouveau_mdp="" nouvelle_liste="" nouveau_plafond="" final_id final_mdp
  [ -t 0 ] || [ -n "${FIDJU_SAISIE_SANS_TERMINAL:-}" ] || die "saisie impossible : ce script doit être lancé dans un terminal (rien n'est lu ailleurs, pour que les valeurs ne passent ni par un tube ni par un fichier)."
  log "état actuel (aucune valeur n'est affichée) :"
  afficher_etat
  echo "Les valeurs secrètes ne s'affichent pas pendant la frappe : c'est normal." >&2

  lire_masque "Identifiant du compte LAfricaMobile"
  nouveau_id="$reponse"
  [ -z "$nouveau_id" ] || [[ "$nouveau_id" =~ ^[[:graph:]]{1,128}$ ]] || die "l'identifiant doit compter de 1 à 128 caractères visibles, sans espace. Rien n'a été écrit."

  lire_masque "Mot de passe du compte LAfricaMobile"
  nouveau_mdp="$reponse"
  [ -z "$nouveau_mdp" ] || [[ "$nouveau_mdp" =~ ^[[:graph:]]([[:print:]]{0,126}[[:graph:]])?$ ]] ||
    die "le mot de passe doit compter de 1 à 128 caractères imprimables (lettres sans accent, chiffres, signes), sans espace au début ni à la fin. Rien n'a été écrit."

  lire_masque "Numéros de la liste fermée (+221 et 9 chiffres, séparés par des virgules ou des espaces ; REMPLACE la liste actuelle)"
  [ -z "$reponse" ] || nouvelle_liste="$(normaliser_liste "$reponse")"

  IFS= read -r -p "Plafond d'envois réels par jour (entier d'au moins 1, à fixer par vous ; Entrée : ne rien changer) : " nouveau_plafond || true
  [ -z "$nouveau_plafond" ] || [[ "$nouveau_plafond" =~ ^[1-9][0-9]{0,5}$ ]] || die "le plafond doit être un entier d'au moins 1, sans zéro au début. Rien n'a été écrit."
  reponse=""

  # L'identifiant et le mot de passe vont ensemble : l'un sans l'autre, le cœur resterait sur le faux fournisseur.
  final_id="$nouveau_id"
  [ -n "$final_id" ] || ! pose "$f_id" || final_id=existant
  final_mdp="$nouveau_mdp"
  [ -n "$final_mdp" ] || ! pose "$f_mdp" || final_mdp=existant
  if { [ -n "$final_id" ] && [ -z "$final_mdp" ]; } || { [ -z "$final_id" ] && [ -n "$final_mdp" ]; }; then
    die "l'identifiant et le mot de passe vont ensemble : il en manque un. Rien n'a été écrit."
  fi

  if [ -z "$nouveau_id$nouveau_mdp$nouvelle_liste$nouveau_plafond" ]; then
    log "rien n'a été saisi : rien n'est changé."
    return 0
  fi
  [ -z "$nouveau_mdp" ] || ecrire "$f_mdp" "$nouveau_mdp"
  [ -z "$nouveau_id" ] || ecrire "$f_id" "$nouveau_id"
  [ -z "$nouvelle_liste" ] || ecrire "$f_liste" "$nouvelle_liste"
  [ -z "$nouveau_plafond" ] || ecrire "$f_plafond" "$nouveau_plafond"
  unset nouveau_id nouveau_mdp nouvelle_liste final_id final_mdp
  log "enregistré (aucune valeur n'est affichée) :"
  afficher_etat
  if [ -n "$nouveau_plafond" ] && [ "$nouveau_plafond" -gt 80 ]; then
    log "à noter : le crédit d'essai de LAfricaMobile est de 80 SMS (ADR 0062) ; ce plafond le dépasse."
  fi
  log "aucun SMS n'a été envoyé. Pour que le cœur prenne ces réglages : lancer le workflow « Recette », ou « $0 --appliquer »."
}

case "$mode" in
  etat) afficher_etat ;;
  appliquer)
    afficher_etat
    appliquer
    ;;
  supprimer)
    ecrire "$f_liste" ""
    log "liste fermée vidée dans le fichier."
    appliquer
    log "terminé : plus aucun SMS réel ne peut partir (liste vide : refus par défaut)."
    ;;
  couper)
    ecrire "$f_mdp" ""
    ecrire "$f_id" ""
    ecrire "$f_liste" ""
    log "identifiants et liste vidés dans les fichiers."
    appliquer
    log "terminé : le cœur est sur le faux fournisseur, aucun SMS réel ne part. Si le mot de passe a pu fuiter : le changer chez LAfricaMobile (voir la fiche)."
    ;;
  saisir) saisir ;;
esac
