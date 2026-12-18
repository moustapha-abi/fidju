import 'package:chauffeur/core/session_reads.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Source de jeton dont le test décide du résultat.
class _Source implements AccessTokenSource {
  _Source({this.token, this.error});

  final String? token;
  final Object? error;

  @override
  Future<String?> accessToken() async {
    if (error != null) throw error!;
    return token;
  }
}

/// Une coupure du réseau pendant le renouvellement du jeton est une requête qui n'est pas partie
/// (issue #699) ; tout le reste traverse la source sans changement.
void main() {
  test('jeton rendu tel quel', () async {
    expect(await UnsentAwareTokenSource(_Source(token: 'jeton')).accessToken(), 'jeton');
    expect(await UnsentAwareTokenSource(_Source()).accessToken(), isNull);
  });

  test('coupure du réseau : RequestNotSent, même raison, toujours une NetworkUnavailable', () async {
    for (final NetworkFailure reason in NetworkFailure.values) {
      final UnsentAwareTokenSource source = UnsentAwareTokenSource(_Source(error: NetworkUnavailable(reason)));

      await expectLater(
        source.accessToken(),
        throwsA(
          allOf(
            isA<NetworkUnavailable>(),
            isA<RequestNotSent>().having((RequestNotSent e) => e.reason, 'reason', reason),
          ),
        ),
      );
    }
  });

  test('autres erreurs : inchangées (point de jeton en panne, session changée, refus du cœur)', () async {
    await expectLater(
      UnsentAwareTokenSource(_Source(error: const TokenRefreshUnavailable())).accessToken(),
      throwsA(isA<TokenRefreshUnavailable>()),
    );
    await expectLater(
      UnsentAwareTokenSource(_Source(error: const SessionChanged())).accessToken(),
      throwsA(isA<SessionChanged>()),
    );
    await expectLater(
      UnsentAwareTokenSource(_Source(error: const ApiProblem(status: 503))).accessToken(),
      throwsA(isA<ApiProblem>()),
    );
  });

  test('une RequestNotSent déjà levée n\'est pas enveloppée deux fois', () async {
    const RequestNotSent original = RequestNotSent(NetworkFailure.timeout);

    await expectLater(
      UnsentAwareTokenSource(_Source(error: original)).accessToken(),
      throwsA(same(original)),
    );
  });
}
