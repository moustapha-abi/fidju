#!/usr/bin/env bash
# FIDJU — applique aux dossiers de plateforme générés par `flutter create` les
# réglages volontaires des apps (issue #55). C'est la seule liste des écarts
# admis entre les dossiers committés et le modèle de Flutter : la CI la rejoue
# sur une génération neuve avant de comparer (verifier-dossiers-plateforme.sh).
#
# Usage : appliquer-reglages-plateforme.sh <dossier de l'app> <passager|chauffeur>
# Le script est idempotent et échoue si un réglage ne trouve pas sa place
# (modèle de Flutter changé) : l'adapter alors à la main.
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "Usage : $0 <dossier de l'app> <passager|chauffeur>" >&2
  exit 2
fi

dir="$1"
app="$2"

# Remplace un motif (perl, multiligne) puis vérifie que le résultat attendu est présent.
remplacer() {
  local fichier="$1" motif="$2" remplacement="$3" attendu="$4"
  perl -0pi -e "s#${motif}#${remplacement}#" "$fichier"
  if ! perl -0ne "exit(m{${attendu}} ? 0 : 1)" "$fichier"; then
    echo "Réglage non appliqué dans $fichier : motif « ${motif} » introuvable." >&2
    exit 1
  fi
}

# Android : version minimale (passager Android 8, chauffeur Android 10).
case "$app" in
  passager) min_sdk=26 ;;
  chauffeur) min_sdk=29 ;;
  *)
    echo "App inconnue : $app" >&2
    exit 2
    ;;
esac
remplacer "$dir/android/app/build.gradle.kts" \
  'minSdk = flutter\.minSdkVersion' \
  "minSdk = ${min_sdk}" \
  "minSdk = ${min_sdk}\\n"

# Android : permission INTERNET (absente du manifeste principal du modèle, elle n'est
# déclarée que pour debug et profile) et trafic en clair interdit côté Android
# (défense complémentaire : la garde https du client Dart est dans ApiConfig).
manifeste="$dir/android/app/src/main/AndroidManifest.xml"
if ! grep -q 'android.permission.INTERNET' "$manifeste"; then
  # ${1} est le groupe capturé par perl, pas une variable du shell.
  # shellcheck disable=SC2016
  remplacer "$manifeste" \
    '(<manifest xmlns:android="http://schemas\.android\.com/apk/res/android">\n)' \
    '${1}    <uses-permission android:name="android.permission.INTERNET"/>\n' \
    '<uses-permission android:name="android.permission.INTERNET"/>'
fi
if ! grep -q 'android:networkSecurityConfig' "$manifeste"; then
  # shellcheck disable=SC2016
  remplacer "$manifeste" \
    '(android:icon="\@mipmap/ic_launcher")>' \
    '${1}\n        android:networkSecurityConfig="\@xml/network_security_config">' \
    'android:networkSecurityConfig="\@xml/network_security_config">'
fi
mkdir -p "$dir/android/app/src/main/res/xml"
cat > "$dir/android/app/src/main/res/xml/network_security_config.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<!-- Trafic en clair interdit pour le code Android. Le client Dart (dart:io) n'est
     pas couvert : sa garde https est dans ApiConfig et ApiClient. -->
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
</network-security-config>
XML

