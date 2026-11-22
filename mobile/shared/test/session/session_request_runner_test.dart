import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import 'support.dart';

const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

http.Response _problem(int status, String code, {Map<String, String>? headers}) =>
    http.Response.bytes(
      utf8.encode(jsonEncode(<String, Object?>{
        'type': 'https://fidju.sn/erreurs/$code',
        'title': code,
        'status': status,
        'code': code,
      })),
      status,
      headers: <String, String>{'content-type': 'application/problem+json', ...?headers},
    );

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);
  late SessionHarness h;
  late List<http.Request> seen;
  late ApiClient client;
  late SessionRequestRunner runner;
  late http.Response Function(http.Request request) respond;

  Future<void> setUpSession() async {
    h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
    await h.loaded();
    h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
    seen = <http.Request>[];
    client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        seen.add(request);
        return respond(request);
      }),
      tokens: SessionAccessTokenSource(h.controller),
    );
    runner = SessionRequestRunner(h.controller);
  }

  tearDown(() => h.dispose());

  String bearerOf(http.Request r) => r.headers['Authorization'] ?? '';

  test('la requête part avec le jeton d’accès de la session', () async {
    await setUpSession();
    respond = (http.Request r) => http.Response('{}', 200);

    await runner.run(() => client.get('/api/v1/me'));

    expect(bearerOf(seen.single), 'Bearer ${grantFor(_userA).accessToken}');
  });

  test('401 : un renouvellement puis un seul nouvel essai, avec la même clé d’idempotence', () async {
    await setUpSession();
    final String key = IdempotencyKey.generate();
    respond = (http.Request r) => bearerOf(r).contains(grantFor(_userA, marker: 'b').accessToken)
        ? http.Response('{"ok":true}', 201)
        : _problem(401, 'UNAUTHENTICATED');

    final ApiResponse response = await runner.run(
      () => client.post('/api/v1/rides', body: <String, Object?>{}, idempotencyKey: key),
    );

    expect(response.status, 201);
    expect(seen, hasLength(2));
    expect(seen.map((http.Request r) => r.headers['Idempotency-Key']), <String?>[key, key]);
    expect(h.refresher.received, <String>['refresh-a']);
    expect(h.current, isA<SessionSignedIn>());
  });

  test('401 deux fois : une seule relance, puis jetons effacés et reconnexion demandée', () async {
    final FakeQueue queue = FakeQueue();
    h = SessionHarness(
      store: storeWithSession(_userA, start: start),
      listeners: <UserScopeListener>[queue],
      start: start,
    );
    await h.loaded();
    h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
    seen = <http.Request>[];
    client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        seen.add(request);
        return _problem(401, 'UNAUTHENTICATED');
      }),
      tokens: SessionAccessTokenSource(h.controller),
    );
    runner = SessionRequestRunner(h.controller);

    await expectLater(
      runner.run(() => client.get('/api/v1/me')),
      throwsA(isA<ApiProblem>().having((ApiProblem p) => p.status, 'status', 401)),
    );

    expect(seen, hasLength(2), reason: 'un essai, un renouvellement, un seul nouvel essai');
    expect(h.refresher.received, hasLength(1));
    expect(h.current, const SessionExpired(SessionEndReason.unauthorized));
    expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
    expect(queue.expiredCalls, 1);
    expect(queue.userChangedCalls, 0);
  });

  test('plusieurs requêtes en 401 ensemble : un seul renouvellement', () async {
    await setUpSession();
    h.refresher.gate = Completer<SessionGrant>();
    respond = (http.Request r) => bearerOf(r).contains(grantFor(_userA, marker: 'b').accessToken)
        ? http.Response('{}', 200)
        : _problem(401, 'UNAUTHENTICATED');

    final List<Future<ApiResponse>> calls = <Future<ApiResponse>>[
      for (int i = 0; i < 3; i++) runner.run(() => client.get('/api/v1/me')),
    ];
    await Future<void>.delayed(Duration.zero);
    await Future<void>.delayed(Duration.zero);
    h.refresher.gate!.complete(grantFor(_userA, marker: 'b'));
    final List<ApiResponse> responses = await Future.wait(calls);

    expect(responses.map((ApiResponse r) => r.status), everyElement(200));
    expect(h.refresher.received, hasLength(1));
  });

  test('401 puis renouvellement refusé : session expirée, pas de nouvel essai', () async {
    await setUpSession();
    h.refresher.failure = const TokenRefreshRejected();
    respond = (http.Request r) => _problem(401, 'UNAUTHENTICATED');

    await expectLater(runner.run(() => client.get('/api/v1/me')), throwsA(isA<ApiProblem>()));

    expect(seen, hasLength(1));
    expect(h.current, const SessionExpired(SessionEndReason.refreshRejected));
  });

  test('401 puis réseau coupé pendant le renouvellement : l’erreur réseau remonte, session gardée', () async {
    await setUpSession();
    h.refresher.failure = const NetworkUnavailable(NetworkFailure.unreachable);
    respond = (http.Request r) => _problem(401, 'UNAUTHENTICATED');

    await expectLater(
      runner.run(() => client.get('/api/v1/me')),
      throwsA(isA<NetworkUnavailable>()),
    );

    expect(h.current, isA<SessionSignedIn>());
  });

  for (final (String code, SessionEndReason reason) in <(String, SessionEndReason)>[
    ('ACCOUNT_DISABLED', SessionEndReason.accountDisabled),
    ('TABLET_REVOKED', SessionEndReason.tabletRevoked),
    ('TABLET_IDENTITY_REQUIRED', SessionEndReason.tabletIdentityRequired),
  ]) {
    test('403 $code : jetons effacés tout de suite, sans nouvel essai', () async {
      await setUpSession();
      respond = (http.Request r) => _problem(403, code);

      await expectLater(
        runner.run(() => client.get('/api/v1/me')),
        throwsA(isA<ApiProblem>().having((ApiProblem p) => p.code, 'code', code)),
      );

      expect(seen, hasLength(1));
      expect(h.refresher.received, isEmpty);
      expect(h.current, SessionExpired(reason));
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
    });
  }

  test('un 403 d’un autre code, ou un autre échec, ne touche pas à la session', () async {
    await setUpSession();
    respond = (http.Request r) => _problem(403, 'FORBIDDEN');
    await expectLater(runner.run(() => client.get('/api/v1/me')), throwsA(isA<ApiProblem>()));
    respond = (http.Request r) => _problem(409, 'RIDE_IN_PROGRESS');
    await expectLater(runner.run(() => client.get('/api/v1/me')), throwsA(isA<ApiProblem>()));
    respond = (http.Request r) => _problem(503, 'SERVICE_UNAVAILABLE');
    await expectLater(runner.run(() => client.get('/api/v1/me')), throwsA(isA<ApiProblem>()));

    expect(h.current, isA<SessionSignedIn>());
    expect(h.refresher.received, isEmpty);
  });

  test('sans session, un 401 remonte tel quel sans renouvellement', () async {
    h = SessionHarness(start: start);
    await h.loaded();
    seen = <http.Request>[];
    client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        seen.add(request);
        return _problem(401, 'UNAUTHENTICATED');
      }),
      tokens: SessionAccessTokenSource(h.controller),
    );

    await expectLater(
      SessionRequestRunner(h.controller).run(() => client.get('/api/v1/me')),
      throwsA(isA<ApiProblem>()),
    );

    expect(seen, hasLength(1));
    expect(h.refresher.received, isEmpty);
    expect(h.current, isA<SessionSignedOut>());
  });

  test('un jeton proche de l’expiration est renouvelé avant l’envoi de la requête', () async {
    await setUpSession();
    h.clock.now = start.add(const Duration(seconds: 270));
    respond = (http.Request r) => http.Response('{}', 200);

    await runner.run(() => client.get('/api/v1/me'));

    expect(h.refresher.received, hasLength(1));
    expect(bearerOf(seen.single), 'Bearer ${grantFor(_userA, marker: 'b').accessToken}');
  });
}
