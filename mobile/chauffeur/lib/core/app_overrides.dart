import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:http/http.dart' as http;

import '../features/auth/auth_providers.dart';
import '../features/auth/driver_auth_config.dart';
import '../features/auth/tablet_token_client.dart';
import 'api_providers.dart';

/// Surcharges de la racine de l'app, communes à `main()` et au test d'assemblage.
///
/// Reste à brancher (parties suivantes de L1-MOB-00f) : la file locale
/// (`outboxRepositoryProvider`, `outboxConfigProvider`, base chiffrée), le
/// direct (STOMP) et les paramètres du suivi.
///
/// [keycloakHttpClient] : transport des appels à Keycloak (doublure en test ;
/// celui du système par défaut).
List<Override> chauffeurAppOverrides({
  required DriverAuthConfig authConfig,
  required ApiConfig apiConfig,
  http.Client? keycloakHttpClient,
}) => <Override>[
      driverAuthConfigProvider.overrideWithValue(authConfig),
      apiConfigProvider.overrideWithValue(apiConfig),
      userScopeListenersProvider.overrideWith((Ref ref) => ref.watch(chauffeurUserScopeListeners)),
      // Le client d'API du socle (file locale, passerelles) joint le jeton de la session.
      outboxApiClientProvider.overrideWith((Ref ref) => ref.watch(apiClientProvider)),
      tokenRefresherProvider.overrideWith((Ref ref) {
        final TabletTokenRefresher refresher = TabletTokenRefresher(
          config: ref.watch(driverAuthConfigProvider),
          signer: ref.watch(clientAssertionSignerProvider),
          httpClient: keycloakHttpClient,
        );
        ref.onDispose(refresher.close);
        return refresher;
      }),
      sessionEnderProvider.overrideWith((Ref ref) {
        final TabletSessionEnder ender = TabletSessionEnder(
          config: ref.watch(driverAuthConfigProvider),
          signer: ref.watch(clientAssertionSignerProvider),
          httpClient: keycloakHttpClient,
        );
        ref.onDispose(ender.close);
        return ender;
      }),
    ];
