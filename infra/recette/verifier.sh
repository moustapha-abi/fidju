#!/usr/bin/env bash
# Contrôle de la recette vue de l'extérieur, par son adresse publique.
#
# Usage :
#   infra/recette/verifier.sh https://recette.fidju.sn            # après un déploiement
#   infra/recette/verifier.sh https://localhost --insecure        # en CI (certificat interne)
#
# Contrôles :
#   - le site répond en HTTPS (attente jusqu'à FIDJU_VERIFIER_DELAI secondes, 300 par défaut :
#     premier certificat, démarrage de Keycloak) ; HTTP redirige vers HTTPS ; en-tête HSTS ;
#   - le back-office est servi (page Angular) ;
#   - la route de santé du cœur répond UP ;
#   - Keycloak publie le royaume `fidju` avec l'émetteur <adresse>/auth/realms/fidju ;
#   - la console d'administration, le royaume master et la console de compte ne sont pas publics.
# Outils : curl, jq.
set -uo pipefail

base="${1:-}"
insecure=()
case "${2:-}" in
  '') ;;
  --insecure) insecure=(--insecure) ;;
  *)
    echo "option inconnue : $2" >&2
    exit 2
    ;;
esac
[[ "$base" =~ ^https://[a-z0-9.-]+$ ]] || {
  echo "usage : $0 https://<domaine> [--insecure]" >&2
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

if [ "$echecs" -gt 0 ]; then
  printf '%d contrôle(s) en échec.\n' "$echecs"
  exit 1
fi
printf 'Tous les contrôles sont passés.\n'
