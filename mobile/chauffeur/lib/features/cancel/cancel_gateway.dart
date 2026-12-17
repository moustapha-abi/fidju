import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import '../ride/ride_gateway.dart' show rideFailureFromProblem;
import '../ride/ride_models.dart' show RideFailure;

/// Longueur maximale du motif (`RideCancellation.reason`, `maxLength` du contrat).
const int cancelReasonMaxLength = 500;

/// Cause d'un refus définitif ou d'une panne passagère de l'annulation, rangée pour
/// l'interface : le texte vient du fichier de traduction.
enum CancelFailure {
  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// `403` (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `404` : course inconnue ou qui n'est pas celle du chauffeur.
  notFound,

  /// Autre refus définitif (validation, code inconnu de cette version).
  refused,

  /// Panne passagère du cœur (5xx, 429) : la demande peut être renvoyée avec la MÊME clé.
  serverBusy,

  /// Le cœur traite déjà une demande de même clé (`IDEMPOTENCY_REQUEST_IN_PROGRESS`).
  inProgress,

  /// Erreur interne ou réponse illisible : rien n'est affirmé.
  unexpected,
}

/// Résultat d'une demande d'annulation.
sealed class CancelResult {
  const CancelResult();
}

/// Le cœur a enregistré l'annulation (`200`, ou réponse mémorisée rejouée).
final class CancelDone extends CancelResult {
  const CancelDone();
}

/// `409 RIDE_NOT_CANCELLABLE` : la course est déjà prise en charge, terminée ou annulée
/// par un autre acteur. Rien n'a été annulé par cette demande.
final class CancelNotCancellable extends CancelResult {
  const CancelNotCancellable({this.traceId});

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Autre refus définitif (4xx) : la clé d'idempotence de ce geste est épuisée.
final class CancelRefused extends CancelResult {
  const CancelRefused(this.failure, {this.traceId});

  final CancelFailure failure;
  final String? traceId;
}

/// La demande n'a pas abouti et peut être renvoyée avec la MÊME clé : coupure ([offline])
/// ou panne passagère. Rien n'est gardé sur le téléphone. Une coupure pendant l'envoi ne
/// prouve pas que le cœur n'a rien reçu : l'écran le dit « pas confirmée ».
///
/// ATTENTION : le cœur a pu enregistrer l'annulation sans que la réponse arrive (délai
/// dépassé, 5xx) : le rejeu avec la même clé le dira.
final class CancelRetry extends CancelResult {
  const CancelRetry({required this.offline, this.failure, this.traceId});

  /// Vrai si la connexion a manqué (pas de réseau, ou coupure pendant l'envoi).
  final bool offline;

  /// Cause à écrire quand le cœur a répondu ; `null` sans réseau.
  final CancelFailure? failure;
  final String? traceId;
}

/// Accès de l'écran d'annulation au cœur. Remplaçable en test ([cancelGatewayProvider]).
///
/// L'annulation part en APPEL DIRECT, jamais en file locale : c'est le choix prudent du
/// README du design (point 19, question ouverte) ; le changer revient à remplacer cette
/// passerelle par un envoi par la file locale du socle et à lever la condition de réseau de
/// `CancelState.canConfirm`, nulle part ailleurs.
abstract interface class CancelGateway {
  /// Demande l'annulation de la course [rideId] avec le motif [reason].
  /// [idempotencyKey] est générée une fois par essai par l'appelant et réutilisée telle
  /// quelle à chaque renvoi du même essai. Ne lève pas pour une coupure ou un refus : ils
  /// sont rendus par [CancelResult].
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  });
}

/// Appel direct utilisé par [ApiCancelGateway] ; la version réelle ([ApiCancelTransport])
/// s'appuie sur le client d'API du socle, les tests fournissent un faux.
abstract interface class CancelTransport {
  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey});
}

/// [CancelTransport] du socle : client d'API de la session.
class ApiCancelTransport implements CancelTransport {
  const ApiCancelTransport(this.client, {required this.reads});

  final ApiClient client;

  /// Envoi sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de session). L'envoi
  /// rejoué après un renouvellement garde sa clé d'idempotence et son corps.
  final SessionReads reads;

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) =>
      reads.run(() => client.post(path, body: body, idempotencyKey: idempotencyKey));
}

/// Annulation d'après le contrat : `cancelRide` (`docs/api/openapi.yaml`).
///
/// Le corps ne porte que `reason` : ni la position facultative (`position`), ni
/// `occurredAt` (choix par défaut de la question ouverte du design, point 19).
class ApiCancelGateway implements CancelGateway {
  const ApiCancelGateway(this._transport);

  final CancelTransport _transport;

  /// Code du refus « course non annulable » (`409`).
  static const String notCancellableCode = 'RIDE_NOT_CANCELLABLE';

  /// Chemin concret de l'opération pour la course [rideId].
  static String pathFor(String rideId) =>
      ApiOperation.cancelRide.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  @override
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  }) async {
    try {
      await _transport.post(
        pathFor(rideId),
        body: <String, Object>{'reason': reason},
        idempotencyKey: idempotencyKey,
      );
    } on NetworkUnavailable catch (unavailable) {
      // Délai dépassé : le cœur a pu enregistrer l'annulation sans que la réponse arrive.
      // Issue incertaine, jamais « pas de réseau » ni « le passager n'est pas prévenu ».
      if (unavailable.reason == NetworkFailure.timeout) {
        return const CancelRetry(offline: false, failure: CancelFailure.serverBusy);
      }
      return const CancelRetry(offline: true);
    } on TokenRefreshUnavailable {
      // Point de jeton de Keycloak en panne (ADR 0040, point 7) : la session reste ouverte, la
      // demande se renvoie avec la même clé, « pas confirmée » (jamais « pas de réseau »).
      return const CancelRetry(offline: false, failure: CancelFailure.serverBusy);
    } on ApiProblem catch (problem) {
      if (problem.status == 409 && problem.code == notCancellableCode) {
        return CancelNotCancellable(traceId: problem.traceId);
      }
      if (problem.canRetryWithSameKey) {
        final bool inProgress = problem.code == ApiProblem.keyInProgress;
        return CancelRetry(
          offline: false,
          failure: inProgress ? CancelFailure.inProgress : CancelFailure.serverBusy,
          traceId: problem.traceId,
        );
      }
      return CancelRefused(_failureOf(problem), traceId: problem.traceId);
    }
    return const CancelDone();
  }

  /// Refus définitif rangé pour l'interface, d'après le traitement d'erreur de la feature
  /// « course » (`rideFailureFromProblem`) ; ce qui n'a pas de texte propre ici devient
  /// [CancelFailure.refused].
  static CancelFailure _failureOf(ApiProblem problem) => switch (rideFailureFromProblem(problem)) {
    RideFailure.sessionRequired => CancelFailure.sessionRequired,
    RideFailure.forbidden => CancelFailure.forbidden,
    RideFailure.notFound => CancelFailure.notFound,
    _ => CancelFailure.refused,
  };
}

/// Accès au cœur de l'écran d'annulation. Par défaut, le client d'API de la session
/// (`outboxApiClientProvider`) que l'app fournit ; aucune file locale. Les tests
/// remplacent ce provider par un faux.
final Provider<CancelGateway> cancelGatewayProvider = Provider<CancelGateway>(
  (Ref ref) => ApiCancelGateway(
    ApiCancelTransport(ref.watch(outboxApiClientProvider), reads: ref.watch(sessionReadsProvider)),
  ),
);
