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
#     PKCE S256 et l'adresse de retour exacte du site ; refus sans PKCE, avec PKCE « plain », avec
#     une adresse de retour étrangère ou une autre page du site, en flux implicite et en connexion
#     directe par mot de passe. L'attente initiale inclut la page de connexion (réglages finis).
#     Contrôles sans compte : la connexion complète, avec double facteur, est éprouvée en CI par
#     infra/scripts/essayer-connexion-backoffice.sh ;
#   - page de connexion (issue #294, ADR 0055) : thème FIDJU appliqué, CSP du royaume exacte (sous-
#     ressources limitées à /auth/resources/, form-action avec le schéma privé du chauffeur),
#     X-Frame-Options, X-Content-Type-Options, aucune adresse hors de /auth/, ressources du thème servies ;
#   - en-têtes du back-office (C65, revue de la PR #99) : CSP, Permissions-Policy et
#     Cross-Origin-Opener-Policy attendues sur le back-office, absentes des pages de Keycloak ;
#   - fond de carte (L1-TRK-03) : /carte/ziguinchor.pmtiles lu par plage (206, en-tête PMTiles,
#     sans compression), type, CSP fermée, Cross-Origin-Resource-Policy, ETag et cache ; glyphes
#     servis pour toute pile de polices, plage absente servie vide ; rien d'autre sous /carte/ ;
#     provenance (source.json) avec l'attribution OpenStreetMap ;
#   - lien de partage du trajet (L1-RID-04, ADR 0097), avec un jeton fictif tiré au sort (jamais un
#     vrai jeton) : réponse 404 (lien inconnu) ou 429 (limite non réglée), Cache-Control no-store,
#     Referrer-Policy no-referrer, pas d'indexation ni de cadre, politique de contenu fermée ;
#   - avec --journal-compose, journaux du frontal (C61, C70) : id_token_hint, code, state et
#     session_state masqués dans l'adresse demandée, l'en-tête Referer et l'en-tête Location des
#     redirections (essai prompt=none avec un state repérable) ; numéro du client (customerPhone,
#     C8) masqué de même ; jeton de partage masqué dans les trois (ADR 0097, dont la redirection de
#     HTTP vers HTTPS), absent de tout le journal du conteneur ; aucune requête /carte/ au journal.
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

# Attente : back-office, cœur et Keycloak prêts derrière le frontal, et client du back-office
# créé : keycloak/demarrer.sh règle le royaume en arrière-plan, quelques secondes après que
# Keycloak répond (remarque Codex, PR #101).
autorisation="$base/auth/realms/fidju/protocol/openid-connect/auth"
defi="$(openssl rand 32 | openssl base64 -A | tr '+/' '-_' | tr -d '=')"
page_connexion() {
  code --get "$autorisation" --data-urlencode client_id=fidju-backoffice \
    --data-urlencode "redirect_uri=$base/" --data-urlencode response_type=code --data-urlencode scope=openid \
    --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256
}
fin=$((SECONDS + delai))
until [ "$(code "$base/")" = 200 ] && [ "$(code "$base/actuator/health")" = 200 ] &&
  [ "$(code "$base/auth/realms/fidju/.well-known/openid-configuration")" = 200 ] &&
  [ "$(page_connexion)" = 200 ] && [ "$(code "$base/carte/source.json")" = 200 ]; do
  if [ "$SECONDS" -ge "$fin" ]; then
    ko "le site ne répond pas complètement après ${delai} s"
    break
  fi
  sleep 5
done

page="$(http "$base/")"
if grep -q '<fj-root' <<<"$page"; then ok "back-office servi"; else ko "back-office : page Angular absente"; fi

# Lecture en une fois puis recherche sans tube : sous pipefail, `cmd | grep -q` renvoie faux
# malgré une correspondance (grep sort à la première, cmd reçoit SIGPIPE).
entetes="$(http --head "$base/")"
if grep -qi '^strict-transport-security: max-age=' <<<"$entetes"; then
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

# Fond de carte (L1-TRK-03) : servi à la même origine sous /carte/, lu par plages, sans
# compression des plages, avec une politique de contenu fermée ; glyphes pour toute pile de
# polices ; rien d'autre n'est servi sous /carte/.
readonly csp_carte="default-src 'none'; frame-ancestors 'none'; sandbox"
plage="$(mktemp)"
c="$(http --header 'Accept-Encoding: gzip, zstd' --range 0-126 --dump-header "$entetes" --output "$plage" \
  --write-out '%{http_code}' "$base/carte/ziguinchor.pmtiles")"
