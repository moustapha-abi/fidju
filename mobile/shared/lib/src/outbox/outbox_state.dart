import 'dart:async';

import 'package:riverpod_annotation/riverpod_annotation.dart';

import 'outbox_providers.dart';
import 'outbox_types.dart';

part 'outbox_state.g.dart';

/// Nombres affichés par le bandeau hors ligne.
class OutboxStatus {
  const OutboxStatus({required this.pending, required this.refused});

  /// Actions en attente d'envoi (isolées exclues).
  final int pending;

  /// Actions refusées définitivement par le cœur depuis le démarrage de l'app
  /// ou le dernier [OutboxState.acknowledgeRefused].
  final int refused;

  OutboxStatus copyWith({int? pending, int? refused}) =>
      OutboxStatus(pending: pending ?? this.pending, refused: refused ?? this.refused);
}

/// État de la file locale pour l'interface (ADR 0014, point 4).
@riverpod
class OutboxState extends _$OutboxState {
  @override
  Future<OutboxStatus> build() async {
    final repository = ref.watch(outboxRepositoryProvider);
    final int initial = await repository.pendingCount();

    final StreamSubscription<int> pending = repository.watchPendingCount().listen((int count) {
      final OutboxStatus? current = state.value;
      state = AsyncData<OutboxStatus>(
        (current ?? OutboxStatus(pending: count, refused: 0)).copyWith(pending: count),
      );
    });
    final StreamSubscription<OutboxOutcome> outcomes = repository.outcomes.listen((OutboxOutcome outcome) {
      if (outcome.result is! Rejected) return;
      final OutboxStatus? current = state.value;
      if (current != null) state = AsyncData<OutboxStatus>(current.copyWith(refused: current.refused + 1));
    });
    ref.onDispose(() {
      unawaited(pending.cancel());
      unawaited(outcomes.cancel());
    });
    return OutboxStatus(pending: initial, refused: 0);
  }

  /// Remet à zéro le compte des actions refusées une fois l'information lue.
  void acknowledgeRefused() {
    final OutboxStatus? current = state.value;
    if (current != null) state = AsyncData<OutboxStatus>(current.copyWith(refused: 0));
  }
}
