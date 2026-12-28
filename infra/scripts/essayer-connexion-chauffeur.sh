#!/usr/bin/env bash
# Connexion du chauffeur par la page de Keycloak, de bout en bout, sur la pile de recette de la CI
# (issue #294, ADR 0055 décision 3, ADR 0065 ; avis de conformité sur la PR #402, point B2).
# CI SEULEMENT : crée un client de tablette, des comptes d'essai et les supprime. Jamais contre la
# recette en ligne.
#
# Usage (secret du compte de service d'essai sur l'entrée standard, jamais en argument) :
#   printf '%s' "$SECRET" | infra/scripts/essayer-connexion-chauffeur.sh <adresse publique> <adresse admin> \
#     <client de service> [--insecure] [--journal-compose] [--navigateur] [--captures dossier]
#
#   <adresse publique>  Keycloak vu de l'extérieur, sans /realms : https://localhost/auth (CI, par le
#                       frontal) ou http://localhost:8180 (développement) ;
#   <adresse admin>     API d'administration : http://localhost:8180/auth (tunnel) ou http://localhost:8180 ;
#   --insecure          certificat de l'autorité interne de Caddy (CI) ;
#   --journal-compose   vérifie que le code d'autorisation et le state du retour vers l'app ne
#                       paraissent pas au journal du frontal (`docker compose logs frontal`, C70) ;
#   --navigateur        rejoue aussi la connexion dans Chrome (infra/scripts/verifier-connexion-navigateur.mjs) ;
#   --captures          dossier des captures d'écran du navigateur.
#
# Contrôles :
#   1. enrôlement du client de la tablette par infra/scripts/enroler-tablette.sh, puis contrôle de ses réglages ;
#   2. page de connexion : politique CSP, aucune ressource externe, aucun script ni style en ligne,
#      feuille de style, script, police et images servis par Keycloak ;
#   3. échecs : même page pour un matricule inconnu, un mot de passe faux, un compte bloqué par
#      Keycloak après trop d'échecs (même avec le bon mot de passe) et un compte désactivé : aucun de
#      ces cas ne révèle qu'un matricule existe ; statut HTTP relevé ;
#   4. mot de passe initial : page de changement, deux mots de passe différents refusés, retour vers l'app ;
#   5. connexion réussie : redirection vers sn.fidju.chauffeur:/retour avec code et state ; échange du
#      code par assertion JWT ES256 (clé du client), jeton avec le seul rôle DRIVER, azp du client,
#      audience fidju-backend, jeton de renouvellement ordinaire (pas hors ligne) ; échanges refusés :
#      sans PKCE, code rejoué, secret au lieu de l'assertion, assertion signée par une autre clé ;
#   6. flux fermés : connexion directe par mot de passe, flux client credentials (compte de service non
#      activé, ADR 0065), flux implicite, PKCE absent ou « plain », adresse de retour étrangère, voisine
#      ou à joker, portée « offline_access » ;
#   7. désactivation du client (révocation) : plus de page de connexion, renouvellement refusé.
# Aucune valeur secrète ou jetable ne passe en argument d'une commande (visible dans `ps`) : comme
# infra/scripts/essayer-connexion-backoffice.sh, elles vont dans des fichiers d'un dossier privé.
# Outils : curl, jq, openssl, python3 (et node + Chrome pour --navigateur).
# `A && ok … || ko …` : ok() réussit toujours, ko n'est donc appelé que si A échoue.
# shellcheck disable=SC2015
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
base="${1:-}"
admin="${2:-}"
client_service="${3:-}"
insecure=()
journal_compose=0
navigateur=0
captures=""
if [ "$#" -ge 3 ]; then shift 3; else shift "$#"; fi
while [ "$#" -gt 0 ]; do
  case "$1" in
    --insecure) insecure=(--insecure); shift ;;
    --journal-compose) journal_compose=1; shift ;;
    --navigateur) navigateur=1; shift ;;
    --captures) captures="${2:-}"; shift 2 ;;
    *) echo "option inconnue : $1" >&2; exit 2 ;;
  esac