# iOS (passager) : le modèle de Flutter 3.47.7 fixe déjà iOS 15.0 minimum
# (IPHONEOS_DEPLOYMENT_TARGET) ; on le vérifie : la clé doit être présente et
# valoir 15.0 partout. Langue déclarée : fr seul (ADR 0057).
if [ "$app" = passager ]; then
  pbxproj="$dir/ios/Runner.xcodeproj/project.pbxproj"
  if ! grep -q 'IPHONEOS_DEPLOYMENT_TARGET' "$pbxproj"; then
    echo "::error::IPHONEOS_DEPLOYMENT_TARGET absent de $pbxproj : modèle de Flutter changé, fixer ici iOS 15.0 minimum."
    exit 1
  fi
  if grep 'IPHONEOS_DEPLOYMENT_TARGET' "$pbxproj" | grep -qv 'IPHONEOS_DEPLOYMENT_TARGET = 15\.0;'; then
    echo "::error::IPHONEOS_DEPLOYMENT_TARGET différent de 15.0 dans $pbxproj."
    exit 1
  fi

  # ${1} et ${2} sont les groupes capturés par perl, pas des variables du shell.
  # shellcheck disable=SC2016
  remplacer "$dir/ios/Runner/Info.plist" \
    '(<key>CFBundleDevelopmentRegion</key>\n\t<string>)\$\(DEVELOPMENT_LANGUAGE\)(</string>\n)' \
    '${1}fr${2}\t<key>CFBundleLocalizations</key>\n\t<array>\n\t\t<string>fr</string>\n\t</array>\n' \
    '<key>CFBundleDevelopmentRegion</key>\n\t<string>fr</string>\n\t<key>CFBundleLocalizations</key>\n\t<array>\n\t\t<string>fr</string>\n\t</array>\n'

  # iOS : même fermeture des liens profonds (FlutterDeepLinkingEnabled = NO).
  if ! grep -q 'FlutterDeepLinkingEnabled' "$dir/ios/Runner/Info.plist"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$dir/ios/Runner/Info.plist" \
      '(\t<key>CFBundleName</key>)' \
      '\t<key>FlutterDeepLinkingEnabled</key>\n\t<false/>\n${1}' \
      '<key>FlutterDeepLinkingEnabled</key>\n\t<false/>\n\t<key>CFBundleName</key>'
  fi
fi

# Android : liens profonds du système fermés tant qu'aucun lien n'est déclaré.
manifeste_liens="$dir/android/app/src/main/AndroidManifest.xml"
if ! grep -q 'flutter_deeplinking_enabled' "$manifeste_liens"; then
  # ${1} et ${2} sont les groupes capturés par perl, pas des variables du shell.
  # shellcheck disable=SC2316,SC2016
  remplacer "$manifeste_liens" \
    '(\n)(            <intent-filter>)' \
    '${1}            <meta-data\n                android:name="flutter_deeplinking_enabled"\n                android:value="false" />\n${2}' \
    'android:name="flutter_deeplinking_enabled"'
fi

