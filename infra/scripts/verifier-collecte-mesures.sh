#!/usr/bin/env bash
# Contrôle de la collecte des mesures de la recette (issue #832, partie A ; ADR 0095), pile démarrée.
#
# Usage : COMPOSE_FILE=infra/recette/compose.yaml infra/scripts/verifier-collecte-mesures.sh
#   (docker compose et jq ; les variables obligatoires de compose.yaml posées ou lues dans .env)
#
# Attend qu'une mesure fidju_ arrive dans Prometheus (FIDJU_COLLECTE_DELAI secondes, 180 par défaut : le cœur envoie
# toutes les minutes), puis vérifie :
#   - seules des mesures fidju_ sont stockées, plus target_info (métadonnées de la cible) ;
#   - les étiquettes sont celles attendues : ni instance, ni nom de machine, ni adresse ; job = fidju-core ;
#   - aucune cible interrogée ; API d'administration, API de cycle de vie et récepteur remote_write désactivés ;
#   - aucun port publié ; le réseau collecte est interne et ne porte que coeur et prometheus.
# Lecture seule. N'écrit que des noms de mesures et d'étiquettes, et les attributs de target_info.
# Code de sortie : 0 conforme, 1 écart, 2 outil absent.
set -euo pipefail

command -v jq >/dev/null || { echo "jq est requis." >&2; exit 2; }
command -v docker >/dev/null || { echo "docker est requis." >&2; exit 2; }
delai="${FIDJU_COLLECTE_DELAI:-180}"

ko() { printf '  [ÉCHEC]  %s\n' "$*" >&2; exit 1; }
ok() { printf '  [ok]     %s\n' "$*"; }

# Requête à l'API de Prometheus depuis son conteneur (aucun port publié) : champ « data » de la réponse.
api() {
  docker compose exec -T prometheus wget -q -O - "http://127.0.0.1:9090/api/v1/$1" </dev/null |
    jq -ce 'select(.status == "success") | .data'
}

fin=$((SECONDS + delai))
until noms="$(api label/__name__/values 2>/dev/null)" && jq -e 'any(.[]; startswith("fidju_"))' <<<"$noms" >/dev/null; do
  [ "$SECONDS" -lt "$fin" ] || ko "aucune mesure fidju_ reçue en ${delai} s (journal : docker compose logs coeur prometheus)"
  sleep 5
done
ok "mesures reçues : $(jq -r '[.[] | select(startswith("fidju_"))] | join(" ")' <<<"$noms")"

autres="$(jq -r '[.[] | select((startswith("fidju_") or . == "target_info") | not)] | join(" ")' <<<"$noms")"
[ -z "$autres" ] || ko "mesures hors du préfixe fidju_ : $autres"
ok "aucune mesure hors du préfixe fidju_ (target_info mis à part)"

# constraint et outcome (ADR 0095) ; le : bornes d'histogramme de la durée de requestOtp ; job : service.name ;
# telemetry_sdk_* : attributs de la bibliothèque d'envoi, portés par target_info seulement.
etiquettes="$(api labels)"
inattendues="$(jq -r '. - ["__name__","job","constraint","outcome","le","telemetry_sdk_language","telemetry_sdk_name","telemetry_sdk_version"] | join(" ")' <<<"$etiquettes")"
[ -z "$inattendues" ] || ko "étiquettes inattendues : $inattendues"
ok "étiquettes : $(jq -r 'join(" ")' <<<"$etiquettes")"
jobs_vus="$(api label/job/values)"
[ "$(jq -c . <<<"$jobs_vus")" = '["fidju-core"]' ] || ko "job attendu : fidju-core seul, reçu : $jobs_vus"
ok "job = fidju-core, aucune étiquette instance"
cible="$(api 'query?query=target_info')"
ok "target_info : $(jq -c '[.result[].metric | del(.__name__)]' <<<"$cible")"

[ "$(api 'targets?state=active' | jq '.activeTargets | length')" = 0 ] || ko "Prometheus interroge une cible"
ok "aucune cible interrogée"
drapeaux="$(api status/flags)"
jq -e '."web.enable-otlp-receiver" == "true" and ."web.enable-admin-api" == "false"
  and ."web.enable-lifecycle" == "false" and ."web.enable-remote-write-receiver" == "false"' <<<"$drapeaux" >/dev/null ||
  ko "options du serveur web inattendues"
ok "récepteur OTLP seul ; administration, cycle de vie et remote_write désactivés ; conservation $(jq -r '."storage.tsdb.retention.time" + ", " + ."storage.tsdb.retention.size"' <<<"$drapeaux")"

id="$(docker compose ps -q prometheus)"
[ -n "$id" ] || ko "conteneur prometheus introuvable"
inspection="$(docker inspect "$id")"
jq -e '[.[0].NetworkSettings.Ports // {} | .[] | select(. != null and length > 0)] | length == 0' <<<"$inspection" >/dev/null ||
  ko "prometheus publie un port"
[ "$(jq '.[0].NetworkSettings.Networks | length' <<<"$inspection")" = 1 ] || ko "prometheus est sur plusieurs réseaux"
reseau="$(jq -r '.[0].NetworkSettings.Networks | keys[0]' <<<"$inspection")"
[[ "$reseau" == *_collecte ]] || ko "réseau de prometheus inattendu : $reseau"
detail="$(docker network inspect "$reseau")"
jq -e '.[0].Internal == true' <<<"$detail" >/dev/null || ko "le réseau $reseau n'est pas interne"
membres="$(jq -r '[.[0].Containers[].Name] | sort | join(" ")' <<<"$detail")"
attendus="$(docker inspect "$(docker compose ps -q coeur)" "$id" | jq -r '[.[].Name | ltrimstr("/")] | sort | join(" ")')"
[ "$membres" = "$attendus" ] || ko "membres du réseau $reseau : $membres (attendu : $attendus)"
ok "aucun port publié ; réseau $reseau interne : $membres"
printf '  [info]   mémoire : %s\n' "$(docker stats --no-stream --format '{{.MemUsage}}' "$id")"
