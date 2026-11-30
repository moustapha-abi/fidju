#!/usr/bin/env bash
# Changement du mot de passe de /apk/ sans publier de version (L1-OPS-02a, partie 2).
#
# Usage (sur le serveur, compte d'administration ou `deploy`) :
#   printf '%s\n%s\n' "$NOUVELLE_EMPREINTE" "$ANCIEN_MOT_DE_PASSE" |
#     infra/recette/apk/changer-mot-de-passe.sh https://recette.fidju.sn [--insecure]
# Entrée standard : ligne 1, nouvelle empreinte bcrypt (sortie de caddy hash-password) ; ligne 2,
# OBLIGATOIRE, ancien mot de passe, dont le script vérifie qu'il reçoit désormais 401.
# Pour couper l'accès (départ d'un testeur, fuite) sans nouveau mot de passe : passer le contenu de
# infra/recette/apk/acces-verrouille.hash.
#
# Le secret Docker est un montage de FICHIER : il faut le réécrire sur place (même fichier, même
# inode). install, mv ou cp vers un nouveau nom laisseraient Caddy lire l'ancien contenu. Puis
# SIGUSR1 au frontal (l'API d'administration de Caddy est coupée), confirmé au journal.
#
# Variables (essais seulement) : FIDJU_SECRET_APK (défaut /opt/fidju/secrets/apk_basic_auth_hash),
# FIDJU_PROJET (défaut /opt/fidju/infra/recette, dossier du compose.yaml).
set -euo pipefail
unset COMPOSE_FILE # le compose.yaml est cherché dans FIDJU_PROJET

base="${1:-}"
insecure=()
[ "${2:-}" = --insecure ] && insecure=(--insecure)
[[ "$base" =~ ^https://[a-z0-9.-]+(:[0-9]+)?$ ]] || { echo "usage : $0 https://<domaine> [--insecure]" >&2; exit 2; }
secret="${FIDJU_SECRET_APK:-/opt/fidju/secrets/apk_basic_auth_hash}"
projet="${FIDJU_PROJET:-/opt/fidju/infra/recette}"

IFS= read -r empreinte || true
IFS= read -r ancien || true
[[ "$empreinte" =~ ^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$ ]] || { echo "empreinte bcrypt attendue sur la première ligne de l'entrée standard." >&2; exit 2; }
[ -n "$ancien" ] || { echo "ancien mot de passe attendu sur la seconde ligne (le 401 doit être vérifié)." >&2; exit 2; }
[ -e "$secret" ] || { echo "secret introuvable : $secret" >&2; exit 1; }

depuis="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
inode="$(stat -c %i "$secret")"
chmod u+w "$secret"
printf '%s' "$empreinte" >"$secret"
chmod 0444 "$secret"
[ "$(stat -c %i "$secret")" = "$inode" ] || { echo "le secret a changé de fichier (inode) : écriture sur place impossible." >&2; exit 1; }
echo "empreinte écrite sur place."

(cd "$projet" && docker compose kill --signal SIGUSR1 frontal >/dev/null)
confirme=0
for _ in 1 2 3 4 5 6 7 8 9 10; do
  if (cd "$projet" && docker compose logs --no-color --since "$depuis" frontal 2>/dev/null | grep -F '"msg":"successfully reloaded config from file"' >/dev/null); then
    confirme=1
    break
  fi
  sleep 1
done
[ "$confirme" -eq 1 ] || { echo "rechargement du frontal non confirmé au journal." >&2; exit 1; }
echo "frontal rechargé (confirmé au journal)."

if [ -n "$ancien" ]; then
  conf="$(mktemp)"
  trap 'rm -f "$conf"' EXIT
  printf 'user = "testeur:%s"\n' "$ancien" >"$conf"
  code="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 60 --noproxy '*' "${insecure[@]}" --config "$conf" "${base}/apk/")"
  [ "$code" = 401 ] || { echo "l'ancien mot de passe reçoit $code (401 attendu) : accès NON coupé." >&2; exit 1; }
  echo "ancien mot de passe : 401."
fi