done
if [[ ! "$base" =~ ^https?://[a-z0-9.-]+(:[0-9]+)?(/auth)?$ ]] || [[ ! "$admin" =~ ^http://(localhost|127\.0\.0\.1):[0-9]+(/auth)?$ ]] || [ -z "$client_service" ]; then
  echo "usage : printf '%s' \"\$SECRET\" | $0 https://<domaine>/auth http://localhost:8180/auth <client de service> [--insecure] [--journal-compose] [--navigateur]" >&2
  exit 2
fi
dossier="$(mktemp -d)"
umask 077
cat >"$dossier/secret"
[ -s "$dossier/secret" ] || { echo "secret du compte de service attendu sur l'entrée standard" >&2; exit 2; }
hote="${base#*://}"
hote="${hote%%/*}"
hote="${hote%%:*}"
origine="${base%/auth}"
royaume_url="$base/realms/fidju"
oidc="$royaume_url/protocol/openid-connect"
retour_app='sn.fidju.chauffeur:/retour'
id_tablette="ci-chauffeur-$(openssl rand -hex 3)"
client="fidju-tablette-$id_tablette"

echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
pub() { curl --silent --show-error --max-time 20 --noproxy "$hote" "${insecure[@]}" "$@"; }

# --- API d'administration -------------------------------------------------------------------------
curl --silent --show-error --max-time 20 --noproxy '*' "$admin/realms/master/protocol/openid-connect/token" \
  --data grant_type=client_credentials --data-urlencode "client_id=$client_service" \
  --data-urlencode "client_secret@$dossier/secret" | jq -j '.access_token // empty' >"$dossier/jeton-admin"
if [ "$(wc -c <"$dossier/jeton-admin")" -le 10 ]; then
  echo "jeton du compte de service $client_service refusé" >&2
  rm -rf "$dossier"
  exit 1
fi
printf 'Authorization: Bearer %s\n' "$(<"$dossier/jeton-admin")" >"$dossier/autorisation-admin"
api() { # méthode chemin [corps JSON]
  if [ -z "${3:-}" ]; then
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" "$admin/admin/realms/$2"
  else
    curl --silent --show-error --max-time 20 --noproxy '*' --request "$1" --header @"$dossier/autorisation-admin" \
      --header 'Content-Type: application/json' --data-binary @- "$admin/admin/realms/$2" <<<"$3"
  fi
}
comptes=()
nettoyer() {
  local u
  for u in "${comptes[@]}"; do api DELETE "fidju/users/$u" >/dev/null 2>&1; done
  local id
  id="$(api GET "fidju/clients?clientId=$client" 2>/dev/null | jq -r '.[0].id // empty' 2>/dev/null)"
  [ -z "$id" ] || api DELETE "fidju/clients/$id" >/dev/null 2>&1
  rm -rf "$dossier"
}
trap nettoyer EXIT

# --- Outils ---------------------------------------------------------------------------------------
# Assertion JWT ES256 d'un client (RFC 7523) : audience = émetteur du royaume. cle, client, [jti] → stdout.
assertion() {
  python3 -I - "$1" "$client" "$royaume_url" <<'PY'
import base64, json, subprocess, sys, time, secrets
cle, client, audience = sys.argv[1:4]
b64 = lambda b: base64.urlsafe_b64encode(b).rstrip(b'=').decode()
maintenant = int(time.time())
tete = b64(json.dumps({"alg": "ES256", "typ": "JWT"}, separators=(',', ':')).encode())
corps = b64(json.dumps({"iss": client, "sub": client, "aud": audience, "jti": secrets.token_hex(16),
                        "iat": maintenant, "exp": maintenant + 60}, separators=(',', ':')).encode())
signe = f"{tete}.{corps}".encode()
der = subprocess.run(["openssl", "dgst", "-sha256", "-sign", cle], input=signe, capture_output=True, check=True).stdout
# DER (SEQUENCE { INTEGER r, INTEGER s }) -> r || s sur 32 octets chacun.
assert der[0] == 0x30
i = 2 if der[1] < 0x80 else 2 + (der[1] & 0x7F)
assert der[i] == 0x02
lr = der[i + 1]; r = der[i + 2:i + 2 + lr]; i = i + 2 + lr
assert der[i] == 0x02
ls = der[i + 1]; s = der[i + 2:i + 2 + ls]
raw = r.lstrip(b'\0').rjust(32, b'\0') + s.lstrip(b'\0').rjust(32, b'\0')
print(f"{tete}.{corps}.{b64(raw)}", end='')
PY
}
charge() { # fichier d'un JWT → sa partie centrale, en JSON
  python3 -I -c 'import base64, sys; p = open(sys.argv[1]).read().strip().split(".")[1]; print(base64.urlsafe_b64decode(p + "=" * (-len(p) % 4)).decode())' "$1"
}
action_de() { grep -o 'action="[^"]*"' <<<"$1" | head -n 1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g'; }
# Contenu de la page, sans ce qui change d'une demande à l'autre (adresse du formulaire, valeurs).
normaliser() { tr '\n\t' '  ' <<<"$1" | sed -E 's/.*<main/<main/; s/<\/main>.*/<\/main>/; s/action="[^"]*"/action=""/g; s/value="[^"]*"/value=""/g' | tr -s ' ' ' '; }
texte_de() { tr '\n\t' '  ' <<<"$1" | sed -E 's/.*<main/<main/; s/<\/main>.*//; s/<[^>]*>/ /g' | tr -s ' ' ' ' | sed "s/&#39;/'/g; s/^ //; s/ \$//"; }

nouveau_defi() { # fichiers : verificateur, défi (S256)
  openssl rand -hex 32 | tr -d '\n' >"$dossier/verificateur"
  openssl dgst -sha256 -binary "$dossier/verificateur" | openssl base64 -A | tr '+/' '-_' | tr -d '=' >"$dossier/defi"
}
# Début d'un flux : page de connexion du client de la tablette. Variables : page, statut, retour.
debut() { # dossier de cookies [paramètres de remplacement : nom=valeur…]
  local jar="$1"
  shift
  nouveau_defi
  rm -f "$dossier/$jar"
  openssl rand -hex 8 | tr -d '\n' >"$dossier/etat"
  local params=(client_id="$client" redirect_uri="$retour_app" response_type=code scope=openid prompt=login)
  local p
  for p in "$@"; do params=("${params[@]/${p%%=*}=*/}" "$p"); done
  local args=()
  for p in "${params[@]}"; do [ -z "$p" ] || args+=(--data-urlencode "$p"); done
  page="$(pub --cookie-jar "$dossier/$jar" --cookie "$dossier/$jar" --dump-header "$dossier/entetes" --get \
    --write-out '\n%{http_code}' "$oidc/auth" "${args[@]}" --data-urlencode "state@$dossier/etat" \
    --data-urlencode "code_challenge@$dossier/defi" --data-urlencode code_challenge_method=S256)"
  statut="${page##*$'\n'}"
  page="${page%$'\n'*}"
  retour="$(sed -n 's/^[Ll]ocation: *//p' "$dossier/entetes" | tr -d '\r')"
}
envoyer() { # dossier de cookies, adresse, champs… : variables page, statut, retour
  local jar="$1" adresse="$2"
  shift 2
  page="$(pub --cookie-jar "$dossier/$jar" --cookie "$dossier/$jar" --dump-header "$dossier/entetes" --write-out '\n%{http_code}' "$adresse" "$@")"
  statut="${page##*$'\n'}"
  page="${page%$'\n'*}"
  retour="$(sed -n 's/^[Ll]ocation: *//p' "$dossier/entetes" | tr -d '\r')"
  if [[ "$retour" == "$royaume_url/login-actions/"* ]]; then
    page="$(pub --cookie-jar "$dossier/$jar" --cookie "$dossier/$jar" --dump-header "$dossier/entetes" --write-out '\n%{http_code}' "$retour")"
    statut="${page##*$'\n'}"
    page="${page%$'\n'*}"
    retour="$(sed -n 's/^[Ll]ocation: *//p' "$dossier/entetes" | tr -d '\r')"
  fi
}
connecter() { # dossier de cookies, matricule, fichier du mot de passe
  envoyer "$1" "$(action_de "$page")" --data-urlencode "username=$2" --data-urlencode "password@$3" --data credentialId=
}
code_de() { sed -n 's/.*[?&]code=\([^&#]*\).*/\1/p' <<<"$1" | tr -d '\n' >"$2"; } # adresse, fichier
jeton() { # fichier du code, [mode] → réponse JSON du point de jeton, sur stdout
  local mode="${2:-assertion}" args=()
  case "$mode" in
    assertion) assertion "$dossier/cle.pem" >"$dossier/assertion"
      args=(--data client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer --data-urlencode "client_assertion@$dossier/assertion") ;;
    secret) args=(--data-urlencode "client_secret@$dossier/secret-client") ;;
    autre-cle) assertion "$dossier/autre-cle.pem" >"$dossier/assertion"
      args=(--data client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer --data-urlencode "client_assertion@$dossier/assertion") ;;
  esac
  [ -n "${SANS_VERIFICATEUR:-}" ] || args+=(--data-urlencode "code_verifier@$dossier/verificateur")
  pub --write-out '\n%{http_code}' "$oidc/token" --data grant_type=authorization_code --data-urlencode "client_id=$client" \
    --data-urlencode "code@$1" --data-urlencode "redirect_uri=$retour_app" "${args[@]}"
}
refus_jeton() { # libellé, réponse de jeton
  local fin
  fin="$(tail -n 1 <<<"$2")"
  if [[ "$fin" == 4* ]] && jq -e '.error != null and .access_token == null' <<<"${2%$'\n'*}" >/dev/null 2>&1; then
    ok "$1 : refusé ($fin, $(jq -r '.error' <<<"${2%$'\n'*}"))"
  else
    ko "$1 : non refusé ($fin)"
  fi
}

