#!/usr/bin/env bash
# Contrôle de la recette vue de l'extérieur, par son adresse publique.
#
# Usage :
#   infra/recette/verifier.sh https://recette.fidju.sn            # après un déploiement
#   infra/recette/verifier.sh https://localhost --insecure --journal-compose   # en CI
#
#   --insecure         certificat de l'autorité interne de Caddy (CI) ;
#   --journal-compose  lit aussi le journal d'accès du frontal (`docker compose logs frontal`,
#                      projet désigné par COMPOSE_FILE) : seulement là où la pile tourne.
#
# Contrôles :
#   - le site répond en HTTPS (attente jusqu'à FIDJU_VERIFIER_DELAI secondes, 300 par défaut :
#     premier certificat, démarrage de Keycloak) ; HTTP redirige vers HTTPS ; en-tête HSTS ;
#   - le back-office est servi (page Angular) ;
#   - la route de santé du cœur répond UP ;
#   - Keycloak publie le royaume `fidju` avec l'émetteur <adresse>/auth/realms/fidju ;
#   - la console d'administration, le royaume master et la console de compte ne sont pas publics ;
#   - client fidju-backoffice (L1-ACC-02) : page de connexion servie pour le flux par code avec
#     PKCE S256 et l'adresse de retour du site ; refus sans PKCE, avec PKCE « plain », avec une
#     adresse de retour étrangère, en flux implicite et en connexion directe par mot de passe.
#     Contrôles sans compte : la connexion complète, avec double facteur, est éprouvée en CI par
#     infra/scripts/essayer-connexion-backoffice.sh ;
#   - en-têtes du back-office (C65, revue de la PR #99) : CSP, Permissions-Policy et
#     Cross-Origin-Opener-Policy attendues sur le back-office, absentes des pages de Keycloak ;
#   - avec --journal-compose, journal d'accès du frontal (C61) : id_token_hint supprimé, code,
#     state et session_state masqués, dans l'adresse demandée comme dans l'en-tête Referer.
# Outils : curl, jq, openssl.
set -uo pipefail

base="${1:-}"
insecure=()
journal_compose=0
for option in "${@:2}"; do
  case "$option" in
    --insecure) insecure=(--insecure) ;;
    --journal-compose) journal_compose=1 ;;
    *)
      echo "option inconnue : $option" >&2
      exit 2
      ;;
  esac
done
[[ "$base" =~ ^https://[a-z0-9.-]+$ ]] || {
  echo "usage : $0 https://<domaine> [--insecure] [--journal-compose]" >&2
  exit 2
}
delai="${FIDJU_VERIFIER_DELAI:-300}"
hote="${base#https://}"

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() {
  printf '  [ÉCHEC]  %s\n' "$*"
  echecs=$((echecs + 1))
}
http() { curl --silent --show-error --max-time 20 --noproxy "$hote" "${insecure[@]}" "$@"; }
code() { http --output /dev/null --write-out '%{http_code}' "$@"; }

printf 'Contrôle de %s\n' "$base"

# Attente : back-office, cœur et Keycloak prêts derrière le frontal.
fin=$((SECONDS + delai))
until [ "$(code "$base/")" = 200 ] && [ "$(code "$base/actuator/health")" = 200 ] &&
  [ "$(code "$base/auth/realms/fidju/.well-known/openid-configuration")" = 200 ]; do
  if [ "$SECONDS" -ge "$fin" ]; then
    ko "le site ne répond pas complètement après ${delai} s"
    break
  fi
  sleep 5
done

page="$(http "$base/")"
if grep -q '<fj-root' <<<"$page"; then ok "back-office servi"; else ko "back-office : page Angular absente"; fi

if http --head "$base/" | grep -qi '^strict-transport-security: max-age='; then
  ok "en-tête HSTS"
else
  ko "en-tête HSTS absent"
fi

# En-têtes du back-office (C65) : valeurs exactes, sur le back-office seulement.
readonly csp_attendue="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'; frame-src 'none'; worker-src 'self'"
entete() { # nom, fichier d'en-têtes : valeur (sans fin de ligne)
  sed -n "s/^$1: *//Ip" "$2" | tr -d '\r' | tail -n 1
}
entetes="$(mktemp)"
http --output /dev/null --dump-header "$entetes" "$base/"
if [ "$(entete content-security-policy "$entetes")" = "$csp_attendue" ]; then
  ok "back-office : politique de sécurité du contenu (CSP) attendue"
else
  ko "back-office : CSP absente ou différente ($(entete content-security-policy "$entetes"))"
fi
if [ "$(entete permissions-policy "$entetes")" = "geolocation=(), camera=(), microphone=()" ] &&
  [ "$(entete cross-origin-opener-policy "$entetes")" = same-origin ]; then
  ok "back-office : Permissions-Policy et Cross-Origin-Opener-Policy attendues"
else
  ko "back-office : Permissions-Policy ou Cross-Origin-Opener-Policy absente ou différente"
fi
http --output /dev/null --dump-header "$entetes" "$base/auth/realms/fidju/.well-known/openid-configuration"
if [ "$(entete content-security-policy "$entetes")" != "$csp_attendue" ] && [ -z "$(entete permissions-policy "$entetes")" ]; then
  ok "Keycloak (/auth) : en-têtes du back-office non appliqués"
else
  ko "Keycloak (/auth) : en-têtes du back-office appliqués à tort"
fi
rm -f "$entetes"

redirection="$(curl --silent --max-time 20 --noproxy "$hote" --output /dev/null \
  --write-out '%{http_code} %{redirect_url}' "http://$hote/")"
case "$redirection" in
  30[178]\ https://*) ok "HTTP redirigé vers HTTPS" ;;
  *) ko "HTTP non redirigé vers HTTPS ($redirection)" ;;
