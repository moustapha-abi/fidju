import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import 'tracking_models.dart';

/// Accès du suivi au cœur : `getTabletReportingConfig` et `submitPositions`
/// (`docs/api/openapi.yaml`). Remplaçable en test ([trackingGatewayProvider]).
abstract interface class TrackingGateway {
  /// Lit la configuration d'envoi. Lève [NetworkUnavailable] sans réseau et
  /// [ApiProblem] si le cœur refuse.
  Future<TrackingConfig> loadConfig();

  /// Envoie un lot de points d'un même service sous [idempotencyKey], au nom de
  /// [userId]. Ne lève pas pour une coupure ou un refus : [PositionBatchOutcome]
  /// les range.
  Future<PositionBatchOutcome> submit({
    required String userId,
    required String shiftId,
    required List<StoredPosition> points,
    required String idempotencyKey,
  });
}

/// Appels du socle utilisés par [ApiTrackingGateway] ; la version réelle
/// ([ApiTrackingTransport]) s'appuie sur le client d'API, les tests fournissent un faux.
abstract interface class TrackingTransport {
  /// Utilisateur de la session courante, `null` sans session.
  Future<String?> currentUserId();

  /// `GET /api/v1/tracking/reporting-config`.
  Future<ApiResponse> getConfig();

  /// `POST /api/v1/tracking/positions` sous la session de [userId] seulement.
  Future<ApiResponse> postPositions({
    required String userId,
    required Object body,
    required String idempotencyKey,
  });
}

/// [TrackingTransport] du socle : client d'API de la session. Les points ne partent
/// jamais sous le jeton d'un autre chauffeur que celui qui les a mesurés
/// (`CurrentUserSource.runAs`).
class ApiTrackingTransport implements TrackingTransport {
  const ApiTrackingTransport({required this.client, required this.users, required this.reads});

  final ApiClient client;
  final CurrentUserSource users;

  /// Lecture de la configuration sous la gestion de session ; l'envoi des points passe,
  /// lui, par [CurrentUserSource.runAs].
  final SessionReads reads;

  @override
  Future<String?> currentUserId() => users.currentUserId();

  @override
  Future<ApiResponse> getConfig() => reads.get(client, ApiOperation.getTabletReportingConfig.path);

  @override
  Future<ApiResponse> postPositions({
    required String userId,
    required Object body,
    required String idempotencyKey,
  }) => users.runAs(
    userId,
    () => client.post(ApiOperation.submitPositions.path, body: body, idempotencyKey: idempotencyKey),
  );
}

/// [TrackingTransport] qui lit le socle à chaque appel plutôt qu'à la création : un
/// échec (client d'API, session) se produit dans l'appel, où le suivi le traite
/// (points gardés), et non au démarrage.
class ProviderTrackingTransport implements TrackingTransport {
  const ProviderTrackingTransport(this._ref);

  final Ref _ref;

  ApiTrackingTransport get _real => ApiTrackingTransport(
    client: _ref.read(outboxApiClientProvider),
    users: _ref.read(currentUserSourceProvider),
    reads: _ref.read(sessionReadsProvider),
  );

  @override
  Future<String?> currentUserId() async => _real.currentUserId();

  @override
  Future<ApiResponse> getConfig() async => _real.getConfig();

  @override
  Future<ApiResponse> postPositions({
    required String userId,
    required Object body,
    required String idempotencyKey,
  }) async => _real.postPositions(userId: userId, body: body, idempotencyKey: idempotencyKey);
}

