import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import '../../core/outbox_wiring.dart';
import '../service/service_scope_listener.dart';
import 'driver_auth_config.dart';
import 'driver_login_failure.dart';
import 'login_web_view.dart';
import 'network_probe.dart';
import 'secure_screen.dart';
import 'tablet_token_client.dart';
import 'web_session_cleaner.dart';

/// Configuration de la connexion : fournie par `main()` après lecture de
/// `--dart-define` (une valeur invalide arrête l'app avant `runApp`).
final Provider<DriverAuthConfig> driverAuthConfigProvider = Provider<DriverAuthConfig>(
  (Ref ref) => throw StateError('driverAuthConfigProvider doit être fourni par main().'),
);

/// Échange du code sur le client confidentiel de la tablette : assertion
/// signée par la clé du Keystore, aucun secret client (ADR 0040).
final Provider<TabletCodeExchanger> tabletCodeExchangerProvider = Provider<TabletCodeExchanger>((Ref ref) {
  final TabletKeycloakCodeExchanger exchanger = TabletKeycloakCodeExchanger(
    config: ref.watch(driverAuthConfigProvider),
    signer: ref.watch(clientAssertionSignerProvider),
  );
  ref.onDispose(exchanger.close);
  return exchanger;
});

/// Appelé après chaque connexion réussie (session ouverte par l'échange du code). Sans
/// effet par défaut ; la compilation de recette y branche le contrôle de l'empreinte de la clé
/// (ADR 0087). Ne doit jamais lever : un échec ne gêne pas la connexion.
final Provider<Future<void> Function()> signedInHookProvider = Provider<Future<void> Function()>(
  (Ref ref) =>
      () async {},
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

/// Écouteurs des changements de session pour l'app chauffeur : effacement de la
/// session web à chaque déconnexion et à chaque fin de session, état en mémoire des écrans
/// et file locale (purge au changement de compte, mise à l'écart à l'expiration).
final Provider<List<UserScopeListener>> chauffeurUserScopeListeners = Provider<List<UserScopeListener>>(
  (Ref ref) => <UserScopeListener>[
    // La file d'abord : les actions du compte précédent sont purgées ou mises à l'écart avant
    // que la vue web soit effacée et que les écrans relisent leur état. Les deux autres
    // écouteurs ne dépendent pas de l'ordre entre eux ni de celui de la file.
    OutboxUserScopeListener(ref),
    WebSessionScopeListener(ref.watch(webSessionCleanerProvider)),
    ServiceScopeListener(ref),
  ],
);
