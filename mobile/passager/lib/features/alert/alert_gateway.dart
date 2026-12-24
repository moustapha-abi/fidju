import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import 'alert_models.dart';

/// `triggerSafetyAlert` (`docs/api/openapi.yaml`, `POST /api/v1/safety/alerts`),
/// rôles `PASSENGER` et `DRIVER`, `Idempotency-Key` obligatoire.
///
/// Déclarée ici, dans l'app passager, comme dans l'app chauffeur. Sans base locale,
/// l'appel part en direct (cette passerelle) ; avec elle, l'alerte passe par la file
/// (`alert_queue.dart`). Son déplacement dans `mobile/shared` est un choix ouvert
/// (point 8 de l'issue #545).
const ApiOperation triggerSafetyAlertOperation = ApiOperation(
  operationId: 'triggerSafetyAlert',
  method: 'POST',
  path: '/api/v1/safety/alerts',
);

/// Résultat de l'envoi d'une alerte.
sealed class AlertResult {
  const AlertResult();
}

/// Le cœur a répondu `201` : l'alerte existe (ou réponse mémorisée rejouée).
final class AlertSent extends AlertResult {
  const AlertSent();
}

/// Le cœur a refusé définitivement (4xx) : aucune alerte créée, la clé est épuisée.
final class AlertRefused extends AlertResult {
  const AlertRefused(this.failure);

  final AlertFailure failure;
}

/// Pas de réponse utilisable (coupure, délai, panne passagère, requête déjà en
/// cours) : le cœur a pu créer l'alerte. Le même envoi, avec la MÊME clé, le dira.
final class AlertRetry extends AlertResult {
  const AlertRetry(this.failure);

  final AlertFailure failure;
}

/// L'alerte est gardée dans la file locale du téléphone (`AlertQueue`) : **elle n'est pas
/// envoyée** tant que le cœur n'a pas répondu `201`. Jamais rendue par l'appel direct.
final class AlertQueued extends AlertResult {
  const AlertQueued([this.idempotencyKey]);

  /// Clé de l'alerte gardée : seul son résultat concerne cette alerte.
  final String? idempotencyKey;
}

/// Succès hors `201` : l'app n'en déduit rien et ne dit pas « envoyée ».
final class AlertUnconfirmed extends AlertResult {
  const AlertUnconfirmed();
}

/// Accès de l'écran d'alerte au cœur. Remplaçable en test ([alertGatewayProvider]).
abstract interface class AlertGateway {
  /// Déclenche l'alerte de la course [rideId]. [idempotencyKey] est générée une fois
  /// par essai par l'appelant et réutilisée telle quelle au renvoi du même essai.
  /// Ne lève pas pour une coupure ou un refus : ils sont rendus par [AlertResult].
  Future<AlertResult> send(String rideId, {required String idempotencyKey});
}

/// Appel direct utilisé par [ApiAlertGateway] ; les tests fournissent un faux.
abstract interface class AlertTransport {
  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey});
}

/// [AlertTransport] de l'app : client d'API du passager. Sur `401`, la session
/// renouvelle ses jetons et rejoue l'appel TEL QUEL, donc avec la même clé.
class ApiAlertTransport implements AlertTransport {
  const ApiAlertTransport(this.client, {this.runner});

  final ApiClient client;
  final SessionRequestRunner? runner;

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) {
    Future<ApiResponse> send() => client.post(path, body: body, idempotencyKey: idempotencyKey);
    final SessionRequestRunner? runner = this.runner;
    return runner != null ? runner.run(send) : send();
  }
}

/// Codes d'erreur de `triggerSafetyAlert` rangés pour l'interface. Un code inconnu
/// de cette version donne [AlertFailure.refused] (contrat `ErrorCode`).
AlertFailure alertFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'RIDE_NOT_ACTIVE':
      return AlertFailure.notActive;
    case 'UNAUTHENTICATED':
      return AlertFailure.sessionRequired;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
      return AlertFailure.forbidden;
    case 'RESOURCE_NOT_FOUND':
      return AlertFailure.notFound;
  }
  return switch (problem.status) {
    401 => AlertFailure.sessionRequired,
    403 => AlertFailure.forbidden,
    404 => AlertFailure.notFound,
    _ => AlertFailure.refused,
  };
}

/// Alerte de sécurité d'après le contrat : `triggerSafetyAlert`, envoi direct.
///
/// Le corps ne porte que `rideId` : la position n'est pas jointe (question ouverte,
/// réserve R1 de l'issue #545, même choix que l'app chauffeur).
class ApiAlertGateway implements AlertGateway {
  const ApiAlertGateway(this._transport);

  final AlertTransport _transport;

  @override
  Future<AlertResult> send(String rideId, {required String idempotencyKey}) async {
    final ApiResponse response;
    try {
      response = await _transport.post(
        triggerSafetyAlertOperation.path,
        body: <String, Object>{'rideId': rideId},
        idempotencyKey: idempotencyKey,
      );
    } on NetworkUnavailable {
      return const AlertRetry(AlertFailure.network);
    } on ApiProblem catch (problem) {
      if (problem.canRetryWithSameKey) {
        return AlertRetry(
          problem.code == ApiProblem.keyInProgress
              ? AlertFailure.inProgress
              : AlertFailure.serverBusy,
        );
      }
      return AlertRefused(alertFailureFromProblem(problem));
    }
    // Seul `201` dit que l'alerte existe : jamais « envoyée » sans lui.
    return response.status == 201 ? const AlertSent() : const AlertUnconfirmed();
  }
}

/// Accès direct au cœur : le client d'API de l'app et l'enveloppe de session, sans file
/// locale (repli quand la base ne s'ouvre pas). Les tests remplacent ce provider par un faux.
final Provider<AlertGateway> alertGatewayProvider = Provider<AlertGateway>(
  (Ref ref) => ApiAlertGateway(
    ApiAlertTransport(
      ref.watch(apiClientProvider),
      runner: ref.watch(sessionRequestRunnerProvider),
    ),
  ),
);
