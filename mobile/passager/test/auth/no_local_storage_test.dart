import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// ADR 0014, point 4 : la connexion ne passe jamais par la file locale ni par un
/// stockage de l'appareil. Seuls les jetons y vont, par la session partagée
/// (Keystore, Keychain). Ce test refuse toute importation de stockage dans
/// `lib/features/auth/`.
void main() {
  test('la connexion n’importe ni base locale, ni préférences, ni fichier', () {
    const List<String> forbidden = <String>[
      'package:drift',
      'package:shared_preferences',
      'package:sqflite',
      'package:hive',
      'package:isar',
      'package:path_provider',
      'package:flutter_secure_storage',
      'dart:io',
    ];
    final List<File> sources = Directory('lib/features/auth')
        .listSync(recursive: true)
        .whereType<File>()
        .where((File file) => file.path.endsWith('.dart'))
        .toList();
    expect(sources, isNotEmpty);
    final RegExp importLine = RegExp(r'''^\s*(?:import|export)\s+['"]([^'"]+)['"]''', multiLine: true);
    for (final File file in sources) {
      for (final RegExpMatch match in importLine.allMatches(file.readAsStringSync())) {
        final String target = match.group(1)!;
        for (final String name in forbidden) {
          expect(
            target.startsWith(name),
            isFalse,
            reason: '${file.path} importe $target : la connexion ne stocke rien sur l’appareil',
          );
        }
      }
    }
  });
}