if [ "$c" = 206 ] && [[ "$(entete content-range "$entetes")" =~ ^bytes\ 0-126/[0-9]+$ ]] &&
  [ -z "$(entete content-encoding "$entetes")" ] && [ "$(head -c 7 "$plage")" = PMTiles ] &&
  [ "$(wc -c <"$plage")" -eq 127 ]; then
  ok "carte : /carte/ziguinchor.pmtiles lu par plage (206, en-tête PMTiles, sans compression)"
else
  ko "carte : lecture par plage de /carte/ziguinchor.pmtiles inattendue ($c, $(entete content-range "$entetes"))"
fi
if [ "$(entete content-type "$entetes")" = application/vnd.pmtiles ] &&
  [ "$(entete content-security-policy "$entetes")" = "$csp_carte" ] &&
  [ "$(entete cross-origin-resource-policy "$entetes")" = same-origin ] &&
  [ -n "$(entete etag "$entetes")" ] && [[ "$(entete cache-control "$entetes")" == public,\ max-age=* ]]; then
  ok "carte : type, CSP fermée, Cross-Origin-Resource-Policy, ETag et cache attendus"
else
  ko "carte : en-têtes inattendus (CSP : $(entete content-security-policy "$entetes"))"
fi
rm -f "$plage"
c="$(code --dump-header "$entetes" "$base/carte/polices/Noto%20Sans%20Regular/0-255.pbf")"
taille="$(http "$base/carte/polices/Noto%20Sans%20Medium/0-255.pbf" | wc -c)"
if [ "$c" = 200 ] && [ "$(entete content-type "$entetes")" = application/x-protobuf ] && [ "$taille" -gt 1000 ]; then
  ok "carte : glyphes servis (Noto Sans Regular et Medium, plage 0-255)"
else
  ko "carte : glyphes absents ($c, $taille octets)"
fi
c="$(code "$base/carte/polices/Noto%20Sans%20Italic/57344-57599.pbf")"
if [ "$c" = 200 ]; then ok "carte : plage de glyphes absente servie vide"; else ko "carte : plage de glyphes absente ($c)"; fi
for chemin in /carte/ /carte/polices/vide.pbf /carte/inconnu.pmtiles; do
  c="$(code "$base$chemin")"
  if [ "$c" = 404 ]; then ok "carte : $chemin non servi"; else ko "carte : $chemin servi ($c)"; fi
done
if http "$base/carte/source.json" | jq -e '.tuiles > 0 and (.attribution | test("OpenStreetMap"))' >/dev/null 2>&1; then
  ok "carte : provenance publiée (source.json, attribution OpenStreetMap)"
else
  ko "carte : source.json absent ou incomplet"
fi
# Lien de partage du trajet (L1-RID-04, ADR 0097) : en-têtes posés par le frontal, vus avec un jeton
# fictif. Une seule valeur de Cache-Control et de Referrer-Policy : celles du cœur sont remplacées.
c="$(code --dump-header "$entetes" "$base/api/v1/shared-rides/fictif$(openssl rand -hex 16)")"
if [[ "$c" == 404 || "$c" == 429 ]] &&
  [ "$(grep -ci '^cache-control:' "$entetes")" = 1 ] && [ "$(entete cache-control "$entetes")" = no-store ] &&
  [ "$(grep -ci '^referrer-policy:' "$entetes")" = 1 ] && [ "$(entete referrer-policy "$entetes")" = no-referrer ] &&
  [ "$(entete x-robots-tag "$entetes")" = "noindex, nofollow" ] && [ "$(entete x-frame-options "$entetes")" = DENY ] &&
  [ "$(entete content-security-policy "$entetes")" = "default-src 'none'; frame-ancestors 'none'" ] &&
  [ "$(entete permissions-policy "$entetes")" = "geolocation=(), camera=(), microphone=()" ]; then
  ok "lien de partage : jeton fictif refusé ($c), no-store, no-referrer, ni indexation ni cadre"
