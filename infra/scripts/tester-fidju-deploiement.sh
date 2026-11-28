#!/usr/bin/env bash
# Essais de la commande imposée de la clé de déploiement (infra/scripts/fidju-deploiement.sh),
# sans serveur : dossier de pile temporaire (FIDJU_RACINE) et faux deployer.sh. Lancé par la CI.
#
# Usage : infra/scripts/tester-fidju-deploiement.sh       (outils : bash, tar, gzip, logger facultatif)
set -uo pipefail

repartiteur="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/fidju-deploiement.sh"
essai="$(mktemp -d)"
trap 'rm -rf "$essai"' EXIT
export FIDJU_RACINE="$essai/pile"
mkdir -p "$FIDJU_RACINE" "$essai/src/recette" "$essai/src/osrm"

# Faux deployer.sh : affiche ses arguments et ce qu'il lit sur l'entrée standard.
cat >"$essai/src/recette/deployer.sh" <<'EOF'
printf 'deployer.sh appelé avec : %s ; entrée : %s\n' "$*" "$(cat)"
EOF
printf 'services: {}\n' >"$essai/src/recette/compose.yaml"
printf 'profil\n' >"$essai/src/osrm/tricycle.lua"
tar -C "$essai/src" -czf "$essai/bonne.tgz" recette osrm

echecs=0
attendu() { # description, code attendu, demande, fichier d'entrée
  local sortie code
  sortie="$(SSH_ORIGINAL_COMMAND="$3" bash "$repartiteur" <"$4" 2>&1)"
  code=$?
  if [ "$code" -eq "$2" ]; then
    printf '  [ok]     %s\n' "$1"
  else
    printf '  [ÉCHEC]  %s (code %s au lieu de %s) : %s\n' "$1" "$code" "$2" "$sortie"
    echecs=$((echecs + 1))
  fi
  printf '%s' "$sortie" >"$essai/derniere-sortie"
}

printf 'Commande imposée de la clé de déploiement\n'

# Cas acceptés.
attendu "recevoir : archive valide extraite" 0 "recevoir" "$essai/bonne.tgz"
if [ -f "$FIDJU_RACINE/infra.nouveau/recette/compose.yaml" ] && [ -f "$FIDJU_RACINE/infra.nouveau/osrm/tricycle.lua" ]; then
  printf '  [ok]     recevoir : fichiers en place dans infra.nouveau\n'
else
  printf '  [ÉCHEC]  recevoir : fichiers absents de infra.nouveau\n'
  echecs=$((echecs + 1))
fi
printf 'jeton-essai' >"$essai/jeton"
attendu "deployer <compte> : deployer.sh lancé" 0 "deployer moustapha-abi" "$essai/jeton"
if grep -q 'appelé avec : moustapha-abi ; entrée : jeton-essai' "$essai/derniere-sortie"; then
  printf '  [ok]     deployer : argument et entrée standard transmis\n'
else
  printf '  [ÉCHEC]  deployer : argument ou entrée standard non transmis\n'
  echecs=$((echecs + 1))
fi

# Cas refusés.
: >"$essai/vide"
attendu "session interactive refusée" 1 "" "$essai/vide"
attendu "commande quelconque refusée" 1 "cat /opt/fidju/secrets/postgres_password" "$essai/vide"
attendu "docker refusé" 1 "docker run -v /:/hote alpine" "$essai/vide"
attendu "enchaînement refusé" 1 "recevoir; id" "$essai/vide"
# shellcheck disable=SC2016 # la substitution doit rester littérale : c'est la demande envoyée.
attendu "substitution refusée" 1 'deployer $(id)' "$essai/vide"
attendu "arguments en trop refusés" 1 "deployer moustapha-abi autre" "$essai/vide"
attendu "deployer sans compte refusé" 1 "deployer" "$essai/vide"
attendu "recevoir avec argument refusé" 1 "recevoir /etc" "$essai/vide"
attendu "compte invalide refusé" 1 "deployer -x" "$essai/vide"

