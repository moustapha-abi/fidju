#!/usr/bin/env bash
# Contrôle de la page protégée des APK de recette, vue de l'extérieur (L1-OPS-02a, partie 2).
#
# Usage : printf '%s' "$MOT_DE_PASSE" | infra/recette/apk/verifier-apk.sh https://recette.fidju.sn [options]
#   --insecure         certificat de l'autorité interne de Caddy (CI) ;
#   --journal-compose  lit aussi le journal d'accès du frontal (`docker compose logs frontal`,
#                      projet désigné par COMPOSE_FILE) ;
#   --journal-fichier <fichier>  idem, depuis un fichier (essai local, sortie de Caddy).
# Le mot de passe du compte « testeur » est lu sur l'entrée standard, jamais en argument. Le
# dossier servi doit contenir une version publiée (index.html, SHA256SUMS et les deux APK).
#
# Contrôles : sans identifiants ou avec un mauvais mot de passe, rien n'est servi (401) ; avec le
# bon, l'index, les deux APK (type application/vnd.android.package-archive, téléchargement, plages
# 206) et SHA256SUMS ; empreinte du fichier téléchargé égale à celle publiée ; lecture seule
# (405) ; pas de listage ; en-têtes de sécurité ; journal d'accès :
# l'en-tête Authorization est masqué et les identifiants n'y figurent pas.
# Outils : curl, sha256sum, base64.
set -uo pipefail

base="${1:-}"
insecure=()
journal=""
journal_fichier=""
shift || true
while [ "$#" -gt 0 ]; do
  case "$1" in
    --insecure) insecure=(--insecure) ;;
    --journal-compose) journal=compose ;;
    --journal-fichier)
      journal=fichier
      shift
      journal_fichier="${1:-}"
      ;;
    *)
      echo "option inconnue : $1" >&2
      exit 2
      ;;
  esac
  shift || true
