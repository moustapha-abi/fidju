import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:http/http.dart' as http;

import '../data/local/local_databases.dart';
import '../features/auth/auth_providers.dart';
import '../features/auth/driver_auth_config.dart';
import '../features/auth/tablet_token_client.dart';
import '../features/offer/offer_controller.dart' show offerSessionEpochProvider;
import '../features/offer/offer_live.dart';
import 'api_providers.dart';
import 'outbox_config.dart';
import 'secure_store.dart';

/// Surcharges de la racine de l'app, communes à `main()` et au test d'assemblage.
///
/// Direct des propositions de course : branché par [driverLiveOverrides] quand l'adresse du
/// cœur autorise l'envoi d'un jeton (`ApiConfig.allowsCredentials`, même règle que
/// `stompUrlFor`). Sinon aucun client STOMP : l'app démarre et se replie sur le rattrapage
/// REST, sans jeton en clair. Le cœur publiera `DISPATCH_OFFER` et `DISPATCH_OFFER_CLOSED`
/// avec l'issue #619 (en cours) ; sans ces messages, le rattrapage REST reste la seule source.
///
/// File locale : [databases] (bases chiffrées déjà ouvertes, voir `LocalDatabaseGate`)
/// fournit la base des actions et celle des positions ; la file lit les réglages de
/// [chauffeurOutboxConfig] et le compte courant de la session du socle. Le suivi des
/// positions n'est PAS branché (`trackingConfigRefreshIntervalProvider` reste absent) :
/// aucune position n'est mesurée ni envoyée (ADR 0087, C34).
///
/// [keycloakHttpClient] : transport des appels à Keycloak (doublure en test ;
/// celui du système par défaut).
///
/// [extraOverrides] : surcharges ajoutées en dernier, dans le même `ProviderScope` (un seul
/// niveau). Vides hors recette ; la compilation de recette y passe le mode recette et le
/// contrôle de la clé (ADR 0087).
List<Override> chauffeurAppOverrides({
  required DriverAuthConfig authConfig,
  required ApiConfig apiConfig,
  required LocalDatabases databases,
  http.Client? keycloakHttpClient,
  List<Override> extraOverrides = const <Override>[],
}) => <Override>[
      ...localDatabasesOverrides(databases),
      outboxConfigProvider.overrideWithValue(chauffeurOutboxConfig),
      // Une action n'est envoyée que sous la session de son auteur (ADR 0014, point 7).
      currentUserSourceProvider.overrideWith((Ref ref) => ref.watch(sessionCurrentUserSourceProvider)),
      // Jetons dans le même stockage que la clé de la base : sans effacement sur erreur du Keystore.
      tokenStoreProvider.overrideWith((Ref ref) => SecureTokenStore(ref.watch(chauffeurSecureStoreProvider))),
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
      if (apiConfig.allowsCredentials) ...driverLiveOverrides(apiConfig),
      sessionEnderProvider.overrideWith((Ref ref) {
        final TabletSessionEnder ender = TabletSessionEnder(
          config: ref.watch(driverAuthConfigProvider),
          signer: ref.watch(clientAssertionSignerProvider),
          httpClient: keycloakHttpClient,
        );
        ref.onDispose(ender.close);
        return ender;
      }),
      // Une réponse d'envoi arrivée après un changement de session n'est jamais appliquée.
      offerSessionEpochProvider.overrideWith((Ref ref) {
        final SessionController session = ref.read(sessionControllerProvider.notifier);
        return () => session.sessionEpoch;
      }),
      ...extraOverrides,
    ];
