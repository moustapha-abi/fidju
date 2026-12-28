import 'package:firebase_core/firebase_core.dart';
import 'package:firebase_messaging/firebase_messaging.dart';
import 'package:flutter/foundation.dart';

import 'push_token_source.dart';

/// Valeurs Firebase lues par `--dart-define` (voir `mobile/passager/README.md`). Aucune
/// valeur n'est écrite dans le dépôt, qui ne contient ni `google-services.json` ni
/// `GoogleService-Info.plist`.
class FirebaseDefines {
  const FirebaseDefines({
    this.projectId = '',
    this.messagingSenderId = '',
    this.androidApiKey = '',
    this.androidAppId = '',
    this.iosApiKey = '',
    this.iosAppId = '',
  });

  static const FirebaseDefines fromEnvironment = FirebaseDefines(
    projectId: String.fromEnvironment('FIDJU_FIREBASE_PROJECT_ID'),
    messagingSenderId: String.fromEnvironment('FIDJU_FIREBASE_MESSAGING_SENDER_ID'),
    androidApiKey: String.fromEnvironment('FIDJU_FIREBASE_ANDROID_API_KEY'),
    androidAppId: String.fromEnvironment('FIDJU_FIREBASE_ANDROID_APP_ID'),
    iosApiKey: String.fromEnvironment('FIDJU_FIREBASE_IOS_API_KEY'),
    iosAppId: String.fromEnvironment('FIDJU_FIREBASE_IOS_APP_ID'),
  );

  /// Identifiant du paquet iOS de l'app (`project.pbxproj`).
  static const String iosBundleId = 'sn.fidju.passager';

  final String projectId;
  final String messagingSenderId;
  final String androidApiKey;
  final String androidAppId;
  final String iosApiKey;
  final String iosAppId;

  /// Options de [platform], ou `null` s'il manque une seule valeur.
  FirebaseOptions? optionsFor(PushPlatform platform) {
    final bool ios = platform == PushPlatform.ios;
    final String apiKey = ios ? iosApiKey : androidApiKey;
    final String appId = ios ? iosAppId : androidAppId;
    if (projectId.isEmpty || messagingSenderId.isEmpty || apiKey.isEmpty || appId.isEmpty) {
      return null;
    }
    return FirebaseOptions(
      apiKey: apiKey,
      appId: appId,
      messagingSenderId: messagingSenderId,
      projectId: projectId,
      iosBundleId: ios ? iosBundleId : null,
    );
  }
}

/// Autorisation de l'app d'après celle de Firebase : accordée si `authorized` ou
/// `provisional` (iOS, notifications discrètes).
PushPermission pushPermissionFrom(AuthorizationStatus status) {
  if (status == AuthorizationStatus.authorized || status == AuthorizationStatus.provisional) {
    return PushPermission.granted;
  }
  if (status == AuthorizationStatus.notDetermined) return PushPermission.notDetermined;
  return PushPermission.denied;
}

/// [PushTokenSource] sur Firebase Cloud Messaging.
class FirebasePushTokenSource implements PushTokenSource {
  FirebasePushTokenSource(this.platform, [FirebaseMessaging? messaging])
    : _messaging = messaging ?? FirebaseMessaging.instance;

  @override
  final PushPlatform platform;

  final FirebaseMessaging _messaging;

  @override
  Future<PushPermission> permissionStatus() async =>
      pushPermissionFrom((await _messaging.getNotificationSettings()).authorizationStatus);

  @override
  Future<void> requestPermission() async {
    await _messaging.requestPermission();
  }

  @override
  Future<String?> token() => _messaging.getToken();

  @override
  Stream<String> get tokenRefreshes => _messaging.onTokenRefresh;

  @override
  Future<void> deleteToken() => _messaging.deleteToken();
}

/// Démarre Firebase avec les options données. Remplaçable en test.
typedef FirebaseStarter = Future<void> Function(FirebaseOptions options);

Future<void> _startFirebase(FirebaseOptions options) async {
  await Firebase.initializeApp(options: options);
}

/// Source du jeton push de cette compilation : Firebase si toutes les valeurs de la
/// plateforme sont fournies et que Firebase démarre, sinon la source inactive. Ne lève
/// jamais : l'app démarre sans notifications plutôt que pas du tout.
Future<PushTokenSource> createPushTokenSource({
  FirebaseDefines defines = FirebaseDefines.fromEnvironment,
  TargetPlatform? target,
  FirebaseStarter start = _startFirebase,
  PushTokenSource Function(PushPlatform platform) create = FirebasePushTokenSource.new,
}) async {
  final PushPlatform? platform = switch (target ?? defaultTargetPlatform) {
    TargetPlatform.android => PushPlatform.android,
    TargetPlatform.iOS => PushPlatform.ios,
    _ => null,
  };
  if (platform == null) return const DisabledPushTokenSource();
  final FirebaseOptions? options = defines.optionsFor(platform);
  if (options == null) return const DisabledPushTokenSource();
  try {
    await start(options);
    return create(platform);
  } on Object {
    // L'erreur peut citer la configuration : ni gardée ni journalisée.
    return const DisabledPushTokenSource();
  }
}
