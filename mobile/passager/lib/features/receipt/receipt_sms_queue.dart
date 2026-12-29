import 'package:fidju_shared/fidju_shared.dart';

import 'receipt_sms_sender.dart';

/// Demande du reçu par la file locale (ADR 0014, point 4) : elle y est enregistrée avec sa clé
/// d'idempotence AVANT tout envoi, puis renvoyée avec cette même clé jusqu'à une réponse
/// définitive, un `429` compris (`OutboxConfig.finalOnRateLimit`). La file ne garde que le
/// chemin (identifiant de la course) : ni numéro, ni reçu.
class OutboxReceiptSmsSender implements ReceiptSmsSender {
  const OutboxReceiptSmsSender(this.outbox);

  final OutboxRepository outbox;

  static const ApiOperation _operation = ApiOperation.sendRideReceiptSms;

  @override
  Future<ReceiptSmsResult> send(String rideId) async {
    final String path = receiptSmsPath(rideId);
    try {
      // Demande déjà gardée pour cette course : retrouvée, jamais recréée.
      final String? existing = await outbox.pendingKeyFor(_operation, path: path);
      if (existing != null) return ReceiptSmsKept(existing, await _waitOf(existing));
      final EnqueueResult result = await outbox.enqueue(operation: _operation, path: path);
      return switch (result) {
        Sent(:final ApiResponse response) => receiptSmsAccepted(response),
        Rejected(:final ApiProblem problem) => ReceiptSmsRefused(receiptSmsFailure(problem)),
        Queued(:final String? idempotencyKey) =>
          idempotencyKey == null
              ? const ReceiptSmsRefused(ReceiptSmsFailure.unavailable)
              : ReceiptSmsKept(idempotencyKey, await _waitOf(idempotencyKey)),
      };
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const ReceiptSmsRefused(ReceiptSmsFailure.session);
    } on Object {
      return const ReceiptSmsRefused(ReceiptSmsFailure.unavailable);
    }
  }

  Future<ReceiptSmsWait> _waitOf(String key) async {
    for (final OutboxPendingAction action in await outbox.pendingActions()) {
      if (action.idempotencyKey == key) return _wait(action);
    }
    return ReceiptSmsWait.pending;
  }

  static ReceiptSmsWait _wait(OutboxPendingAction action) => switch (action.lastErrorCode) {
    'NETWORK' => ReceiptSmsWait.offline,
    _ => ReceiptSmsWait.pending,
  };

  @override
  Stream<ReceiptSmsKept?> watch(String rideId) {
    final String path = receiptSmsPath(rideId);
    return outbox.watchPendingActions().map((List<OutboxPendingAction> actions) {
      for (final OutboxPendingAction action in actions) {
        if (action.method == _operation.method && action.path == path) {
          return ReceiptSmsKept(action.idempotencyKey, _wait(action));
        }
      }
      return null;
    });
  }

  /// Résultats de toute la file : l'appelant retient ceux de sa clé.
  @override
  Stream<ReceiptSmsOutcome> get outcomes => outbox.outcomes.expand<ReceiptSmsOutcome>(
    (OutboxOutcome outcome) => switch (outcome.result) {
      Sent(:final ApiResponse response) => <ReceiptSmsOutcome>[
        (idempotencyKey: outcome.idempotencyKey, result: receiptSmsAccepted(response)),
      ],
      Rejected(:final ApiProblem problem) => <ReceiptSmsOutcome>[
        (
          idempotencyKey: outcome.idempotencyKey,
          result: ReceiptSmsRefused(receiptSmsFailure(problem)),
        ),
      ],
      Queued() => const <ReceiptSmsOutcome>[],
    },
  );
}