printf 'Connexion du chauffeur par la page de Keycloak : %s, client %s\n' "$origine" "$client"

# --- 1. Enrôlement --------------------------------------------------------------------------------
openssl ecparam -name prime256v1 -genkey -noout -out "$dossier/cle.pem" 2>/dev/null
openssl ec -in "$dossier/cle.pem" -pubout -out "$dossier/cle-pub.pem" 2>/dev/null
openssl ecparam -name prime256v1 -genkey -noout -out "$dossier/autre-cle.pem" 2>/dev/null
if "$racine/infra/scripts/enroler-tablette.sh" creer "$id_tablette" --cle-publique "$dossier/cle-pub.pem" "$admin" "$client_service" <"$dossier/secret" >"$dossier/enrolement.log" 2>&1; then
  ok "enrôlement : client $client créé et conforme (infra/scripts/enroler-tablette.sh)"
  # Rejouer l'enrôlement ne change rien (remise à l'état voulu).
  if "$racine/infra/scripts/enroler-tablette.sh" creer "$id_tablette" --cle-publique "$dossier/cle-pub.pem" "$admin" "$client_service" <"$dossier/secret" >/dev/null 2>&1; then
    ok "enrôlement : rejouable sans écart"
  else
    ko "enrôlement : le second passage échoue"
  fi
else
  ko "enrôlement : échec"
  grep -E 'ÉCHEC|refusé|introuvable' "$dossier/enrolement.log" | head -n 5
  exit 1
fi
# Contrôle de TOUS les clients fidju-tablette-* du royaume déployé (ADR 0055 point 70, issue #523), sur
# le vrai client enrôlé : prouve que les champs lus (publicClient, directAccessGrantsEnabled,
# fullScopeAllowed) sont bien présents dans la réponse réelle de Keycloak.
if sortie_tous="$("$racine/infra/scripts/enroler-tablette.sh" controler-tous "$admin" "$client_service" <"$dossier/secret" 2>&1)" &&
  grep -Eq '\(([1-9][0-9]*) contrôlé\(s\)\)' <<<"$sortie_tous"; then
  ok "contrôle de tous les clients fidju-tablette-* : conformes, au moins un client lu"
else
  ko "contrôle de tous les clients fidju-tablette-* : écart, ou aucun client lu ($sortie_tous)"
fi
# Un client dont un réglage a été changé à la main est signalé par `controler`, puis remis par `creer`.
id_client="$(api GET "fidju/clients?clientId=$client" | jq -r '.[0].id')"
api PUT "fidju/clients/$id_client" "$(api GET "fidju/clients/$id_client" | jq -c '.directAccessGrantsEnabled = true | .serviceAccountsEnabled = true')" >/dev/null
if "$racine/infra/scripts/enroler-tablette.sh" controler "$id_tablette" "$admin" "$client_service" <"$dossier/secret" >"$dossier/derive.log" 2>&1; then
  ko "contrôle : un client à qui l'on a rouvert la connexion directe et le compte de service passe le contrôle"
else
  ok "contrôle : un écart (connexion directe, compte de service) est signalé"
