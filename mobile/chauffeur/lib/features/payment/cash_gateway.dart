import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'cash_models.dart';

/// Résultat d'une demande d'encaissement.
sealed class CashResult {
  const CashResult();
}

/// Le cœur a enregistré l'encaissement (`201`, ou réponse mémorisée rejouée).
final class CashDone extends CashResult {
  const CashDone(this.payment);

  final CashPayment payment;
}

/// Le cœur a refusé définitivement (4xx) : rien n'a été enregistré, sauf
/// [CashFailure.alreadyCompleted] (la course était déjà payée).
final class CashRefused extends CashResult {
  const CashRefused(this.failure, {this.traceId});

  final CashFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Pas de réponse du cœur (coupure, panne, attente) : l'encaissement est gardé sur
/// le téléphone et renvoyé avec sa clé d'idempotence. **La course n'est pas payée**
/// tant que le cœur ne l'a pas enregistré.
final class CashQueued extends CashResult {
  const CashQueued([this.idempotencyKey]);

  /// Clé de l'action gardée : seul son résultat concerne l'attente.
  final String? idempotencyKey;
}

/// L'état est inconnu : `201` sans paiement réussi lisible. Ni « enregistré » ni
/// « refusé » : seule une relecture de la course tranche.
final class CashUnknown extends CashResult {
  const CashUnknown();
}

/// Accès de l'écran d'encaissement au cœur. Remplaçable en test
/// ([cashGatewayProvider]). La lecture de la course passe par `RideGateway`.
abstract interface class CashGateway {
  /// Demande l'encaissement de [amountXof] pour la course [rideId] (`recordCashPayment`),
  /// sans motif d'écart. Ne lève pas pour une coupure ou un refus : ils sont rendus
  /// par [CashResult].
  Future<CashResult> record(String rideId, {required int amountXof, required DateTime occurredAt});

  /// Clé de l'encaissement de la course [rideId] encore en attente dans la file du
  /// téléphone, `null` s'il n'y en a pas (ou sans session).
  Future<String?> pendingKey(String rideId);

  /// Résultat de l'encaissement resté en file sous [idempotencyKey], rendu quand le
  /// cœur répond (retour du réseau). Le résultat d'une autre action est ignoré.
  Stream<CashResult> queuedOutcomes(String idempotencyKey, {required String rideId});
}

/// File d'envoi utilisée par [ApiCashGateway] ; la version réelle
/// ([OutboxCashTransport]) s'appuie sur le socle, les tests fournissent un faux.
abstract interface class CashTransport {
  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({required Object? body, required DateTime occurredAt});

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Clé de l'encaissement en attente de la course [rideId] pour l'utilisateur
  /// courant, `null` s'il n'y en a pas.
  Future<String?> pendingKeyForRide(String rideId);
}

/// [CashTransport] du socle : file locale de la session.
class OutboxCashTransport implements CashTransport {
  const OutboxCashTransport({required this.outbox});

  final OutboxRepository outbox;

  @override
  Future<EnqueueResult> enqueue({required Object? body, required DateTime occurredAt}) =>
      outbox.enqueue(operation: ApiOperation.recordCashPayment, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<String?> pendingKeyForRide(String rideId) => outbox.pendingKeyForBody(
    ApiOperation.recordCashPayment,
    bodyMatches: (Object? body) => body is Map<String, Object?> && body['rideId'] == rideId,
  );
}

/// Codes d'erreur de `recordCashPayment` rangés pour l'interface. Un code inconnu de
/// cette version donne [CashFailure.refused] (les clients tolèrent un code inconnu,
/// contrat `ErrorCode`).
CashFailure cashFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'PAYMENT_ALREADY_COMPLETED':
      return CashFailure.alreadyCompleted;
    case 'CASH_HANDOVER_ALREADY_VALIDATED':
      return CashFailure.handoverValidated;
    case 'CASH_DISCREPANCY_REASON_REQUIRED':
      return CashFailure.amountChanged;
    case 'RESOURCE_NOT_FOUND':
      return CashFailure.notFound;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return CashFailure.forbidden;
    case 'UNAUTHENTICATED':
      return CashFailure.sessionRequired;
  }
  return switch (problem.status) {
    401 => CashFailure.sessionRequired,
    403 => CashFailure.forbidden,
    404 => CashFailure.notFound,
    _ => CashFailure.refused,
  };
}

/// Encaissement en espèces d'après le contrat : `recordCashPayment`
/// (`docs/api/openapi.yaml`, `POST /api/v1/payments/cash`).
class ApiCashGateway implements CashGateway {
  const ApiCashGateway(this._transport);

  final CashTransport _transport;

  @override
  Future<CashResult> record(
    String rideId, {
    required int amountXof,
    required DateTime occurredAt,
  }) async {
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        // Aucun motif d'écart : le montant envoyé est le montant dû lu au cœur.
        body: <String, Object>{
          'rideId': rideId,
          'amountXof': amountXof,
          'occurredAt': occurredAt.toUtc().toIso8601String(),
        },
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const CashRefused(CashFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _done(response, rideId),
      Rejected(:final ApiProblem problem) => CashRefused(
        cashFailureFromProblem(problem),
        traceId: problem.traceId,
      ),
      Queued(:final String? idempotencyKey) => CashQueued(idempotencyKey),
    };
  }

  /// `201` sans paiement réussi lisible de la course [rideId] : ni enregistré ni
  /// refusé, l'état est inconnu.
  CashResult _done(ApiResponse response, String rideId) {
    final CashPayment? payment = CashPayment.tryParse(response.json, rideId: rideId);
    return payment == null ? const CashUnknown() : CashDone(payment);
  }

  @override
  Future<String?> pendingKey(String rideId) => _transport.pendingKeyForRide(rideId);

  @override
  Stream<CashResult> queuedOutcomes(String idempotencyKey, {required String rideId}) =>
      // Pas de générateur `async*` : une annulation pendant son `await for` n'aboutit
      // qu'au `yield` suivant, et l'attente de `cancel()` pourrait ne jamais finir.
      _transport.outcomes
          // Seul le résultat de cette action compte, jamais celui d'une autre.
          .where((OutboxOutcome outcome) => outcome.idempotencyKey == idempotencyKey)
          .expand<CashResult>(
            (OutboxOutcome outcome) => switch (outcome.result) {
              Sent(:final ApiResponse response) => <CashResult>[_done(response, rideId)],
              Rejected(:final ApiProblem problem) => <CashResult>[
                CashRefused(cashFailureFromProblem(problem), traceId: problem.traceId),
              ],
              Queued() => const <CashResult>[],
            },
          );
}

/// Accès au cœur de l'écran d'encaissement. Par défaut, la file locale du socle
/// (`outboxRepositoryProvider`) que l'app fournit avec la session ; les tests
/// remplacent ce provider par un faux.
final Provider<CashGateway> cashGatewayProvider = Provider<CashGateway>(
  (Ref ref) => ApiCashGateway(OutboxCashTransport(outbox: ref.watch(outboxRepositoryProvider))),
);
