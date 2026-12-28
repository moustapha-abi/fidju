import 'dart:convert';

import 'package:chauffeur/features/held/held_actions_report_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

class _Tokens implements TabletAccessTokenSource {
  _Tokens([this.token = 'jeton-tablette']);

  final String? token;
  Object? failure;

  @override
  Future<String?> accessToken() async {
    if (failure != null) throw failure!;
    return token;
  }
}

const Map<String, Object?> _body = <String, Object?>{'drivers': <Object?>[]};

ApiHeldActionsReportGateway _gateway(Future<http.Response> Function(http.Request) handler, {_Tokens? tokens}) =>
    ApiHeldActionsReportGateway(
      config: ApiConfig(baseUrl: Uri.parse('https://api.test')),
      tokens: tokens ?? _Tokens(),
      httpClient: MockClient(handler),
    );

Future<HeldReportResult> _answer(int status, {String? code, Map<String, String> headers = const <String, String>{}}) =>
    _gateway(
      (http.Request request) async => http.Response(
        code == null ? '' : jsonEncode(<String, Object>{'status': status, 'code': code}),
        status,
        headers: headers,
      ),
    ).send(_body, idempotencyKey: IdempotencyKey.generate());

void main() {
  test('PUT sous le jeton de la tablette, avec la clé et le corps ; 204 accepté', () async {
    final String key = IdempotencyKey.generate();
    final List<http.Request> sent = <http.Request>[];
    final HeldReportResult result = await _gateway((http.Request request) async {
      sent.add(request);
      return http.Response('', 204);
    }).send(_body, idempotencyKey: key);

    expect(result, isA<HeldReportAccepted>());
    expect(sent.single.method, 'PUT');
    expect(sent.single.url.path, '/api/v1/tracking/held-driver-actions');
    expect(sent.single.headers['Authorization'], 'Bearer jeton-tablette');
    expect(sent.single.headers['Idempotency-Key'], key);
    expect(jsonDecode(sent.single.body), _body);
  });

  test('un autre succès que 204 n\'est pas tenu pour appliqué', () async {
    expect(await _answer(200), isA<HeldReportRetry>());
  });

  test('429 : renvoi après Retry-After', () async {
    final HeldReportResult result = await _answer(429, headers: <String, String>{'retry-after': '42'});
    expect((result as HeldReportRetry).retryAfter, const Duration(seconds: 42));
  });

  test('5xx et demande en cours : renvoi', () async {
    expect(await _answer(503), isA<HeldReportRetry>());
    expect(await _answer(409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), isA<HeldReportRetry>());
  });

  test('401 : nouveau jeton nécessaire', () async {
    expect(await _answer(401), isA<HeldReportAuthRequired>());
  });

  test('403 : téléphone refusé, avec le code', () async {
    final HeldReportResult result = await _answer(403, code: 'TABLET_REVOKED');
    expect((result as HeldReportForbidden).code, 'TABLET_REVOKED');
  });

  test('400 et 422 : refus définitif', () async {
    expect(await _answer(400, code: 'VALIDATION_ERROR'), isA<HeldReportRejected>());
    expect(await _answer(422, code: 'IDEMPOTENCY_KEY_REUSED'), isA<HeldReportRejected>());
  });

  test('coupure réseau : renvoi', () async {
    final HeldReportResult result = await _gateway(
      (http.Request request) async => throw http.ClientException('coupure'),
    ).send(_body, idempotencyKey: IdempotencyKey.generate());
    expect(result, isA<HeldReportRetry>());
  });

  test('sans jeton, ou Keycloak en panne : rien ne part', () async {
    int calls = 0;
    Future<http.Response> count(http.Request request) async {
      calls++;
      return http.Response('', 204);
    }

    expect(
      await _gateway(count, tokens: _Tokens(null)).send(_body, idempotencyKey: IdempotencyKey.generate()),
      isA<HeldReportAuthRequired>(),
    );
    final _Tokens down = _Tokens()..failure = const NetworkUnavailable(NetworkFailure.unreachable);
    expect(
      await _gateway(count, tokens: down).send(_body, idempotencyKey: IdempotencyKey.generate()),
      isA<HeldReportRetry>(),
    );
    expect(calls, 0);
  });
}
