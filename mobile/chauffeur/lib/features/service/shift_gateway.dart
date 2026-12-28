import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import 'shift_models.dart';

/// Résultat d'une demande d'ouverture de service.
sealed class OpenShiftResult {
  const OpenShiftResult();
}

/// Le cœur a accepté : le service est ouvert (`201`, ou réponse mémorisée rejouée).
final class ShiftOpened extends OpenShiftResult {
  const ShiftOpened(this.shift);

  final Shift shift;
}

/// Le cœur a refusé définitivement (4xx) : rien n'est ouvert.
final class ShiftRefused extends OpenShiftResult {
  const ShiftRefused(this.failure, {this.traceId});

  final ServiceFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Pas de réponse du cœur (coupure, panne, attente) : la demande est gardée sur
/// le téléphone et renvoyée avec sa clé d'idempotence. **Le service n'est pas
/// ouvert** tant que le cœur ne l'a pas accepté.
final class ShiftQueued extends OpenShiftResult {
  const ShiftQueued([this.idempotencyKey]);

  /// Clé de l'action gardée : seul son résultat concerne l'ouverture en attente.
  final String? idempotencyKey;
}

/// L'état est inconnu : la réponse est illisible ou une erreur interne a eu lieu,
/// l'ouverture a pu être envoyée ou mise en file. Ni « ouvert » ni « refusé » :
/// seule une relecture du service tranche.
final class ShiftUnknown extends OpenShiftResult {
  const ShiftUnknown();
}

/// Accès de l'écran de service au cœur. Remplaçable en test
/// ([shiftGatewayProvider]).
abstract interface class ShiftGateway {
  /// Service déjà ouvert, véhicule du téléphone et dernier relevé. Lève
  /// [NetworkUnavailable] sans réseau et [ApiProblem] si le cœur refuse.
  Future<ServiceContext> loadContext();

  /// Demande l'ouverture du service sur le véhicule du téléphone. Ne lève pas
  /// pour une coupure ou un refus : ils sont rendus par [OpenShiftResult].
  Future<OpenShiftResult> openShift({
    required int startOdometerKm,
    required DateTime occurredAt,
  });

  /// Résultat de l'ouverture restée en file sous [idempotencyKey], rendu quand
  /// le cœur répond (retour du réseau). Le résultat d'une autre action est ignoré.
  Stream<OpenShiftResult> queuedOutcomes(String idempotencyKey);

  /// Clé de l'ouverture du service de l'utilisateur courant encore en file sur
  /// le téléphone (enregistrée avant un redémarrage), `null` s'il n'y en a pas.
  Future<String?> pendingOpeningKey();
}

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien.
class UnexpectedShiftResponse implements Exception {
  const UnexpectedShiftResponse();

  @override
  String toString() => 'UnexpectedShiftResponse';
}

/// Lectures et file d'actions utilisées par [ApiShiftGateway] ; la version
/// réelle ([OutboxShiftTransport]) s'appuie sur le socle, les tests fournissent
/// un faux.
abstract interface class ShiftTransport {
  /// Lecture directe (jamais mise en file).
  Future<ApiResponse> get(ApiOperation operation, {String? path});

  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  });

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Clé de l'action en attente de [operation] pour l'utilisateur courant.
  Future<String?> pendingKey(ApiOperation operation, {String? path});

  /// Chemin réel de l'action en attente de [operation] dont le chemin satisfait
  /// [matches], pour l'utilisateur courant ; `null` s'il n'y en a pas.
  Future<String?> pendingPath(ApiOperation operation, {required bool Function(String path) matches});
}

/// [ShiftTransport] du socle : client d'API de la session et file locale.
class OutboxShiftTransport implements ShiftTransport {
  const OutboxShiftTransport({required this.client, required this.outbox, required this.reads});

  final ApiClient client;
  final OutboxRepository outbox;

  /// Lectures sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de session).
  final SessionReads reads;

  @override
  Future<ApiResponse> get(ApiOperation operation, {String? path}) =>
      reads.get(client, path ?? operation.path);

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  }) => outbox.enqueue(operation: operation, path: path, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<String?> pendingKey(ApiOperation operation, {String? path}) =>
      outbox.pendingKeyFor(operation, path: path);

  @override
  Future<String?> pendingPath(ApiOperation operation, {required bool Function(String path) matches}) =>
      outbox.pendingPathFor(operation, matches: matches);
}

/// [ShiftTransport] qui lit le socle (client d'API, file locale) à chaque appel
/// plutôt qu'à la création : un échec (base ou réseau) se produit dans l'appel, où
/// l'écran le traite (« Lecture impossible » et déconnexion possible), et non à la
/// construction de l'écran.
class ProviderShiftTransport implements ShiftTransport {
  const ProviderShiftTransport(this._ref);

  final Ref _ref;

