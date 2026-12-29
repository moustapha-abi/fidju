import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:http/http.dart' as http;

import '../data/local/local_databases.dart';
import '../features/auth/auth_providers.dart';
import '../features/auth/driver_auth_config.dart';
import '../features/auth/tablet_token_client.dart';
import '../features/hailed/hailed_gateway.dart' show hailedLocationReaderProvider;
import '../features/offer/offer_controller.dart' show offerSessionEpochProvider;
import '../features/offer/offer_live.dart';
import '../features/service/identity/connected_driver_store.dart'
    show connectedDriverStoreProvider, secureConnectedDriverStore;
import '../features/service/service_to_settle_store.dart'
    show secureServiceToSettleStore, serviceToSettleStoreProvider;
import '../features/tracking/driver_position_config.dart';
import '../features/tracking/tracking_providers.dart'
    show trackingConfigRefreshIntervalProvider, trackingLocationReaderProvider;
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
/// [chauffeurOutboxConfig] et le compte courant de la session du socle.
///
/// Positions du chauffeur : [positionConfig] (réglage de compilation, `DriverPositionConfig`).
/// Éteint (défaut) : le suivi reste à l'arrêt (`trackingConfigRefreshIntervalProvider` absent)
/// et la course hélée n'a pas de lecteur (`hailedLocationReaderProvider` absent) : aucune
/// position ni autorisation demandée, mesurée, gardée ni envoyée (ADR 0087, C34). Allumé : les
/// deux fournisseurs sont donnés, et la course hélée lit la position par le même lecteur
/// que le suivi (`trackingLocationReaderProvider`). Même alors, seul le suivi ne mesure rien sans
/// service ouvert (ADR 0065) ni sans cadences du cœur ; la course hélée lit la position à chaque
/// geste du chauffeur, sans garde de service (le cœur refuse la création sans service ouvert,
/// `409 NO_OPEN_SHIFT`). Éteint, `TrackingHost` vide la file des positions gardées par une
/// version allumée (`positionQueueCleanupProvider`).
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
  DriverPositionConfig positionConfig = DriverPositionConfig.off,
  http.Client? keycloakHttpClient,
  List<Override> extraOverrides = const <Override>[],
}) => <Override>[
      ...localDatabasesOverrides(databases),
      outboxConfigProvider.overrideWithValue(chauffeurOutboxConfig),
      // Une action n'est envoyée que sous la session de son auteur (ADR 0014, point 7).
      currentUserSourceProvider.overrideWith((Ref ref) => ref.watch(sessionCurrentUserSourceProvider)),
      // Jetons dans le même stockage que la clé de la base : sans effacement sur erreur du Keystore.
      tokenStoreProvider.overrideWith((Ref ref) => SecureTokenStore(ref.watch(chauffeurSecureStoreProvider))),
      // Service fermé ailleurs à solder : identifiant et compte, gardés dans le même stockage que les jetons.
      serviceToSettleStoreProvider.overrideWith(secureServiceToSettleStore),
      // Nom du chauffeur connecté (« Prénom N. ») : même stockage, effacé à la fin de session.
      connectedDriverStoreProvider.overrideWith(secureConnectedDriverStore),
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
      ...positionOverrides(positionConfig),
      ...extraOverrides,
    ];

/// Fournisseurs des positions du chauffeur : aucun quand elles sont éteintes (le suivi reste
/// à l'arrêt et la course hélée sans lecteur, comportement de `main` avant ce réglage), les
/// deux quand elles sont allumées.
List<Override> positionOverrides(DriverPositionConfig config) {
  final Duration? refreshInterval = config.configRefreshInterval;
  if (refreshInterval == null) return const <Override>[];
  return <Override>[
    trackingConfigRefreshIntervalProvider.overrideWithValue(refreshInterval),
    // Même lecteur que le suivi : un seul objet, remplaçable en test à un seul endroit.
    hailedLocationReaderProvider.overrideWith((Ref ref) => ref.watch(trackingLocationReaderProvider)),
  ];
}
