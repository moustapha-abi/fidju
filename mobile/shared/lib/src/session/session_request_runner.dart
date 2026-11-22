import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../api/api_problem.dart';
import 'session_controller.dart';
import 'session_state.dart';

/// Enveloppe de renvoi sur `401` pour les appels authentifiés.
///
/// - `401` : un renouvellement des jetons (un seul, même si plusieurs requêtes
///   échouent ensemble), puis **un seul** nouvel essai. Si le nouvel essai reçoit
///   encore `401`, les jetons sont effacés et la reconnexion est demandée.
/// - `403 ACCOUNT_DISABLED`, `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` :
///   jetons effacés sans attendre, session terminée, pas de nouvel essai.
/// - Tout autre échec remonte tel quel. Si le renouvellement lui-même est
///   impossible (réseau), l'erreur du renouvellement remonte, sans terminer
///   la session.
///
/// La requête [request] est rejouée telle quelle : elle garde sa clé
/// d'idempotence, générée une fois par l'appelant. N'enveloppe pas les routes
/// d'authentification (`requestOtp`, `verifyOtp`), qui n'ont pas de jeton.
class SessionRequestRunner {
  SessionRequestRunner(this._session);

  final SessionController _session;

  static const Map<String, SessionEndReason> _forbiddenCodes = <String, SessionEndReason>{
    'ACCOUNT_DISABLED': SessionEndReason.accountDisabled,
    'TABLET_REVOKED': SessionEndReason.tabletRevoked,
    'TABLET_IDENTITY_REQUIRED': SessionEndReason.tabletIdentityRequired,
  };

  Future<T> run<T>(Future<T> Function() request) async {
    final int version = _session.tokenVersion;
    try {
      return await request();
    } on ApiProblem catch (problem) {
      if (problem.kind != ApiErrorKind.authRequired) {
        await _endIfForbidden(problem);
        rethrow;
      }
      if (!await _session.renewAfterUnauthorized(version)) rethrow;
      try {
        return await request();
      } on ApiProblem catch (second) {
        if (second.kind == ApiErrorKind.authRequired) {
          await _session.endBecause(SessionEndReason.unauthorized);
        } else {
          await _endIfForbidden(second);
        }
        rethrow;
      }
    }
  }

  Future<void> _endIfForbidden(ApiProblem problem) async {
    final SessionEndReason? reason = problem.status == 403 ? _forbiddenCodes[problem.code] : null;
    if (reason != null) await _session.endBecause(reason);
  }
}

/// Enveloppe de renvoi sur `401`, adossée à la session de l'app.
final Provider<SessionRequestRunner> sessionRequestRunnerProvider = Provider<SessionRequestRunner>(
  (Ref ref) => SessionRequestRunner(ref.read(sessionControllerProvider.notifier)),
);
