#!/usr/bin/env bash
# Essai, sans Docker ni Keycloak, de infra/recette/keycloak/generer-cle-ticket.sh (L1-ACC-01, #671) : faux `docker` qui imite
# le redémarrage de Keycloak (ligne « clé(s) publique(s) réglée(s) ») et fait jouer au cœur le VRAI coeur/demarrer.sh. Prouve
# que le fichier VIDE créé par deployer.sh n'est pas pris pour une clé existante et reçoit la clé SUR PLACE (même inode, 0444),
# qu'une clé existante n'est jamais remplacée, que le cœur n'est redémarré qu'APRÈS Keycloak, que la ligne « connexion du
# passager » du cœur est reprise (OUVERTE, ou FERMÉE avec sa cause sans erreur du script), et que la clé n'est jamais affichée.
# Usage : infra/scripts/tester-generer-cle-ticket.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
script="$racine/infra/recette/keycloak/generer-cle-ticket.sh"
coeur="$racine/infra/recette/coeur/demarrer.sh"
command -v openssl >/dev/null || { echo "openssl est requis." >&2; exit 2; }
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
verifie() { if [ "$2" = "$3" ]; then ok "$1"; else ko "$1 (attendu « $2 », obtenu « $3 »)"; fi; }

bin="$tmp/bin"; etat="$tmp/etat"; secrets="$tmp/fidju/secrets"
mkdir -p "$bin" "$etat" "$secrets"
interrupteur="$secrets/passenger_login_open"; privee="$secrets/passenger_ticket_private_key"; publique="$secrets/passenger_ticket_public_keys"; admin="$secrets/fidju_backend_client_secret"

cat >"$bin/docker" <<'DOCKER'
#!/usr/bin/env bash
etat="$FAUX_ETAT"
args="$*"
case "$args" in
  *"restart keycloak"*)
    echo keycloak >>"$etat/ordre"
    if [ -e "$etat/panne-keycloak" ]; then echo '[fidju-keycloak] ATTENTION : panne simulée' >"$etat/kc"; exit 0; fi
    if [ -s "$FAUX_PUBLIQUE" ]; then echo '[fidju-keycloak] ticket passager : 1 clé(s) publique(s) réglée(s)' >"$etat/kc"; else echo '[fidju-keycloak] ticket passager : aucune clé publique posée' >"$etat/kc"; fi
    echo '[fidju-keycloak] réglages terminés.' >>"$etat/kc" ;;
  *"restart coeur"*)
    echo coeur >>"$etat/ordre"
    # Le cœur lit la clé sous le nom de la propriété Spring : lien vers le fichier du serveur (même contenu, même inode).
    mkdir -p "$etat/montage"; ln -sf "$FAUX_PRIVEE" "$etat/montage/fidju.account.passenger-ticket.private-key"; ln -sf "$FAUX_INTERRUPTEUR" "$etat/montage/passenger_login_open"
    FIDJU_SECRETS_TICKET="$etat/montage" FIDJU_SECRETS_SMS="$etat/sms" FIDJU_SECRET_COEUR="$FAUX_ADMIN" \
      FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER=a FIDJU_ACCOUNT_PASSENGER_TICKET_AUDIENCE=b bash "$FAUX_COEUR" echo demarre >"$etat/coeur" 2>&1 ;;
  *"logs"*"keycloak"*) cat "$etat/kc" ;;
  *"logs"*"coeur"*) if [ -e "$etat/journal-vide" ]; then :; else cat "$etat/coeur"; fi ;;
  *"ps -q coeur"*) echo coeur-id ;;
  inspect*) if [ -e "$etat/coeur-malade" ]; then echo starting; else echo healthy; fi ;;
  *) echo "faux docker : commande inattendue : $args" >&2; exit 1 ;;
esac
exit 0
DOCKER
chmod +x "$bin/docker"

