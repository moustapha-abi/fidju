import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import '../ride/tracking/tracked_ride.dart';
import 'cancel_models.dart';

/// Code du refus « course non annulable » (`409`).
const String rideNotCancellableCode = 'RIDE_NOT_CANCELLABLE';

/// Résultat d'une demande d'annulation.
sealed class CancelResult {
  const CancelResult();
}

/// Le cœur a répondu `200` : la course est annulée (ou réponse mémorisée rejouée).
final class CancelDone extends CancelResult {
  const CancelDone(this.ride);

  /// Course rendue par le cœur ; `null` si la réponse n'a pas pu être lue (le suivi
  /// relit alors la course).
  final TrackedRide? ride;
}

/// `409 RIDE_NOT_CANCELLABLE` : la course est déjà prise en charge, terminée ou annulée
/// par un autre acteur.
final class CancelNotCancellable extends CancelResult {
  const CancelNotCancellable();
}

/// Refus définitif (401, 403, 404, 400, autre 4xx) : la clé de cet envoi est épuisée.
final class CancelRefused extends CancelResult {
  const CancelRefused(this.refusal);

  final CancelRefusal refusal;
}

/// Pas de réponse utilisable (coupure, délai, panne passagère, requête déjà en cours,
/// succès hors `200`) : le cœur a pu enregistrer l'annulation. Le renvoi, avec la MÊME
/// clé, le dira.
final class CancelUnconfirmed extends CancelResult {
  const CancelUnconfirmed(this.cause);

  final CancelDoubtCause cause;
}

/// Accès de l'écran d'annulation au cœur. Remplaçable en test ([cancelGatewayProvider]).
///
/// L'annulation part en APPEL DIRECT, jamais en file locale (ADR 0084, décision 2,
/// exception à l'ADR 0014).
abstract interface class CancelGateway {
  /// Demande l'annulation de la course [rideId] avec le motif [reason]. [idempotencyKey]
  /// est générée une fois par essai par l'appelant et réutilisée telle quelle au renvoi
  /// du même essai. Ne lève pas pour une coupure ou un refus : ils sont rendus par
  /// [CancelResult].
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  });
}

/// Appel direct utilisé par [ApiCancelGateway] ; les tests fournissent un faux.
abstract interface class CancelTransport {
  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey});
}

/// [CancelTransport] de l'app : client d'API du passager. Sur `401`, la session
/// renouvelle ses jetons et rejoue l'appel TEL QUEL, donc avec la même clé.
class ApiCancelTransport implements CancelTransport {
  const ApiCancelTransport(this.client, {this.runner});

  final ApiClient client;
  final SessionRequestRunner? runner;

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) {
    Future<ApiResponse> send() => client.post(path, body: body, idempotencyKey: idempotencyKey);
    final SessionRequestRunner? runner = this.runner;
    return runner != null ? runner.run(send) : send();
  }
}

/// Refus définitif rangé pour l'interface. Un code inconnu de cette version donne
/// [CancelRefusal.refused] (contrat `ErrorCode`).
CancelRefusal cancelRefusalFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'UNAUTHENTICATED':
      return CancelRefusal.sessionRequired;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
      return CancelRefusal.forbidden;
    case 'RESOURCE_NOT_FOUND':
      return CancelRefusal.notFound;
  }
  return switch (problem.status) {
    401 => CancelRefusal.sessionRequired,
    403 => CancelRefusal.forbidden,
    404 => CancelRefusal.notFound,
    _ => CancelRefusal.refused,
  };
}

/// Annulation d'après le contrat : `cancelRide` (`docs/api/openapi.yaml`).
///
/// Le corps ne porte que `reason` : ni `position` (ADR 0084, décision 5), ni
/// `occurredAt`.
class ApiCancelGateway implements CancelGateway {
  const ApiCancelGateway(this._transport);

  final CancelTransport _transport;

  /// Chemin concret de l'opération pour la course [rideId].
  static String pathFor(String rideId) =>
      ApiOperation.cancelRide.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  @override
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  }) async {
    final ApiResponse response;
    try {
      response = await _transport.post(
        pathFor(rideId),
        body: <String, Object>{'reason': reason},
        idempotencyKey: idempotencyKey,
      );
    } on NetworkUnavailable {
      // Coupure ou délai dépassé : le cœur a pu enregistrer l'annulation sans que la
      // réponse arrive. Jamais « pas annulée ».
      return const CancelUnconfirmed(CancelDoubtCause.network);
    } on ApiProblem catch (problem) {
      if (problem.status == 409 && problem.code == rideNotCancellableCode) {
        return const CancelNotCancellable();
      }
      // Redirection ou délai d'attente (408) : le cœur a pu recevoir et traiter l'annulation.
      if (problem.status == 408 || (problem.status >= 300 && problem.status <= 399)) {
        return const CancelUnconfirmed(CancelDoubtCause.network);
      }
      if (problem.canRetryWithSameKey) {
        return CancelUnconfirmed(
          problem.code == ApiProblem.keyInProgress
              ? CancelDoubtCause.inProgress
              : CancelDoubtCause.serverBusy,
        );
      }
      return CancelRefused(cancelRefusalFromProblem(problem));
    }
    // Seul `200` dit que la course est annulée : jamais « annulée » sans lui.
    if (response.status != 200) return const CancelUnconfirmed(CancelDoubtCause.network);
    return CancelDone(_readRide(response.json));
  }

  static TrackedRide? _readRide(Object? json) {
    try {
      return TrackedRide.fromJson(json);
    } on FormatException {
      return null;
    }
  }
}

/// Accès au cœur de l'annulation : le client d'API de l'app et l'enveloppe de session.
/// Aucune file locale. Les tests remplacent ce provider par un faux.
final Provider<CancelGateway> cancelGatewayProvider = Provider<CancelGateway>(
  (Ref ref) => ApiCancelGateway(
    ApiCancelTransport(
      ref.watch(apiClientProvider),
      runner: ref.watch(sessionRequestRunnerProvider),
    ),
  ),
);
