import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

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
  const ShiftQueued();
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

  /// Résultats d'une ouverture restée en file, rendus quand le cœur répond
  /// (retour du réseau).
  Stream<OpenShiftResult> get queuedOutcomes;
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
  Future<ApiResponse> get(ApiOperation operation);

  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    Object? body,
    DateTime? occurredAt,
  });

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;
}

/// [ShiftTransport] du socle : client d'API de la session et file locale.
class OutboxShiftTransport implements ShiftTransport {
  const OutboxShiftTransport({required this.client, required this.outbox});

  final ApiClient client;
  final OutboxRepository outbox;

  @override
  Future<ApiResponse> get(ApiOperation operation) => client.get(operation.path);

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    Object? body,
    DateTime? occurredAt,
  }) => outbox.enqueue(operation: operation, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;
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
      Queued() => const ShiftQueued(),
    };
  }

  /// `201` sans service lisible : on n'affirme pas que le service est ouvert.
  OpenShiftResult _opened(ApiResponse response) {
    final Shift? shift = Shift.tryParse(response.json);
    return shift == null ? const ShiftRefused(ServiceFailure.unexpected) : ShiftOpened(shift);
  }

  @override
  Stream<OpenShiftResult> get queuedOutcomes async* {
    await for (final OutboxOutcome outcome in _transport.outcomes) {
      switch (outcome.result) {
        case Sent(:final ApiResponse response):
          // Seule une réponse qui est un service ouvert nous concerne.
          final Shift? shift = Shift.tryParse(response.json);
          if (shift != null) yield ShiftOpened(shift);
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
  (Ref ref) => ApiShiftGateway(
    OutboxShiftTransport(
      client: ref.watch(outboxApiClientProvider),
      outbox: ref.watch(outboxRepositoryProvider),
    ),
  ),
);

/// Horloge de l'écran de service (heure de l'action sur le téléphone), remplaçable
/// en test.
final Provider<DateTime Function()> serviceClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);
