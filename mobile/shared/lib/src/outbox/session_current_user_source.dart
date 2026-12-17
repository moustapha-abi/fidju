import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../session/session_controller.dart';
import '../session/session_request_runner.dart';
import '../session/session_state.dart';
import 'outbox_types.dart';

/// [CurrentUserSource] branché sur la session (session et jetons).
///
/// [runAs] vérifie le compte et relève l'époque de la session dans le même
/// instant, sans attente entre les deux : le jeton d'un autre compte n'est donc
/// jamais joint à l'action, même si le compte change pendant l'acquisition du
/// jeton ([SessionChanged] devient [OutboxUserChanged]). Le renouvellement sur
/// `401` est celui de [SessionRequestRunner].
///
/// Le repère de session est l'époque de la session ([SessionController.sessionEpoch]),
/// la même que celle de [SessionRequestRunner] : un refus d'accès reçu en retard,
/// après une déconnexion puis une reconnexion du même compte, ne vise plus la
/// session courante (voir [refusalStillApplies]).
class SessionCurrentUserSource implements CurrentUserSource {
  SessionCurrentUserSource(this._ref);

  final Ref _ref;

  @override
  Future<String?> currentUserId() async {
    final SessionState state = await _ref.read(sessionControllerProvider.future);
    return state is SessionSignedIn ? state.userId : null;
  }

  @override
  Object? currentSessionMark() => _ref.read(sessionControllerProvider.notifier).sessionEpoch;

  @override
  bool refusalStillApplies(String userId, Object? mark) {
    final SessionState? state = _ref.read(sessionControllerProvider).value;
    final int epoch = _ref.read(sessionControllerProvider.notifier).sessionEpoch;
    // Même principe que `SessionRequestRunner._endIfCurrent` : seul le refus de la
    // session de la requête compte. Session terminée par ce refus (époque suivante,
    // pas de nouvelle connexion) ou autre compte connecté : il s'applique encore.
    return !(state is SessionSignedIn && state.userId == userId && mark is int && epoch != mark);
  }

  @override
  Future<T> runAs<T>(String userId, Future<T> Function() send) {
    final SessionState? state = _ref.read(sessionControllerProvider).value;
    if (state is! SessionSignedIn || state.userId != userId) {
      return Future<T>.error(const OutboxUserChanged());
    }
    final SessionController session = _ref.read(sessionControllerProvider.notifier);
    return SessionRequestRunner(session).run(send).catchError(
      (Object _) => throw const OutboxUserChanged(),
      test: (Object error) => error is SessionChanged,
    );
  }
}

/// Source du compte courant liée à la session.
final Provider<CurrentUserSource> sessionCurrentUserSourceProvider = Provider<CurrentUserSource>(
  (Ref ref) => SessionCurrentUserSource(ref),
);
