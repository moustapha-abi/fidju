import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/features/auth/passenger_auth_api.dart';

class _Tokens implements AccessTokenSource {
  @override
  Future<String?> accessToken() async => 'jeton-qui-ne-doit-pas-partir';
}

PassengerAuthApi _api(MockClientHandler handler) => PassengerAuthApi(ApiClient(
  config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
  httpClient: MockClient(handler),
  tokens: _Tokens(),
));

http.Response _json(int status, Object body) => http.Response(
  jsonEncode(body),
  status,
  headers: <String, String>{'content-type': 'application/json'},
);

void main() {
  test('requestOtp : corps, langue française, clé d’idempotence, aucun jeton', () async {
    late http.Request seen;
    final PassengerAuthApi api = _api((http.Request request) async {
      seen = request;
      return _json(202, <String, Object?>{
        'otpRequestId': '11111111-1111-4111-8111-111111111111',
        'expiresAt': '2026-11-22T10:05:00Z',
        'resendAvailableAt': '2026-11-22T10:01:00Z',
      });
    });
    final String key = IdempotencyKey.generate();

    final OtpRequestCreated created = await api.requestOtp(
      phoneNumber: '+221771234567',
      idempotencyKey: key,
    );

    expect(seen.method, 'POST');
    expect(seen.url.path, ApiOperation.requestOtp.path);
    expect(jsonDecode(seen.body), <String, Object?>{'phoneNumber': '+221771234567', 'language': 'fr'});
    expect(seen.headers['Idempotency-Key'], key);
    expect(seen.headers.containsKey('Authorization'), isFalse);
    expect(seen.url.query, isEmpty, reason: 'aucune donnée dans l’adresse');
    expect(created.otpRequestId, '11111111-1111-4111-8111-111111111111');
    expect(created.resendAvailableAt, DateTime.utc(2026, 11, 22, 10, 1));
    expect(created.expiresAt, DateTime.utc(2026, 11, 22, 10, 5));
  });

  test('verifyOtp : pas de clé d’idempotence, pas de jeton, jetons renvoyés', () async {
    late http.Request seen;
    final PassengerAuthApi api = _api((http.Request request) async {
      seen = request;
      return _json(200, <String, Object?>{
        'accessToken': 'acces',
        'refreshToken': 'renouvellement',
        'tokenType': 'Bearer',
        'expiresIn': 300,
        'refreshExpiresIn': 1800,
        'userId': '22222222-2222-4222-8222-222222222222',
        'newAccount': true,
      });
    });

    final SessionGrant grant = await api.verifyOtp(
      otpRequestId: '11111111-1111-4111-8111-111111111111',
      phoneNumber: '+221771234567',
      code: '123456',
    );

    expect(seen.url.path, ApiOperation.verifyOtp.path);
    expect(jsonDecode(seen.body), <String, Object?>{
      'otpRequestId': '11111111-1111-4111-8111-111111111111',
      'phoneNumber': '+221771234567',
      'code': '123456',
    });
    expect(seen.headers.containsKey('Idempotency-Key'), isFalse);
    expect(seen.headers.containsKey('Authorization'), isFalse);
    expect(grant.accessToken, 'acces');
    expect(grant.refreshToken, 'renouvellement');
    expect(grant.expiresIn, 300);
    expect(grant.refreshExpiresIn, 1800);
    expect(grant.toString(), isNot(contains('acces')));
  });

  test('les erreurs du cœur remontent en ApiProblem avec leur code et Retry-After', () async {
    final PassengerAuthApi api = _api((http.Request request) async => http.Response(
      jsonEncode(<String, Object?>{
        'type': 'x', 'title': 'x', 'status': 429, 'code': 'OTP_LOCKED',
      }),
      429,
      headers: <String, String>{'content-type': 'application/problem+json', 'retry-after': '300'},
    ));

    await expectLater(
      api.verifyOtp(otpRequestId: 'a', phoneNumber: '+221771234567', code: '1234'),
      throwsA(isA<ApiProblem>()
          .having((ApiProblem p) => p.code, 'code', 'OTP_LOCKED')
          .having((ApiProblem p) => p.retryAfter, 'retryAfter', const Duration(seconds: 300))),
    );
  });

  test('une réponse 2xx hors contrat est une panne du serveur, sans détail', () async {
    final PassengerAuthApi api = _api((http.Request request) async => _json(202, <String, Object?>{}));
    await expectLater(
      api.requestOtp(phoneNumber: '+221771234567', idempotencyKey: IdempotencyKey.generate()),
      throwsA(isA<ApiProblem>().having((ApiProblem p) => p.kind, 'kind', ApiErrorKind.retryNow)),
    );
    final PassengerAuthApi api2 = _api((http.Request request) async => _json(200, <String, Object?>{'accessToken': 'a'}));
    await expectLater(
      api2.verifyOtp(otpRequestId: 'a', phoneNumber: '+221771234567', code: '1234'),
      throwsA(isA<ApiProblem>()),
    );
  });
}