else
  ko "lien de partage : réponse ou en-têtes inattendus ($c, Cache-Control : $(entete cache-control "$entetes"), Referrer-Policy : $(entete referrer-policy "$entetes"))"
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
# Page de connexion : thème FIDJU et politique CSP du royaume (issue #294, ADR 0055 décision 3 ;
# avis de conformité sur la PR #402, point B2). Valeur exacte, posée par keycloak/demarrer.sh :
# sous-ressources limitées à /auth/resources/, form-action limité au royaume et au schéma privé
# de l'app chauffeur (Chrome applique form-action à la redirection qui suit l'envoi du formulaire).
readonly csp_connexion_attendue="default-src 'none'; script-src $base/auth/resources/; style-src $base/auth/resources/; font-src $base/auth/resources/; img-src $base/auth/resources/ data:; connect-src 'self'; form-action $base/auth/realms/fidju/ sn.fidju.chauffeur:; base-uri 'self'; object-src 'none'; frame-src 'none'; frame-ancestors 'none'"
page_html="$(mktemp)"
http --get --dump-header "$entetes" --output "$page_html" "$autorisation" --data-urlencode client_id=fidju-backoffice \
  --data-urlencode "redirect_uri=$base/" --data-urlencode response_type=code --data-urlencode scope=openid \
  --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256
if [ "$(entete content-security-policy "$entetes")" = "$csp_connexion_attendue" ]; then
  ok "page de connexion : CSP du royaume attendue (de même origine, form-action avec le schéma privé du chauffeur)"
else
  ko "page de connexion : CSP absente ou différente ($(entete content-security-policy "$entetes"))"
fi
# Referrer-Policy n'est pas contrôlé : le frontal impose sa valeur à toutes les réponses, /auth/* compris.
if [ "$(entete x-frame-options "$entetes")" = DENY ] && [ "$(entete x-content-type-options "$entetes")" = nosniff ]; then
  ok "page de connexion : X-Frame-Options et X-Content-Type-Options attendus"
else
  ko "page de connexion : X-Frame-Options ou X-Content-Type-Options absent ou différent ($(entete x-frame-options "$entetes") / $(entete x-content-type-options "$entetes"))"
fi
if grep -q 'fj-page' "$page_html" && grep -q '/auth/resources/[^"]*/login/fidju/css/fidju.css' "$page_html"; then
  ok "page de connexion : thème FIDJU appliqué"
else
  ko "page de connexion : thème FIDJU absent (loginTheme du royaume)"
