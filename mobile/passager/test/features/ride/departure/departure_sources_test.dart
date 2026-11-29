import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Contrôles par lecture des sources (ADR 0068, « Tests ») : la position ne va ni
/// dans un journal, ni sur l'appareil ; les autorisations natives sont celles de
/// la liste blanche de l'app passager.
List<File> dartFiles(String folder) => Directory(folder)
    .listSync(recursive: true)
    .whereType<File>()
    .where((File f) => f.path.endsWith('.dart') && !f.path.endsWith('.g.dart'))
    .toList();

void main() {
  group('la position reste en mémoire', () {
    const List<String> forbidden = <String>[
      'print(',
      'debugPrint(',
      'dart:developer',
      'log(',
      'FlutterError.reportError',
      'shared_preferences',
      'SharedPreferences',
      'flutter_secure_storage',
      'package:drift',
      'RestorationMixin',
      'restorationScopeId',
      'getApplicationSupportDirectory',
      'getApplicationDocumentsDirectory',
      'writeAsString',
      'writeAsBytes',
      'jsonEncode',
    ];

    test('aucun journal, stockage ni fichier dans le code du départ', () {
      final List<File> files = dartFiles('lib/features/ride/departure');
      expect(files, isNotEmpty);
      for (final File file in files) {
        final String source = file.readAsStringSync();
        for (final String word in forbidden) {
          expect(source.contains(word), isFalse, reason: '${file.path} : « $word »');
        }
      }
    });

    test('lecture ponctuelle : ni flux de positions, ni précision complète, ni couche de position continue', () {
      for (final File file in dartFiles('lib')) {
        final String source = file.readAsStringSync();
        for (final String word in <String>[
          'getPositionStream',
          'requestTemporaryFullAccuracy',
          'maplibre_geolocator',
          'UserLocationLayer',
          'permission_handler',
        ]) {
          expect(source.contains(word), isFalse, reason: '${file.path} : « $word »');
        }
      }
      final String pubspec = File('pubspec.yaml').readAsStringSync();
      expect(pubspec.contains('permission_handler'), isFalse);
      expect(pubspec.contains('maplibre_geolocator'), isFalse);
    });

    test('la carte ne parle qu\'à l\'origine de FIDJU : aucune adresse de tuiles ou de service tiers dans lib', () {
      for (final File file in dartFiles('lib')) {
        final String source = file.readAsStringSync();
        for (final String word in <String>[
          'demotiles.maplibre.org',
          'tile.openstreetmap',
          'mapbox',
          'googleapis',
          'MapStyle.url(',
        ]) {
          expect(source.contains(word), isFalse, reason: '${file.path} : « $word »');
        }
      }
    });
  });

  group('réglages natifs', () {
    final String manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();
    final String plist = File('ios/Runner/Info.plist').readAsStringSync();

    test('Android : localisation précise et approximative, rien en arrière-plan', () {
      expect(manifest, contains('android.permission.ACCESS_FINE_LOCATION'));
      expect(manifest, contains('android.permission.ACCESS_COARSE_LOCATION'));
      expect(manifest, isNot(contains('ACCESS_BACKGROUND_LOCATION')));
      expect(manifest, isNot(contains('FOREGROUND_SERVICE')));
    });

    test('Android : le service de premier plan du plugin est retiré du manifeste', () {
      expect(manifest, contains('xmlns:tools="http://schemas.android.com/tools"'));
      expect(
        RegExp(
          r'<service\s+android:name="com\.baseflow\.geolocator\.GeolocatorLocationService"\s+tools:node="remove"\s*/>',
        ).hasMatch(manifest),
        isTrue,
      );
    });

    test('Android : le manifeste déclare les règles de sauvegarde (cache de la carte exclu)', () {
      expect(manifest, contains('android:allowBackup="false"'));
      expect(manifest, contains('android:dataExtractionRules="@xml/data_extraction_rules"'));
      expect(manifest, contains('android:fullBackupContent="@xml/backup_rules"'));
    });

    test('Android : les règles excluent tout, pour cloud-backup et device-transfer', () {
      final String rules = File(
        'android/app/src/main/res/xml/data_extraction_rules.xml',
      ).readAsStringSync();
      for (final String section in <String>['cloud-backup', 'device-transfer']) {
        final RegExpMatch? match = RegExp('<$section>([\\s\\S]*?)</$section>').firstMatch(rules);
        expect(match, isNotNull, reason: 'section $section absente');
        final String body = match!.group(1)!;
        for (final String domain in <String>['root', 'file', 'database', 'sharedpref', 'external']) {
          expect(
            RegExp('<exclude\\s+domain="$domain"\\s+path="\\."\\s*/>').hasMatch(body),
            isTrue,
            reason: '$section : domaine $domain non exclu',
          );
        }
        expect(body, isNot(contains('<include')));
      }

      final String legacy = File('android/app/src/main/res/xml/backup_rules.xml').readAsStringSync();
      expect(legacy, contains('<full-backup-content>'));
      for (final String domain in <String>['root', 'file', 'database', 'sharedpref', 'external']) {
        expect(
          RegExp('<exclude\\s+domain="$domain"\\s+path="\\."\\s*/>').hasMatch(legacy),
          isTrue,
          reason: 'backup_rules : domaine $domain non exclu',
        );
      }
      expect(legacy, isNot(contains('<include')));
    });

    test('iOS : le dossier Application Support (cache de la carte) est exclu des sauvegardes au lancement', () {
      final String delegate = File('ios/Runner/AppDelegate.swift').readAsStringSync();
      expect(delegate, contains('.applicationSupportDirectory'));
      expect(delegate, contains('values.isExcludedFromBackup = true'));
      expect(delegate, contains('setResourceValues'));
      // L'exclusion est posée avant que super ne démarre le moteur Flutter (et la carte).
      expect(
        RegExp(
          r'excludeApplicationSupportFromBackup\(\)\s*return super\.application\(application, didFinishLaunchingWithOptions',
        ).hasMatch(delegate),
        isTrue,
      );
    });

    test('iOS : texte d\'usage en français, aucune clé de position permanente ni de tâche de fond', () {
      expect(plist, contains('<key>NSLocationWhenInUseUsageDescription</key>'));
      expect(
        plist,
        contains(
          'FIDJU utilise votre position pour proposer votre point de départ et calculer le prix de votre course.',
        ),
      );
      expect(plist, isNot(contains('NSLocationAlways')));
      expect(plist, isNot(contains('UIBackgroundModes')));
    });
  });
}
