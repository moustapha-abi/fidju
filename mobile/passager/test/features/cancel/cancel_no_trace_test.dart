import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Preuve que l'annulation n'entre jamais dans la file locale et ne laisse aucune trace
/// (ADR 0084 : sans réseau, rien n'est gardé ; ni motif, ni identifiant, ni position dans
/// un journal). Le test lit le code du dossier `lib/features/cancel/` : un accès à la file
/// des actions, au stockage local ou à un journal y ferait échouer le test.
void main() {
  final Directory folder = Directory('lib/features/cancel');

  /// Code de chaque fichier, sans les lignes de commentaire.
  Map<String, String> sources() => <String, String>{
    for (final FileSystemEntity entity in folder.listSync())
      if (entity is File && entity.path.endsWith('.dart') && !entity.path.endsWith('.g.dart'))
        entity.path: entity
            .readAsLinesSync()
            .where((String line) => !line.trimLeft().startsWith('//'))
            .join('\n'),
  };

  test('le dossier de l\'annulation existe et se lit', () {
    expect(sources(), isNotEmpty);
  });

  test('aucun accès à la file locale, au stockage ou à un journal', () {
    const List<String> forbidden = <String>[
      'OutboxRepository',
      'outboxRepositoryProvider',
      'outboxApiClientProvider',
      'OutboxDatabase',
      'outbox',
      'enqueue',
      'drift',
      'sqlite',
      'shared_preferences',
      'SharedPreferences',
      'flutter_secure_storage',
      'path_provider',
      'dart:io',
      'print(',
      'debugPrint',
      'developer.log',
      'dart:developer',
      'Logger',
      'LocationSettings',
      'Geolocator',
    ];
    sources().forEach((String path, String code) {
      for (final String token in forbidden) {
        expect(code.contains(token), isFalse, reason: '$path contient « $token »');
      }
    });
  });

  test('le corps de la demande ne porte que le motif', () {
    final String gateway = sources().entries
        .firstWhere((MapEntry<String, String> e) => e.key.endsWith('cancel_gateway.dart'))
        .value;
    expect(gateway, contains("<String, Object>{'reason': reason}"));
    expect(gateway.contains('position'), isFalse);
    expect(gateway.contains('occurredAt'), isFalse);
  });

  test('les textes de l\'annulation ne promettent pas un envoi différé', () {
    final Map<String, Object?> arb =
        jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
    final Iterable<MapEntry<String, Object?>> cancelTexts = arb.entries.where(
      (MapEntry<String, Object?> e) => e.key.startsWith('cancel') && e.value is String,
    );
    expect(cancelTexts, isNotEmpty);
    for (final MapEntry<String, Object?> entry in cancelTexts) {
      final String text = (entry.value! as String).toLowerCase();
      expect(text.contains('seront envoyées'), isFalse, reason: entry.key);
      expect(text.contains('frais'), isFalse, reason: entry.key);
      expect(text.contains('remboursement'), isFalse, reason: entry.key);
    }
    final String all = arb.values.whereType<String>().join('\n');
    expect(all.contains('Vos actions seront envoyées'), isFalse);
  });
}
