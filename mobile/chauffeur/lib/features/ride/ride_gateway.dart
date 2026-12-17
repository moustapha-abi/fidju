import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import 'ride_models.dart';

/// Résultat d'une demande de transition de la course.
sealed class RideActionResult {
  const RideActionResult();
}

/// Le cœur a accepté (`200`, ou réponse mémorisée rejouée) : la course est
/// rendue telle que le cœur la voit, quel que soit son statut.
final class RideActionDone extends RideActionResult {
  const RideActionDone(this.ride);

  final DriverRide ride;
}

/// Le cœur a refusé définitivement (4xx) : rien n'a changé.
final class RideActionRefused extends RideActionResult {
  const RideActionRefused(this.failure, {this.traceId});

  final RideFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Pas de réponse du cœur (coupure, panne, attente) : l'action est gardée sur le
/// téléphone et renvoyée avec sa clé d'idempotence. **La course n'a pas changé de
/// statut** tant que le cœur ne l'a pas acceptée.
final class RideActionQueued extends RideActionResult {
  const RideActionQueued([this.idempotencyKey]);

  /// Clé de l'action gardée : seul son résultat concerne l'action en attente.
  final String? idempotencyKey;
}

/// L'état est inconnu : la réponse est illisible, l'action a pu être envoyée ou
/// mise en file. Ni « acceptée » ni « refusée » : seule une relecture tranche.
final class RideActionUnknown extends RideActionResult {
  const RideActionUnknown();
}

/// Action de la course restée dans la file du téléphone (enregistrée, pas encore
/// acceptée par le cœur), retrouvée à la réouverture de l'écran.
class PendingRideAction {
  const PendingRideAction({required this.action, required this.idempotencyKey});

  final RideAction action;

  /// Clé de l'action gardée : seul son résultat concerne l'attente.
  final String idempotencyKey;
}

/// Accès des écrans de course au cœur. Remplaçable en test ([rideGatewayProvider]).
abstract interface class RideGateway {
  /// Lit la course (`getRide`). Lève [NetworkUnavailable] sans réseau,
  /// [ApiProblem] si le cœur refuse, [UnexpectedRideResponse] si la réponse n'a
  /// pas la forme du contrat.
  Future<DriverRide> loadRide(String rideId);

  /// Demande la transition [action] de la course. Ne lève pas pour une coupure
  /// ou un refus : ils sont rendus par [RideActionResult].
  Future<RideActionResult> perform(
    String rideId,
    RideAction action, {
    required DateTime occurredAt,
  });

  /// Action « Je suis arrivé », « Démarrer la course » ou « Terminer la course » de la course [rideId]
  /// encore en attente dans la file du téléphone, `null` s'il n'y en a pas (ou
  /// sans session). Ne regarde que les chemins de CETTE course.
  Future<PendingRideAction?> pendingAction(String rideId);

  /// Résultat de l'action restée en file sous [idempotencyKey], rendu quand le
  /// cœur répond (retour du réseau). Le résultat d'une autre action est ignoré.
  Stream<RideActionResult> queuedOutcomes(String idempotencyKey);
}

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien.
class UnexpectedRideResponse implements Exception {
  const UnexpectedRideResponse();

  @override
  String toString() => 'UnexpectedRideResponse';
}

/// Lecture et file d'actions utilisées par [ApiRideGateway] ; la version réelle
/// ([OutboxRideTransport]) s'appuie sur le socle, les tests fournissent un faux.
abstract interface class RideTransport {
  /// Lecture directe (jamais mise en file).
  Future<ApiResponse> get(String path);

  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    required String path,
    Object? body,
    DateTime? occurredAt,
  });

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Clé de l'action en attente de [operation] au chemin concret [path] pour
  /// l'utilisateur courant, `null` s'il n'y en a pas.
  Future<String?> pendingKey(ApiOperation operation, {required String path});
}

/// [RideTransport] du socle : client d'API de la session et file locale.
class OutboxRideTransport implements RideTransport {
  const OutboxRideTransport({required this.client, required this.outbox, required this.reads});

  final ApiClient client;
  final OutboxRepository outbox;

  /// Lectures sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de session).
  final SessionReads reads;

  @override
  Future<ApiResponse> get(String path) => reads.get(client, path);

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    required String path,
    Object? body,
    DateTime? occurredAt,
  }) => outbox.enqueue(operation: operation, path: path, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<String?> pendingKey(ApiOperation operation, {required String path}) =>
      outbox.pendingKeyFor(operation, path: path);
}

