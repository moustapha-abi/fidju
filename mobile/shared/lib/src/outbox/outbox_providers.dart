import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../api/api_client.dart';
import 'connectivity_network_status.dart';
import 'outbox_database.dart';
import 'outbox_processor.dart';
import 'outbox_repository.dart';
import 'outbox_runner.dart';
import 'outbox_store.dart';
import 'outbox_types.dart';

/// Dépendances techniques de la file, remplaçables en test (`overrides`).
/// Celles qui dépendent de l'app ou de la session lèvent tant qu'elles ne sont
/// pas fournies.

/// Base locale : l'app fournit l'exécuteur SQLite (mission 6).
final Provider<OutboxDatabase> outboxDatabaseProvider = Provider<OutboxDatabase>(
  (Ref ref) => throw UnimplementedError('outboxDatabaseProvider doit être fourni par l\'app'),
);

/// Client d'API qui joint le jeton de la session courante.
final Provider<ApiClient> outboxApiClientProvider = Provider<ApiClient>(
  (Ref ref) => throw UnimplementedError('outboxApiClientProvider doit être fourni par l\'app'),
);

/// Utilisateur de la session courante (session et jetons, mission 5).
final Provider<CurrentUserSource> currentUserSourceProvider = Provider<CurrentUserSource>(
  (Ref ref) => throw UnimplementedError('currentUserSourceProvider doit être fourni par l\'app'),
);

/// Paramètres de la file : aucune valeur de production dans le paquet.
final Provider<OutboxConfig> outboxConfigProvider = Provider<OutboxConfig>(
  (Ref ref) => throw UnimplementedError('outboxConfigProvider doit être fourni par l\'app'),
);

final Provider<NetworkStatus> networkStatusProvider = Provider<NetworkStatus>(
  (Ref ref) => ConnectivityNetworkStatus(),
);

/// Horloge, remplaçable par une horloge fixe en test.
final Provider<DateTime Function()> outboxClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

final Provider<OutboxStore> outboxStoreProvider = Provider<OutboxStore>(
  (Ref ref) => OutboxStore(ref.watch(outboxDatabaseProvider)),
);

final Provider<OutboxProcessor> outboxProcessorProvider = Provider<OutboxProcessor>((Ref ref) {
  final OutboxProcessor processor = OutboxProcessor(
    store: ref.watch(outboxStoreProvider),
    client: ref.watch(outboxApiClientProvider),
    users: ref.watch(currentUserSourceProvider),
    config: ref.watch(outboxConfigProvider),
    now: ref.watch(outboxClockProvider),
  );
  ref.onDispose(processor.dispose);
  return processor;
});

final Provider<OutboxRepository> outboxRepositoryProvider = Provider<OutboxRepository>(
  (Ref ref) => OutboxRepository(
    store: ref.watch(outboxStoreProvider),
    processor: ref.watch(outboxProcessorProvider),
    users: ref.watch(currentUserSourceProvider),
    now: ref.watch(outboxClockProvider),
  ),
);

/// Relance de la file (démarrage, retour du réseau, cycles réguliers) : à lire
/// une fois au démarrage de l'app (`ref.watch`).
final Provider<OutboxRunner> outboxRunnerProvider = Provider<OutboxRunner>((Ref ref) {
  final OutboxRunner runner = OutboxRunner(
    repository: ref.watch(outboxRepositoryProvider),
    network: ref.watch(networkStatusProvider),
    config: ref.watch(outboxConfigProvider),
  )..start();
  ref.onDispose(runner.dispose);
  return runner;
});
