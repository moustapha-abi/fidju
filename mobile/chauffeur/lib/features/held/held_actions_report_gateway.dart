import 'package:fidju_shared/fidju_shared.dart';
import 'package:http/http.dart' as http;

/// `reportHeldDriverActions` (`docs/api/openapi.yaml`), rôle `TABLET`, `Idempotency-Key`
/// obligatoire (ADR 0092).
const ApiOperation reportHeldDriverActionsOperation = ApiOperation(
  operationId: 'reportHeldDriverActions',
  method: 'PUT',
  path: '/api/v1/tracking/held-driver-actions',
);

/// Jeton d'accès de l'identité `TABLET` (compte de service du téléphone, ADR 0040). Type à
/// part : le jeton d'un chauffeur ne doit jamais porter ce signalement. Aucune
/// implémentation réelle pour l'instant.
///
/// `accessToken` rend `null` sans jeton et peut lever [TokenRefreshUnavailable] ou
/// [NetworkUnavailable] quand Keycloak ne répond pas.
abstract interface class TabletAccessTokenSource implements AccessTokenSource {}

/// Issue d'un envoi du signalement.
sealed class HeldReportResult {
  const HeldReportResult();
}

/// `204` : le cœur a reçu et appliqué le signalement.
final class HeldReportAccepted extends HeldReportResult {
  const HeldReportAccepted();
}

/// Sans réponse exploitable (coupure, délai, 5xx, 429, demande en cours) : à renvoyer avec
/// la même clé, pas avant [retryAfter] s'il est donné.
final class HeldReportRetry extends HeldReportResult {
  const HeldReportRetry({this.retryAfter});

  final Duration? retryAfter;
}

/// Pas de jeton `TABLET`, ou `401` : à renvoyer avec la même clé sous un nouveau jeton.
final class HeldReportAuthRequired extends HeldReportResult {
  const HeldReportAuthRequired();
}

/// `403` (`TABLET_REVOKED`, `TABLET_IDENTITY_REQUIRED`, `FORBIDDEN`) : le téléphone n'est
/// pas admis. Le cœur n'a pas lu le signalement.
final class HeldReportForbidden extends HeldReportResult {
  const HeldReportForbidden({this.code});

  final String? code;
}

/// Autre refus définitif (`400`, `422`…) : ce signalement et sa clé sont abandonnés.
final class HeldReportRejected extends HeldReportResult {
  const HeldReportRejected({required this.status, this.code});

  final int status;
  final String? code;
}

/// Envoi du signalement au cœur. Remplaçable en test.
abstract interface class HeldActionsReportGateway {
  /// Envoie [body] sous [idempotencyKey]. Ne lève pas pour une coupure ou un refus.
  Future<HeldReportResult> send(Map<String, Object?> body, {required String idempotencyKey});
}

/// [HeldActionsReportGateway] d'après le contrat, sur un client d'API qui ne connaît que le
/// jeton de la tablette : ni session ni file du chauffeur.
class ApiHeldActionsReportGateway implements HeldActionsReportGateway {
  ApiHeldActionsReportGateway({required ApiConfig config, required this.tokens, http.Client? httpClient})
    : _client = ApiClient(config: config, httpClient: httpClient, tokens: tokens);

  final TabletAccessTokenSource tokens;
  final ApiClient _client;

  @override
  Future<HeldReportResult> send(Map<String, Object?> body, {required String idempotencyKey}) async {
    try {
      final String? token = await tokens.accessToken();
      // Sans jeton, rien ne part.
      if (token == null || token.isEmpty) return const HeldReportAuthRequired();
      final ApiResponse response = await _client.put(
        reportHeldDriverActionsOperation.path,
        body: body,
        idempotencyKey: idempotencyKey,
      );
      // Seul `204` dit que le signalement est appliqué.
      return response.status == 204 ? const HeldReportAccepted() : const HeldReportRetry();
    } on NetworkUnavailable {
      return const HeldReportRetry();
    } on TokenRefreshUnavailable {
      return const HeldReportRetry();
    } on ApiProblem catch (problem) {
      if (problem.status == 403) return HeldReportForbidden(code: problem.code);
      return switch (problem.kind) {
        ApiErrorKind.authRequired => const HeldReportAuthRequired(),
        ApiErrorKind.retryNow ||
        ApiErrorKind.retryAfter ||
        ApiErrorKind.unknown => HeldReportRetry(retryAfter: problem.retryAfter),
        ApiErrorKind.userFixable ||
        ApiErrorKind.definitive => HeldReportRejected(status: problem.status, code: problem.code),
      };
    }
  }

  /// Libère le client HTTP.
  void close() => _client.close();
}
