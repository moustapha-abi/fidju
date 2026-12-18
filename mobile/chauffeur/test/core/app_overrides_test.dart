import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/offer/offer_live.dart';
import 'package:chauffeur/features/service/service_to_settle_store.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../features/auth/auth_fakes.dart';

/// Stockage sécurisé en mémoire.
class _MemoryStore implements SecureKeyValueStore {
  final Map<String, String> values = <String, String>{};

  @override
  Future<String?> read(String key) async => values[key];

  @override
  Future<void> write(String key, String value) async => values[key] = value;

  @override
  Future<void> delete(String key) async => values.remove(key);
}

class _FakeSigner implements ClientAssertionSigner {
  final List<Uri> endpoints = <Uri>[];
  Object? failure;

  @override
  Future<String> sign({required Uri endpoint}) async {
    endpoints.add(endpoint);
    final Object? error = failure;
    if (error != null) throw error;
    return 'assertion-${endpoints.length}';
  }
}

class _Clock {
  _Clock(this.now);
  DateTime now;
  DateTime call() => now;
}

/// Réponse de Keycloak au format du point de jeton.
http.Response _tokenResponse({required String access, String refresh = 'refresh-2'}) => http.Response(
  jsonEncode(<String, Object?>{
    'access_token': access,
    'refresh_token': refresh,
    'expires_in': 300,
    'refresh_expires_in': 1800,
  }),
  200,
  headers: <String, String>{'content-type': 'application/json'},
);

http.Response _json(int status, Object body) =>
    http.Response(jsonEncode(body), status, headers: <String, String>{'content-type': 'application/json'});