/// Codes d'erreur des transitions et de la lecture rangés pour l'interface. Un
/// code inconnu de cette version donne [RideFailure.refused] (les clients tolèrent
/// un code inconnu, contrat `ErrorCode`).
RideFailure rideFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'INVALID_RIDE_TRANSITION':
      return RideFailure.invalidTransition;
    case 'RIDE_NOT_ACTIVE':
      return RideFailure.notActive;
    case 'DROPOFF_REQUIRED':
      return RideFailure.dropoffRequired;
    case 'RESOURCE_NOT_FOUND':
      return RideFailure.notFound;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return RideFailure.forbidden;
    case 'UNAUTHENTICATED':
      return RideFailure.sessionRequired;
  }
  return switch (problem.status) {
    401 => RideFailure.sessionRequired,
    403 => RideFailure.forbidden,
    404 => RideFailure.notFound,
    _ => RideFailure.refused,
  };
}

/// Cycle de vie de la course d'après le contrat : `getRide`, `markRideArrived`,
/// `startRide` et `completeRide` (`docs/api/openapi.yaml`).
class ApiRideGateway implements RideGateway {
  const ApiRideGateway(this._transport);

  final RideTransport _transport;

  /// Chemin concret d'une opération du contrat dont le chemin porte `{rideId}`.
  static String pathFor(ApiOperation operation, String rideId) =>
      operation.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  static ApiOperation operationFor(RideAction action) => switch (action) {
    RideAction.arrive => ApiOperation.markRideArrived,
    RideAction.start => ApiOperation.startRide,
    RideAction.complete => ApiOperation.completeRide,
  };

  @override
  Future<DriverRide> loadRide(String rideId) async {
    final ApiResponse response = await _transport.get(pathFor(ApiOperation.getRide, rideId));
    final DriverRide? ride = DriverRide.tryParse(response.json);
    if (ride == null) throw const UnexpectedRideResponse();
    return ride;
  }

  @override
  Future<RideActionResult> perform(
    String rideId,
    RideAction action, {
    required DateTime occurredAt,
  }) async {
    final ApiOperation operation = operationFor(action);
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        operation: operation,
        path: pathFor(operation, rideId),
        body: <String, Object>{'occurredAt': occurredAt.toUtc().toIso8601String()},
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const RideActionRefused(RideFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _done(response),
      Rejected(:final ApiProblem problem) => RideActionRefused(
        rideFailureFromProblem(problem),
        traceId: problem.traceId,
      ),
      Queued(:final String? idempotencyKey) => RideActionQueued(idempotencyKey),
    };
  }

  /// `200` sans course lisible : ni acceptée ni refusée, l'état est inconnu.
  RideActionResult _done(ApiResponse response) {
    final DriverRide? ride = DriverRide.tryParse(response.json);
    return ride == null ? const RideActionUnknown() : RideActionDone(ride);
  }

  @override
  Future<PendingRideAction?> pendingAction(String rideId) async {
    for (final RideAction action in RideAction.values) {
      final ApiOperation operation = operationFor(action);
      final String? key = await _transport.pendingKey(operation, path: pathFor(operation, rideId));
      if (key != null) return PendingRideAction(action: action, idempotencyKey: key);
    }
    return null;
  }

  @override
  Stream<RideActionResult> queuedOutcomes(String idempotencyKey) =>
      // Pas de générateur `async*` : une annulation pendant son `await for` n'aboutit
      // qu'au `yield` suivant, et l'attente de `cancel()` pourrait ne jamais finir.
      _transport.outcomes
          // Seul le résultat de cette action compte, jamais celui d'une autre.
          .where((OutboxOutcome outcome) => outcome.idempotencyKey == idempotencyKey)
          .expand<RideActionResult>(
            (OutboxOutcome outcome) => switch (outcome.result) {
              Sent(:final ApiResponse response) => <RideActionResult>[_done(response)],
              Rejected(:final ApiProblem problem) => <RideActionResult>[
                RideActionRefused(rideFailureFromProblem(problem), traceId: problem.traceId),
              ],
              Queued() => const <RideActionResult>[],
            },
          );
}

/// Accès au cœur des écrans de course. Par défaut, le client d'API et la file
/// locale du socle (`outboxApiClientProvider`, `outboxRepositoryProvider`) que
/// l'app fournit avec la session ; les tests remplacent ce provider par un faux.
final Provider<RideGateway> rideGatewayProvider = Provider<RideGateway>(
  (Ref ref) => ApiRideGateway(
    OutboxRideTransport(
      client: ref.watch(outboxApiClientProvider),
      outbox: ref.watch(outboxRepositoryProvider),
      reads: ref.watch(sessionReadsProvider),
    ),
  ),
);

/// Horloge des écrans de course (heure de l'action sur le téléphone), remplaçable
/// en test.
final Provider<DateTime Function()> rideClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);