fi
if sortie_tous="$("$racine/infra/scripts/enroler-tablette.sh" controler-tous "$admin" "$client_service" <"$dossier/secret" 2>&1)"; then
  ko "contrôle de tous les clients : un client à connexion directe rouverte passe le contrôle"
elif grep -q "$client à connexion directe" <<<"$sortie_tous"; then
  ok "contrôle de tous les clients : le client en écart est refusé et nommé"
else
  ko "contrôle de tous les clients : refus sans nommer le client ($sortie_tous)"
fi
# Réenrôlement par l'identifiant PRÉFIXÉ, tel que le copie le back-office (ADR 0087) : même client que l'UUID seul.
"$racine/infra/scripts/enroler-tablette.sh" creer "$client" --cle-publique "$dossier/cle-pub.pem" "$admin" "$client_service" <"$dossier/secret" >/dev/null 2>&1 &&
  ok "contrôle : le réenrôlement remet les réglages voulus" || ko "contrôle : le réenrôlement ne remet pas les réglages"
api GET "fidju/clients/$id_client/client-secret" | jq -j '.value // empty' >"$dossier/secret-client"

# Comptes d'essai (sans adresse électronique : facultative, aucun écran ne la demande).
openssl rand -hex 16 | tr -d '\n' >"$dossier/mdp"
openssl rand -hex 16 | tr -d '\n' >"$dossier/mdp-initial"
openssl rand -hex 16 | tr -d '\n' >"$dossier/mdp-nouveau"
openssl rand -hex 16 | tr -d '\n' >"$dossier/mdp-faux"
suffixe="$(openssl rand -hex 3)"
creer_compte() { # matricule, fichier du mot de passe, temporaire (true|false), actif (true|false)
  local uid
  api POST fidju/users "$(jq -nc --arg u "$1" --rawfile p "$2" --argjson t "$3" --argjson e "$4" '{username: $u, enabled: $e,
    firstName: "Essai", lastName: "CI", email: ($u + "@essai.invalid"), emailVerified: true, credentials: [{type: "password", value: $p, temporary: $t}]}')"
  uid="$(api GET "fidju/users?username=$1&exact=true" | jq -r '.[0].id // empty')"
  api POST "fidju/users/$uid/role-mappings/realm" "$(api GET fidju/roles/DRIVER | jq -sc .)"
  comptes+=("$uid")
}
m_ok="ci-$suffixe-a"
m_initial="ci-$suffixe-i"
m_verrou="ci-$suffixe-v"
m_desactive="ci-$suffixe-d"
m_navigateur="ci-$suffixe-n"
m_initial_nav="ci-$suffixe-j"
creer_compte "$m_ok" "$dossier/mdp" false true
creer_compte "$m_initial" "$dossier/mdp-initial" true true
creer_compte "$m_verrou" "$dossier/mdp" false true
creer_compte "$m_desactive" "$dossier/mdp" false false
creer_compte "$m_navigateur" "$dossier/mdp" false true
creer_compte "$m_initial_nav" "$dossier/mdp-initial" true true

# --- 2. Page de connexion -------------------------------------------------------------------------
printf 'Page de connexion\n'
debut jar-page
if [ "$statut" = 200 ] && grep -q "action=\"$royaume_url/login-actions/authenticate" <<<"$page"; then
  ok "page de connexion servie pour le client de la tablette (HTTP 200)"
else
  ko "page de connexion absente ($statut)"
fi
csp="$(sed -n 's/^[Cc]ontent-[Ss]ecurity-[Pp]olicy: *//p' "$dossier/entetes" | tr -d '\r')"
if grep -q "default-src 'none'" <<<"$csp" && grep -Eq "form-action [^;]*sn\.fidju\.chauffeur:" <<<"$csp" && grep -q "object-src 'none'" <<<"$csp" &&
  grep -q "base-uri 'self'" <<<"$csp" && grep -q "frame-ancestors 'none'" <<<"$csp" && ! grep -Eq "unsafe-|\*|https?:( |;|$)" <<<"$csp"; then
  ok "politique CSP : default-src 'none', form-action avec le schéma privé, object-src, base-uri, frame-ancestors, ni unsafe-* ni joker"
else
  ko "politique CSP absente ou trop ouverte ($csp)"
fi
# Aucun script ni style en ligne, aucun gestionnaire d'événement, aucune adresse hors du site.
if ! grep -Eqi '<script[^>]*>[^<]*[^<[:space:]]|<script(\s[^>]*)?>\s*[^<[:space:]]' <<<"$page" && ! grep -Eqi '<script(\s[^>]*)?>\s*$' <<<"$page" &&
  ! grep -Eqi '<style|[[:space:]]style=|[[:space:]]on[a-z]+=' <<<"$page"; then
  ok "page : aucun script ni style en ligne, aucun gestionnaire d'événement dans les balises"
else
  ko "page : script, style ou gestionnaire en ligne (refusé par la politique CSP)"
fi
printf '%s' "$page" >"$dossier/page.html"
python3 -I - "$origine" "$base" "$dossier/page.html" >"$dossier/ressources.txt" <<'PY'
import re, sys
from urllib.parse import urljoin
origine, base, fichier = sys.argv[1:4]
html = open(fichier, encoding='utf-8').read()
for attribut, u in re.findall(r'(src|href|srcset)="([^"]+)"', html):
    for morceau in u.split(','):
        morceau = morceau.strip().split(' ')[0]
        if morceau:
            print(attribut, urljoin(origine + '/', morceau.replace('&amp;', '&')))
