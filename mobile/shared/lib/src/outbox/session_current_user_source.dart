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
class SessionCurrentUserSource implements CurrentUserSource {
  SessionCurrentUserSource(this._ref);

  final Ref _ref;

  @override
  Future<String?> currentUserId() async {
    final SessionState state = await _ref.read(sessionControllerProvider.future);
    return state is SessionSignedIn ? state.userId : null;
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
