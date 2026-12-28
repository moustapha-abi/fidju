import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException;

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

class _Signer implements ClientAssertionSigner {
  final List<Uri> endpoints = <Uri>[];
  Object? failure;

  @override
  Future<String> sign({required Uri endpoint}) async {
    endpoints.add(endpoint);
    final Object? error = failure;
    if (error != null) throw error;
    return 'assertion-secrete-${endpoints.length}';
  }
}

const String _code = 'code-secret-a1';
const String _verifier = 'verificateur-secret-b2';

http.Response _json(int status, Object body) =>
    http.Response(jsonEncode(body), status, headers: <String, String>{'content-type': 'application/json'});

http.Response _ok() => _json(200, <String, Object?>{
  'access_token': 'acces-secret-c3',
  'refresh_token': 'renouvellement-secret-d4',
  'expires_in': 300,
  'refresh_expires_in': 1800,
});

void main() {
  final DriverAuthConfig config = DriverAuthConfig.parse(
    origin: 'https://id.example.test',
    clientId: 'fidju-tablette-00000000-0000-4000-8000-000000000001',
    redirectUri: 'sn.fidju.chauffeur:/retour',
  );
  late _Signer signer;
  late List<http.Request> requests;

  TabletKeycloakCodeExchanger exchanger(FutureOr<http.Response> Function(http.Request) answer) =>
      TabletKeycloakCodeExchanger(
        config: config,
        signer: signer,
        httpClient: MockClient((http.Request request) async {
          requests.add(request);
          return answer(request);
        }),
      );

  Future<SessionGrant> run(TabletKeycloakCodeExchanger e) =>
      e.exchange(code: _code, codeVerifier: _verifier, redirectUri: config.redirectUri);

  setUp(() {
    signer = _Signer();
    requests = <http.Request>[];
  });

  test('corps de la requête : authorization_code, PKCE, assertion, aucun secret client', () async {
    await run(exchanger((http.Request r) => _ok()));

    expect(requests, hasLength(1));
    final http.Request request = requests.single;
    expect(request.method, 'POST');
    expect(request.url, config.tokenEndpoint);
    expect(request.followRedirects, isFalse);
    expect(request.bodyFields, <String, String>{
      'grant_type': 'authorization_code',
      'client_id': 'fidju-tablette-00000000-0000-4000-8000-000000000001',
      'client_assertion_type': 'urn:ietf:params:oauth:client-assertion-type:jwt-bearer',
      'client_assertion': 'assertion-secrete-1',
      'code': _code,
      'code_verifier': _verifier,
      'redirect_uri': 'sn.fidju.chauffeur:/retour',
    });
    expect(request.bodyFields.containsKey('client_secret'), isFalse);
    expect(signer.endpoints, <Uri>[config.tokenEndpoint]);
  });

  test('réponse valide : jetons rendus', () async {
    final SessionGrant grant = await run(exchanger((http.Request r) => _ok()));

    expect(grant.accessToken, 'acces-secret-c3');
    expect(grant.refreshToken, 'renouvellement-secret-d4');
    expect(grant.expiresIn, 300);
    expect(grant.refreshExpiresIn, 1800);
  });

  test('chaque refus de Keycloak : serverError, une seule requête, aucun nouvel essai', () async {
    for (final http.Response answer in <http.Response>[
      _json(400, <String, Object?>{'error': 'invalid_grant'}),
      _json(401, <String, Object?>{'error': 'invalid_client'}),
      _json(400, <String, Object?>{'error': 'unauthorized_client'}),
      _json(400, <String, Object?>{'error': 'invalid_request'}),
      _json(403, <String, Object?>{'error': 'access_denied'}),
      http.Response('', 429),
      http.Response('', 500),
      http.Response('', 503),
      http.Response('', 302, headers: <String, String>{'location': 'https://autre.example.test'}),
    ]) {
      requests.clear();
      await expectLater(
        run(exchanger((http.Request r) => answer)),
        throwsA(
          isA<DriverLoginException>().having(
            (DriverLoginException e) => e.failure,
            'failure',
            DriverLoginFailure.serverError,
          ),
        ),
        reason: 'statut ${answer.statusCode}',
      );
      expect(requests, hasLength(1), reason: 'statut ${answer.statusCode}');
    }
  });

  test('200 inutilisable : serverError', () async {
    for (final http.Response answer in <http.Response>[
      http.Response('pas du json', 200),
      http.Response('', 200),
      _json(200, <String, Object?>{'access_token': 'a'}),
      _json(200, <String, Object?>{'access_token': 'a', 'refresh_token': 'r', 'expires_in': '300'}),
      _json(200, <Object?>['a']),
    ]) {
      await expectLater(
        run(exchanger((http.Request r) => answer)),
        throwsA(isA<DriverLoginException>()),
      );
    }
  });

  test('coupure ou délai : NetworkUnavailable', () async {
    await expectLater(
      run(exchanger((http.Request r) => throw const SocketException('coupé'))),
      throwsA(
        isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.unreachable),
      ),
    );
    await expectLater(
      run(exchanger((http.Request r) => throw http.ClientException('coupé'))),
      throwsA(isA<NetworkUnavailable>()),
    );
    final TabletKeycloakCodeExchanger slow = TabletKeycloakCodeExchanger(
      config: config,
      signer: signer,
      timeout: const Duration(milliseconds: 20),
      httpClient: MockClient((http.Request r) => Completer<http.Response>().future),
    );
    await expectLater(
      run(slow),
      throwsA(isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.timeout)),
    );
  });

  test('assertion impossible à signer : serverError, aucun appel réseau', () async {
    signer.failure = StateError('clé indisponible $_code');

    await expectLater(
      run(exchanger((http.Request r) => _ok())),
      throwsA(
        isA<DriverLoginException>().having(
          (DriverLoginException e) => e.failure,
          'failure',
          DriverLoginFailure.serverError,
        ),
      ),
    );
    expect(requests, isEmpty);
  });

  test('aucune donnée sensible dans les exceptions ni dans toString', () async {
    final List<String> texts = <String>[exchanger((http.Request r) => _ok()).toString()];
    final List<Object> failures = <Object>[];
    for (final FutureOr<http.Response> Function(http.Request) answer in <FutureOr<http.Response> Function(http.Request)>[
      (http.Request r) => _json(400, <String, Object?>{'error': 'invalid_grant', 'error_description': _code}),
      (http.Request r) => throw http.ClientException('échec $_code $_verifier', r.url),
    ]) {
      try {
        await run(exchanger(answer));
      } on Object catch (e) {
        failures.add(e);
        texts.add(e.toString());
      }
    }
    signer.failure = StateError('$_code $_verifier');
    try {
      await run(exchanger((http.Request r) => _ok()));
    } on Object catch (e) {
      failures.add(e);
      texts.add(e.toString());
    }

    expect(failures, hasLength(3));
    for (final String text in texts) {
      for (final String secret in <String>[
        _code,
        _verifier,
        'assertion-secrete',
        'acces-secret',
        'renouvellement-secret',
      ]) {
        expect(text, isNot(contains(secret)));
      }
    }
  });

  test('tabletCodeExchangerProvider fournit l\'implémentation réelle', () {
    final ProviderContainer container = ProviderContainer(
      overrides: [
        driverAuthConfigProvider.overrideWithValue(config),
        clientAssertionSignerProvider.overrideWithValue(signer),
      ],
    );
    addTearDown(container.dispose);

    expect(container.read(tabletCodeExchangerProvider), isA<TabletKeycloakCodeExchanger>());
  });
}