PY
externes="$(grep -v -E "^(src|href|srcset) ${origine//./\\.}/" "$dossier/ressources.txt" | grep -v '^href .*/login-actions/' || true)"
if [ -z "$externes" ] && grep -q "^src ${origine}/" "$dossier/ressources.txt"; then
  ok "page : toutes les adresses (feuille de style, script, images) sont sur l'origine de Keycloak"
else
  ko "page : adresse hors de l'origine de Keycloak ($externes)"
fi
# Ressources du thème : servies, avec leur type, sous /resources/ ; la feuille de style ne charge que du local.
while IFS= read -r ressource; do
  c="$(pub --output "$dossier/ressource" --dump-header "$dossier/entetes-r" --write-out '%{http_code}' "$ressource")"
  type="$(sed -n 's/^[Cc]ontent-[Tt]ype: *//p' "$dossier/entetes-r" | tr -d '\r' | cut -d';' -f1)"
  case "$ressource" in
    *.css) attendu='text/css' ;;
    *.js) attendu='text/javascript application/javascript' ;;
    *.svg) attendu='image/svg+xml' ;;
    *.webp) attendu='image/webp' ;;
    *) attendu="$type" ;;
  esac
  if [ "$c" = 200 ] && [[ " $attendu " == *" $type "* ]]; then ok "ressource servie : ${ressource#"$origine"} ($type)"; else ko "ressource ${ressource#"$origine"} : $c $type"; fi
  if [[ "$ressource" == *.css ]]; then
    cp "$dossier/ressource" "$dossier/theme.css"
    if grep -Eq '@import|url\(["'"'"']?(https?:|//|data:text)' "$dossier/theme.css"; then ko "feuille de style : @import ou adresse externe"; else ok "feuille de style : aucun @import ni adresse externe"; fi
    while IFS= read -r sous; do
      cible="$(python3 -I -c 'import sys; from urllib.parse import urljoin; print(urljoin(sys.argv[1], sys.argv[2]))' "$ressource" "$sous")"
      c="$(pub --output /dev/null --write-out '%{http_code}' "$cible")"
      if [ "$c" = 200 ]; then ok "ressource de la feuille de style : ${cible#"$origine"}"; else ko "ressource de la feuille de style ${cible#"$origine"} : $c"; fi
    done < <(grep -o -E "url\(['\"]?[^)'\"]+" "$dossier/theme.css" | sed -E "s/url\(['\"]?//" | sort -u)
  fi
done < <(grep -E '^(href|src) .*/(css|js|img)/' "$dossier/ressources.txt" | cut -d' ' -f2 | sort -u)
case "$(texte_de "$page")" in
  "Connexion chauffeur Matricule Mot de passe Afficher Trop d'essais."*"Se connecter"*) ok "libellés : « Connexion chauffeur », « Matricule », « Mot de passe », « Afficher », « Se connecter » (ADR 0058) ; texte « Trop d'essais » présent mais masqué" ;;
  *) ko "libellés inattendus ($(texte_de "$page"))" ;;
esac
grep -q 'type="password"' <<<"$page" && ok "champ du mot de passe de type password" || ko "champ du mot de passe : type inattendu"
grep -q 'id="username"[^>]*value=""' <<<"$page" && ok "matricule non prérempli" || ko "matricule prérempli"
if grep -Eqi 'ui_locales|Wolof|lang="wo"|>WO<' <<<"$page"; then ko "la page parle wolof ou ui_locales (ADR 0057)"; else ok "aucune langue wo, aucune bascule de langue (ADR 0057)"; fi

# --- 3. Échecs : un seul visage -------------------------------------------------------------------
printf 'Échecs de connexion : un seul visage\n'
tentative() { # matricule, fichier du mot de passe → page normalisée, statut en variable
  debut jar-echec
  connecter jar-echec "$1" "$2"
}
tentative "inconnu-$suffixe" "$dossier/mdp-faux"
echec_inconnu="$(normaliser "$page")"
statut_inconnu="$statut"
tentative "$m_ok" "$dossier/mdp-faux"
echec_mdp="$(normaliser "$page")"
statut_mdp="$statut"
grep -q 'id="username"[^>]*value=""' <<<"$page" && ok "échec : matricule vide à l'affichage de la page d'échec (ADR 0055, décision 3)" || ko "échec : matricule prérempli après un échec"
printf '  [info]   statut HTTP d'"'"'un échec d'"'"'authentification : %s (matricule inconnu), %s (mot de passe faux)\n' "$statut_inconnu" "$statut_mdp"
if [ "$(texte_de "$page")" = "Connexion chauffeur Matricule Mot de passe Afficher Matricule ou mot de passe incorrect. Vérifiez et réessayez. Trop d'essais. Réessayez dans quelques minutes, ou appelez le gestionnaire de flotte. Se connecter Mot de passe oublié ? Adressez-vous au gestionnaire de flotte." ]; then
  ok "échec : « Matricule ou mot de passe incorrect. Vérifiez et réessayez. » (le texte « Trop d'essais » est présent mais masqué, il ne s'affiche que par la page, après 5 échecs de suite)"
else
  ko "échec : texte inattendu ($(texte_de "$page"))"
fi
[ "$echec_inconnu" = "$echec_mdp" ] && ok "échec : page identique pour un matricule inconnu et pour un mot de passe faux" || ko "échec : pages différentes (matricule inconnu / mot de passe faux)"
seuil="$(api GET fidju | jq -r '.failureFactor')"
for _ in $(seq 1 $((seuil + 1))); do tentative "$m_verrou" "$dossier/mdp-faux"; done
tentative "$m_verrou" "$dossier/mdp"
echec_verrou="$(normaliser "$page")"
if jq -e --arg u "$m_verrou" '.[0] | .enabled == true' <<<"$(api GET "fidju/users?username=$m_verrou&exact=true")" >/dev/null 2>&1 &&
  [ "$(api GET "fidju/attack-detection/brute-force/users/$(api GET "fidju/users?username=$m_verrou&exact=true" | jq -r '.[0].id')" | jq -r '.disabled')" = true ]; then
  ok "compte bloqué par Keycloak après $((seuil + 1)) échecs (blocage temporaire du royaume)"