# État de départ : comme après deployer.sh (fichiers vides en 0444).
depart() { # $1 : contenu initial de la clé privée ("-" : fichier absent), $2 : secret fidju-backend ("-" absent, "pose")
  rm -rf "$etat"; mkdir -p "$etat/sms"; rm -f "$privee" "$publique" "$admin" "$interrupteur"
  install -m 0444 /dev/null "$interrupteur"
  install -m 0444 /dev/null "$publique"
  if [ "$1" != "-" ]; then install -m 0644 /dev/null "$privee"; printf '%b' "$1" >"$privee"; chmod 0444 "$privee"; fi
  if [ "$2" = pose ]; then printf '%s' 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef >"$admin"; else install -m 0444 /dev/null "$admin"; fi
}
jouer() { # arguments du script ; sortie dans $tmp/sortie, code dans $code
  PATH="$bin:$PATH" FIDJU_RACINE="$tmp/fidju" FIDJU_ATTENTE=0 FIDJU_DELAI=2 FAUX_ETAT="$etat" FAUX_PUBLIQUE="$publique" \
    FAUX_PRIVEE="$privee" FAUX_INTERRUPTEUR="$interrupteur" FAUX_ADMIN="$admin" FAUX_COEUR="$coeur" bash "$script" "$@" >"$tmp/sortie" 2>&1
  code=$?
}
sans_cle_affichee() { grep -qE 'PRIVATE KEY|MIG[HJ]AgEA' "$tmp/sortie" && echo fuite || echo propre; }
# Le cœur redémarre après coup (pose du secret fidju-backend, puis redémarrage), avec le vrai demarrer.sh.
coeur_apres_pose() { # $1 : "pose" pour poser le secret fidju-backend avant le redémarrage
  if [ "$1" = pose ]; then chmod u+w "$admin"; printf '%s' 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef >"$admin"; fi
  PATH="$bin:$PATH" FAUX_ETAT="$etat" FAUX_PRIVEE="$privee" FAUX_INTERRUPTEUR="$interrupteur" FAUX_ADMIN="$admin" FAUX_COEUR="$coeur" docker compose restart coeur
  grep -o 'connexion du passager : [A-ZÉ]*' "$etat/coeur" | head -n 1
}
ordre() { if [ -e "$etat/ordre" ]; then tr '\n' ' ' <"$etat/ordre" | sed 's/ $//'; else echo -; fi; }

echo "Fichier vide créé par deployer.sh, administration des comptes sur Keycloak"
depart '' pose
inode="$(stat -c %i "$privee")"; inode_interr="$(stat -c %i "$interrupteur")"
jouer
verifie "code de sortie 0" 0 "$code"
verifie "clé générée dans le fichier vide, SUR PLACE (même inode)" "$inode" "$(stat -c %i "$privee")"
verifie "interrupteur : OUVERT écrit sur place (même inode, 0444)" "OUVERT $inode_interr 444" "$(cat "$interrupteur") $(stat -c %i "$interrupteur") $(stat -c %a "$interrupteur")"
verifie "droits 0444, comme les autres secrets" 444 "$(stat -c %a "$privee")"
verifie "le fichier contient une clé EC P-256 PKCS#8" "oui" "$(grep -qE 'prime256v1|P-256' <<<"$(openssl pkey -in "$privee" -noout -text 2>/dev/null)" && echo oui || echo non)"
verifie "clé publique posée pour Keycloak, comme avant" "oui" "$([ -s "$publique" ] && echo oui || echo non)"
verifie "Keycloak redémarré AVANT le cœur" "keycloak coeur" "$(ordre)"
verifie "la ligne du cœur est reprise : OUVERTE" "oui" "$(grep -q 'connexion du passager : OUVERTE' "$tmp/sortie" && echo oui || echo non)"
verifie "dernière ligne : terminé, OUVERTE" "oui" "$(grep -q 'terminé : la connexion du passager est OUVERTE' <<<"$(tail -n 1 "$tmp/sortie")" && echo oui || echo non)"
verifie "la clé n'est jamais affichée" "propre" "$(sans_cle_affichee)"
cp "$privee" "$tmp/cle-avant"
jouer
verifie "rejeu : clé gardée, jamais remplacée" "oui" "$(grep -q 'déjà présente' "$tmp/sortie" && cmp -s "$tmp/cle-avant" "$privee" && echo oui || echo non)"
verifie "rejeu : toujours OUVERTE, code 0" "0" "$code"

echo "Fichier fait de blancs : compte comme absent"
depart ' \n\n  ' pose
jouer
verifie "clé générée (les blancs ne sont pas une clé)" "oui" "$(openssl pkey -in "$privee" -noout 2>/dev/null && echo oui || echo non)"

echo "Fichier absent (déploiement d'une version qui ne le créait pas)"
depart - pose
jouer
verifie "clé créée, 0444" "444" "$(stat -c %a "$privee" 2>/dev/null)"

echo "Administration des comptes encore sur le faux annuaire"
depart '' -
inode_interr="$(stat -c %i "$interrupteur")"
jouer
verifie "le script réussit (clé posée, Keycloak l'accepte)" 0 "$code"
verifie "mais la connexion reste FERMÉE, avec la cause" "oui" "$(grep -q 'connexion du passager : FERMÉE, ATTENTION, clé de signature posée mais l.administration des comptes' "$tmp/sortie" && grep -q 'reste FERMÉE' <<<"$(tail -n 1 "$tmp/sortie")" && echo oui || echo non)"
verifie "fin FERMÉE : interrupteur vidé sur place (même inode, 0444), ni cœur redémarré en plus" "0 $inode_interr 444 keycloak coeur" "$(stat -c %s "$interrupteur") $(stat -c %i "$interrupteur") $(stat -c %a "$interrupteur") $(ordre)"
verifie "secret fidju-backend posé APRÈS : le cœur redémarré reste FERMÉ (aucun geste d'ouverture)" "connexion du passager : FERMÉE" "$(coeur_apres_pose pose)"