  OutboxShiftTransport get _real => OutboxShiftTransport(
    client: _ref.read(outboxApiClientProvider),
    outbox: _ref.read(outboxRepositoryProvider),
    reads: _ref.read(sessionReadsProvider),
  );

  @override
  Future<ApiResponse> get(ApiOperation operation, {String? path}) async => _real.get(operation, path: path);

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  }) async => _real.enqueue(operation: operation, path: path, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => _real.outcomes;

  @override
  Future<String?> pendingKey(ApiOperation operation, {String? path}) async =>
      _real.pendingKey(operation, path: path);

  @override
  Future<String?> pendingPath(ApiOperation operation, {required bool Function(String path) matches}) async =>
      _real.pendingPath(operation, matches: matches);
}

/// Codes d'erreur de `openShift` rangés pour l'interface. Un code inconnu de
/// cette version donne [ServiceFailure.refused] (les clients tolèrent un code
/// inconnu, contrat `ErrorCode`).
ServiceFailure failureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'ODOMETER_INVALID':
      return ServiceFailure.odometerInvalid;
    case 'SHIFT_ALREADY_OPEN':
      return ServiceFailure.shiftAlreadyOpen;
    case 'VEHICLE_IN_SHIFT':
      return ServiceFailure.vehicleInShift;
    case 'VEHICLE_NOT_AVAILABLE':
      return ServiceFailure.vehicleNotAvailable;
    case 'TABLET_NOT_ASSOCIATED':
      return ServiceFailure.tabletNotAssociated;
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return ServiceFailure.tabletRefused;
    case 'ACCOUNT_DISABLED':
      return ServiceFailure.accountDisabled;
  }
  if (problem.status == 401) return ServiceFailure.sessionRequired;
  return ServiceFailure.refused;
}

/// Ouverture du service d'après le contrat : `openShift`, `getCurrentShift` et
/// `getTabletReportingConfig` (`docs/api/openapi.yaml`).
class ApiShiftGateway implements ShiftGateway {
  const ApiShiftGateway(this._transport);

  final ShiftTransport _transport;

  @override
  Future<ServiceContext> loadContext() async {
    final ApiResponse current = await _transport.get(ApiOperation.getCurrentShift);
    if (current.status == 200) {
      final Shift? open = Shift.tryParse(current.json);
      if (open == null) throw const UnexpectedShiftResponse();
      return ServiceContext(openShift: open);
    }
    final ApiResponse config = await _transport.get(ApiOperation.getTabletReportingConfig);
    return ServiceContext(tablet: TabletInfo.fromJson(config.json));
  }

  @override
  Future<OpenShiftResult> openShift({
    required int startOdometerKm,
    required DateTime occurredAt,
  }) async {
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        operation: ApiOperation.openShift,
        body: <String, Object>{
          'startOdometerKm': startOdometerKm,
          'occurredAt': occurredAt.toUtc().toIso8601String(),
        },
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const ShiftRefused(ServiceFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _opened(response),
      Rejected(:final ApiProblem problem) =>
        ShiftRefused(failureFromProblem(problem), traceId: problem.traceId),
      Queued(:final String? idempotencyKey) => ShiftQueued(idempotencyKey),
    };
  }

  /// `201` sans service lisible : ni ouvert ni refusé, l'état est inconnu.
  OpenShiftResult _opened(ApiResponse response) {
    final Shift? shift = Shift.tryParse(response.json);
    return shift == null ? const ShiftUnknown() : ShiftOpened(shift);
  }

  @override
  Future<String?> pendingOpeningKey() => _transport.pendingKey(ApiOperation.openShift);

  @override
  Stream<OpenShiftResult> queuedOutcomes(String idempotencyKey) async* {
    await for (final OutboxOutcome outcome in _transport.outcomes) {
      // Seul le résultat de cette ouverture compte, jamais celui d'une autre action.
      if (outcome.idempotencyKey != idempotencyKey) continue;
      switch (outcome.result) {
        case Sent(:final ApiResponse response):
          yield _opened(response);
        case Rejected(:final ApiProblem problem):
          yield ShiftRefused(failureFromProblem(problem), traceId: problem.traceId);
        case Queued():
          break;
      }
    }
  }
}

/// Accès au cœur de l'écran de service. Par défaut, le client d'API et la file
/// locale du socle (`outboxApiClientProvider`, `outboxRepositoryProvider`) que
/// l'app fournit avec la session ; les tests remplacent ce provider par un faux.
final Provider<ShiftGateway> shiftGatewayProvider = Provider<ShiftGateway>(
  (Ref ref) => ApiShiftGateway(ProviderShiftTransport(ref)),
);

/// Horloge de l'écran de service (heure de l'action sur le téléphone), remplaçable
/// en test.
final Provider<DateTime Function()> serviceClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);
