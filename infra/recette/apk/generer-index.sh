#!/usr/bin/env bash
# Page d'index et empreintes des APK de recette (L1-OPS-02a, partie 2, ADR 0072 décision 4).
#
# Usage : infra/recette/apk/generer-index.sh <dossier> <commit> <date-UTC> [<numero-exécution>]
#   <dossier>  contient fidju-passager-recette.apk et fidju-chauffeur-recette.apk ;
#   <commit>   SHA du commit de main compilé (40 caractères hexadécimaux) ;
#   <date>     date de compilation, UTC, au format AAAA-MM-JJTHH:MM:SSZ.
# Écrit dans <dossier> : SHA256SUMS (format `sha256sum -c`) et index.html (français, une seule
# page, aucun script, aucune ressource externe). Les noms des fichiers ne changent jamais : le
# lien d'installation reste le même d'une version à l'autre. Aucun secret n'entre dans ce script.
set -euo pipefail

dossier="${1:-}"
commit="${2:-}"
date_utc="${3:-}"
numero="${4:-}"

[ -d "$dossier" ] || { echo "usage : $0 <dossier> <commit> <date-UTC> [<numero>]" >&2; exit 2; }
[[ "$commit" =~ ^[0-9a-f]{40}$ ]] || { echo "commit illisible (40 caractères hexadécimaux attendus)." >&2; exit 2; }
[[ "$date_utc" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$ ]] || { echo "date illisible (AAAA-MM-JJTHH:MM:SSZ attendu)." >&2; exit 2; }
[[ -z "$numero" || "$numero" =~ ^[0-9]{1,9}$ ]] || { echo "numéro d'exécution illisible." >&2; exit 2; }

apps=(passager chauffeur)
for app in "${apps[@]}"; do
  [ -s "$dossier/fidju-${app}-recette.apk" ] || { echo "fidju-${app}-recette.apk absent ou vide." >&2; exit 1; }
done

(
  cd "$dossier"
  sha256sum fidju-passager-recette.apk fidju-chauffeur-recette.apk >SHA256SUMS
)

empreinte() { sed -n "s/^\([0-9a-f]\{64\}\)  fidju-$1-recette.apk\$/\1/p" "$dossier/SHA256SUMS"; }
taille_mo() { awk -v o="$(stat -c %s "$dossier/fidju-$1-recette.apk")" 'BEGIN { printf "%.0f", o / 1048576 }'; }
# Date lisible à Ziguinchor (Africa/Dakar, UTC+0 toute l'année) : même heure qu'en UTC.
date_lisible="${date_utc:0:10} à ${date_utc:11:5} (heure de Dakar)"

cat >"$dossier/index.html" <<HTML
<!doctype html>
<html lang="fr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex, nofollow">
<title>FIDJU, versions de test (recette)</title>
<style>
body { font-family: system-ui, sans-serif; background: #fff; color: #141414; margin: 0; padding: 16px; line-height: 1.5; }
main { max-width: 40rem; margin: 0 auto; }
h1 { font-size: 1.4rem; border-left: 6px solid #F6C21C; padding-left: 10px; }
a.bouton { display: block; box-sizing: border-box; min-height: 48px; padding: 12px 16px; margin: 12px 0 4px; background: #F6C21C; color: #141414; font-weight: 700; text-decoration: none; border-radius: 8px; }
code { word-break: break-all; font-size: 0.8rem; }
.note { border: 1px solid #141414; border-radius: 8px; padding: 8px 12px; margin: 20px 0; }
</style>
</head>
<body>
<main>
<h1>FIDJU : versions de test</h1>
<p>Dernière version compilée le ${date_lisible}, commit <code>${commit:0:12}</code>${numero:+, exécution n° ${numero}}.</p>

<a class="bouton" href="fidju-passager-recette.apk">Télécharger l'app passager ($(taille_mo passager) Mo)</a>
<p>SHA-256 : <code>$(empreinte passager)</code></p>

<a class="bouton" href="fidju-chauffeur-recette.apk">Télécharger l'app chauffeur ($(taille_mo chauffeur) Mo)</a>
<p>SHA-256 : <code>$(empreinte chauffeur)</code></p>

<div class="note">
<p><strong>Avant d'installer.</strong> Ces applications sont des versions de test, branchées sur la recette, avec des données fictives seulement. Ne les installez pas sur un téléphone qui recevra la version de production.</p>
<p>Si Android refuse d'installer par-dessus une version déjà installée (signature différente), désinstallez-la d'abord : ses données locales sont effacées. L'app passager change de clé à chaque version. L'app chauffeur ne change de clé qu'une fois, au passage à la clé stable de recette ; tant que cette clé n'est pas en service, elle change à chaque version. Android demandera d'autoriser l'installation depuis ce navigateur.</p>
<p>Installez uniquement depuis cette page, jamais depuis un fichier recopié ou transmis par un tiers.</p>
<p>Ne saisissez aucune donnée réelle dans ces applications, hormis votre numéro de téléphone s'il figure sur la liste fermée des testeurs.</p>
<p>Une fois l'installation terminée, retirez l'autorisation d'installer des applications de sources inconnues donnée à votre navigateur.</p>
<p>N'installez pas l'application chauffeur sur un téléphone de flotte en service sans que les chauffeurs aient reçu la note d'information.</p>
<p>Ces versions de test peuvent être analysées à la loupe par n'importe qui : gardez le téléphone verrouillé (code, empreinte ou schéma) et ne le prêtez pas.</p>
</div>
<p>Les mêmes empreintes sont dans <a href="SHA256SUMS">SHA256SUMS</a>.</p>
</main>
</body>
</html>
HTML

printf 'index.html et SHA256SUMS écrits dans %s\n' "$dossier"
