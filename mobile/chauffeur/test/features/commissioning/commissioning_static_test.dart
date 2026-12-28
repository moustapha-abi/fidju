import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Contrôles statiques des garanties de l'ADR 0087 qui tiennent au code lui-même. Lancés depuis
/// `mobile/chauffeur` (`flutter test`).
void main() {
  List<File> dartFiles(String root) => Directory(root)
      .listSync(recursive: true, followLinks: false)
      .whereType<File>()
      .where((File f) => f.path.endsWith('.dart'))
      .toList();

  final List<File> commissioning = dartFiles('lib/features/commissioning');
  final List<File> allLib = dartFiles('lib').where((File f) => !f.path.contains('/l10n/generated/')).toList();

  /// Source sans les commentaires de ligne, pour ne contrôler que le code.
  String code(File file) => file
      .readAsLinesSync()
      .where((String line) => !line.trimLeft().startsWith('//'))
      .join('\n');

  test('les dossiers contrôlés ne sont pas vides', () {
    expect(commissioning, isNotEmpty);
    expect(allLib, isNotEmpty);
  });

  test('rien dans les journaux : ni print, ni debugPrint, ni journal de développeur', () {
    final RegExp logging = RegExp(r'\bprint\(|debugPrint\(|dart:developer|\blog\(|FlutterError\.reportError');
    for (final File file in commissioning) {
      expect(logging.hasMatch(code(file)), isFalse, reason: file.path);
    }
  });

  test('stockage : seulement le stockage sécurisé, aucune base ni préférence', () {
    final RegExp storage = RegExp(r'package:drift|shared_preferences|path_provider|sqflite|dart:io');
    for (final File file in commissioning) {
      expect(storage.hasMatch(code(file)), isFalse, reason: file.path);
    }
  });

  test('adresses figées : aucune adresse, aucun schéma réseau dans le code de la mise en service', () {
    final RegExp address = RegExp(r'https?://|fromEnvironment\([^)]*(KEYCLOAK|REDIRECT|API)');
    for (final File file in commissioning) {
      expect(address.hasMatch(code(file)), isFalse, reason: file.path);
    }
  });

  test('presse-papiers : lecture seulement au toucher de « Coller », écriture seulement du PEM', () {
    final List<String> readers = <String>[
      for (final File file in allLib)
        if (code(file).contains('Clipboard.getData')) file.path,
    ];
    final List<String> writers = <String>[
      for (final File file in allLib)
        if (code(file).contains('Clipboard.setData')) file.path,
    ];
    final RegExp commissioningScreens = RegExp(r'features/commissioning/commissioning_screens\.dart$');
    expect(readers.where((String p) => commissioningScreens.hasMatch(p)), hasLength(1));
    expect('Clipboard.getData'.allMatches(code(File('lib/features/commissioning/commissioning_screens.dart'))), hasLength(1));
    expect('Clipboard.setData'.allMatches(code(File('lib/features/commissioning/commissioning_screens.dart'))), hasLength(1));
    expect(code(File('lib/features/commissioning/commissioning_screens.dart')), contains('ClipboardData(text: publicKey.pem)'));
    // Aucune autre lecture du presse-papiers dans l'app chauffeur.
    expect(readers, hasLength(1));
    expect(writers.where((String p) => !commissioningScreens.hasMatch(p) && !p.contains('wave')), isEmpty);
  });

  test('écran présent en recette seulement : la porte et la route dépendent du mode, activé à un seul endroit', () {
    final List<String> activators = <String>[
      for (final File file in allLib)
        if (RegExp(r'recetteModeProvider\.overrideWithValue\(true\)').hasMatch(code(file))) file.path,
    ];
    expect(activators, hasLength(1));
    expect(activators.single, endsWith('features/commissioning/recette_overrides.dart'));

    final List<String> gates = <String>[
      for (final File file in allLib)
        if (RegExp(r'\bRecetteGate\(').hasMatch(code(file)) && !file.path.endsWith('recette_gate.dart')) file.path,
    ];
    expect(gates, <String>['lib/features/commissioning/startup_root.dart']);

    expect(code(File('lib/app_router.dart')), contains('if (recette)'));
    expect(code(File('lib/features/auth/driver_login_screen.dart')), contains('if (recette) const SafeArea'));
  });

  test('l’interrupteur de compilation est faux par défaut et lu à un seul endroit', () {
    final String build = code(File('lib/features/commissioning/recette_build.dart'));
    expect(build, contains("bool.fromEnvironment('FIDJU_RECETTE_MISE_EN_SERVICE')"));
    final List<String> readers = <String>[
      for (final File file in allLib)
        if (code(file).contains('FIDJU_RECETTE_MISE_EN_SERVICE')) file.path,
    ];
    expect(readers, hasLength(1));
  });
}
