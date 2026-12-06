import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../service/service_scope_listener.dart';
import 'driver_auth_config.dart';
import 'driver_login_failure.dart';
import 'login_web_view.dart';
import 'network_probe.dart';
import 'secure_screen.dart';
import 'web_session_cleaner.dart';

/// Configuration de la connexion : fournie par `main()` après lecture de
/// `--dart-define` (une valeur invalide arrête l'app avant `runApp`).
final Provider<DriverAuthConfig> driverAuthConfigProvider = Provider<DriverAuthConfig>(
  (Ref ref) => throw StateError('driverAuthConfigProvider doit être fourni par main().'),
);

/// Échange du code : l'implémentation réelle signe l'assertion avec la clé du
/// Keystore (ADR 0040), hors de cette mission. **Sans elle, aucune connexion
/// n'aboutit** : l'app ne peut pas être diffusée avant qu'elle soit fournie.
final Provider<TabletCodeExchanger> tabletCodeExchangerProvider = Provider<TabletCodeExchanger>(
  (Ref ref) => const _UnconfiguredCodeExchanger(),
);

final Provider<WebSessionCleaner> webSessionCleanerProvider = Provider<WebSessionCleaner>(
  (Ref ref) => const WebViewSessionCleaner(),
);

final Provider<NetworkProbe> networkProbeProvider = Provider<NetworkProbe>(
  (Ref ref) => const DnsNetworkProbe(timeout: Duration(seconds: 5)),
);

final Provider<SecureScreen> secureScreenProvider = Provider<SecureScreen>(
  (Ref ref) => const MethodChannelSecureScreen(),
);

/// Fabrique de la vue web, remplaçable en test (la page de Keycloak n'existe pas
/// dans les tests de widget).
final Provider<LoginWebViewBuilder> loginWebViewBuilderProvider = Provider<LoginWebViewBuilder>(
  (Ref ref) => buildLoginWebView,
);

class _UnconfiguredCodeExchanger implements TabletCodeExchanger {
  const _UnconfiguredCodeExchanger();

  @override
  Future<SessionGrant> exchange({
    required String code,
    required String codeVerifier,
    required Uri redirectUri,
  }) => Future<SessionGrant>.error(const DriverLoginException(DriverLoginFailure.serverError));
}

/// Écouteurs des changements de session pour l'app chauffeur : effacement de la
/// session web à chaque déconnexion et à chaque fin de session. La file locale
/// (mission 4) s'ajoute à cette liste quand elle est branchée.
final Provider<List<UserScopeListener>> chauffeurUserScopeListeners = Provider<List<UserScopeListener>>(
  (Ref ref) => <UserScopeListener>[
    WebSessionScopeListener(ref.watch(webSessionCleanerProvider)),
    ServiceScopeListener(ref),
  ],
);