else
  ko "le compte d'essai n'est pas bloqué par Keycloak après $((seuil + 1)) échecs"
fi
[ "$echec_verrou" = "$echec_inconnu" ] && [ "$statut" = "$statut_inconnu" ] && ok "compte bloqué, bon mot de passe : même page et même statut qu'un matricule inconnu (le blocage ne révèle rien)" || ko "compte bloqué : page ou statut différents d'un matricule inconnu"
tentative "$m_desactive" "$dossier/mdp"
[ "$(normaliser "$page")" = "$echec_inconnu" ] && [ "$statut" = "$statut_inconnu" ] && ok "compte désactivé, bon mot de passe : même page et même statut qu'un matricule inconnu" || ko "compte désactivé : page ou statut différents d'un matricule inconnu ($(texte_de "$page"))"

# --- 4. Mot de passe initial ----------------------------------------------------------------------
printf 'Mot de passe initial\n'
debut jar-initial
connecter jar-initial "$m_initial" "$dossier/mdp-initial"
if [ "$statut" = 200 ] && grep -q 'id="password-new"' <<<"$page" && grep -q 'id="password-confirm"' <<<"$page" &&
  [[ "$(texte_de "$page")" == "Choisissez votre mot de passe"* ]]; then
  ok "mot de passe initial : page « Choisissez votre mot de passe », deux champs de type password"
else
  ko "mot de passe initial : page de changement absente ($statut : $(texte_de "$page"))"
fi
grep -c 'type="password"' <<<"$page" | grep -q '^2$' && ok "mot de passe initial : champs de type password" || ko "mot de passe initial : champs de type inattendu"
envoyer jar-initial "$(action_de "$page")" --data-urlencode "password-new@$dossier/mdp-nouveau" --data-urlencode "password-confirm@$dossier/mdp-faux" --data logout-sessions=on
if grep -q 'fj-message-error' <<<"$page" && [ -z "$retour" ]; then ok "mot de passe initial : deux mots de passe différents refusés"; else ko "mot de passe initial : deux mots de passe différents acceptés"; fi
if [ -n "$(api GET fidju | jq -r '.passwordPolicy // empty')" ]; then
  printf 'court' >"$dossier/mdp-court"
  envoyer jar-initial "$(action_de "$page")" --data-urlencode "password-new@$dossier/mdp-court" --data-urlencode "password-confirm@$dossier/mdp-court" --data logout-sessions=on
  if grep -q 'fj-message-error' <<<"$page" && [ -z "$retour" ]; then ok "mot de passe initial : mot de passe trop court refusé par la politique du royaume"; else ko "mot de passe initial : mot de passe trop court accepté"; fi
else
  printf '  [info]   royaume sans politique de mot de passe : refus du mot de passe trop court non contrôlé\n'
fi
envoyer jar-initial "$(action_de "$page")" --data-urlencode "password-new@$dossier/mdp-nouveau" --data-urlencode "password-confirm@$dossier/mdp-nouveau" --data logout-sessions=on
if [[ "$retour" == "$retour_app?"* ]]; then ok "mot de passe initial : nouveau mot de passe accepté, retour vers $retour_app"; else ko "mot de passe initial : pas de retour vers l'app ($statut, $(texte_de "$page"))"; fi
debut jar-initial
connecter jar-initial "$m_initial" "$dossier/mdp-initial"
if grep -q 'fj-message-error' <<<"$page"; then ok "mot de passe initial : l'ancien mot de passe temporaire ne sert plus"; else ko "mot de passe initial : l'ancien mot de passe temporaire sert encore"; fi

# --- 5. Connexion réussie et échange du code -------------------------------------------------------
printf 'Connexion réussie\n'
debut jar-ok
connecter jar-ok "$m_ok" "$dossier/mdp"
if [[ "$retour" == "$retour_app?"* && "$retour" == *"state=$(<"$dossier/etat")"* && "$retour" == *"code="* ]]; then
  ok "retour vers $retour_app avec code et state (HTTP $statut)"
else
  ko "pas de retour vers l'app ($statut, $(texte_de "$page"))"
