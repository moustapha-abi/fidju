import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:firebase_core/firebase_core.dart';
import 'package:firebase_messaging/firebase_messaging.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/push/firebase_push_token_source.dart';
import 'package:passager/features/push/installation_id_store.dart';
import 'package:passager/features/push/notification_prompt_store.dart';
import 'package:passager/features/push/push_token_source.dart';

import 'push_fakes.dart';

/// Valeurs fictives : aucun projet Firebase réel.
const FirebaseDefines _defines = FirebaseDefines(
  projectId: 'projet-fictif',
  messagingSenderId: '000000000000',
  androidApiKey: 'cle-android-fictive',
  androidAppId: 'app-android-fictive',
  iosApiKey: 'cle-ios-fictive',
  iosAppId: 'app-ios-fictive',
);

void main() {
  group('source du jeton', () {
    test('compilation sans --dart-define : source inactive, Firebase non démarré', () async {
      int starts = 0;
      final PushTokenSource source = await createPushTokenSource(
        target: TargetPlatform.android,
        start: (FirebaseOptions options) async => starts++,
      );
      expect(source, isA<DisabledPushTokenSource>());
      expect(source.platform, isNull);
      expect(await source.token(), isNull);
      expect(starts, 0);
    });

    test('une valeur manquante suffit à rester inactif', () {
      const FirebaseDefines partial = FirebaseDefines(
        projectId: 'projet-fictif',
        messagingSenderId: '000000000000',
        androidApiKey: 'cle-android-fictive',
      );
      expect(partial.optionsFor(PushPlatform.android), isNull);
      expect(partial.optionsFor(PushPlatform.ios), isNull);
    });

    test('valeurs complètes : options de la plateforme', () async {
      final List<FirebaseOptions> started = <FirebaseOptions>[];
      final PushTokenSource source = await createPushTokenSource(
        defines: _defines,
        target: TargetPlatform.iOS,
        start: (FirebaseOptions options) async => started.add(options),
        create: (PushPlatform platform) => FakePushTokenSource(),
      );
      expect(source, isA<FakePushTokenSource>());
      expect(started.single.apiKey, 'cle-ios-fictive');
      expect(started.single.appId, 'app-ios-fictive');
      expect(started.single.iosBundleId, 'sn.fidju.passager');
      expect(_defines.optionsFor(PushPlatform.android)!.appId, 'app-android-fictive');
    });

    test('Firebase ne démarre pas : source inactive, sans erreur', () async {
      final PushTokenSource source = await createPushTokenSource(
        defines: _defines,
        target: TargetPlatform.android,
        start: (FirebaseOptions options) async => throw StateError('configuration refusée'),
      );
      expect(source, isA<DisabledPushTokenSource>());
    });
  });

  test('notifications autorisées seulement si « authorized » ou « provisional »', () {
    expect(pushPermissionFrom(AuthorizationStatus.authorized), PushPermission.granted);
    expect(pushPermissionFrom(AuthorizationStatus.provisional), PushPermission.granted);
    expect(pushPermissionFrom(AuthorizationStatus.denied), PushPermission.denied);
    expect(pushPermissionFrom(AuthorizationStatus.notDetermined), PushPermission.notDetermined);
  });

  test('la demande d’autorisation est retenue d’un lancement à l’autre', () async {
    final Directory dir = Directory.systemTemp.createTempSync('fidju_prompt');
    addTearDown(() => dir.deleteSync(recursive: true));
    final FileNotificationPromptStore store = FileNotificationPromptStore(() async => dir);

    expect(await store.wasAsked(), isFalse);
    await store.markAsked();
    expect(await FileNotificationPromptStore(() async => dir).wasAsked(), isTrue);
  });

  group('identifiant d’installation', () {
    late Directory dir;
    setUp(() => dir = Directory.systemTemp.createTempSync('fidju_install'));
    tearDown(() => dir.deleteSync(recursive: true));

    FileInstallationIdStore store() => FileInstallationIdStore(() async => dir);

    test('créé une fois, puis stable d’un lancement à l’autre', () async {
      expect(await store().read(), isNull);
      final String first = await store().readOrCreate();
      expect(IdempotencyKey.isValid(first), isTrue);
      expect(await store().readOrCreate(), first);
    });

    test('renouvelé à la demande, et refait si le fichier est abîmé', () async {
      final String first = await store().readOrCreate();
      final String second = await store().renew();
      expect(second, isNot(first));

      File('${dir.path}/$installationIdFileName').writeAsStringSync('abîmé');
      expect(IdempotencyKey.isValid(await store().readOrCreate()), isTrue);
    });
  });

  group('dépôt et réglages natifs', () {
    test('aucun fichier de configuration Firebase', () {
      expect(File('android/app/google-services.json').existsSync(), isFalse);
      expect(File('ios/Runner/GoogleService-Info.plist').existsSync(), isFalse);
    });

    test('jeton créé seulement à la demande, autorisation Android 13 déclarée', () {
      final String manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();
      final String plist = File('ios/Runner/Info.plist').readAsStringSync();
      expect(manifest, contains('android.permission.POST_NOTIFICATIONS'));
      expect(
        RegExp(r'firebase_messaging_auto_init_enabled"\s+android:value="false"').hasMatch(manifest),
        isTrue,
      );
      expect(
        RegExp(r'<key>FirebaseMessagingAutoInitEnabled</key>\s*<false/>').hasMatch(plist),
        isTrue,
      );
    });

    test('le code du push n’écrit aucun journal', () {
      for (final File file in Directory('lib/features/push').listSync().whereType<File>()) {
        final String source = file.readAsStringSync();
        for (final String word in <String>['print(', 'debugPrint(', 'dart:developer', 'log(']) {
          expect(source.contains(word), isFalse, reason: '${file.path} : « $word »');
        }
      }
    });

    test('main() branche la source et le retrait à la déconnexion', () {
      final String main = File('lib/main.dart').readAsStringSync();
      expect(main, contains('createPushTokenSource()'));
      expect(main, contains('pushOverrides(push)'));
    });
  });
}
