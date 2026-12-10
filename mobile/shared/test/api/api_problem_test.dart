import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

ApiProblem _problem(int status, [String? code]) =>
    ApiProblem(status: status, code: code);

void main() {
  group('classement des erreurs (ApiErrorKind)', () {
    test('règles d’idempotence du contrat', () {
      expect(_problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS').kind, ApiErrorKind.retryAfter);
      expect(_problem(422, 'IDEMPOTENCY_KEY_REUSED').kind, ApiErrorKind.definitive);
      expect(_problem(400, 'IDEMPOTENCY_KEY_MISSING').kind, ApiErrorKind.definitive);
      expect(_problem(422, 'IDEMPOTENCY_KEY_REUSED').canRetryWithSameKey, isFalse);
    });

    test('5xx et 429 : renvoi permis avec la même clé', () {
      expect(_problem(500).kind, ApiErrorKind.retryNow);
      expect(_problem(503, 'CODE_INCONNU').kind, ApiErrorKind.retryNow);
      expect(_problem(429, 'RATE_LIMITED').kind, ApiErrorKind.retryAfter);
      expect(_problem(429, 'OTP_LOCKED').kind, ApiErrorKind.retryAfter);
      expect(_problem(500).canRetryWithSameKey, isTrue);
      expect(_problem(429).canRetryWithSameKey, isTrue);
    });

    test('authentification, validation, refus métier', () {
      expect(_problem(401, 'UNAUTHENTICATED').kind, ApiErrorKind.authRequired);
      expect(_problem(400, 'VALIDATION_ERROR').kind, ApiErrorKind.userFixable);
      expect(_problem(422, 'OTP_INVALID').kind, ApiErrorKind.userFixable);
      expect(_problem(403, 'ACCOUNT_DISABLED').kind, ApiErrorKind.definitive);
      expect(_problem(404, 'RESOURCE_NOT_FOUND').kind, ApiErrorKind.definitive);
      expect(_problem(409, 'USER_ALREADY_EXISTS').kind, ApiErrorKind.definitive);
      expect(_problem(404).canRetryWithSameKey, isFalse);
    });

    test('statut hors 400 à 599 : inconnue', () {
      expect(_problem(302).kind, ApiErrorKind.unknown);
      expect(_problem(600).kind, ApiErrorKind.unknown);
    });
  });

  group('fromResponse', () {
    test('objet complet', () {
      final ApiProblem problem = ApiProblem.fromResponse(
        status: 422,
        headers: <String, String>{'idempotent-replayed': 'TRUE'},
        body: <String, Object?>{
          'type': 'https://fidju.sn/e', 'title': 'T', 'status': 422, 'detail': 'D',
          'code': 'OTP_INVALID', 'traceId': 'abc',
          'errors': <Object?>[
            <String, Object?>{'field': 'code', 'message': 'Incorrect'},
            <String, Object?>{'field': 3},
            'n’importe quoi',
          ],
        },
      );
      expect(problem.status, 422);
      expect(problem.type, 'https://fidju.sn/e');
      expect(problem.title, 'T');
      expect(problem.detail, 'D');
      expect(problem.code, 'OTP_INVALID');
      expect(problem.traceId, 'abc');
      expect(problem.errors, hasLength(1));
      expect(problem.replayed, isTrue);
    });

    test('le corps objet est gardé, un corps illisible donne null', () {
      final ApiProblem withBody = ApiProblem.fromResponse(
        status: 409,
        headers: <String, String>{},
        body: <String, Object?>{
          'code': 'WAVE_PAYMENT_PENDING',
          'pendingWaveRides': <Object?>[<String, Object?>{'rideId': 'r-1'}],
        },
      );
      expect(withBody.body?['pendingWaveRides'], isA<List<Object?>>());
      expect(
        ApiProblem.fromResponse(status: 409, headers: <String, String>{}, body: 'texte').body,
        isNull,
      );
      expect(ApiProblem.fromResponse(status: 409, headers: <String, String>{}).body, isNull);
    });

    test('le statut HTTP prime sur celui du corps', () {
      final ApiProblem problem = ApiProblem.fromResponse(
        status: 500, headers: <String, String>{}, body: <String, Object?>{'status': 400},
      );
      expect(problem.status, 500);
    });

    test('toString sans détail ni corps', () {
      const ApiProblem problem = ApiProblem(
        status: 422, code: 'OTP_INVALID', traceId: 't-1', detail: 'détail confidentiel',
      );
      expect(problem.toString(), 'ApiProblem(status: 422, code: OTP_INVALID, traceId: t-1)');
    });
  });

  group('parseRetryAfter', () {
    final DateTime now = DateTime.utc(2026, 11, 22, 10);
    test('secondes', () {
      expect(parseRetryAfter('0'), Duration.zero);
      expect(parseRetryAfter(' 120 '), const Duration(seconds: 120));
    });
    test('date HTTP dans le futur, passée', () {
      expect(parseRetryAfter('Sun, 22 Nov 2026 10:01:30 GMT', now: () => now), const Duration(seconds: 90));
      expect(parseRetryAfter('Sun, 22 Nov 2026 09:00:00 GMT', now: () => now), Duration.zero);
    });
    test('absent, vide, illisible, négatif', () {
      expect(parseRetryAfter(null), isNull);
      expect(parseRetryAfter(''), isNull);
      expect(parseRetryAfter('bientôt'), isNull);
      expect(parseRetryAfter('-5'), isNull);
    });
  });

  test('NetworkUnavailable : message sans détail de l’exception d’origine', () {
    expect(const NetworkUnavailable(NetworkFailure.timeout).toString(), 'NetworkUnavailable(timeout)');
  });
}