done
[[ "$base" =~ ^https://[a-z0-9.-]+(:[0-9]+)?$ ]] || {
  echo "usage : $0 https://<domaine> [--insecure] [--journal-compose | --journal-fichier <fichier>]" >&2
  exit 2
}
IFS= read -r mot_de_passe || true
[ -n "$mot_de_passe" ] || { echo "mot de passe attendu sur l'entrée standard." >&2; exit 2; }

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() {
  printf '  [ÉCHEC]  %s\n' "$*"
  echecs=$((echecs + 1))
}
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
# Identifiants passés par un fichier de configuration curl : ni argument visible, ni variable.
printf 'user = "testeur:%s"\n' "$mot_de_passe" >"$tmp/bon.curl"
printf 'user = "testeur:%s"\n' "mauvais-$mot_de_passe" >"$tmp/mauvais.curl"

# Code HTTP d'une requête ; les en-têtes de la réponse vont dans $tmp/en-tetes.
requete() { # méthode, chemin, fichier curl facultatif, options curl supplémentaires...
  local methode="$1" chemin="$2" conf="${3:-}"
  shift 3
  local args=(--silent --show-error --max-time 120 --path-as-is --noproxy '*' "${insecure[@]}"
    --output "$tmp/corps" --dump-header "$tmp/en-tetes" --write-out '%{http_code}' --request "$methode")
  [ -z "$conf" ] || args+=(--config "$conf")
  curl "${args[@]}" "$@" "${base}${chemin}"
}
en_tete() { tr -d '\r' <"$tmp/en-tetes" | grep -i "^$1:" | head -n 1 | cut -d: -f2- | sed 's/^ *//'; }

printf 'Page protégée des APK de recette (%s/apk/)\n' "$base"

for chemin in /apk/ /apk/index.html /apk/fidju-passager-recette.apk /apk/fidju-chauffeur-recette.apk /apk/SHA256SUMS; do
  code="$(requete GET "$chemin" "")"
  if [ "$code" = 401 ]; then
    ok "sans identifiants : $chemin refusé (401)"
  else
    ko "sans identifiants : $chemin répond $code (401 attendu)"
  fi
done
code="$(requete GET /apk/ "")"
if en_tete WWW-Authenticate | grep -i '^Basic ' >/dev/null; then ok "401 avec défi Basic"; else ko "défi WWW-Authenticate Basic absent"; fi
code="$(requete GET /apk/fidju-passager-recette.apk "$tmp/mauvais.curl")"
if [ "$code" = 401 ]; then ok "mauvais mot de passe : refusé (401)"; else ko "mauvais mot de passe : $code (401 attendu)"; fi
code="$(requete POST /apk/ "")"
if [ "$code" = 405 ]; then ok "écriture refusée (POST, 405)"; else ko "POST répond $code (405 attendu)"; fi
code="$(requete PUT /apk/fidju-passager-recette.apk "$tmp/bon.curl" --data x)"
if [ "$code" = 405 ]; then ok "écriture refusée même authentifié (PUT, 405)"; else ko "PUT authentifié répond $code (405 attendu)"; fi

code="$(requete GET /apk "$tmp/bon.curl")"
if { [ "$code" = 308 ] && [ "$(en_tete Location)" = /apk/ ]; }; then ok "/apk redirige vers /apk/"; else ko "/apk répond $code (308 vers /apk/ attendu)"; fi
code="$(requete GET /apk/ "$tmp/bon.curl")"
if [ "$code" = 200 ] && grep -q 'fidju-passager-recette.apk' "$tmp/corps" && grep -q 'fidju-chauffeur-recette.apk' "$tmp/corps"; then
  ok "index servi avec les deux liens"
else
  ko "index : code $code, liens absents"
fi
for h in Strict-Transport-Security X-Content-Type-Options Content-Security-Policy X-Frame-Options Cache-Control; do
  if [ -n "$(en_tete "$h")" ]; then ok "en-tête $h présent"; else ko "en-tête $h absent"; fi
done
if [ -z "$(en_tete Server)" ]; then ok "en-tête Server absent"; else ko "en-tête Server présent"; fi

code="$(requete GET /apk/SHA256SUMS "$tmp/bon.curl")"
if [ "$code" = 200 ]; then cp "$tmp/corps" "$tmp/SHA256SUMS"; else ko "SHA256SUMS : code $code"; fi
for app in passager chauffeur; do
  fichier="fidju-${app}-recette.apk"
  code="$(requete GET "/apk/$fichier" "$tmp/bon.curl")"
  if [ "$code" != 200 ]; then
    ko "$fichier : code $code"
    continue
  fi
  type="$(en_tete Content-Type)"
  if [ "$type" = application/vnd.android.package-archive ]; then ok "$fichier : type $type"; else ko "$fichier : type « $type »"; fi
  if en_tete Content-Disposition | grep -i '^attachment' >/dev/null; then ok "$fichier : téléchargement (attachment)"; else ko "$fichier : Content-Disposition absent"; fi
  attendu="$(sed -n "s/^\([0-9a-f]\{64\}\)  $fichier\$/\1/p" "$tmp/SHA256SUMS")"
  obtenu="$(sha256sum "$tmp/corps" | cut -d' ' -f1)"
  if { [ -n "$attendu" ] && [ "$attendu" = "$obtenu" ]; }; then ok "$fichier : empreinte SHA-256 publiée identique"; else ko "$fichier : empreinte publiée « $attendu », obtenue « $obtenu »"; fi
  code="$(requete GET "/apk/$fichier" "$tmp/bon.curl" --header 'Range: bytes=0-3')"
  if { [ "$code" = 206 ] && [ "$(wc -c <"$tmp/corps")" -eq 4 ]; }; then ok "$fichier : plage 206 (reprise du téléchargement)"; else ko "$fichier : plage refusée ($code)"; fi
done

# Pas de listage de dossier (les chemins « .. » sont normalisés par Caddy avant le routage : ils sortent du bloc /apk/, sans rien lire hors du dossier servi).
for chemin in /apk/. /apk/versions/ /apk/courant/ /apk/index.html/ /apk/.hash; do
  code="$(requete GET "$chemin" "$tmp/bon.curl")"
  if { [ "$code" = 200 ] && ! grep -q 'fidju-passager-recette.apk' "$tmp/corps"; } || [ "$code" -ge 500 ]; then
    ko "$chemin : réponse inattendue ($code)"
  elif [ "$code" = 200 ] && grep -qi 'Index of\|<title>[^<]*/</title>' "$tmp/corps"; then
    ko "$chemin : listage de dossier"
  else
    ok "$chemin : pas de listage ($code)"
  fi
done

# Journal d'accès : Authorization masqué, identifiants absents.
case "$journal" in
  compose) lire() { docker compose logs --no-color frontal 2>/dev/null; } ;;
  fichier) lire() { cat "$journal_fichier"; } ;;
  *) lire() { return 1; } ;;
esac
if [ -n "$journal" ]; then
  code="$(requete GET /apk/ "$tmp/bon.curl" --header 'X-Essai-Journal: apk-verifier')"
  sleep 2
  jrn="$(lire)"
  base64_ident="$(printf 'testeur:%s' "$mot_de_passe" | base64 -w0)"
  if printf '%s' "$jrn" | grep 'apk-verifier' >/dev/null; then
    ok "journal d'accès : requête présente"
    if printf '%s' "$jrn" | grep -F "$base64_ident" >/dev/null; then ko "journal d'accès : identifiants en clair (base64)"; else ok "journal d'accès : identifiants absents"; fi
    if printf '%s' "$jrn" | grep -F "$mot_de_passe" >/dev/null; then ko "journal d'accès : mot de passe présent"; else ok "journal d'accès : mot de passe absent"; fi
    if printf '%s' "$jrn" | grep -i 'apk-verifier' | grep -i '"Authorization":\["REDACTED"\]' >/dev/null; then ok "journal d'accès : Authorization masqué (REDACTED)"; else ko "journal d'accès : Authorization non masqué"; fi
  else
    ko "journal d'accès : requête de contrôle introuvable"
  fi
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
