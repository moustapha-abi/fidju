import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Accès de l'écran « En attente d'envoi » à la file locale. Lecture et relance
/// seulement : aucune action ne se supprime depuis l'écran. Remplaçable en test
/// ([queueGatewayProvider]).
abstract interface class QueueGateway {
  /// Actions gardées du compte courant : la liste aussitôt, puis à chaque changement.
  Stream<List<OutboxPendingAction>> watchPending();

  /// Résultats définitifs des actions (envoyée ou refusée).
  Stream<OutboxOutcome> get outcomes;

  /// Geste du chauffeur : relance l'envoi de la file sans attendre aucun délai, `Retry-After`
  /// du cœur compris (même clé, donc aucun doublon), et rend les
  /// résultats définitifs obtenus. Ne lève pas pour une coupure : les actions restent
  /// en file.
  Future<List<OutboxOutcome>> retry();
}

/// [QueueGateway] du socle : file locale de la session.
class OutboxQueueGateway implements QueueGateway {
  const OutboxQueueGateway(this._outbox);

  final OutboxRepository _outbox;

  @override
  Stream<List<OutboxPendingAction>> watchPending() => _outbox.watchPendingActions();

  @override
  Stream<OutboxOutcome> get outcomes => _outbox.outcomes;

  @override
  Future<List<OutboxOutcome>> retry() => _outbox.process(force: true);
}

/// File locale lue par l'écran. Elle s'appuie sur les dépendances du socle
/// (`outboxRepositoryProvider`) que l'app fournit ; les tests remplacent ce provider.
final Provider<QueueGateway> queueGatewayProvider = Provider<QueueGateway>(
  (Ref ref) => OutboxQueueGateway(ref.watch(outboxRepositoryProvider)),
);
