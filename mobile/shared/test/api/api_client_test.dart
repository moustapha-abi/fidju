import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

class _Tokens implements AccessTokenSource {
  _Tokens(this.token);
  final String? token;
  @override
  Future<String?> accessToken() async => token;
}


ApiClient _client(MockClientHandler handler, {String? token = 'jeton-de-test'}) => ApiClient(
  config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
  httpClient: MockClient(handler),
  tokens: token == null ? null : _Tokens(token),
  now: () => DateTime.utc(2026, 11, 22, 10),
);

/// Réponse Problem Details encodée en UTF-8, comme le serveur (le type de contenu
/// `application/problem+json` ne porte pas de charset).
http.Response _problem(int status, Map<String, Object?> body, {Map<String, String>? headers}) =>
    http.Response.bytes(utf8.encode(jsonEncode(body)), status, headers: <String, String>{
      'content-type': 'application/problem+json',
      ...?headers,
    });

void main() {
  group('requête', () {
    test('en-têtes, jeton, langue et clé d’idempotence sans corps lisible dans les erreurs', () async {
      late http.Request seen;
      final ApiClient client = _client((http.Request request) async {
        seen = request;
        return http.Response('{"id":"abc"}', 201, headers: <String, String>{
          'content-type': 'application/json',
          'idempotent-replayed': 'true',
        });
      });
      final String key = IdempotencyKey.generate();
      final ApiResponse response = await client.post(
        '/api/v1/rides', body: <String, Object?>{'pickup': 'marche'}, idempotencyKey: key,
      );
      expect(seen.method, 'POST');
      expect(seen.url.toString(), 'https://api.exemple.test/api/v1/rides');
      expect(seen.headers['Authorization'], 'Bearer jeton-de-test');
      expect(seen.headers['Accept-Language'], 'fr');
      expect(seen.headers['Accept'], contains('application/json'));
      expect(seen.headers['Idempotency-Key'], key);
      expect(seen.headers['Content-Type'], startsWith('application/json'));
      expect(jsonDecode(seen.body), <String, Object?>{'pickup': 'marche'});
      expect(response.status, 201);
      expect(response.json, <String, Object?>{'id': 'abc'});
      expect(response.replayed, isTrue);
    });

    test('GET sans corps ni Content-Type, requête en paramètres, appel sans jeton', () async {
      late http.Request seen;
      final ApiClient client = _client((http.Request request) async {
        seen = request;
        return http.Response('', 204);
      });
      final ApiResponse response = await client.get(
        '/api/v1/places/landmarks', query: <String, String>{'limit': '20'}, authenticated: false,
      );
      expect(seen.url.toString(), 'https://api.exemple.test/api/v1/places/landmarks?limit=20');
      expect(seen.headers.containsKey('Authorization'), isFalse);
      expect(seen.headers.containsKey('Content-Type'), isFalse);
      expect(seen.headers.containsKey('Idempotency-Key'), isFalse);
      expect(response.json, isNull);
      expect(response.replayed, isFalse);
    });

    test('sans session, aucun en-tête Authorization', () async {
      late http.Request seen;
      final ApiClient client = _client((http.Request request) async {
        seen = request;
        return http.Response('{}', 200);
      }, token: null);
      await client.get('/api/v1/me');
      expect(seen.headers.containsKey('Authorization'), isFalse);
    });

    test('put, patch et delete envoient la bonne méthode', () async {
      final List<String> methods = <String>[];
      final ApiClient client = _client((http.Request request) async {
        methods.add(request.method);
        return http.Response('{}', 200);
      });
      await client.put('/a', body: <String, Object?>{});
      await client.patch('/a', body: <String, Object?>{});
      await client.delete('/a', idempotencyKey: IdempotencyKey.generate());
      expect(methods, <String>['PUT', 'PATCH', 'DELETE']);
    });

    test('une adresse de base avec chemin est conservée', () async {
      late Uri seen;
      final ApiClient client = ApiClient(
        config: ApiConfig(baseUrl: Uri.parse('https://exemple.test/cote/')),
        httpClient: MockClient((http.Request request) async {
          seen = request.url;
          return http.Response('{}', 200);
        }),
      );
      await client.get('/api/v1/me');
      expect(seen.toString(), 'https://exemple.test/cote/api/v1/me');
    });
  });

  group('erreurs du cœur', () {
    test('Problem Details : code, statut, Retry-After et erreurs de champ', () async {
      final ApiClient client = _client((http.Request request) async => _problem(
        429,
        <String, Object?>{
          'type': 'https://fidju.sn/erreurs/rate-limited',
          'title': 'Trop de demandes',
          'status': 429,
          'code': 'RATE_LIMITED',
          'traceId': 'trace-1',
          'errors': <Object?>[
            <String, Object?>{'field': 'phone', 'message': 'Numéro invalide'},
          ],
        },
        headers: <String, String>{'Retry-After': '30'},
      ));
      try {
        await client.post('/api/v1/auth/otp/requests', idempotencyKey: IdempotencyKey.generate());
        fail('ApiProblem attendue');
      } on ApiProblem catch (problem) {
        expect(problem.status, 429);
        expect(problem.code, 'RATE_LIMITED');
        expect(problem.traceId, 'trace-1');
        expect(problem.retryAfter, const Duration(seconds: 30));
        expect(problem.errors.single.field, 'phone');
        expect(problem.errors.single.message, 'Numéro invalide');
        expect(problem.kind, ApiErrorKind.retryAfter);
        expect(problem.canRetryWithSameKey, isTrue);
      }
    });

    test('Retry-After en date HTTP, calculé depuis l’horloge injectée', () async {
      final ApiClient client = _client((http.Request request) async => _problem(
        429, <String, Object?>{'status': 429, 'code': 'OTP_LOCKED'},
        headers: <String, String>{'Retry-After': 'Sun, 22 Nov 2026 10:05:00 GMT'},
      ));
      await expectLater(
        client.get('/x'),
        throwsA(isA<ApiProblem>().having((ApiProblem p) => p.retryAfter, 'retryAfter', const Duration(minutes: 5))),
      );
    });

    test('code inconnu : classé par statut', () async {
      final ApiClient client = _client((http.Request request) async =>
          _problem(422, <String, Object?>{'status': 422, 'code': 'CODE_APPARU_PLUS_TARD'}));
      await expectLater(
        client.get('/x'),
        throwsA(isA<ApiProblem>()
            .having((ApiProblem p) => p.code, 'code', 'CODE_APPARU_PLUS_TARD')
            .having((ApiProblem p) => p.kind, 'kind', ApiErrorKind.userFixable)),
      );
    });

    test('corps qui n’est pas du JSON : repli sur le statut', () async {
      final ApiClient client = _client((http.Request request) async =>
          http.Response('<html>502 Bad Gateway</html>', 502, headers: <String, String>{'content-type': 'text/html'}));
      await expectLater(
        client.get('/x'),
        throwsA(isA<ApiProblem>()
            .having((ApiProblem p) => p.status, 'status', 502)
            .having((ApiProblem p) => p.code, 'code', isNull)
            .having((ApiProblem p) => p.kind, 'kind', ApiErrorKind.retryNow)),
      );
    });

    test('corps JSON qui n’est pas un objet : repli sur le statut', () async {
      final ApiClient client = _client((http.Request request) async => http.Response('[1,2]', 404));
      await expectLater(
        client.get('/x'),
        throwsA(isA<ApiProblem>().having((ApiProblem p) => p.kind, 'kind', ApiErrorKind.definitive)),
      );
    });

    test('réponse rejouée en erreur : Idempotent-Replayed exposé', () async {
      final ApiClient client = _client((http.Request request) async => _problem(
        409, <String, Object?>{'status': 409, 'code': 'RIDE_ALREADY_ACCEPTED'},
        headers: <String, String>{'Idempotent-Replayed': 'true'},
      ));
      await expectLater(
        client.post('/x', idempotencyKey: IdempotencyKey.generate()),
        throwsA(isA<ApiProblem>().having((ApiProblem p) => p.replayed, 'replayed', isTrue)),
      );
    });
  });

  group('coupure réseau', () {
    test('socket coupée : NetworkUnavailable, renvoi possible avec la même clé', () async {
      int calls = 0;
      final List<String?> keys = <String?>[];
      final ApiClient client = _client((http.Request request) async {
        calls++;
        keys.add(request.headers['Idempotency-Key']);
        if (calls == 1) throw const SocketException('connexion perdue vers api.exemple.test');
        return http.Response('{"ok":true}', 200);
      });
      final String key = IdempotencyKey.generate();
      await expectLater(
        client.post('/api/v1/rides', body: <String, Object?>{'a': 1}, idempotencyKey: key),
        throwsA(isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.unreachable)),
      );
      final ApiResponse second = await client.post(
        '/api/v1/rides', body: <String, Object?>{'a': 1}, idempotencyKey: key,
      );
      expect(second.status, 200);
      expect(keys, <String?>[key, key]);
    });

    test('ClientException de la bibliothèque : NetworkUnavailable', () async {
      final ApiClient client = _client((http.Request request) async =>
          throw http.ClientException('échec', request.url));
      await expectLater(client.get('/x'), throwsA(isA<NetworkUnavailable>()));
    });

    test('délai dépassé : NetworkUnavailable(timeout)', () async {
      final Completer<http.Response> never = Completer<http.Response>();
      final ApiClient client = _client((http.Request request) => never.future);
      await expectLater(
        client.get('/x', timeout: const Duration(milliseconds: 20)),
        throwsA(isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.timeout)),
      );
    });
  });

  group('transport sécurisé', () {
    Future<Map<String, String>> headersSentTo(String baseUrl, {required bool debug}) async {
      late Map<String, String> seen;
      final ApiClient client = ApiClient(
        config: ApiConfig(baseUrl: Uri.parse(baseUrl), debug: debug),
        httpClient: MockClient((http.Request request) async {
          seen = request.headers;
          return http.Response('{}', 200, headers: const <String, String>{'content-type': 'application/json'});
        }),
        tokens: _Tokens('jeton-de-test'),
      );
      await client.get('/x');
      return seen;
    }

    test('https : le jeton est joint', () async {
      expect((await headersSentTo('https://api.exemple.test', debug: false))['Authorization'], 'Bearer jeton-de-test');
    });

    test('http vers un hôte non local : aucun jeton, même en debug', () async {
      expect((await headersSentTo('http://api.exemple.test', debug: true)).containsKey('Authorization'), isFalse);
      expect((await headersSentTo('http://api.exemple.test', debug: false)).containsKey('Authorization'), isFalse);
    });

    test('http vers un hôte local : jeton joint en debug seulement', () async {
      expect((await headersSentTo('http://10.0.2.2:8080', debug: true))['Authorization'], 'Bearer jeton-de-test');
      expect((await headersSentTo('http://10.0.2.2:8080', debug: false)).containsKey('Authorization'), isFalse);
    });

    test('aucune redirection suivie : une 3xx est une réponse inconnue', () async {
      late bool follows;
      final ApiClient client = _client((http.Request request) async {
        follows = request.followRedirects;
        return http.Response('', 302, headers: const <String, String>{'location': 'http://autre.exemple.test/'});
      });
      await expectLater(
        client.get('/x'),
        throwsA(isA<ApiProblem>().having((ApiProblem e) => e.kind, 'kind', ApiErrorKind.unknown)),
      );
      expect(follows, isFalse);
    });

    test('une clé d\'idempotence qui n\'est pas un UUID v4 est refusée', () async {
      final ApiClient client = _client((http.Request request) async => http.Response('{}', 200));
      await expectLater(
        client.post('/x', idempotencyKey: '+221770000000'),
        throwsA(isA<AssertionError>()),
      );
    });
  });

  group('délai global', () {
    test('un seul délai couvre les en-têtes puis le corps', () async {
      // En-têtes après 60 ms, corps après 60 ms de plus : 120 ms au total, pour
      // un délai de 100 ms. Deux compteurs séparés de 100 ms laisseraient passer.
      final ApiClient client = ApiClient(
        config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
        httpClient: MockClient.streaming((http.BaseRequest request, http.ByteStream body) async {
          await Future<void>.delayed(const Duration(milliseconds: 60));
          return http.StreamedResponse(
            Stream<List<int>>.fromFuture(
              Future<List<int>>.delayed(const Duration(milliseconds: 60), () => utf8.encode('{}')),
            ),
            200,
            headers: const <String, String>{'content-type': 'application/json'},
          );
        }),
        now: () => DateTime.utc(2026, 11, 22, 10),
      );
      await expectLater(
        client.get('/x', timeout: const Duration(milliseconds: 100)),
        throwsA(isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.timeout)),
      );
    });
  });

  group('données sensibles', () {
    test('ni jeton ni corps de requête dans les messages d’erreur', () async {
      const String secretCode = '482913';
      const String token = 'jeton-secret-xyz';
      final List<Object> errors = <Object>[];
      for (final MockClientHandler handler in <MockClientHandler>[
        (http.Request request) async => _problem(422, <String, Object?>{
          'status': 422, 'code': 'OTP_INVALID', 'title': 'Code incorrect',
        }),
        (http.Request request) async => http.Response('erreur ${request.body} ${request.headers['Authorization']}', 500),
        (http.Request request) async => throw SocketException('échec ${request.body}'),
      ]) {
        final ApiClient client = _client(handler, token: token);
        try {
          await client.post(
            '/api/v1/auth/otp/verifications',
            body: <String, Object?>{'code': secretCode, 'password': 'mot-de-passe'},
            idempotencyKey: IdempotencyKey.generate(),
          );
        } on Object catch (error) {
          errors.add(error);
        }
      }
      expect(errors, hasLength(3));
      for (final Object error in errors) {
        final String text = error.toString();
        for (final String secret in <String>[secretCode, token, 'mot-de-passe', 'Bearer']) {
          expect(text, isNot(contains(secret)));
        }
      }
    });
  });

  test('ApiConfig : adresse de développement nommée, aucune adresse de production', () {
    expect(ApiConfig.developmentEmulatorBaseUrl, 'http://10.0.2.2:8080');
    expect(ApiConfig.fromEnvironment().baseUrl.toString(), 'http://10.0.2.2:8080');
    expect(ApiConfig.fromEnvironment().acceptLanguage, 'fr');
  });
}