fi
adresses_externes="$(grep -oE '(src|href)="[^"]+"' "$page_html" | sed -E 's/^(src|href)="//; s/"$//; s/&amp;/\&/g' | grep -vE "^(/auth/|$base/auth/)" || true)"
if [ -z "$adresses_externes" ]; then
  ok "page de connexion : aucune adresse hors de /auth/"
else
  ko "page de connexion : adresses hors de /auth/ ($adresses_externes)"
fi
manquantes=0
while IFS= read -r ressource; do
  [ -n "$ressource" ] || continue
  [ "$(code "$base${ressource#"$base"}")" = 200 ] || { manquantes=$((manquantes + 1)); printf '           ressource absente : %s\n' "$ressource"; }
done < <(grep -oE '(src|href)="[^"]*/auth/resources/[^"]+"' "$page_html" | sed -E 's/^(src|href)="//; s/"$//; s/&amp;/\&/g')
if [ "$manquantes" = 0 ]; then ok "page de connexion : feuille de style, script et images servis (HTTP 200)"; else ko "page de connexion : $manquantes ressource(s) du thème absente(s)"; fi
rm -f "$page_html"
refus "flux sans PKCE" "$(demande "$base/" code)"
refus "PKCE « plain »" "$(demande "$base/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=plain)"
refus "retour vers une adresse étrangère" "$(demande "https://exemple.invalid/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
# Adresse de retour exacte (C75) : une autre page du site est refusée.
refus "retour vers une autre page du site" "$(demande "$base/api/" code --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256)"
refus "flux implicite" "$(demande "$base/" token --data-urlencode nonce=verifier)"
erreur="$(http "$base/auth/realms/fidju/protocol/openid-connect/token" --data grant_type=password \
  --data client_id=fidju-backoffice --data username=verification --data password=verification |
  jq -r '.error // empty' 2>/dev/null)"
if [ "$erreur" = unauthorized_client ]; then
  ok "back-office : connexion directe par mot de passe refusée au client"
else
  ko "back-office : connexion directe par mot de passe, réponse inattendue (${erreur:-aucune erreur})"
fi

# Journal d'accès du frontal (C61, C70, C8) : des valeurs repérables, dans l'adresse, dans l'en-tête
# Referer et dans l'en-tête Location d'une redirection de Keycloak, ne doivent pas y paraître.
if [ "$journal_compose" = 1 ]; then
  # Chemin repérable (servi par le back-office) ; valeurs repérables, qui ne doivent pas paraître.
  chemin="/verification-journal-$(openssl rand -hex 6)"
  valeur="secret$(openssl rand -hex 6)"
  parametres="code=C$valeur&state=E$valeur&session_state=S$valeur&id_token_hint=J$valeur&customerPhone=%2B221P$valeur&iss=verification"
  http --output /dev/null --header "Referer: $base$chemin?$parametres" "$base$chemin?$parametres"
  ligne=""
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    ligne="$(docker compose logs --no-color frontal 2>/dev/null | grep -F "\"uri\":\"$chemin?" | tail -n 1)"
    [ -z "$ligne" ] || break
    sleep 1
  done
  attendu="$chemin?code=REDACTED&state=REDACTED&session_state=REDACTED&id_token_hint=REDACTED&customerPhone=REDACTED&iss=verification"
  if [ -z "$ligne" ]; then
    ko "journal du frontal : requête de contrôle absente du journal"
  elif journal="$(docker compose logs --no-color frontal 2>/dev/null)"; grep -qF -- "$valeur" <<<"$journal"; then
    ko "journal du frontal : paramètres visibles (code, state, session_state, id_token_hint ou customerPhone)"
  elif [[ "$ligne" == *"\"uri\":\"$attendu\""* && "$ligne" == *"\"Referer\":[\"$base$attendu\"]"* ]]; then
    ok "journal du frontal : id_token_hint, code, state, session_state et customerPhone masqués (adresse et Referer)"
  else
    ko "journal du frontal : filtrage inattendu"
  fi
  # Location (C70) : sans session, `prompt=none` fait renvoyer à Keycloak une redirection
  # `error=login_required&state=<valeur>` vers le site ; le state ne doit pas paraître au journal.
  etat="etat$(openssl rand -hex 6)"
  retour="$(demande "$base/" code --data-urlencode prompt=none --data-urlencode "state=$etat" \
    --data-urlencode "code_challenge=$defi" --data-urlencode code_challenge_method=S256 | tail -n 1)"
  ligne=""
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    ligne="$(docker compose logs --no-color frontal 2>/dev/null | grep -F '"Location":["' | grep -F 'error=login_required' | grep -F 'state=REDACTED' | tail -n 1)"
    [ -z "$ligne" ] || break
    sleep 1
  done
  if [[ "$retour" != 30[23]\ "$base/"*"state=$etat"* ]]; then
    ko "journal du frontal : redirection prompt=none inattendue ($retour)"
  elif journal="$(docker compose logs --no-color frontal 2>/dev/null)"; grep -qF -- "$etat" <<<"$journal"; then
    ko "journal du frontal : state visible dans l'en-tête Location"
  elif [ -n "$ligne" ]; then
    ok "journal du frontal : code, state et session_state masqués dans l'en-tête Location des redirections"
  else
    ko "journal du frontal : redirection prompt=none absente du journal"
  fi
  # Lien de partage (ADR 0097) : jetons fictifs dans l'adresse demandée et dans Referer, sous la
  # forme exacte de la route et sous les autres écritures que le cœur reconnaît (SharedRidePath :
  # segment encodé, paramètres `;...`, segments vides ou `.`) ou proches (barre encodée %2F).
  # Chaque jeton est cherché dans tout le journal, sortie d'erreur comprise ; un échec nomme
  # l'écriture, jamais le jeton.
  marque="partage$(openssl rand -hex 6)"
  # « écriture envoyée avant le jeton|écriture attendue au journal avant REDACTED »
  ecritures=(
    "/api/v1/shared-rides/|/api/v1/shared-rides/"
    "//api/v1/shared-rides/|//api/v1/shared-rides/"
    "/api/v1/shared-rides%2F|/api/v1/shared-rides%2F"
    "/api/v1/shared-r%69des/|/api/v1/shared-r%69des/"
    "/api/v1/%73hared-rides/|/api/v1/%73hared-rides/"
    "/api/v1/%73%68%61%72%65%64%2D%72%69%64%65%73/|/api/v1/%73%68%61%72%65%64%2D%72%69%64%65%73/"
    "/api/v1/shared-rides;x=1/|/api/v1/shared-rides;x=1/"
    "/api/v1/shared-rides/./|/api/v1/shared-rides/"
    "/api/v1/shared-rides//|/api/v1/shared-rides//"
    "/api/./v1//shared-r%69des;x=1/|/api/./v1//shared-r%69des;x=1/"
    "/api/v1/shared-r%69des%2F|/api/v1/shared-r%69des%2F"
  )
  jetons=()
  attendues=()
  for i in "${!ecritures[@]}"; do
    envoyee="${ecritures[$i]%|*}"
    masquee="${ecritures[$i]#*|}REDACTED"
    jetons[i]="fictif$(openssl rand -hex 16)"
    http --output /dev/null --path-as-is --header "Referer: $base$envoyee${jetons[i]}" \
      "$base$envoyee${jetons[i]}?verification=$marque-$i"
    attendues+=("\"uri\":\"$masquee?verification=$marque-$i\"" "\"Referer\":[\"$base$masquee\"]")
  done
  # Referer d'une autre page.
  http --output /dev/null --header "Referer: $base/api/v1/shared-rides/${jetons[0]}" "$base$chemin-partage?verification=$marque"
  attendues+=("\"uri\":\"$chemin-partage?verification=$marque\"")
  # Redirection de HTTP vers HTTPS : le chemin, donc le jeton, est recopié dans Location (forme
  # exacte et segment encodé avec paramètres).
  for i in 0 encodee; do
    envoyee="/api/v1/shared-rides/"
    [ "$i" = 0 ] || envoyee="/api/v1/shared-r%69des;x=1/"
    jeton="fictif$(openssl rand -hex 16)"
    jetons+=("$jeton")
    curl --silent --max-time 20 --noproxy "$hote" --path-as-is --output /dev/null "http://$hote$envoyee$jeton?verification=$marque-http-$i"
    attendues+=("\"Location\":[\"https://$hote${envoyee}REDACTED?verification=$marque-http-$i\"]")
    ecritures+=("$envoyee (redirection HTTP)|")
  done
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    journal="$(docker compose logs --no-color frontal 2>&1)"
    manquantes=0
    for attendue in "${attendues[@]}"; do
      grep -qF -- "$attendue" <<<"$journal" || manquantes=$((manquantes + 1))
    done
    [ "$manquantes" != 0 ] || break
    sleep 1
  done
  visibles=""
  for i in "${!jetons[@]}"; do
    ! grep -qF -- "${jetons[i]}" <<<"$journal" || visibles+=" ${ecritures[$i]%|*}"
  done
  if [ -n "$visibles" ]; then
    ko "journal du frontal : jeton du lien de partage visible, écritures :$visibles"
  elif [ "$manquantes" = 0 ]; then
    ok "journal du frontal : jeton du lien de partage masqué sous toutes les écritures (adresse, Referer et Location)"
  else
    ko "journal du frontal : requêtes du lien de partage absentes du journal ($manquantes ligne(s) attendue(s) manquante(s))"
  fi

  # Fond de carte (L1-TRK-03) : aucune requête /carte/ au journal ; le chemin de contrôle du
  # début, servi par le back-office, y est bien (journal lisible).
  repere="carte$(openssl rand -hex 6)"
  http --output /dev/null "$base/carte/source.json?verification=$repere"
  http --output /dev/null --range 0-15 "$base/carte/ziguinchor.pmtiles?verification=$repere"
  sleep 2
  journal="$(docker compose logs --no-color frontal 2>/dev/null)"
  if grep -qF -- "$repere" <<<"$journal"; then
    ko "journal du frontal : requêtes /carte/ journalisées"
  elif grep -qF -- "\"uri\":\"$chemin?" <<<"$journal"; then
    ok "journal du frontal : requêtes /carte/ non journalisées"
  else
    ko "journal du frontal : illisible pour le contrôle de /carte/"
  fi
fi

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