fi
code_de "$retour" "$dossier/code"
if [ -s "$dossier/code" ]; then
  reponse="$(jeton "$dossier/code")"
  echo "${reponse%$'\n'*}" >"$dossier/reponse-jeton"
  jq -j '.access_token // empty' "$dossier/reponse-jeton" >"$dossier/acces"
  jq -j '.refresh_token // empty' "$dossier/reponse-jeton" >"$dossier/renouvellement"
  if [ -s "$dossier/acces" ]; then
    ok "échange du code : jeton obtenu par assertion JWT ES256, sans secret"
    charge "$dossier/acces" >"$dossier/acces.json"
    if jq -e --arg c "$client" --arg i "$royaume_url" '.azp == $c and .iss == $i and (.aud | tostring | contains("fidju-backend"))
        and (.realm_access.roles | sort) == ["DRIVER"] and (.resource_access // {}) == {} and ((.scope // "") | contains("offline_access") | not)' "$dossier/acces.json" >/dev/null; then
      ok "jeton : azp $client, émetteur du royaume, audience fidju-backend, rôle DRIVER seul, aucun autre rôle ni rôle de client"
    else
      ko "jeton : contenu inattendu ($(jq -c '{azp, aud, roles: .realm_access.roles, scope}' "$dossier/acces.json"))"
    fi
    charge "$dossier/renouvellement" | jq -e '.typ == "Refresh"' >/dev/null && ok "jeton de renouvellement ordinaire (pas de jeton hors ligne)" || ko "jeton de renouvellement : type inattendu"
  else
    ko "échange du code refusé ($(jq -r '.error + ": " + (.error_description // "")' "$dossier/reponse-jeton"))"
  fi
  refus_jeton "code rejoué" "$(jeton "$dossier/code")"
fi
# Échanges refusés, chacun avec un code neuf.
neuf() { debut jar-ok; connecter jar-ok "$m_ok" "$dossier/mdp"; code_de "$retour" "$dossier/code2"; }
neuf; refus_jeton "échange sans PKCE (sans code_verifier)" "$(SANS_VERIFICATEUR=1 jeton "$dossier/code2")"
neuf; refus_jeton "échange avec le secret du client au lieu de l'assertion" "$(jeton "$dossier/code2" secret)"
neuf; refus_jeton "échange avec une assertion signée par une autre clé" "$(jeton "$dossier/code2" autre-cle)"
neuf; refus_jeton "échange sans authentification du client" "$(jeton "$dossier/code2" aucune)"

# --- 6. Flux fermés -------------------------------------------------------------------------------
printf 'Flux fermés\n'
assertion "$dossier/cle.pem" >"$dossier/assertion"
reponse="$(pub "$oidc/token" --data grant_type=password --data-urlencode "client_id=$client" --data-urlencode "username=$m_ok" --data-urlencode "password@$dossier/mdp" \
  --data client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer --data-urlencode "client_assertion@$dossier/assertion")"
[ "$(jq -r '.error // empty' <<<"$reponse")" = unauthorized_client ] && ok "connexion directe par mot de passe refusée (unauthorized_client)" || ko "connexion directe par mot de passe : $(jq -r '.error // "acceptée"' <<<"$reponse")"
assertion "$dossier/cle.pem" >"$dossier/assertion"
reponse="$(pub "$oidc/token" --data grant_type=client_credentials --data-urlencode "client_id=$client" \
  --data client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer --data-urlencode "client_assertion@$dossier/assertion")"
if [ "$(jq -r '.error // empty' <<<"$reponse")" = unauthorized_client ] && [ -z "$(jq -r '.access_token // empty' <<<"$reponse")" ]; then
  ok "flux client credentials refusé : aucun compte de service, même avec une assertion valide (ADR 0065)"
else
  ko "flux client credentials : $(jq -r '.error // "jeton délivré"' <<<"$reponse")"
fi
refus_auth() { # libellé, paramètres de remplacement…
  local libelle="$1"
  shift
  debut jar-refus "$@"
  if ! grep -q 'login-actions/authenticate' <<<"$page" && [[ "$statut" == 400 || "$retour" == *error=* ]]; then
    ok "$libelle : refusé (${statut}${retour:+, retour avec erreur})"
  else
    ko "$libelle : non refusé ($statut)"
  fi
}
refus_auth "flux implicite (response_type=token)" response_type=token
refus_auth "flux hybride (response_type=code id_token)" "response_type=code id_token"
refus_auth "adresse de retour étrangère" redirect_uri=https://exemple.invalid/
refus_auth "adresse de retour web (https) sur le site" "redirect_uri=$origine/"
refus_auth "adresse de retour voisine du schéma privé (autre chemin)" redirect_uri=sn.fidju.chauffeur:/autre
refus_auth "adresse de retour avec chemin prolongé" redirect_uri=sn.fidju.chauffeur:/retour/x
refus_auth "adresse de retour avec autorité" redirect_uri=sn.fidju.chauffeur://hote/retour
refus_auth "adresse de retour avec joker" 'redirect_uri=sn.fidju.chauffeur:/*'
refus_auth "adresse de retour avec paramètre" 'redirect_uri=sn.fidju.chauffeur:/retour?x=1'
refus_auth "adresse de retour d'un autre schéma privé" redirect_uri=sn.fidju.autre:/retour
debut jar-refus
nouveau_defi
page="$(pub --get --write-out '\n%{http_code}' "$oidc/auth" --data-urlencode "client_id=$client" --data-urlencode "redirect_uri=$retour_app" --data response_type=code --data scope=openid)"
statut="${page##*$'\n'}"
if [[ "$statut" == 400 || "$statut" == 302 ]] && ! grep -q 'login-actions/authenticate' <<<"$page"; then ok "flux sans PKCE : refusé ($statut)"; else ko "flux sans PKCE : non refusé ($statut)"; fi
page="$(pub --get --write-out '\n%{http_code}' "$oidc/auth" --data-urlencode "client_id=$client" --data-urlencode "redirect_uri=$retour_app" --data response_type=code --data scope=openid --data-urlencode "code_challenge@$dossier/defi" --data code_challenge_method=plain)"
statut="${page##*$'\n'}"
if [[ "$statut" == 400 || "$statut" == 302 ]] && ! grep -q 'login-actions/authenticate' <<<"$page"; then ok "PKCE « plain » : refusé ($statut)"; else ko "PKCE « plain » : non refusé ($statut)"; fi
# Portée « hors ligne » : jamais de jeton hors ligne, que Keycloak refuse la portée ou l'ignore.
debut jar-hors-ligne "scope=openid offline_access"
if grep -q 'login-actions/authenticate' <<<"$page"; then
  connecter jar-hors-ligne "$m_ok" "$dossier/mdp"
  code_de "$retour" "$dossier/code3"
  reponse="$(jeton "$dossier/code3")"
  if [ -s "$dossier/code3" ] && jq -e '.refresh_token != null' <<<"${reponse%$'\n'*}" >/dev/null 2>&1; then
    echo "${reponse%$'\n'*}" | jq -j '.refresh_token' >"$dossier/renouvellement-hl"
    charge "$dossier/renouvellement-hl" | jq -e '.typ == "Refresh"' >/dev/null && ok "portée offline_access demandée : jeton de renouvellement ordinaire, aucun jeton hors ligne" || ko "portée offline_access : jeton hors ligne délivré"
  else
    ok "portée offline_access demandée : aucun jeton délivré"
  fi
else
  ok "portée offline_access demandée : refusée ($statut)"
fi

# --- Journal du frontal : ni code, ni state --------------------------------------------------------
if [ "$journal_compose" = 1 ]; then
  debut jar-journal
  connecter jar-journal "$m_ok" "$dossier/mdp"
  code_de "$retour" "$dossier/code-journal"
  sleep 2
  journal="$(docker compose logs --no-color frontal 2>/dev/null)"
  if [ -s "$dossier/code-journal" ] && ! grep -qF -f "$dossier/code-journal" <<<"$journal" && ! grep -qF -- "$(<"$dossier/etat")" <<<"$journal" &&
    grep -qF 'sn.fidju.chauffeur:/retour?' <<<"$journal"; then
    ok "journal du frontal : retour vers l'app présent, code d'autorisation et state masqués (C70)"
  else
    ko "journal du frontal : code ou state visibles dans le journal, ou retour absent"
  fi
fi

# --- Navigateur ----------------------------------------------------------------------------------
if [ "$navigateur" = 1 ]; then
  printf 'Navigateur (Chrome)\n'
  jq -nc --arg m "$m_navigateur" --rawfile p "$dossier/mdp" --arg mi "$m_initial_nav" --rawfile pi "$dossier/mdp-initial" --rawfile pn "$dossier/mdp-nouveau" \
    '{matricule: $m, motDePasse: $p, matriculeInitial: $mi, motDePasseInitial: $pi, nouveauMotDePasse: $pn}' >"$dossier/identifiants.json"
  options=()
  [ "${#insecure[@]}" -eq 0 ] || options+=(--ignorer-certificat)
  [ -z "$captures" ] || options+=(--captures "$captures")
  if node "$racine/infra/scripts/verifier-connexion-navigateur.mjs" --royaume "$royaume_url" --client "$client" --retour "$retour_app" "${options[@]}" <"$dossier/identifiants.json" |
    tee "$dossier/navigateur.log"; then
    ok "navigateur : tous les contrôles passés"
  else
    ko "navigateur : contrôles en échec"
  fi
  # Contrôle négatif : sans le schéma privé dans form-action, le navigateur refuserait le retour vers l'app.
  if node "$racine/infra/scripts/verifier-connexion-navigateur.mjs" --royaume "$royaume_url" --client "$client" --retour "$retour_app" "${options[@]}" --sans-form-action-prive <"$dossier/identifiants.json" >"$dossier/negatif.log" 2>&1; then
    ok "navigateur : contrôle négatif (sans le schéma privé dans form-action, le retour vers l'app est bloqué)"
  else
    ko "navigateur : contrôle négatif en échec ($(tail -n 2 "$dossier/negatif.log" | tr '\n' ' '))"
  fi
fi

# --- 7. Désactivation (révocation) -----------------------------------------------------------------
printf 'Désactivation du client (révocation d'"'"'une tablette volée)\n'
# Forme préfixée (copiée du back-office) : c'est bien le client enrôlé qui doit être désactivé (contrôlé plus bas).
if "$racine/infra/scripts/enroler-tablette.sh" desactiver "$client" "$admin" "$client_service" <"$dossier/secret" >/dev/null 2>&1; then
  ok "désactivation par infra/scripts/enroler-tablette.sh, identifiant fidju-tablette-<id>"
else
  ko "désactivation : échec"
fi
# Un client révoqué n'est pas remis en service par `creer` (ADR 0040, point 9) : refus, et le client reste désactivé.
if "$racine/infra/scripts/enroler-tablette.sh" creer "$id_tablette" --cle-publique "$dossier/cle-pub.pem" "$admin" "$client_service" <"$dossier/secret" >"$dossier/recreation.log" 2>&1; then
  ko "client désactivé : creer a été accepté (remise en service non décidée)"
elif grep -q 'révoqué : remise en service non décidée' "$dossier/recreation.log"; then
  ok "client désactivé : creer refusé pour client révoqué ($(tail -n 1 "$dossier/recreation.log"))"
else
  ko "client désactivé : creer refusé, mais sans le motif du client révoqué ($(tail -n 1 "$dossier/recreation.log"))"
fi
id_revoque="$(api GET "fidju/clients?clientId=$client" | jq -r '.[0].id // empty')"
if [ -n "$id_revoque" ] && [ "$(api GET "fidju/clients/$id_revoque" | jq -r '.enabled')" = false ]; then ok "client désactivé : toujours désactivé après le refus de creer"; else ko "client désactivé : réactivé ou introuvable après creer"; fi
debut jar-revoque
if ! grep -q 'login-actions/authenticate' <<<"$page" && [ "$statut" = 400 ]; then ok "client désactivé : plus de page de connexion (HTTP $statut)"; else ko "client désactivé : page de connexion encore servie ($statut)"; fi
assertion "$dossier/cle.pem" >"$dossier/assertion"
[ -s "$dossier/renouvellement" ] || echo absent >"$dossier/renouvellement"
reponse="$(pub "$oidc/token" --data grant_type=refresh_token --data-urlencode "client_id=$client" --data-urlencode "refresh_token@$dossier/renouvellement" \
  --data client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer --data-urlencode "client_assertion@$dossier/assertion")"
[ -z "$(jq -r '.access_token // empty' <<<"$reponse")" ] && ok "client désactivé : renouvellement refusé ($(jq -r '.error // "?"' <<<"$reponse"))" || ko "client désactivé : renouvellement accepté"

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