echo "--sans-redemarrage"
depart '' pose
jouer --sans-redemarrage
verifie "aucun redémarrage, clé posée, interrupteur NON écrit" "- oui 0" "$(ordre) $([ -s "$privee" ] && echo oui || echo non) $(stat -c %s "$interrupteur")"
verifie "secret fidju-backend posé après : le cœur reste FERMÉ" "connexion du passager : FERMÉE" "$(coeur_apres_pose pose)"
depart '' pose; chmod u+w "$interrupteur"; printf OUVERT >"$interrupteur"; chmod 0444 "$interrupteur"
jouer --sans-redemarrage
verifie "interrupteur OUVERT au départ : vidé dès le début même sans redémarrage, avec la commande de fermeture du cœur" "0 oui" "$(stat -c %s "$interrupteur") $(grep -q 'docker compose -f compose.yaml restart coeur' "$tmp/sortie" && echo oui || echo non)"

echo "Échecs"
depart '' pose; : >"$etat/coeur-malade"
jouer
verifie "cœur jamais sain : échec avec message (Keycloak accepte déjà la clé)" "1 oui" "$code $(grep -q 'ERREUR : le cœur n.est pas en bonne santé' "$tmp/sortie" && echo oui || echo non)"
verifie "cœur jamais sain : interrupteur vidé, cœur redémarré une fois pour fermer, FERMÉ" "0 keycloak coeur coeur connexion du passager : FERMÉE" "$(stat -c %s "$interrupteur") $(ordre) $(grep -o 'connexion du passager : [A-ZÉ]*' "$etat/coeur" | head -n 1)"
verifie "cœur jamais sain, puis secret fidju-backend posé : toujours FERMÉ" "connexion du passager : FERMÉE" "$(coeur_apres_pose pose)"
depart '' pose; : >"$etat/journal-vide"
jouer
verifie "ligne du cœur absente : échec, jamais « terminé »" "1 non" "$code $(grep -q 'terminé' "$tmp/sortie" && echo oui || echo non)"
verifie "ligne du cœur absente : interrupteur vidé, cœur redémarré une fois" "0 keycloak coeur coeur" "$(stat -c %s "$interrupteur") $(ordre)"
verifie "ligne du cœur absente, puis secret fidju-backend posé : FERMÉ" "connexion du passager : FERMÉE" "$(coeur_apres_pose pose)"
depart '' pose; : >"$etat/panne-keycloak"
jouer
verifie "Keycloak refuse la clé : échec, interrupteur vide, cœur non touché" "1 0 keycloak" "$code $(stat -c %s "$interrupteur") $(ordre)"
verifie "Keycloak en panne, puis secret fidju-backend posé : FERMÉ" "connexion du passager : FERMÉE" "$(coeur_apres_pose pose)"
depart '' pose; chmod u+w "$interrupteur"; printf OUVERT >"$interrupteur"; chmod 0444 "$interrupteur"; : >"$etat/panne-keycloak"
jouer
verifie "ouvert au départ puis Keycloak en panne : interrupteur vidé et cœur redémarré pour se fermer" "1 0 keycloak coeur" "$code $(stat -c %s "$interrupteur") $(ordre)"
depart '' pose; : >"$etat/coeur-malade"
PATH="$bin:$PATH" FIDJU_RACINE="$tmp/fidju" FIDJU_ATTENTE=1 FIDJU_DELAI=60 FAUX_ETAT="$etat" FAUX_PUBLIQUE="$publique" \
  FAUX_PRIVEE="$privee" FAUX_INTERRUPTEUR="$interrupteur" FAUX_ADMIN="$admin" FAUX_COEUR="$coeur" bash "$script" >"$tmp/sortie" 2>&1 &
pid=$!
for _ in $(seq 1 100); do [ "$(cat "$interrupteur" 2>/dev/null)" = OUVERT ] && break; sleep 0.1; done
kill -TERM "$pid"; wait "$pid"; code=$?
verifie "interruption pendant l'attente du cœur : interrupteur vidé, cœur redémarré fermé" "143 0 FERMÉE" "$code $(stat -c %s "$interrupteur") $(grep -o 'connexion du passager : FERMÉE' "$etat/coeur" | head -n 1 | sed 's/.*: //')"
depart 'pas une clé' pose
jouer
verifie "contenu existant qui n'est pas une clé : refusé sans être remplacé ni affiché" "1 pas une clé" "$code $(cat "$privee")"

if [ "$echecs" -gt 0 ]; then
  printf '%d vérification(s) en échec.\n' "$echecs"
  exit 1
fi
echo "Génération de la clé du ticket : conforme."