void main() {
  final ApiConfig apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
  final DateTime start = DateTime.utc(2026, 12, 10, 8);

  late _MemoryStore storage;
  late Directory databaseDirectory;
  late LocalDatabases databases;
  late _Clock clock;
  late _FakeSigner signer;
  late List<http.Request> coreRequests;
  late List<http.Request> keycloakRequests;
  late http.Response Function(http.Request) keycloakAnswer;
  late http.Response Function(http.Request) coreAnswer;

  ProviderContainer container() {
    final ProviderContainer c = ProviderContainer(
      overrides: [
        ...chauffeurAppOverrides(
          authConfig: testConfig,
          apiConfig: apiConfig,
          databases: databases,
          keycloakHttpClient: MockClient((http.Request request) async {
            keycloakRequests.add(request);
            return keycloakAnswer(request);
          }),
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            coreRequests.add(request);
            return coreAnswer(request);
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(signer),
        chauffeurSecureStoreProvider.overrideWithValue(storage),
        sessionClockProvider.overrideWithValue(clock.call),
        // Les écouteurs réels de `chauffeurAppOverrides` restent en place ; seule la vue web
        // (sans plateforme en test) est remplacée.
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
      ],
    );
    addTearDown(c.dispose);
    return c;
  }

  SessionGrant grant({String marker = 'a'}) => SessionGrant(
    accessToken: driverJwt(marker: marker),
    refreshToken: 'refresh-1',
    expiresIn: 300,
    refreshExpiresIn: 1800,
  );

  setUp(() async {
    databaseDirectory = Directory.systemTemp.createTempSync('fidju_overrides_test_');
    databases = await LocalDatabases.open(
      directory: Directory(p.join(databaseDirectory.path, 'fidju_db')),
      keyStore: _MemoryStore(),
    );
    storage = _MemoryStore();
    clock = _Clock(start);
    signer = _FakeSigner();
    coreRequests = <http.Request>[];
    keycloakRequests = <http.Request>[];
    keycloakAnswer = (http.Request request) => _json(500, <String, Object?>{});
    coreAnswer = (http.Request request) => _json(200, <String, Object?>{'ok': true});
  });

  tearDown(() async {
    await databases.close();
    if (databaseDirectory.existsSync()) databaseDirectory.deleteSync(recursive: true);
  });

  group('assemblage', () {
    test('les fournisseurs du socle se résolvent sans exception', () {
      final ProviderContainer c = container();

      expect(c.read(outboxApiClientProvider), isA<ApiClient>());
      expect(c.read(tokenRefresherProvider), isA<TabletTokenRefresher>());
      expect(c.read(sessionEnderProvider), isA<TabletSessionEnder>());
      expect(identical(c.read(outboxApiClientProvider), c.read(apiClientProvider)), isTrue);
    });
  });

  group('service à solder gardé sur le téléphone', () {
    test('gardé dans le stockage sécurisé pour le compte de la session, effacé à la déconnexion', () async {
      final ProviderContainer c = container();
      await c.read(sessionControllerProvider.future);
      await c.read(sessionControllerProvider.notifier).signIn(grant());
      final ServiceToSettleStore store = c.read(serviceToSettleStoreProvider);

      await store.write('shift-1');

      expect(store, isA<SecureServiceToSettleStore>());
      expect(storage.values[SecureServiceToSettleStore.key], contains('shift-1'));
      expect(await store.read(), 'shift-1');

      keycloakAnswer = (http.Request request) => http.Response('', 204);
      await c.read(sessionControllerProvider.notifier).signOut();

      expect(storage.values.containsKey(SecureServiceToSettleStore.key), isFalse);
    });

    test('sans session connue : rien n\'est écrit', () async {
      final ProviderContainer c = container();
      await c.read(sessionControllerProvider.future);

      await c.read(serviceToSettleStoreProvider).write('shift-1');

      expect(storage.values.containsKey(SecureServiceToSettleStore.key), isFalse);
    });
  });

  group('direct des propositions', () {
    ProviderContainer containerFor(ApiConfig config) {
      final ProviderContainer c = ProviderContainer(
        overrides: [
          ...chauffeurAppOverrides(authConfig: testConfig, apiConfig: config, databases: databases),
          webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
        ],
      );
      addTearDown(c.dispose);
      return c;
    }

    test('adresse https : un client STOMP sur wss://<hôte>/ws, sans connexion avant start()', () {
      final ProviderContainer c = containerFor(apiConfig);

      final StompClient? client = c.read(offerLiveClientProvider);

      expect(client, isNotNull);
      expect(client!.url, Uri.parse('wss://core.exemple.test/ws'));
      expect(client.status, StompStatus.idle);
    });

    test('debug vers l\'émulateur local : client sur ws://10.0.2.2:8080/ws', () {
      final ApiConfig local = ApiConfig(baseUrl: Uri.parse('http://10.0.2.2:8080'), debug: true);

      final StompClient? client = containerFor(local).read(offerLiveClientProvider);

      expect(client, isNotNull);
      expect(client!.url, Uri.parse('ws://10.0.2.2:8080/ws'));
      expect(client.status, StompStatus.idle);
    });

    test('adresse refusée (http hors debug) : pas de client, le conteneur se construit', () {
      final ApiConfig refused = ApiConfig(baseUrl: Uri.parse('http://core.exemple.test'), debug: false);

      final ProviderContainer c = containerFor(refused);

      expect(c.read(offerLiveClientProvider), isNull);
      expect(c.read(outboxApiClientProvider), isA<ApiClient>());
    });
  });

  group('jeton porté par la requête', () {
    test('le jeton d\'accès de la session est joint à l\'appel', () async {
      final ProviderContainer c = container();
      final SessionGrant first = grant();
      await c.read(sessionControllerProvider.future);
      await c.read(sessionControllerProvider.notifier).signIn(first);

      await c.read(outboxApiClientProvider).get('/api/v1/driver/shifts/current');

      expect(coreRequests, hasLength(1));
      expect(coreRequests.single.headers['Authorization'], 'Bearer ${first.accessToken}');
      expect(keycloakRequests, isEmpty);
    });

    test('jeton expiré : renouvelé par le client Keycloak de la tablette avant l\'appel', () async {
      final ProviderContainer c = container();
      await c.read(sessionControllerProvider.future);
      await c.read(sessionControllerProvider.notifier).signIn(grant());
      final String renewed = driverJwt(marker: 'b');
      keycloakAnswer = (http.Request request) => _tokenResponse(access: renewed);
      clock.now = start.add(const Duration(seconds: 290));

      await c.read(outboxApiClientProvider).get('/api/v1/driver/shifts/current');

      expect(keycloakRequests, hasLength(1));
      final http.Request refresh = keycloakRequests.single;
      expect(refresh.url, testConfig.tokenEndpoint);
      expect(refresh.url.toString(), 'https://keycloak.exemple.test/auth/realms/fidju/protocol/openid-connect/token');
      expect(refresh.bodyFields, <String, String>{
        'grant_type': 'refresh_token',
        'client_id': 'fidju-tablette-00000000-0000-4000-8000-000000000001',
        'client_assertion_type': clientAssertionType,
        'client_assertion': 'assertion-1',
        'refresh_token': 'refresh-1',
      });
      expect(signer.endpoints.single, testConfig.tokenEndpoint);
      expect(coreRequests.single.headers['Authorization'], 'Bearer $renewed');
    });

    test('renouvellement refusé : la session prend fin (session expirée)', () async {
      final ProviderContainer c = container();
      await c.read(sessionControllerProvider.future);
      await c.read(sessionControllerProvider.notifier).signIn(grant());
      keycloakAnswer = (http.Request request) => _json(400, <String, Object?>{'error': 'invalid_grant'});
      clock.now = start.add(const Duration(seconds: 290));

      await c.read(outboxApiClientProvider).get('/api/v1/driver/shifts/current');

      expect(c.read(sessionControllerProvider).value, const SessionExpired(SessionEndReason.refreshRejected));
      // Plus de jeton : l'appel part sans en-tête d'autorisation (le cœur répondra 401).
      expect(coreRequests.single.headers.containsKey('Authorization'), isFalse);
    });
  });

  group('TabletTokenRefresher', () {
    TabletTokenRefresher refresher(http.Response Function(http.Request) answer) => TabletTokenRefresher(
      config: testConfig,
      signer: signer,
      httpClient: MockClient((http.Request request) async {
        keycloakRequests.add(request);
        return answer(request);
      }),
    );

    test('succès : renvoie les nouveaux jetons', () async {
      final SessionGrant result = await refresher(
        (http.Request r) => _tokenResponse(access: 'acces-2', refresh: 'refresh-9'),
      ).refresh('refresh-1');

      expect(result.accessToken, 'acces-2');
      expect(result.refreshToken, 'refresh-9');
      expect(result.expiresIn, 300);
      expect(result.refreshExpiresIn, 1800);
    });

    test('invalid_grant et autres erreurs OAuth 4xx : TokenRefreshRejected', () async {
      for (final http.Response answer in <http.Response>[
        _json(400, <String, Object?>{'error': 'invalid_grant'}),
        _json(400, <String, Object?>{'error': 'invalid_request'}),
        _json(403, <String, Object?>{'error': 'access_denied'}),
      ]) {
        await expectLater(
          refresher((http.Request r) => answer).refresh('r'),
          throwsA(isA<TokenRefreshRejected>()),
        );
      }
    });

    test('invalid_client et unauthorized_client : panne passagère (ADR 0040, point 7)', () async {
      for (final http.Response answer in <http.Response>[
        _json(401, <String, Object?>{'error': 'invalid_client'}),
        _json(400, <String, Object?>{'error': 'unauthorized_client'}),
      ]) {
        await expectLater(
          refresher((http.Request r) => answer).refresh('r'),
          throwsA(isA<TokenRefreshUnavailable>()),
        );
      }
    });

    test('redirection 302 non suivie : panne passagère', () async {
      await expectLater(
        refresher((http.Request r) => http.Response('', 302, headers: <String, String>{'location': '/portail'})).refresh('r'),
        throwsA(isA<TokenRefreshUnavailable>()),
      );
    });

    test('429, 5xx et réponse illisible : panne passagère', () async {
      for (final http.Response answer in <http.Response>[
        _json(429, <String, Object?>{'error': 'slow_down'}),
        _json(503, <String, Object?>{'error': 'unavailable'}),
        http.Response('<html>portail</html>', 400),
        _json(200, <String, Object?>{'access_token': 'seul'}),
      ]) {
        await expectLater(
          refresher((http.Request r) => answer).refresh('r'),
          throwsA(isA<TokenRefreshUnavailable>()),
        );
      }
    });

    test('coupure : NetworkUnavailable, jamais un refus', () async {
      final TabletTokenRefresher offline = TabletTokenRefresher(
        config: testConfig,
        signer: signer,
        httpClient: MockClient((http.Request request) async => throw http.ClientException('coupé')),
      );

      await expectLater(offline.refresh('r'), throwsA(isA<NetworkUnavailable>()));
    });

    test('assertion impossible à signer : panne passagère, aucun appel à Keycloak', () async {
      signer.failure = StateError('clé indisponible');

      await expectLater(
        refresher((http.Request r) => _tokenResponse(access: 'x')).refresh('r'),
        throwsA(isA<TokenRefreshUnavailable>()),
      );
      expect(keycloakRequests, isEmpty);
    });

    test('sans signataire branché : TokenRefreshUnavailable, la session n\'est pas terminée', () async {
      final TabletTokenRefresher unconfigured = TabletTokenRefresher(
        config: testConfig,
        signer: const UnconfiguredClientAssertionSigner(),
        httpClient: MockClient((http.Request request) async => throw StateError('aucun appel attendu')),
      );

      await expectLater(unconfigured.refresh('r'), throwsA(isA<TokenRefreshUnavailable>()));
    });
  });

  group('TabletSessionEnder', () {
    test('la déconnexion ferme la session côté Keycloak, une seule fois', () async {
      final ProviderContainer c = container();
      await c.read(sessionControllerProvider.future);
      await c.read(sessionControllerProvider.notifier).signIn(grant());
      keycloakAnswer = (http.Request request) => http.Response('', 204);

      await c.read(sessionControllerProvider.notifier).signOut();

      expect(keycloakRequests, hasLength(1));
      final http.Request logout = keycloakRequests.single;
      expect(logout.url, testConfig.logoutEndpoint);
      expect(logout.bodyFields['refresh_token'], 'refresh-1');
      expect(logout.bodyFields['client_id'], 'fidju-tablette-00000000-0000-4000-8000-000000000001');
      expect(logout.bodyFields['client_assertion'], 'assertion-1');
      expect(c.read(sessionControllerProvider).value, isA<SessionSignedOut>());
    });

    test('échec réseau, refus ou signature impossible : aucune exception', () async {
      final TabletSessionEnder offline = TabletSessionEnder(
        config: testConfig,
        signer: signer,
        httpClient: MockClient((http.Request request) async => throw http.ClientException('coupé')),
      );
      await offline.end('r');

      signer.failure = StateError('clé indisponible');
      final TabletSessionEnder unsigned = TabletSessionEnder(
        config: testConfig,
        signer: signer,
        httpClient: MockClient((http.Request request) async => throw StateError('aucun appel attendu')),
      );
      await unsigned.end('r');
    });
  });
}