/// Suivi d'après le contrat. Classement des réponses de `submitPositions` :
///
/// - `200` : le lot est traité, chaque point en sort (enregistré, doublon ou rejeté) ;
/// - `422 POSITION_BATCH_TOO_LARGE` : [BatchTooLarge] ;
/// - `403 TABLET_REVOKED` et `TABLET_IDENTITY_REQUIRED` : [BatchRevoked] ;
/// - `404` : [BatchNotFound] ; `401` : [BatchAuthRequired] ;
/// - `409 TABLET_NOT_ASSOCIATED` (refus mémorisé avec la clé) : [BatchRetry] sous une nouvelle clé ;
/// - `422 IDEMPOTENCY_KEY_REUSED` (clé déjà vue avec un autre corps) : [BatchRetry] sous une
///   nouvelle clé, les points ne sont jamais supprimés ;
/// - 5xx, 429, coupure, attente : [BatchRetry] sous la même clé ;
/// - autres `400` et `422` : [BatchMalformed].
class ApiTrackingGateway implements TrackingGateway {
  const ApiTrackingGateway(this._transport);

  final TrackingTransport _transport;

  @override
  Future<TrackingConfig> loadConfig() async {
    final ApiResponse response = await _transport.getConfig();
    return TrackingConfig.fromJson(response.json);
  }

  @override
  Future<PositionBatchOutcome> submit({
    required String userId,
    required String shiftId,
    required List<StoredPosition> points,
    required String idempotencyKey,
  }) async {
    try {
      final ApiResponse response = await _transport.postPositions(
        userId: userId,
        body: <String, Object>{
          'shiftId': shiftId,
          'points': <Map<String, Object>>[for (final StoredPosition point in points) point.toJson()],
        },
        idempotencyKey: idempotencyKey,
      );
      return _accepted(response.json);
    } on ApiProblem catch (problem) {
      return _fromProblem(problem);
    } on NetworkUnavailable {
      return const BatchRetry();
    } on TokenRefreshUnavailable {
      return const BatchRetry();
    } on OutboxUserChanged {
      // Le compte a changé pendant l'envoi : rien n'est parti, les points restent.
      return const BatchRetry();
    }
  }

  PositionBatchOutcome _accepted(Object? json) {
    if (json is! Map<String, Object?>) return const BatchAccepted();
    final Object? rawRejected = json['rejected'];
    final List<RejectedPosition> rejected = <RejectedPosition>[
      if (rawRejected is List<Object?>)
        for (final Object? item in rawRejected)
          if (item is Map<String, Object?> && item['index'] is int && item['reason'] is String)
            RejectedPosition(index: item['index']! as int, reason: item['reason']! as String),
    ];
    return BatchAccepted(
      rejected: rejected,
      intervals: ReportingIntervals.tryParse(json['reportingIntervals']),
      carriesIntervals: true,
    );
  }

  PositionBatchOutcome _fromProblem(ApiProblem problem) {
    switch (problem.code) {
      case 'POSITION_BATCH_TOO_LARGE':
        return const BatchTooLarge();
      case 'TABLET_REVOKED':
      case 'TABLET_IDENTITY_REQUIRED':
        return const BatchRevoked();
      case 'TABLET_NOT_ASSOCIATED':
      case 'IDEMPOTENCY_KEY_REUSED':
        return const BatchRetry(freshKey: true);
    }
    switch (problem.kind) {
      case ApiErrorKind.authRequired:
        return const BatchAuthRequired();
      case ApiErrorKind.retryNow:
      case ApiErrorKind.retryAfter:
        return BatchRetry(retryAfter: problem.retryAfter);
      case ApiErrorKind.userFixable:
      case ApiErrorKind.definitive:
      case ApiErrorKind.unknown:
        if (problem.status == 404) return const BatchNotFound();
        // Autres 403 (rôle refusé), 409 : la situation peut changer, les points restent.
        if (problem.status == 403 || problem.status == 409) return const BatchRetry(freshKey: true);
        return const BatchMalformed();
    }
  }
}

/// Accès du suivi au cœur. Par défaut, le client d'API et la session du socle
/// (`outboxApiClientProvider`, `currentUserSourceProvider`) que l'app fournit ; les
/// tests remplacent ce provider par un faux.
final Provider<TrackingGateway> trackingGatewayProvider = Provider<TrackingGateway>(
  (Ref ref) => ApiTrackingGateway(ProviderTrackingTransport(ref)),
);
