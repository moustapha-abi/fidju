import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/data/local/backup_exclusion.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const MethodChannel channel = MethodChannel(backupChannelName);
  final List<MethodCall> calls = <MethodCall>[];

  void answerWith(Future<Object?> Function(MethodCall call) handler) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (
      MethodCall call,
    ) {
      calls.add(call);
      return handler(call);
    });
  }

  setUp(calls.clear);
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  test('le canal porte le nom attendu par le code iOS', () {
    expect(backupChannelName, 'sn.fidju.passager/backup');
  });

  test('iOS : demande l\'exclusion de chaque chemin par excludeFromBackup', () async {
    answerWith((MethodCall call) async => true);
    final PlatformBackupExclusion exclusion = PlatformBackupExclusion(isIOS: true);

    expect(await exclusion.exclude('/support/fidju_db'), isTrue);
    expect(await exclusion.exclude('/support/fidju_db/fidju_outbox.db'), isTrue);

    expect(calls.map((MethodCall c) => c.method), everyElement('excludeFromBackup'));
    expect(calls.map((MethodCall c) => (c.arguments as Map<Object?, Object?>)['path']), <String>[
      '/support/fidju_db',
      '/support/fidju_db/fidju_outbox.db',
    ]);
  });

  test('iOS : un fichier absent rend faux', () async {
    answerWith((MethodCall call) async => false);

    expect(await PlatformBackupExclusion(isIOS: true).exclude('/support/absent'), isFalse);
  });

  test('iOS : un échec de la plateforme lève BackupExclusionException sans reprendre le chemin', () async {
    answerWith((MethodCall call) async => throw PlatformException(code: 'EXCLUDE_FAILED', message: '/secret/chemin'));

    await expectLater(
      PlatformBackupExclusion(isIOS: true).exclude('/support/fidju_db'),
      throwsA(
        isA<BackupExclusionException>().having(
          (BackupExclusionException e) => e.toString(),
          'toString',
          isNot(contains('secret')),
        ),
      ),
    );
  });

  test('iOS : un canal absent lève BackupExclusionException', () async {
    // Aucun gestionnaire installé : MissingPluginException côté Dart.
    await expectLater(
      PlatformBackupExclusion(isIOS: true).exclude('/support/fidju_db'),
      throwsA(isA<BackupExclusionException>()),
    );
  });

  test('hors iOS : aucun appel au canal, les règles du manifeste Android suffisent', () async {
    answerWith((MethodCall call) async => true);

    expect(await PlatformBackupExclusion(isIOS: false).exclude('/files/fidju_db'), isTrue);
    expect(calls, isEmpty);
  });
}