esac

if http "$base/actuator/health" | jq -e '.status == "UP"' >/dev/null 2>&1; then
  ok "cœur : santé UP"
else
  ko "cœur : santé non UP"
fi

emetteur="$(http "$base/auth/realms/fidju/.well-known/openid-configuration" | jq -r '.issuer // empty' 2>/dev/null)"
if [ "$emetteur" = "$base/auth/realms/fidju" ]; then
  ok "Keycloak : royaume fidju, émetteur $emetteur"
else
  ko "Keycloak : émetteur inattendu (${emetteur:-aucun})"
fi

for chemin in /auth/admin/ /auth/admin/master/console/ /auth/realms/master/.well-known/openid-configuration \
  /auth/realms/fidju/account/; do
  c="$(code "$base$chemin")"
  if [ "$c" = 404 ]; then ok "non public : $chemin"; else ko "public alors qu'il ne doit pas l'être : $chemin ($c)"; fi
done

# Client du back-office (L1-ACC-02), vu comme le navigateur le voit, sans compte ni mot de passe :
# page de connexion servie pour le flux par code avec PKCE S256 et l'adresse de retour du site ;
# tout autre usage refusé. Chaque demande part d'une session de connexion neuve (sans cookie).
autorisation="$base/auth/realms/fidju/protocol/openid-connect/auth"
defi="$(printf '%s' "verifier-$(date +%s)-$RANDOM" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')"
# demande <redirect_uri> <response_type> [paramètres PKCE…] : code HTTP, puis la page, sur stdout.
demande() {
  local retour="$1" type="$2"
  shift 2
  http --get --write-out '\n%{http_code} %{redirect_url}' "$autorisation" \
    --data-urlencode client_id=fidju-backoffice --data-urlencode "redirect_uri=$retour" \
    --data-urlencode "response_type=$type" --data-urlencode scope=openid "$@"
}
formulaire() { grep -q "action=\"$base/auth/realms/fidju/login-actions/authenticate" <<<"$1"; }
# Refus : pas de formulaire, et page d'erreur (400) ou retour vers le site avec une erreur OIDC.
refus() { # libellé, réponse de demande
  local fin
  fin="$(tail -n 1 <<<"$2")"
  if ! formulaire "$2" && [[ "$fin" == 400\ * || "$fin" == 30[23]\ "$base/"*error=* ]]; then
    ok "back-office : $1 refusé"
  else
    ko "back-office : $1 non refusé ($fin)"
  fi
}

reponse="$(demande "$base/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
if formulaire "$reponse"; then
  ok "back-office : page de connexion du royaume fidju (code d'autorisation, PKCE S256, retour $base/)"
else
  ko "back-office : page de connexion absente pour le client fidju-backoffice ($(tail -n 1 <<<"$reponse"))"
fi
refus "flux sans PKCE" "$(demande "$base/" code)"
refus "PKCE « plain »" "$(demande "$base/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=plain)"
refus "retour vers une adresse étrangère" "$(demande "https://exemple.invalid/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
refus "flux implicite" "$(demande "$base/" token --data-urlencode nonce=verifier)"
erreur="$(http "$base/auth/realms/fidju/protocol/openid-connect/token" --data grant_type=password \
  --data client_id=fidju-backoffice --data username=verification --data password=verification |
  jq -r '.error // empty' 2>/dev/null)"
if [ "$erreur" = unauthorized_client ]; then
  ok "back-office : connexion directe par mot de passe refusée au client"
else
  ko "back-office : connexion directe par mot de passe, réponse inattendue (${erreur:-aucune erreur})"
fi

# Journal d'accès du frontal (C61) : une requête porteuse de valeurs repérables, dans l'adresse
# et dans l'en-tête Referer, ne doit y laisser aucune d'elles.
if [ "$journal_compose" = 1 ]; then
  # Chemin repérable (servi par le back-office) ; valeurs repérables, qui ne doivent pas paraître.
  chemin="/verification-journal-$(openssl rand -hex 6)"
  valeur="secret$(openssl rand -hex 6)"
  parametres="code=C$valeur&state=E$valeur&session_state=S$valeur&id_token_hint=J$valeur&iss=verification"
  http --output /dev/null --header "Referer: $base$chemin?$parametres" "$base$chemin?$parametres"
  ligne=""
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    ligne="$(docker compose logs --no-color frontal 2>/dev/null | grep -F "\"uri\":\"$chemin?" | tail -n 1)"
    [ -z "$ligne" ] || break
    sleep 1
  done
  attendu="$chemin?code=REDACTED&iss=verification&session_state=REDACTED&state=REDACTED"
  if [ -z "$ligne" ]; then
    ko "journal du frontal : requête de contrôle absente du journal"
  elif docker compose logs --no-color frontal 2>/dev/null | grep -qF "$valeur"; then
    ko "journal du frontal : paramètres OIDC visibles (code, state, session_state ou id_token_hint)"
  elif [[ "$ligne" == *"\"uri\":\"$attendu\""* && "$ligne" == *"\"Referer\":[\"$base$attendu\"]"* ]]; then
    ok "journal du frontal : id_token_hint supprimé, code, state et session_state masqués (adresse et Referer)"
  else
    ko "journal du frontal : filtrage inattendu"
  fi
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
