import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Preuve que la note n'entre jamais dans la file locale et ne laisse aucune trace (proposition
/// 62 du design, choix 2 : sans réseau, rien n'est gardé ; ni note, ni commentaire, ni clé dans
/// un stockage, une file, un journal ou un rapport d'erreur). Le test lit le code du dossier
/// `lib/features/rating/` : un accès à la file des actions, au stockage local ou à un journal y
/// ferait échouer le test.
void main() {
  final Directory folder = Directory('lib/features/rating');

  /// Code de chaque fichier, sans les lignes de commentaire.
  Map<String, String> sources() => <String, String>{
    for (final FileSystemEntity entity in folder.listSync())
      if (entity is File && entity.path.endsWith('.dart') && !entity.path.endsWith('.g.dart'))
        entity.path: entity
            .readAsLinesSync()
            .where((String line) => !line.trimLeft().startsWith('//'))
            .join('\n'),
  };

  String source(String name) => sources().entries
      .firstWhere((MapEntry<String, String> e) => e.key.endsWith(name))
      .value;

  test('le dossier de la note existe et se lit', () {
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
      'localDatabasesProvider',
      'dart:io',
      'print(',
      'debugPrint',
      'developer.log',
      'dart:developer',
      'Logger',
      'FlutterError',
      'reportError',
      'recordError',
      'Sentry',
      'Crashlytics',
      'GoRouter',
      'context.go',
      'context.push',
      'extra:',
    ];
    sources().forEach((String path, String code) {
      for (final String token in forbidden) {
        expect(code.contains(token), isFalse, reason: '$path contient « $token »');
      }
    });
  });

  test('le corps de la demande ne porte que la course, la note et le commentaire', () {
    final String gateway = source('rate_gateway.dart');
    expect(gateway, contains("'rideId': rideId"));
    expect(gateway, contains("'score': score"));
    expect(gateway, contains("if (comment != null) 'comment': comment"));
    expect(gateway.contains('position'), isFalse);
    expect(gateway.contains('occurredAt'), isFalse);
    expect(gateway.contains('createdAt'), isFalse);
  });

  test('le fournisseur est libéré avec l\'écran : ni note, ni commentaire, ni clé ne survivent', () {
    final String controller = source('rate_controller.dart');
    expect(controller, contains('NotifierProvider.autoDispose'));
    expect(controller.contains('keepAlive'), isFalse);
  });

  test('aucune note ni aucun commentaire dans une exception ou une représentation textuelle', () {
    final String state = source('rate_state.dart');
    expect(state, contains("'RateState(phase: \${phase.name})'"));
    final String controller = source('rate_controller.dart');
    expect(controller.contains('throw '), isFalse);
    expect(controller.contains('toString'), isFalse);
  });

  test('la clé d\'idempotence n\'est écrite nulle part : un champ du contrôleur, rien d\'autre', () {
    final String controller = source('rate_controller.dart');
    expect(RegExp('IdempotencyKey\\.generate\\(\\)').allMatches(controller), hasLength(1));
    expect(controller, contains('String? _key;'));
    // Ni l'écran ni l'état ne portent la clé.
    expect(source('rate_state.dart').toLowerCase().contains('idempotency'), isFalse);
    expect(source('rate_view.dart').toLowerCase().contains('idempotency'), isFalse);
  });

  test('les textes de la note ne promettent ni envoi différé ni suite', () {
    final Map<String, Object?> arb =
        jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
    final Iterable<MapEntry<String, Object?>> rateTexts = arb.entries.where(
      (MapEntry<String, Object?> e) => e.key.startsWith('rate') && e.value is String,
    );
    expect(rateTexts, isNotEmpty);
    for (final MapEntry<String, Object?> entry in rateTexts) {
      final String text = (entry.value! as String).toLowerCase();
      expect(text.contains('seront envoyées'), isFalse, reason: entry.key);
      expect(text.contains('au retour du réseau, votre note'), isFalse, reason: entry.key);
      // Seul l'avertissement du commentaire parle du chauffeur ; aucun texte ne parle de sa
      // moyenne ni d'une suite.
      if (entry.key != 'rateCommentNotice') {
        expect(text.contains('chauffeur'), isFalse, reason: entry.key);
      }
      expect(text.contains('moyenne'), isFalse, reason: entry.key);
    }
  });
}