# Localisation de l'app chauffeur (L1-TRK-01, partie mobile 1 ; ADR 0011 et 0065). Mesure de la
# position au premier plan seulement, pendant un service ouvert : ni ACCESS_BACKGROUND_LOCATION ni
# service de premier plan (partie suivante de la story, mesure écran éteint). Mêmes réglages
# Android que l'app passager.
if [ "$app" = chauffeur ]; then
  if ! grep -q 'android.permission.ACCESS_FINE_LOCATION' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(    <uses-permission android:name="android\.permission\.INTERNET"/>\n)' \
      '${1}    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION"/>\n    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>\n' \
      '<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>'
  fi
  # Service du plugin geolocator : gardé, car le flux continu de positions reste muet sans lui
  # (issue #884), mais sans son type de premier plan « location » : il ne peut pas suivre la
  # position en arrière-plan. Ni FOREGROUND_SERVICE_LOCATION ni ACCESS_BACKGROUND_LOCATION.
  if ! grep -q 'GeolocatorLocationService' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(<manifest xmlns:android="http://schemas\.android\.com/apk/res/android")>' \
      '${1}\n    xmlns:tools="http://schemas.android.com/tools">' \
      'xmlns:tools="http://schemas.android.com/tools">'
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(        </activity>\n)' \
      '${1}        <service\n            android:name="com.baseflow.geolocator.GeolocatorLocationService"\n            tools:remove="android:foregroundServiceType" />\n' \
      'tools:remove="android:foregroundServiceType" />'
  fi
  # Mode kiosque (ADR 0055 et 0056) : url_launcher_android, apporté par la dépendance maplibre,
  # déclare une activité de navigateur intégré (WebViewActivity) que l'app n'ouvre jamais.
  if ! grep -q 'urllauncher\.WebViewActivity' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(GeolocatorLocationService"\n            tools:remove="android:foregroundServiceType" />\n)' \
      '${1}        <activity\n            android:name="io.flutter.plugins.urllauncher.WebViewActivity"\n            tools:node="remove" />\n' \
      'urllauncher\.WebViewActivity"\n            tools:node="remove" />'
  fi
fi

# Localisation de l'app passager (ADR 0068, décision 2 et « Conséquences »). Lecture ponctuelle
# de la position, au premier plan seulement : ni ACCESS_BACKGROUND_LOCATION, ni
# FOREGROUND_SERVICE_LOCATION, ni clé NSLocationAlways…, ni UIBackgroundModes. Les contrôles
# correspondants sont dans mobile/passager/test/features/ride/departure/departure_sources_test.dart.
if [ "$app" = passager ]; then
  # Android : permissions de localisation précise et approximative, demandées ensemble.
  if ! grep -q 'android.permission.ACCESS_FINE_LOCATION' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(    <uses-permission android:name="android\.permission\.INTERNET"/>\n)' \
      '${1}    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION"/>\n    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>\n' \
      '<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>'
  fi
  # Android : retire du manifeste fusionné le service de premier plan de type « location » que le
  # plugin geolocator déclare : l'app passager n'en démarre aucun.
  if ! grep -q 'GeolocatorLocationService' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(<manifest xmlns:android="http://schemas\.android\.com/apk/res/android")>' \
      '${1}\n    xmlns:tools="http://schemas.android.com/tools">' \
      'xmlns:tools="http://schemas.android.com/tools">'
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(        </activity>\n)' \
      '${1}        <service\n            android:name="com.baseflow.geolocator.GeolocatorLocationService"\n            tools:node="remove" />\n' \
      'tools:node="remove" />'
  fi

  # Notifications push (L1-NOT-01) : autorisation Android 13+, et jeton FCM créé seulement
  # quand l'app le demande (après la connexion), jamais au démarrage. Aucun fichier de
  # configuration Firebase : les valeurs arrivent par --dart-define.
  if ! grep -q 'android.permission.POST_NOTIFICATIONS' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(    <uses-permission android:name="android\.permission\.ACCESS_COARSE_LOCATION"/>\n)' \
      '${1}    <uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>\n' \
      '<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>'
  fi
  if ! grep -q 'firebase_messaging_auto_init_enabled' "$manifeste"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste" \
      '(        <!-- Don.t delete the meta-data below)' \
      '        <meta-data\n            android:name="firebase_messaging_auto_init_enabled"\n            android:value="false" />\n${1}' \
      'android:name="firebase_messaging_auto_init_enabled"'
  fi
  if ! grep -q 'FirebaseMessagingAutoInitEnabled' "$dir/ios/Runner/Info.plist"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$dir/ios/Runner/Info.plist" \
      '(\t<key>FlutterDeepLinkingEnabled</key>)' \
      '\t<key>FirebaseMessagingAutoInitEnabled</key>\n\t<false/>\n${1}' \
      '<key>FirebaseMessagingAutoInitEnabled</key>\n\t<false/>'
  fi

  # iOS : le moteur de la carte garde son cache (maplibre_native.db) dans le dossier
  # Application Support de l'app (getApplicationSupportDirectory de path_provider) ; comme
  # l'emplacement exact ne peut pas être confirmé sans exécution, tout le dossier est exclu
  # de la sauvegarde iCloud à chaque lancement, avant la création de la carte.
  appdelegate="$dir/ios/Runner/AppDelegate.swift"
  if ! grep -q 'isExcludedFromBackup' "$appdelegate"; then
    # ${1} et ${2} sont les groupes capturés par perl, pas des variables du shell.
    # shellcheck disable=SC2016
    remplacer "$appdelegate" \
      '(    )(return super\.application\(application, didFinishLaunchingWithOptions: launchOptions\))' \
      '${1}excludeApplicationSupportFromBackup()\n${1}${2}' \
      'excludeApplicationSupportFromBackup\(\)\n    return super'
    # shellcheck disable=SC2016
    remplacer "$appdelegate" \
      '(\n  func didInitializeImplicitFlutterEngine)' \
      '\n  /// Exclut le dossier Application Support (cache de la carte, repères) de la sauvegarde iCloud.\n  private func excludeApplicationSupportFromBackup() {\n    let fileManager = FileManager.default\n    guard var url = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return }\n    do {\n      try fileManager.createDirectory(at: url, withIntermediateDirectories: true)\n      var values = URLResourceValues()\n      values.isExcludedFromBackup = true\n      try url.setResourceValues(values)\n    } catch {\n      // Aucun journal : le chemin et l\x27erreur n\x27ont pas à être écrits.\n    }\n  }\n${1}' \
      'values\.isExcludedFromBackup = true'
  fi

  # iOS : canal de plateforme « sn.fidju.passager/backup » (L1-MOB-00f partie 2, ADR 0014 point 7) :
  # le code Dart (lib/data/local/backup_exclusion.dart) demande l'exclusion de la sauvegarde iCloud
  # du dossier et des fichiers de la base locale (NSURLIsExcludedFromBackupKey). Le chemin doit se
  # trouver sous Application Support ; aucun chemin ni erreur n'est journalisé.
  if ! grep -q 'sn.fidju.passager/backup' "$appdelegate"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$appdelegate" \
      '(    GeneratedPluginRegistrant\.register\(with: engineBridge\.pluginRegistry\)\n)' \
      '${1}    registerBackupChannel(messenger: engineBridge.applicationRegistrar.messenger())\n' \
      'registerBackupChannel\(messenger: engineBridge'
    # shellcheck disable=SC2016
    remplacer "$appdelegate" \
      '(\n  func didInitializeImplicitFlutterEngine)' \
      '\n  /// Canal « excludeFromBackup » : exclut un fichier ou un dossier de Application Support de la sauvegarde iCloud.\n  private func registerBackupChannel(messenger: FlutterBinaryMessenger) {\n    let channel = FlutterMethodChannel(name: "sn.fidju.passager/backup", binaryMessenger: messenger)\n    channel.setMethodCallHandler { call, result in\n      guard call.method == "excludeFromBackup",\n        let arguments = call.arguments as? [String: Any],\n        let path = arguments["path"] as? String\n      else {\n        result(FlutterMethodNotImplemented)\n        return\n      }\n      let fileManager = FileManager.default\n      guard let support = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first,\n        URL(fileURLWithPath: path).standardizedFileURL.path.hasPrefix(support.standardizedFileURL.path)\n      else {\n        result(FlutterError(code: "OUTSIDE_SUPPORT", message: nil, details: nil))\n        return\n      }\n      guard fileManager.fileExists(atPath: path) else {\n        result(false)\n        return\n      }\n      do {\n        var url = URL(fileURLWithPath: path)\n        var values = URLResourceValues()\n        values.isExcludedFromBackup = true\n        try url.setResourceValues(values)\n        result(true)\n      } catch {\n        result(FlutterError(code: "EXCLUDE_FAILED", message: nil, details: nil))\n      }\n    }\n  }\n${1}' \
      'private func registerBackupChannel'
  fi

  # iOS : texte d'usage de la position pendant l'utilisation, en français (avis conformite).
  if ! grep -q 'NSLocationWhenInUseUsageDescription' "$dir/ios/Runner/Info.plist"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$dir/ios/Runner/Info.plist" \
      '(\t<key>LSRequiresIPhoneOS</key>)' \
      '\t<key>NSLocationWhenInUseUsageDescription</key>\n\t<string>FIDJU utilise votre position pour proposer votre point de départ et calculer le prix de votre course.</string>\n${1}' \
      '<key>NSLocationWhenInUseUsageDescription</key>\n\t<string>FIDJU utilise votre position'
  fi
fi

# Sauvegardes Android, les deux apps (ADR 0068, décision 4 ; ADR 0014, point 7 ; L1-MOB-00f) :
# rien n'a vocation à être sauvegardé ni transféré. Passager : cache de la carte, repères, jetons
# du stockage sécurisé. Chauffeur : bases locales (file des actions, positions) dans le dossier
# fidju_db du dossier de fichiers de l'app, et préférences du stockage sécurisé (la clé de la base
# reste dans le Keystore et ne peut pas être restaurée ailleurs). allowBackup coupé, plus les
# règles d'extraction pour cloud-backup et device-transfer (Android 12 et plus) et
# fullBackupContent (Android 8 à 11). Les règles visent le dossier de la base (domaines file et
# database) ; contrôle : mobile/chauffeur/test/data/local/backup_rules_test.dart.
if ! grep -q 'android:dataExtractionRules' "$manifeste"; then
  # ${1} est le groupe capturé par perl, pas une variable du shell.
  # shellcheck disable=SC2016
  remplacer "$manifeste" \
    '(android:networkSecurityConfig="\@xml/network_security_config")>' \
    '${1}\n        android:allowBackup="false"\n        android:dataExtractionRules="\@xml/data_extraction_rules"\n        android:fullBackupContent="\@xml/backup_rules">' \
    'android:fullBackupContent="\@xml/backup_rules">'
fi
cat > "$dir/android/app/src/main/res/xml/data_extraction_rules.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<!-- Android 12 et plus : aucune donnée de l'app n'est sauvegardée dans le cloud ni
     copiée d'un appareil à l'autre (cache de la carte, repères, stockage sécurisé). -->
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="root" path="." />
        <exclude domain="file" path="." />
        <exclude domain="database" path="." />
        <exclude domain="sharedpref" path="." />
        <exclude domain="external" path="." />
    </cloud-backup>
    <device-transfer>
        <exclude domain="root" path="." />
        <exclude domain="file" path="." />
        <exclude domain="database" path="." />
        <exclude domain="sharedpref" path="." />
        <exclude domain="external" path="." />
    </device-transfer>
</data-extraction-rules>
XML
cat > "$dir/android/app/src/main/res/xml/backup_rules.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<!-- Android 8 à 11 : aucune donnée de l'app n'est sauvegardée. -->
<full-backup-content>
    <exclude domain="root" path="." />
    <exclude domain="file" path="." />
    <exclude domain="database" path="." />
    <exclude domain="sharedpref" path="." />
    <exclude domain="external" path="." />
</full-backup-content>
XML

# App chauffeur : orientation portrait imposée dans le manifeste (ADR 0056) et
# MainActivity qui pose FLAG_SECURE à la demande de l'app, exclut l'activité de la
# saisie automatique et n'expose aucune interface JavaScript (ADR 0055, décision 3) ;
# écran gardé allumé pendant le service (FLAG_KEEP_SCREEN_ON, L1-TRK-01) ;
# canal de la clé EC de la tablette dans l'Android Keystore (TabletKeyChannel, ADR 0040).
if [ "$app" = chauffeur ]; then
  if ! grep -q 'android:screenOrientation="portrait"' "$manifeste_liens"; then
    # ${1} est le groupe capturé par perl, pas une variable du shell.
    # shellcheck disable=SC2016
    remplacer "$manifeste_liens" \
      '(            android:launchMode="singleTop"\n)' \
      '${1}            android:screenOrientation="portrait"\n' \
      'android:screenOrientation="portrait"'
  fi
  mkdir -p "$dir/android/app/src/main/kotlin/sn/fidju/chauffeur"
  cat > "$dir/android/app/src/main/kotlin/sn/fidju/chauffeur/MainActivity.kt" <<'KOTLIN'
package sn.fidju.chauffeur

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

// Écran gardé allumé pendant le service, à la demande de l'app (FLAG_KEEP_SCREEN_ON,
// canal sn.fidju.chauffeur/keep_screen_on, L1-TRK-01).
//
// Réglages de sécurité de l'écran de connexion (ADR 0055, décision 3) :
// - FLAG_SECURE posé ou retiré par l'app (canal sn.fidju.chauffeur/secure_screen) ;
// - activité exclue de la saisie automatique, vue web comprise (règle 4 f).
// Aucune interface JavaScript n'est exposée à la page (règle 4 a).
class MainActivity : FlutterActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        // Clé EC de la tablette dans le Keystore (canal sn.fidju.chauffeur/tablet_key, ADR 0040).
        TabletKeyChannel.register(this, flutterEngine.dartExecutor.binaryMessenger)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "sn.fidju.chauffeur/secure_screen")
            .setMethodCallHandler { call, result ->
                if (call.method == "setSecure") {
                    if (call.arguments == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    result.success(null)
                } else {
                    result.notImplemented()
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "sn.fidju.chauffeur/keep_screen_on")
            .setMethodCallHandler { call, result ->
                if (call.method == "setKeepScreenOn") {
                    if (call.arguments == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    result.success(null)
                } else {
                    result.notImplemented()
                }
            }
    }
}
KOTLIN
  cat > "$dir/android/app/src/main/kotlin/sn/fidju/chauffeur/TabletKeyChannel.kt" <<'KOTLIN'
package sn.fidju.chauffeur

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.Executors

// Clé EC P-256 de la tablette dans l'Android Keystore (ADR 0040, points 2 et 12).
// La clé privée n'en sort jamais : seules la signature (DER) et la clé publique
// (X.509 SubjectPublicKeyInfo, DER) traversent le canal. Toute la logique de
// l'assertion JWT est en Dart. Rien du contenu signé n'est journalisé.
object TabletKeyChannel {
    private const val CHANNEL = "sn.fidju.chauffeur/tablet_key"
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "fidju_tablet_client_key"

    // Un seul fil : la génération (StrongBox) et la signature peuvent durer.
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var strongBoxPresent = false

    fun register(context: Context, messenger: BinaryMessenger) {
        strongBoxPresent = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        MethodChannel(messenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "sign" -> {
                    val data = call.arguments as? ByteArray
                    if (data == null) {
                        result.error("bad_arguments", "octets attendus", null)
                    } else {
                        respond(result) { sign(data) }
                    }
                }
                "publicKey" -> respond(result) { publicKey() }
                else -> result.notImplemented()
            }
        }
    }

    private fun respond(result: MethodChannel.Result, work: () -> ByteArray) {
        executor.execute {
            try {
                val value = work()
                main.post { result.success(value) }
            } catch (e: Exception) {
                // Le type seul est renvoyé : jamais de message, qui pourrait citer des données.
                val type = e.javaClass.simpleName
                main.post { result.error("key_error", type, null) }
            }
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    // Génère la paire à la première demande ; la réutilise ensuite.
    private fun ensureKey(store: KeyStore) {
        if (store.containsAlias(ALIAS)) return
        if (strongBoxPresent) {
            try {
                generate(strongBox = true)
                return
            } catch (e: ProviderException) {
                // StrongBoxUnavailableException en est une sous-classe ; certains appareils lèvent
                // une ProviderException générique. On retire un alias créé à moitié, puis repli TEE.
                if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS)
            }
        }
        generate(strongBox = false) // environnement d'exécution de confiance (TEE)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
        generator.initialize(spec)
        generator.generateKeyPair()
    }

    private fun sign(data: ByteArray): ByteArray {
        val store = keyStore()
        ensureKey(store)
        val key = store.getKey(ALIAS, null) as PrivateKey
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(key)
        signature.update(data)
        return signature.sign()
    }

    private fun publicKey(): ByteArray {
        val store = keyStore()
        ensureKey(store)
        return store.getCertificate(ALIAS).publicKey.encoded
    }
}
KOTLIN
fi