# Archives refusées : lien symbolique, chemin hors de recette/ et osrm/, « .. », taille.
mkdir -p "$essai/lien/recette"
ln -s /opt/fidju/secrets "$essai/lien/recette/secrets"
tar -C "$essai/lien" -czf "$essai/lien.tgz" recette
attendu "archive avec lien symbolique refusée" 1 "recevoir" "$essai/lien.tgz"
mkdir -p "$essai/autre/etc"
printf 'x\n' >"$essai/autre/etc/passwd"
tar -C "$essai/autre" -czf "$essai/autre.tgz" etc
attendu "archive hors de recette/ et osrm/ refusée" 1 "recevoir" "$essai/autre.tgz"
tar -C "$essai/src" -czf "$essai/remonte.tgz" --transform 's,^recette,recette/../../hors,' recette
attendu "archive avec « .. » refusée" 1 "recevoir" "$essai/remonte.tgz"
head -c $((6 * 1024 * 1024)) /dev/urandom >"$essai/grosse.bin"
attendu "archive de plus de 5 Mo refusée" 1 "recevoir" "$essai/grosse.bin"
printf 'pas une archive' >"$essai/texte"
attendu "archive illisible refusée" 1 "recevoir" "$essai/texte"
if [ -e "$essai/hors" ] || [ -e "$FIDJU_RACINE/hors" ] || [ -e "$FIDJU_RACINE/infra.nouveau/etc" ]; then
  printf '  [ÉCHEC]  une archive refusée a écrit sur le disque\n'
  echecs=$((echecs + 1))
else
  printf '  [ok]     aucune archive refusée n'\''a écrit sur le disque\n'
fi

# Opération publier-apk (L1-OPS-02a, partie 2) : dossier de pile temporaire, secret d'accès simulé.
printf '\nOpération publier-apk\n'
generer="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../recette/apk/generer-index.sh"
mkdir -p "$FIDJU_RACINE/secrets"
printf 'PK\003\004passager-%s' "$$" >"$essai/passager.apk"
printf 'PK\003\004chauffeur-%s' "$$" >"$essai/chauffeur.apk"
fabriquer() { # nom de dossier ; empreinte bcrypt facultative (2e argument)
  mkdir -p "$essai/$1"
  cp "$essai/passager.apk" "$essai/$1/fidju-passager-recette.apk"
  cp "$essai/chauffeur.apk" "$essai/$1/fidju-chauffeur-recette.apk"
  bash "$generer" "$essai/$1" 8e1dd526abcdef0123456789abcdef0123456789 2026-11-28T09:00:00Z 10 >/dev/null
  if [ -n "${2:-}" ]; then printf '%s' "$2" >"$essai/$1/acces.hash"; fi
  (cd "$essai/$1" && tar -czf "$essai/$1.tgz" -- *)
}
# shellcheck disable=SC2016 # empreinte bcrypt factice : les $ restent littéraux.
bcrypt_essai='$2a$14$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789a'
bcrypt_essai="${bcrypt_essai:0:60}"
fabriquer apk10 "$bcrypt_essai"
attendu "publier-apk : version valide" 0 "publier-apk 10-8e1dd526abcd" "$essai/apk10.tgz"
courant="$FIDJU_RACINE/apk/courant"
if [ "$(readlink "$courant")" = "versions/10-8e1dd526abcd" ] && [ -s "$courant/index.html" ] && [ -s "$courant/fidju-passager-recette.apk" ] && [ ! -e "$courant/acces.hash" ]; then
  printf '  [ok]     publier-apk : lien « courant » vers la version, fichiers en place, empreinte non servie\n'
else
  printf '  [ÉCHEC]  publier-apk : lien ou fichiers incorrects\n'
  echecs=$((echecs + 1))
fi
if [ "$(cat "$FIDJU_RACINE/secrets/apk_basic_auth_hash")" = "$bcrypt_essai" ] && [ "$(stat -c %a "$FIDJU_RACINE/secrets/apk_basic_auth_hash")" = 444 ]; then
  printf '  [ok]     publier-apk : empreinte écrite dans le secret (0444)\n'
else
  printf '  [ÉCHEC]  publier-apk : empreinte du secret incorrecte\n'
  echecs=$((echecs + 1))
fi
if [ "$(stat -c %a "$FIDJU_RACINE/apk/versions/10-8e1dd526abcd")" = 755 ]; then
  printf '  [ok]     publier-apk : dossier de version lisible (0755)\n'
else
  printf '  [ÉCHEC]  publier-apk : droits du dossier de version\n'
  echecs=$((echecs + 1))
