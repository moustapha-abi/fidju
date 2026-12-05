import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Contrôles statiques de l'ADR 0055, décision 3, règles 4 a et 4 d, et des
/// réglages Android. Lancés depuis `mobile/chauffeur` (`flutter test`).
void main() {
  List<File> files(String root, Set<String> extensions) => Directory(root)
      .listSync(recursive: true, followLinks: false)
      .whereType<File>()
      .where((File f) => extensions.any(f.path.endsWith))
      .where((File f) => !f.path.contains('/build/') && !f.path.contains('/.gradle/'))
      .where((File f) => !f.path.endsWith('.g.dart') && !f.path.contains('/l10n/generated/'))
      .toList();

  final List<File> dartSources = files('lib', <String>{'.dart'});
  final List<File> androidSources = files('android', <String>{'.kt', '.java', '.xml', '.kts', '.gradle'});

  test('les dossiers contrôlés ne sont pas vides', () {
    expect(dartSources, isNotEmpty);
    expect(androidSources, isNotEmpty);
  });

  test('règle 4 a : aucune interface JavaScript dans le code Dart de lib/', () {
    final RegExp forbidden = RegExp(
      r'addJavaScriptChannel|runJavaScriptReturningResult|\brunJavaScript\b|addJavascriptInterface|evaluateJavascript',
    );
    for (final File file in dartSources) {
      expect(forbidden.hasMatch(file.readAsStringSync()), isFalse, reason: file.path);
    }
  });

  test('règle 4 a : aucune interface JavaScript dans android/', () {
    final RegExp forbidden = RegExp(
      r'addJavascriptInterface|evaluateJavascript|addJavaScriptChannel|@JavascriptInterface|JavascriptInterface',
      caseSensitive: false,
    );
    for (final File file in androidSources) {
      expect(forbidden.hasMatch(file.readAsStringSync()), isFalse, reason: file.path);
    }
  });

  test('aucun faux, aucune classe de test dans lib/', () {
    final RegExp fake = RegExp(r'class\s+(Fake|Mock|Stub)\w*|package:flutter_test|package:mockito');
    for (final File file in dartSources) {
      expect(fake.hasMatch(file.readAsStringSync()), isFalse, reason: file.path);
    }
  });

  test('aucun mot de passe ni jeton dans les journaux, ni stockage de la connexion hors Keystore', () {
    final RegExp logging = RegExp(r'\bprint\(|debugPrint\(|dart:developer|\blog\(');
    final RegExp storage = RegExp(r'package:drift|shared_preferences|path_provider|sqflite');
    for (final File file in files('lib/features/auth', <String>{'.dart'})) {
      final String source = file.readAsStringSync();
      expect(logging.hasMatch(source), isFalse, reason: '${file.path} : journal');
      expect(storage.hasMatch(source), isFalse, reason: '${file.path} : stockage');
    }
  });

  test('le code de la connexion ne lit ni ne remplit le champ du mot de passe', () {
    final RegExp password = RegExp(r'getElementById|querySelector|input\[type|\.value\s*=(?!=)');
    for (final File file in files('lib/features/auth', <String>{'.dart'})) {
      expect(password.hasMatch(file.readAsStringSync()), isFalse, reason: file.path);
    }
  });

  group('manifeste Android', () {
    final String manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();

    test('orientation portrait', () {
      expect(manifest, contains('android:screenOrientation="portrait"'));
    });

    test('aucun filtre d’intention pour le schéma de l’adresse de retour : seul le lanceur', () {
      expect(manifest, isNot(contains('android.intent.action.VIEW')));
      expect(manifest, isNot(contains('android.intent.category.BROWSABLE')));
      expect(manifest, isNot(contains('android:scheme')));
      expect('<intent-filter>'.allMatches(manifest), hasLength(1));
      expect(manifest, contains('android.intent.category.LAUNCHER'));
    });

    test('liens profonds du système fermés, trafic en clair interdit', () {
      expect(manifest, contains('flutter_deeplinking_enabled'));
      expect(manifest, contains('android:networkSecurityConfig'));
      expect(File('android/app/src/main/res/xml/network_security_config.xml').readAsStringSync(),
          contains('cleartextTrafficPermitted="false"'));
    });

    test('aucune permission de fichiers ni de contenus de l’appareil', () {
      expect(manifest, isNot(contains('READ_EXTERNAL_STORAGE')));
      expect(manifest, isNot(contains('WRITE_EXTERNAL_STORAGE')));
      expect(manifest, isNot(contains('MANAGE_EXTERNAL_STORAGE')));
    });
  });

  group('MainActivity', () {
    final String activity =
        File('android/app/src/main/kotlin/sn/fidju/chauffeur/MainActivity.kt').readAsStringSync();

    test('FLAG_SECURE posé à la demande de l’app et retiré ensuite', () {
      expect(activity, contains('FLAG_SECURE'));
      expect(activity, contains('addFlags'));
      expect(activity, contains('clearFlags'));
      expect(activity, contains('sn.fidju.chauffeur/secure_screen'));
    });

    test('activité exclue de la saisie automatique, vue web comprise', () {
      expect(activity, contains('IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS'));
    });
  });
}
