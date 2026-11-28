import 'dart:convert';
import 'dart:io' show SocketException;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

KeycloakConfig _config({String issuer = 'https://id.exemple.test/realms/fidju'}) =>
    KeycloakConfig(issuer: Uri.parse(issuer), clientId: 'fidju-passenger-app', debug: false);

http.Response _json(int status, Map<String, Object?> body) => http.Response(
  jsonEncode(body),
  status,
  headers: <String, String>{'content-type': 'application/json'},
);

void main() {
  group('KeycloakConfig', () {
    test('https obligatoire hors debug, absente refusée sans repli', () {
      expect(
        () => KeycloakConfig.fromEnvironment(clientId: 'x', debug: false, issuer: ''),
        throwsA(isA<ApiConfigException>()),
      );
      expect(
        () => KeycloakConfig.fromEnvironment(clientId: 'x', debug: false, issuer: 'http://id.exemple.test/realms/fidju'),
        throwsA(isA<ApiConfigException>()),
      );
      expect(
        () => KeycloakConfig.fromEnvironment(clientId: 'x', debug: false, issuer: 'pas une adresse'),
        throwsA(isA<ApiConfigException>()),
      );
      final KeycloakConfig ok = KeycloakConfig.fromEnvironment(
        clientId: 'x', debug: false, issuer: 'https://id.exemple.test/realms/fidju/',
      );
      expect(ok.tokenEndpoint.toString(), 'https://id.exemple.test/realms/fidju/protocol/openid-connect/token');
      expect(ok.logoutEndpoint.path, '/realms/fidju/protocol/openid-connect/logout');
    });

    test('en debug : repli local, http admis vers un hôte local seulement', () {
      expect(
        KeycloakConfig.fromEnvironment(clientId: 'x', debug: true, issuer: '').issuer.toString(),
        KeycloakConfig.developmentEmulatorIssuer,
      );
      expect(
        KeycloakConfig.fromEnvironment(clientId: 'x', debug: true, issuer: 'http://localhost:8180/realms/fidju').allowsCredentials,
        isTrue,
      );
      expect(
        () => KeycloakConfig.fromEnvironment(clientId: 'x', debug: true, issuer: 'http://id.exemple.test/realms/fidju'),
        throwsA(isA<ApiConfigException>()),
      );
    });
  });

  group('PublicClientTokenRefresher', () {
    test('envoie grant_type, client_id et jeton de renouvellement, sans redirection', () async {
      late http.Request seen;
      final PublicClientTokenRefresher refresher = PublicClientTokenRefresher(
        config: _config(),
        httpClient: MockClient((http.Request request) async {
          seen = request;
          return _json(200, <String, Object?>{
            'access_token': 'acces-2',
            'refresh_token': 'renouv-2',
            'expires_in': 300,
            'refresh_expires_in': 1800,
            'token_type': 'Bearer',
          });
        }),
      );

      final SessionGrant grant = await refresher.refresh('renouv-1');

      expect(seen.method, 'POST');
      expect(seen.url.toString(), 'https://id.exemple.test/realms/fidju/protocol/openid-connect/token');
      expect(seen.followRedirects, isFalse);
      expect(seen.headers['content-type'], startsWith('application/x-www-form-urlencoded'));
      expect(Uri.splitQueryString(seen.body), <String, String>{
        'grant_type': 'refresh_token',
        'client_id': 'fidju-passenger-app',
        'refresh_token': 'renouv-1',
      });
      expect(grant.accessToken, 'acces-2');
      expect(grant.refreshToken, 'renouv-2');
      expect(grant.expiresIn, 300);
      expect(grant.refreshExpiresIn, 1800);
    });

    test('invalid_grant : refus définitif', () async {
      final PublicClientTokenRefresher refresher = PublicClientTokenRefresher(
        config: _config(),
        httpClient: MockClient((http.Request request) async =>
            _json(400, <String, Object?>{'error': 'invalid_grant', 'error_description': 'Token is not active'})),
      );
      await expectLater(refresher.refresh('r'), throwsA(isA<TokenRefreshRejected>()));
    });

    test('5xx, autre erreur ou réponse illisible : panne passagère, pas un refus', () async {
      for (final http.Response response in <http.Response>[
        http.Response('', 503),
        _json(400, <String, Object?>{'error': 'invalid_request'}),
        http.Response('pas du json', 200),
        _json(200, <String, Object?>{'access_token': 'a'}),
      ]) {
        final PublicClientTokenRefresher refresher = PublicClientTokenRefresher(
          config: _config(),
          httpClient: MockClient((http.Request request) async => response),
        );
        await expectLater(refresher.refresh('r'), throwsA(isA<TokenRefreshUnavailable>()));
      }
    });

    test('réseau coupé : NetworkUnavailable, sans reprendre le texte de l’exception', () async {
      final PublicClientTokenRefresher refresher = PublicClientTokenRefresher(
        config: _config(),
        httpClient: MockClient((http.Request request) async =>
            throw const SocketException('échec vers id.exemple.test avec renouv-secret')),
      );
      try {
        await refresher.refresh('renouv-secret');
        fail('NetworkUnavailable attendue');
      } on NetworkUnavailable catch (e) {
        expect(e.toString(), isNot(contains('renouv-secret')));
        expect(e.toString(), isNot(contains('id.exemple.test')));
      }
    });

    test('refuse une adresse en clair hors debug', () {
      expect(
        () => PublicClientTokenRefresher(config: _config(issuer: 'http://id.exemple.test/realms/fidju')),
        throwsA(isA<ApiConfigException>()),
      );
    });
  });

  group('KeycloakSessionEnder', () {
    test('poste la fin de session avec client_id et jeton de renouvellement', () async {
      late http.Request seen;
      final KeycloakSessionEnder ender = KeycloakSessionEnder(
        config: _config(),
        httpClient: MockClient((http.Request request) async {
          seen = request;
          return http.Response('', 204);
        }),
      );

      await ender.end('renouv-1');

      expect(seen.url.path, '/realms/fidju/protocol/openid-connect/logout');
      expect(Uri.splitQueryString(seen.body), <String, String>{
        'client_id': 'fidju-passenger-app',
        'refresh_token': 'renouv-1',
      });
    });

    test('sans réseau : aucune erreur, rien n’est mis en file', () async {
      final KeycloakSessionEnder ender = KeycloakSessionEnder(
        config: _config(),
        httpClient: MockClient((http.Request request) async => throw const SocketException('coupé')),
      );
      await ender.end('renouv-1');
    });
  });
}