fi
attendu "publier-apk : même version redéposée (idempotent)" 0 "publier-apk 10-8e1dd526abcd" "$essai/apk10.tgz"
fabriquer apk11
attendu "publier-apk : version suivante, sans empreinte" 0 "publier-apk 11-aaaaaaaaaaaa" "$essai/apk11.tgz"
if [ "$(readlink "$courant")" = "versions/11-aaaaaaaaaaaa" ]; then
  printf '  [ok]     publier-apk : bascule vers la version suivante\n'
else
  printf '  [ÉCHEC]  publier-apk : pas de bascule\n'
  echecs=$((echecs + 1))
fi
if [ "$(cat "$FIDJU_RACINE/secrets/apk_basic_auth_hash")" = "$bcrypt_essai" ]; then
  printf '  [ok]     publier-apk : secret inchangé sans acces.hash\n'
else
  printf '  [ÉCHEC]  publier-apk : secret modifié\n'
  echecs=$((echecs + 1))
fi
fabriquer apk12
attendu "publier-apk : troisième version" 0 "publier-apk 12-bbbbbbbbbbbb" "$essai/apk12.tgz"
if [ ! -d "$FIDJU_RACINE/apk/versions/10-8e1dd526abcd" ] && [ -d "$FIDJU_RACINE/apk/versions/11-aaaaaaaaaaaa" ] && [ -d "$FIDJU_RACINE/apk/versions/12-bbbbbbbbbbbb" ]; then
  printf '  [ok]     publier-apk : seules la version en ligne et la précédente sont gardées\n'
else
  printf '  [ÉCHEC]  publier-apk : nettoyage des anciennes versions\n'
  echecs=$((echecs + 1))
fi
attendu "publier-apk : version plus ancienne refusée" 1 "publier-apk 9-cccccccccccc" "$essai/apk10.tgz"
attendu "publier-apk : identifiant illisible refusé" 1 "publier-apk 12-xyz" "$essai/apk12.tgz"
attendu "publier-apk : sans identifiant refusé" 1 "publier-apk" "$essai/vide"
attendu "publier-apk : arguments en trop refusés" 1 "publier-apk 13-dddddddddddd autre" "$essai/apk12.tgz"
fabriquer mauvais-hash 'pas-un-bcrypt'
attendu "publier-apk : empreinte bcrypt illisible refusée" 1 "publier-apk 13-dddddddddddd" "$essai/mauvais-hash.tgz"
# Empreinte SHA-256 qui ne correspond pas.
fabriquer corrompu
printf 'PK\003\004autre' >"$essai/corrompu/fidju-passager-recette.apk"
(cd "$essai/corrompu" && tar -czf "$essai/corrompu.tgz" -- *)
attendu "publier-apk : empreinte SHA-256 fausse refusée" 1 "publier-apk 13-dddddddddddd" "$essai/corrompu.tgz"
# Un APK qui n'est pas une archive zip (empreintes cohérentes).
fabriquer pas-zip
printf 'MZ pas un apk' >"$essai/pas-zip/fidju-chauffeur-recette.apk"
(cd "$essai/pas-zip" && sha256sum fidju-passager-recette.apk fidju-chauffeur-recette.apk >SHA256SUMS && tar -czf "$essai/pas-zip.tgz" -- *)
attendu "publier-apk : APK qui n'est pas un zip refusé" 1 "publier-apk 13-dddddddddddd" "$essai/pas-zip.tgz"
# Nom hors de la liste, lien symbolique, fichier manquant.
fabriquer intrus
printf '#!/bin/sh\n' >"$essai/intrus/deployer.sh"
(cd "$essai/intrus" && tar -czf "$essai/intrus.tgz" -- *)
attendu "publier-apk : fichier hors liste refusé" 1 "publier-apk 13-dddddddddddd" "$essai/intrus.tgz"
fabriquer lien
rm "$essai/lien/index.html"
ln -s /etc/passwd "$essai/lien/index.html"
(cd "$essai/lien" && tar -czf "$essai/lien-apk.tgz" -- *)
attendu "publier-apk : lien symbolique refusé" 1 "publier-apk 13-dddddddddddd" "$essai/lien-apk.tgz"
fabriquer incomplet
rm "$essai/incomplet/index.html"
(cd "$essai/incomplet" && tar -czf "$essai/incomplet.tgz" -- *)
attendu "publier-apk : index.html manquant refusé" 1 "publier-apk 13-dddddddddddd" "$essai/incomplet.tgz"
attendu "publier-apk : archive illisible refusée" 1 "publier-apk 13-dddddddddddd" "$essai/texte"
if [ "$(readlink "$courant")" = "versions/12-bbbbbbbbbbbb" ] && [ ! -d "$FIDJU_RACINE/apk/versions/13-dddddddddddd" ] && ! compgen -G "$FIDJU_RACINE/apk/.reception.*" >/dev/null; then
  printf '  [ok]     publier-apk : refus sans effet sur la version en ligne, aucun reste de réception\n'
