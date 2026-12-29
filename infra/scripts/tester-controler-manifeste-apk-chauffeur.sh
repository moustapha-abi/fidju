#!/usr/bin/env bash
# Essai de controler-manifeste-apk-chauffeur.py (issue #804) sur des manifestes d'exemple : cas
# conforme, chacun des cas refusés, manifestes illisibles, lecture d'un APK par un faux
# apkanalyzer. Ni Flutter ni SDK Android.
set -euo pipefail

ici="$(cd "$(dirname "$0")" && pwd)"
controler="$ici/controler-manifeste-apk-chauffeur.py"
travail="$(mktemp -d)"
trap 'rm -rf -- "$travail"' EXIT
echecs=0

service_position='<service android:name="com.baseflow.geolocator.GeolocatorLocationService" android:enabled="true" android:exported="false" />'

# manifeste <nom> [dans <application>] [dans <queries>] [paquet]
manifeste() {
  cat >"$travail/$1.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="${4:-sn.fidju.chauffeur}">
    <uses-permission android:name="android.permission.INTERNET" />
    <application android:label="chauffeur">
        <activity android:name="sn.fidju.chauffeur.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        ${2:-}
        $service_position
    </application>
    <queries>
        <intent>
            <action android:name="android.intent.action.PROCESS_TEXT" />
            <data android:mimeType="text/plain" />
        </intent>
        ${3:-}
    </queries>
</manifest>
XML
}

# attendre <réussite|refus> <libellé> <texte attendu dans la sortie> <commande...>
attendre() {
  local voulu="$1" libelle="$2" texte="$3" obtenu=réussite
  shift 3
  "$@" >"$travail/sortie" 2>&1 || obtenu=refus
  if [ "$obtenu" = "$voulu" ] && grep -qF -- "$texte" "$travail/sortie"; then
    echo "ok : $libelle : $obtenu"
  else
    echo "KO : $libelle : $obtenu, attendu : $voulu avec « $texte »"
    cat "$travail/sortie"
    echecs=$((echecs + 1))
  fi
}
essayer() { # essayer <réussite|refus> <libellé> <texte> <nom du manifeste>
  attendre "$1" "$2" "$3" python3 "$controler" "$travail/$4.xml"
}
intention() { # intention <action> <schéma>
  printf '<intent><action android:name="%s" /><data android:scheme="%s" /></intent>' "$1" "$2"
}
voir=android.intent.action.VIEW
onglets=android.support.customtabs.action.CustomTabsService

manifeste conforme
essayer réussite "manifeste conforme" "conforme" conforme
manifeste autres "" "$(intention "$voir" geo)$(intention android.intent.action.SENDTO https)"
essayer réussite "VIEW hors web et autre action sur https" "conforme" autres

manifeste navigateur '<activity android:name="io.flutter.plugins.urllauncher.WebViewActivity" />'
essayer refus "activité WebViewActivity" "navigateur intégré" navigateur
manifeste alias '<activity-alias android:name=".Lien" android:targetActivity="io.flutter.plugins.urllauncher.WebViewActivity" />'
essayer refus "alias vers WebViewActivity" "navigateur intégré" alias

for schema in https http HTTPS; do
  manifeste "voir-$schema" "" "$(intention "$voir" "$schema")"
  essayer refus "requête VIEW $schema" "sur le schéma « ${schema,,} »" "voir-$schema"
done
manifeste deuxieme "" "</queries><queries>$(intention "$voir" https)"
essayer refus "requête VIEW https dans un second <queries>" "sur le schéma « https »" deuxieme

manifeste onglets-requete "" "<intent><action android:name=\"$onglets\" /></intent>"
essayer refus "requête CustomTabsService" "onglets d'un navigateur" onglets-requete
manifeste onglets-service "<service android:name=\".Onglets\"><intent-filter><action android:name=\"$onglets\" /></intent-filter></service>"
essayer refus "service CustomTabsService" "onglets d'un navigateur" onglets-service

# Position au premier plan seulement (issue #884) : variantes du manifeste conforme.
varier() { # varier <nom> <expression sed>
  sed "$2" "$travail/conforme.xml" >"$travail/$1.xml"
}
varier sans-service '/GeolocatorLocationService/d'
essayer refus "service de position absent" "absent : le suivi" sans-service
varier type-premier-plan 's/android:exported="false"/& android:foregroundServiceType="location"/'
essayer refus "service avec type de premier plan" "avec un type de premier plan" type-premier-plan
varier exporte 's/android:exported="false"/android:exported="true"/'
essayer refus "service de position exporté" "exporté" exporte
for permission in ACCESS_BACKGROUND_LOCATION FOREGROUND_SERVICE FOREGROUND_SERVICE_LOCATION; do
  varier "$permission" "s/android\\.permission\\.INTERNET/android.permission.$permission/"
  essayer refus "autorisation $permission" "android.permission.$permission »" "$permission"
done

manifeste autre-paquet "" "" sn.fidju.passager
essayer refus "manifeste d'une autre app" "pas le manifeste de l'app chauffeur" autre-paquet
sed 's/sn\.fidju\.chauffeur\.MainActivity/sn.fidju.chauffeur.Autre/' "$travail/conforme.xml" >"$travail/sans-temoin.xml"
essayer refus "activité principale absente" "activité principale introuvable" sans-temoin
printf '<manifest' >"$travail/tronque.xml"
essayer refus "manifeste tronqué" "illisible" tronque
: >"$travail/vide.xml"
essayer refus "manifeste vide" "illisible" vide
essayer refus "fichier absent" "introuvable" absent

# Lecture d'un APK : faux apkanalyzer qui rend le manifeste désigné par MANIFESTE.
cat >"$travail/apkanalyzer" <<'SH'
#!/bin/sh
[ "$1 $2" = "manifest print" ] && [ -f "$3" ] || exit 2
cat "$MANIFESTE"
SH
chmod +x "$travail/apkanalyzer"
: >"$travail/app.apk"
lire_apk() { # lire_apk <nom du manifeste> [outil]
  env FIDJU_APKANALYZER="${2:-$travail/apkanalyzer}" MANIFESTE="$travail/$1.xml" \
    python3 "$controler" "$travail/app.apk"
}
attendre réussite "APK conforme" "app.apk conforme" lire_apk conforme
attendre refus "APK avec navigateur" "navigateur intégré" lire_apk navigateur
attendre refus "apkanalyzer en échec" "apkanalyzer a échoué" lire_apk absent
attendre refus "apkanalyzer introuvable" "ne se lance pas" lire_apk conforme "$travail/rien"
mkdir -p "$travail/sdk/cmdline-tools/latest/bin"
cp "$travail/apkanalyzer" "$travail/sdk/cmdline-tools/latest/bin/apkanalyzer"
attendre réussite "apkanalyzer trouvé sous ANDROID_HOME" "conforme" \
  env -u FIDJU_APKANALYZER ANDROID_HOME="$travail/sdk" MANIFESTE="$travail/conforme.xml" \
  python3 "$controler" "$travail/app.apk"

[ "$echecs" -eq 0 ] || { echo "$echecs essai(s) en échec." >&2; exit 1; }
echo "Tous les essais passent."