else
  printf '  [ÉCHEC]  publier-apk : un refus a laissé des traces ou changé la version en ligne\n'
  echecs=$((echecs + 1))
fi

# Reste d'une publication interrompue, et empreinte réécrite SUR PLACE (même inode).
inode_avant="$(stat -c %i "$FIDJU_RACINE/secrets/apk_basic_auth_hash")"
ln -s versions/inexistant "$FIDJU_RACINE/apk/.courant.nouveau"
bcrypt_essai2="${bcrypt_essai:0:30}ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ"
fabriquer apk14 "$bcrypt_essai2"
attendu "publier-apk : lien temporaire resté d'une interruption ne bloque pas" 0 "publier-apk 14-eeeeeeeeeeee" "$essai/apk14.tgz"
if [ "$(readlink "$courant")" = "versions/14-eeeeeeeeeeee" ] && [ ! -e "$FIDJU_RACINE/apk/.courant.nouveau" ]; then
  printf '  [ok]     publier-apk : publication faite malgré le reste, lien temporaire disparu\n'
else
  printf '  [ÉCHEC]  publier-apk : bloquée par le reste d'\''une interruption\n'
  echecs=$((echecs + 1))
fi
if [ "$(cat "$FIDJU_RACINE/secrets/apk_basic_auth_hash")" = "$bcrypt_essai2" ] && [ "$(stat -c %i "$FIDJU_RACINE/secrets/apk_basic_auth_hash")" = "$inode_avant" ]; then
  printf '  [ok]     publier-apk : nouvelle empreinte écrite sur place (même inode)\n'
else
  printf '  [ÉCHEC]  publier-apk : empreinte non écrite sur place\n'
  echecs=$((echecs + 1))
fi

# Rechargement du frontal en échec puis relance : la relance retente le rechargement, même si
# l'empreinte est déjà dans le fichier (marque « rechargement en attente »).
mkdir -p "$FIDJU_RACINE/infra/recette" "$essai/bin"
printf 'services: {}\n' >"$FIDJU_RACINE/infra/recette/compose.yaml"
cat >"$essai/bin/docker" <<FAUX
#!/usr/bin/env bash
case "\$*" in
  *kill*)
    printf 'x' >>"$essai/signaux"
    [ "\$(wc -c <"$essai/signaux")" -ge 2 ] || exit 1
    ;;
  *logs*) printf '{"level":"info","msg":"successfully reloaded config from file"}\n' ;;
esac
FAUX
chmod +x "$essai/bin/docker"
bcrypt_essai3="${bcrypt_essai:0:30}YYYYYYYYYYYYYYYYYYYYYYYYYYYYYY"
fabriquer apk15 "$bcrypt_essai3"
PATH="$essai/bin:$PATH" attendu "publier-apk : signal au frontal en échec refusé" 1 "publier-apk 15-ffffffffffff" "$essai/apk15.tgz"
PATH="$essai/bin:$PATH" attendu "publier-apk : relance après un rechargement en échec acceptée" 0 "publier-apk 15-ffffffffffff" "$essai/apk15.tgz"
if [ "$(wc -c <"$essai/signaux")" -eq 2 ] && [ ! -e "$FIDJU_RACINE/secrets/.apk-rechargement-en-attente" ]; then
  printf '  [ok]     publier-apk : rechargement retenté à la relance, marque d'\''attente retirée\n'
else
  printf '  [ÉCHEC]  publier-apk : rechargement non retenté après une interruption\n'
  echecs=$((echecs + 1))
fi
rm -f "$FIDJU_RACINE/infra/recette/compose.yaml"

if [ "$echecs" -gt 0 ]; then
  printf '%d essai(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les essais sont passés.\n'
