import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/outbox_config.dart';
import 'package:chauffeur/core/outbox_wiring.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/alert/alert_controller.dart';
import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_position.dart';
import 'package:chauffeur/features/alert/alert_state.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/open_shift.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/driver_position_config.dart';
import 'package:chauffeur/features/tracking/position_store.dart';
import 'package:chauffeur/features/tracking/position_tracker.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/hailed/hailed_fakes.dart' show FakeHailedGateway;
import '../features/payment/cash_fakes.dart' show FakeNetworkStatus;
import '../features/ride/ride_fakes.dart' show FakeRideGateway;
import '../features/service/service_fakes.dart' show FakeCloseGateway, FakeShiftGateway, FakeSignOut, demoShift;
import '../features/tracking/tracking_fakes.dart' show FakeLocationReader;

class _Signer implements ClientAssertionSigner {
  @override
  Future<String> sign({required Uri endpoint}) async => 'assertion';
}

final ApiConfig _apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
const String _shiftsPath = '/api/v1/driver/shifts';
const String _alertsPath = '/api/v1/safety/alerts';
const String _cashPath = '/api/v1/payments/cash';

/// Un « téléphone » : dossier des bases, stockage sécurisé (clé et jetons) et faux cœur qui
/// survivent à un redémarrage de l'app (`stop` puis `start`).
class _Phone {
  _Phone(this.dir);

  final Directory dir;
  final FakeSecureStore keyStore = FakeSecureStore();
  final FakeSecureStore tokenStorage = FakeSecureStore();
  final FakeNetworkStatus network = FakeNetworkStatus();
  final List<http.Request> core = <http.Request>[];

  /// Cœur injoignable : l'appel échoue comme une coupure de réseau.
  bool offline = false;

  /// Le cœur refuse les alertes : `409 RIDE_NOT_ACTIVE` (la course est terminée).
  bool refuseAlerts = false;

  /// Le cœur retient les ouvertures de service (action de course) : `503`, ou `429` avec
  /// `Retry-After` quand [heldStatus] vaut 429.
  bool holdShifts = false;
  int heldStatus = 503;

  /// Le cœur répond `503` aux alertes (la requête d'alerte échoue, le reste passe).
  bool failAlerts = false;

  /// Le cœur retient les encaissements, avec [heldStatus] comme les ouvertures de service.
  bool holdCash = false;
  DateTime now = DateTime.utc(2026, 12, 16, 8);

  LocalDatabases? databases;
  ProviderContainer? container;

  /// Requêtes d'alerte vues par le cœur.
  List<http.Request> get alertCalls =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == _alertsPath).toList();

  /// Requêtes d'encaissement vues par le cœur.
  List<http.Request> get cashCalls =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == _cashPath).toList();

  /// Requêtes d'ouverture de service vues par le cœur.
  List<http.Request> get shiftCalls =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == _shiftsPath).toList();

  Future<ProviderContainer> start({List<Override> extra = const <Override>[]}) async {
    final LocalDatabases opened = await LocalDatabases.open(directory: dir, keyStore: keyStore);
    databases = opened;
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        ...chauffeurAppOverrides(
          authConfig: testConfig,
          apiConfig: _apiConfig,
          databases: opened,
          keycloakHttpClient: MockClient((http.Request request) async => http.Response('', 500)),
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            core.add(request);
            if (offline) throw http.ClientException('coupé');
            final bool held =
                (holdShifts && request.url.path == _shiftsPath) ||
                (failAlerts && request.url.path == _alertsPath) ||
                (holdCash && request.url.path == _cashPath);
            if (held) {
              return http.Response.bytes(
                utf8.encode(jsonEncode(<String, Object?>{'status': heldStatus, 'code': 'HELD', 'title': 'x'})),
                heldStatus,
                headers: <String, String>{
                  'content-type': 'application/problem+json',
                  if (heldStatus == 429) 'retry-after': '120',
                },
              );
            }
            if (refuseAlerts && request.url.path == _alertsPath) {
              return http.Response.bytes(
                utf8.encode(jsonEncode(<String, Object?>{'status': 409, 'code': 'RIDE_NOT_ACTIVE', 'title': 'x'})),
                409,
                headers: <String, String>{'content-type': 'application/problem+json'},
              );
            }
            return http.Response(
              jsonEncode(<String, Object?>{'ok': true}),
              201,
              headers: <String, String>{'content-type': 'application/json'},
            );
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(_Signer()),
        chauffeurSecureStoreProvider.overrideWithValue(tokenStorage),
        sessionClockProvider.overrideWithValue(() => now),
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
        networkStatusProvider.overrideWithValue(network),
        ...extra,
      ],
    );
    container = c;
    await c.read(sessionControllerProvider.future);
    return c;
  }

  /// Arrêt de l'app : le conteneur est libéré et les bases fermées.
  Future<void> stop() async {
    container?.dispose();
    container = null;
    await databases?.close();
    databases = null;
  }

  SessionController get session => container!.read(sessionControllerProvider.notifier);
  OutboxRepository get repository => container!.read(outboxRepositoryProvider);
  OutboxStore get store => container!.read(outboxStoreProvider);

  /// Connexion d'un chauffeur ; rend le jeton d'accès de cette connexion.
  Future<String> signIn(String driver, {String marker = 'a'}) async {
    final String token = driverJwt(sub: driver, marker: '$driver-$marker');
    await session.signIn(
      SessionGrant(accessToken: token, refreshToken: 'refresh-$driver', expiresIn: 300, refreshExpiresIn: 1800),
    );
    return token;
  }

  /// Garde une action sans réseau (ouverture de service) et rend sa clé d'idempotence.
  Future<String> queueOpenShift() async {
    final EnqueueResult result = await repository.enqueue(
      operation: ApiOperation.openShift,
      body: <String, Object>{'startOdometerKm': 12486},
    );
    expect(result, isA<Queued>());
    return (result as Queued).idempotencyKey!;
  }
}

/// Laisse les envois et nettoyages lancés en arrière-plan se terminer (entrées-sorties réelles).
Future<void> settle() async {
  for (int i = 0; i < 40; i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

/// Dépôt dont les premières libérations de [failing] échouent (panne passagère de la base).
class _FlakyRepository extends OutboxRepository {
  _FlakyRepository({
    required super.store,
    required super.processor,
    required super.users,
    required this.failing,
    required this.failures,
    super.now,
  });

  final String failing;
  int failures;
  final List<String?> calls = <String?>[];

  @override
  Future<void> onUserChanged(String? newUserId) {
    calls.add(newUserId);
    if (newUserId == failing && failures > 0) {
      failures--;
      return Future<void>.error(StateError('base momentanément indisponible'));
    }
    return super.onUserChanged(newUserId);
  }
}

Override _flakyOverride(_FlakyRepository Function(Ref ref) build) => outboxRepositoryProvider.overrideWith(build);

_FlakyRepository _flaky(Ref ref, {required String failing, required int failures}) => _FlakyRepository(
  store: ref.watch(outboxStoreProvider),
  processor: ref.watch(outboxProcessorProvider),
  users: ref.watch(currentUserSourceProvider),
  now: ref.watch(outboxClockProvider),
  failing: failing,
  failures: failures,
);

String? _key(http.Request request) => request.headers['Idempotency-Key'];

void main() {
  late Directory tmp;
  late _Phone phone;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() {
    tmp = Directory.systemTemp.createTempSync('fidju_wiring_test_');
    phone = _Phone(Directory(p.join(tmp.path, 'fidju_db')));
  });
  tearDown(() async {
    await phone.stop();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  group('assemblage des surcharges de main()', () {
    test('la file locale, son relanceur et les passerelles se résolvent sans exception', () async {
      final ProviderContainer c = await phone.start();

      expect(c.read(outboxDatabaseProvider), same(phone.databases!.outbox));
      expect(c.read(positionStoreProvider), isA<DriftPositionStore>());
      expect(c.read(currentUserSourceProvider), isA<SessionCurrentUserSource>());
      expect(c.read(outboxConfigProvider), same(chauffeurOutboxConfig));
      expect(c.read(outboxRepositoryProvider), isA<OutboxRepository>());
      expect(c.read(outboxRunnerProvider), isA<OutboxRunner>());
      expect(c.read(shiftGatewayProvider), isA<ShiftGateway>());
      expect(c.read(rideGatewayProvider), isA<RideGateway>());
      expect(c.read(cashGatewayProvider), isA<CashGateway>());
      expect(c.read(closeGatewayProvider), isA<CloseGateway>());
      expect(c.read(hailedGatewayProvider), isA<HailedGateway>());
      // Les passerelles lisent bien la base fournie : lecture de la file, sans session.
      expect(await c.read(shiftGatewayProvider).pendingOpeningKey(), isNull);
      expect(await c.read(cashGatewayProvider).pendingKey('course-1'), isNull);
    });

    test('la file des actions vit dans la base chiffrée : écriture et relecture après redémarrage', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.stop();

      await phone.start();

      expect((await phone.store.all()).map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
    });

    test('réglages de la file : valeurs proposées, âge maximal de 72 heures (ADR 0014)', () {
      expect(chauffeurOutboxConfig.maxAge, const Duration(hours: 72));
      expect(chauffeurOutboxConfig.baseBackoff, const Duration(seconds: 5));
      expect(chauffeurOutboxConfig.maxBackoff, const Duration(minutes: 5));
      expect(chauffeurOutboxConfig.defaultRetryAfter, const Duration(seconds: 30));
      expect(chauffeurOutboxConfig.cycleInterval, const Duration(seconds: 30));
      expect(chauffeurOutboxConfig.independentOperations.map((ApiOperation o) => o.operationId), <String>[
        'triggerSafetyAlert',
      ]);
      expect(chauffeurOutboxConfig.baseBackoff, lessThan(chauffeurOutboxConfig.maxBackoff));
    });

    test('l\'app branche l\'écouteur de la file à côté des deux autres', () async {
      final ProviderContainer c = await phone.start();

      expect(c.read(chauffeurUserScopeListeners).whereType<OutboxUserScopeListener>(), hasLength(1));
    });
  });

  group('renvoi de la file', () {
    test('sans réseau l\'action est gardée ; au retour du réseau elle part avec la même clé', () async {
      final ProviderContainer c = await phone.start();
      final String token = await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.offline = true;

      final String key = await phone.queueOpenShift();

      expect(await phone.repository.pendingCount(), 1);
      expect(phone.shiftCalls.map(_key).toSet(), <String?>{key});
      phone.offline = false;
      phone.network.changes.add(true);
      await settle();

      expect(phone.shiftCalls.length, greaterThanOrEqualTo(2));
      expect(phone.shiftCalls.map(_key).toSet(), <String?>{key});
      expect(phone.shiftCalls.last.headers['Authorization'], 'Bearer $token');
      expect(await phone.repository.pendingCount(), 0);
    });

    /// Encaissement retenu par un 429 `Retry-After: 120` ; le cœur est ensuite disponible et dix
    /// secondes passent. Rend la clé de l'encaissement.
    Future<String> holdCashPayment(ProviderContainer c) async {
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.holdCash = true;
      phone.heldStatus = 429;
      final EnqueueResult queued = await phone.repository.enqueue(
        operation: ApiOperation.recordCashPayment,
        body: <String, Object>{'rideId': 'ride-1', 'amountXof': 500},
      );
      expect(queued, isA<Queued>());
      expect(phone.cashCalls, hasLength(1));
      phone.holdCash = false;
      phone.core.clear();
      phone.now = phone.now.add(const Duration(seconds: 10));
      return (queued as Queued).idempotencyKey!;
    }

    test('encaissement en 429 : renvoyé dès le retour du réseau, un seul appel, même clé', () async {
      final ProviderContainer c = await phone.start(
        extra: <Override>[outboxClockProvider.overrideWithValue(() => phone.now)],
      );
      final String key = await holdCashPayment(c);

      phone.network.changes.add(true);
      await settle();

      expect(phone.cashCalls, hasLength(1));
      expect(_key(phone.cashCalls.single), key);
      expect(await phone.store.all(), isEmpty);
    });

    test('encaissement en 429 : renvoyé dès la reconnexion, un seul appel, même clé', () async {
      final ProviderContainer c = await phone.start(
        extra: <Override>[outboxClockProvider.overrideWithValue(() => phone.now)],
      );
      final String key = await holdCashPayment(c);

      await phone.session.endBecause(SessionEndReason.refreshRejected);
      final String renewed = await phone.signIn('chauffeur-A', marker: 'b');
      await settle();

      expect(phone.cashCalls, hasLength(1));
      expect(_key(phone.cashCalls.single), key);
      expect(phone.cashCalls.single.headers['Authorization'], 'Bearer $renewed');
      expect(await phone.store.all(), isEmpty);
    });

    test('redémarrage de l\'app : l\'action gardée part au premier cycle, avec sa clé d\'origine', () async {
      await phone.start();
      final String token = await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.stop();
      phone.offline = false;
      phone.core.clear();

      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await settle();

      expect(phone.shiftCalls, hasLength(1));
      expect(_key(phone.shiftCalls.single), key);
      expect(phone.shiftCalls.single.headers['Authorization'], 'Bearer $token');
      expect(await phone.store.all(), isEmpty);
    });

    test('session déjà expirée au démarrage : les actions gardées sont mises à l\'écart, rien ne part', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.stop();
      phone.offline = false;
      phone.core.clear();
      // Le renouvellement de la session est échu (1 800 s) quand l'app redémarre.
      phone.now = phone.now.add(const Duration(hours: 1));

      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await settle();

      expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.isolated, isTrue);
      expect(phone.core, isEmpty);
    });

    test('jetons illisibles au démarrage (L1-MOB-00f) : session expirée, actions mises à l\'écart, rien ne part', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.stop();
      phone.offline = false;
      phone.core.clear();
      phone.tokenStorage.failReads = true;

      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await settle();

      expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.isolated, isTrue);
      expect(phone.core, isEmpty);
    });

    test('jetons illisibles puis un autre chauffeur : l\'action du premier n\'est ni envoyée, ni vue, ni perdue', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String keyA = await phone.queueOpenShift();
      await phone.stop();
      phone.offline = false;
      phone.core.clear();
      phone.tokenStorage.failReads = true;
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      phone.tokenStorage.failReads = false;

      final String tokenB = await phone.signIn('chauffeur-B');
      await settle();
      final EnqueueResult own = await phone.repository.enqueue(operation: ApiOperation.openShift);
      await settle();

      expect(own, isA<Sent>());
      expect(phone.shiftCalls.map(_key), isNot(contains(keyA)));
      expect(phone.shiftCalls.map((http.Request r) => r.headers['Authorization']).toSet(), <String?>{'Bearer $tokenB'});
      expect(await phone.repository.pendingCount(), 0);
      expect(await phone.repository.pendingActions(), isEmpty);
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[keyA]);
      expect(kept.single.isolated, isTrue);
    });

    test('jetons illisibles puis le même chauffeur : son action repart, sous son nouveau jeton, même clé', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String keyA = await phone.queueOpenShift();
      await phone.stop();
      phone.offline = false;
      phone.core.clear();
      phone.tokenStorage.failReads = true;
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      phone.tokenStorage.failReads = false;

      final String tokenA = await phone.signIn('chauffeur-A', marker: 'b');
      await settle();

      expect(phone.shiftCalls, hasLength(1));
      expect(_key(phone.shiftCalls.single), keyA);
      expect(phone.shiftCalls.single.headers['Authorization'], 'Bearer $tokenA');
      expect(await phone.store.all(), isEmpty);
    });

    test('connexion : l\'action d\'une session expirée est libérée et part sous le nouveau jeton, même clé', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      expect((await phone.store.all()).single.isolated, isTrue);
      final String renewed = await phone.signIn('chauffeur-A', marker: 'b');
      await settle();

      expect(phone.shiftCalls, hasLength(1));
      expect(_key(phone.shiftCalls.single), key);
      expect(phone.shiftCalls.single.headers['Authorization'], 'Bearer $renewed');
      expect(await phone.store.all(), isEmpty);
      // Le compte n'est plus refusé : une nouvelle action peut être enregistrée.
      expect(await phone.repository.enqueue(operation: ApiOperation.openShift), isA<Sent>());
    });
  });

  group('changement de compte (ADR 0014, point 7 et arbitrage 3)', () {
    test('un autre chauffeur se connecte : l\'action du chauffeur expiré n\'est ni envoyée, ni vue, ni perdue', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String keyA = await phone.queueOpenShift();
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      final String tokenB = await phone.signIn('chauffeur-B');
      await settle();
      // B enregistre et envoie sa propre action : celle de A reste intacte.
      final EnqueueResult own = await phone.repository.enqueue(operation: ApiOperation.openShift);
      await settle();

      expect(own, isA<Sent>());
      expect(phone.shiftCalls.map(_key), isNot(contains(keyA)));
      expect(phone.shiftCalls.map((http.Request r) => r.headers['Authorization']).toSet(), <String?>{'Bearer $tokenB'});
      expect(await phone.repository.pendingCount(), 0);
      expect(await phone.repository.pendingActions(), isEmpty);
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[keyA]);
      expect(kept.single.isolated, isTrue);
    });

    test('A revient après B : son action repart, sous la session de A seulement, avec sa clé', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String keyA = await phone.queueOpenShift();
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();
      await phone.signIn('chauffeur-B');
      await settle();
      await phone.session.signOut();
      await settle();
      // Pendant la session de B, rien de l'action de A n'est parti.
      expect(phone.core.map(_key), isNot(contains(keyA)));
      final int before = phone.core.length;

      final String tokenA = await phone.signIn('chauffeur-A', marker: 'c');
      await settle();

      final List<http.Request> sentForA = phone.core.skip(before).where((http.Request r) => _key(r) == keyA).toList();
      expect(sentForA, hasLength(1));
      expect(sentForA.single.headers['Authorization'], 'Bearer $tokenA');
      expect(await phone.store.all(), isEmpty);
    });

    test('connexion d\'un autre chauffeur sans expiration : la file du précédent est purgée avant toute action', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String keyA = await phone.queueOpenShift();
      phone.offline = false;
      phone.core.clear();

      await phone.signIn('chauffeur-B');
      await settle();

      expect(await phone.store.all(), isEmpty);
      expect(phone.core.map(_key), isNot(contains(keyA)));
    });

    test('déconnexion : la file du compte est purgée (ADR 0014, point 7)', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      await phone.queueOpenShift();

      await phone.session.signOut();

      expect(await phone.store.all(), isEmpty);
    });
  });

  group('stockage sécurisé : aucun effacement sur erreur du Keystore', () {
    test('clé de la base et jetons : même stockage, resetOnError à false', () async {
      final SecureKeyValueStore store = createChauffeurSecureStore();

      expect(store, isA<FlutterSecureKeyValueStore>());
      expect((store as FlutterSecureKeyValueStore).resetOnError, isFalse);
      final ProviderContainer c = ProviderContainer();
      addTearDown(c.dispose);
      final SecureKeyValueStore provided = c.read(chauffeurSecureStoreProvider);
      expect((provided as FlutterSecureKeyValueStore).resetOnError, isFalse);
    });

    test('les jetons de la session sont écrits dans ce stockage (jamais dans un autre)', () async {
      await phone.start();

      await phone.signIn('chauffeur-A');

      expect(phone.tokenStorage.values.keys, contains(SecureTokenStore.tokensKey));
    });

    test('lecture des jetons en panne : session expirée, sans blocage ; connexion et déconnexion restent gérées', () async {
      phone.tokenStorage.failReads = true;
      final ProviderContainer c = await phone.start();

      // Jetons illisibles : session expirée (et non déconnexion), L1-MOB-00f.
      expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());
      await expectLater(phone.signIn('chauffeur-A'), throwsA(isA<SessionException>()));
      expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());

      phone.tokenStorage.failReads = false;
      phone.tokenStorage.failWrites = true;
      await expectLater(phone.signIn('chauffeur-A'), throwsA(isA<SessionException>()));
      expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());

      phone.tokenStorage.failWrites = false;
      await phone.signIn('chauffeur-A');
      expect(c.read(sessionControllerProvider).value, isA<SessionSignedIn>());

      phone.tokenStorage.failReads = true;
      await phone.session.signOut().timeout(const Duration(seconds: 5));
      expect(c.read(sessionControllerProvider).value, isA<SessionSignedOut>());
    });
  });

  group('libération à la connexion : nouvel essai', () {
    Duration shortWait() => const Duration(milliseconds: 20);

    test('si la libération échoue, elle est refaite et l\'action part', () async {
      late _FlakyRepository repo;
      final ProviderContainer c = await phone.start(
        extra: <Override>[
          outboxReleaseRetryDelayProvider.overrideWithValue(shortWait()),
          _flakyOverride((Ref ref) => repo = _flaky(ref, failing: 'chauffeur-A', failures: 0)),
        ],
      );
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final String key = await phone.queueOpenShift();
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();
      repo.failures = 2;
      repo.calls.clear();

      await phone.signIn('chauffeur-A', marker: 'b');
      await settle();
      await Future<void>.delayed(const Duration(milliseconds: 200));

      // Deux échecs, puis la libération aboutit : trois appels pour ce chauffeur, bornés.
      expect(repo.calls.where((String? id) => id == 'chauffeur-A'), hasLength(3));
      expect(phone.shiftCalls.map(_key), <String?>[key]);
      expect(await phone.store.all(), isEmpty);
    });

    test('abandonnée si la session a changé : plus aucun essai', () async {
      late _FlakyRepository repo;
      final ProviderContainer c = await phone.start(
        extra: <Override>[
          outboxReleaseRetryDelayProvider.overrideWithValue(shortWait()),
          _flakyOverride((Ref ref) => repo = _flaky(ref, failing: 'chauffeur-A', failures: 100)),
        ],
      );
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      await phone.session.signOut();
      await Future<void>.delayed(const Duration(milliseconds: 400));

      expect(repo.calls.where((String? id) => id == 'chauffeur-A'), hasLength(1));
    });

    test('toujours en échec : nombre d\'essais borné', () async {
      late _FlakyRepository repo;
      final ProviderContainer c = await phone.start(
        extra: <Override>[
          outboxReleaseRetryDelayProvider.overrideWithValue(const Duration(milliseconds: 1)),
          _flakyOverride((Ref ref) => repo = _flaky(ref, failing: 'chauffeur-A', failures: 1000)),
        ],
      );
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      await Future<void>.delayed(const Duration(milliseconds: 300));

      expect(repo.calls.where((String? id) => id == 'chauffeur-A'), hasLength(outboxReleaseMaxRetries + 1));
    });
  });

  group('aucune donnée dans les messages ni les journaux', () {
    test('refus sans session et envois : rien d\'écrit dans les journaux, messages sans clé ni donnée', () async {
      final List<String> printed = <String>[];
      String? refusal;
      String? key;
      await Zone.current
          .fork(
            specification: ZoneSpecification(
              print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
            ),
          )
          .run(() async {
            final ProviderContainer c = await phone.start();
            c.read(outboxLifecycleProvider);
            try {
              await phone.repository.enqueue(operation: ApiOperation.openShift, body: <String, Object>{'secret': 'x1'});
            } on OutboxRefusedException catch (error) {
              refusal = error.toString();
            }
            await phone.signIn('chauffeur-A');
            phone.offline = true;
            key = await phone.queueOpenShift();
            await phone.session.endBecause(SessionEndReason.refreshRejected);
            phone.offline = false;
            await phone.signIn('chauffeur-A', marker: 'b');
            await settle();
          });

      expect(refusal, isNotNull);
      expect(refusal, isNot(contains('x1')));
      expect(key, isNotNull);
      expect(printed, isEmpty);
    });
  });

  group('alerte de sécurité par la file locale chiffrée (L1-SAF-01, partie chauffeur 2)', () {
    const String rideId = 'ride-1';

    AlertState alertState(ProviderContainer c) => c.read(alertControllerProvider);

    test('sans réseau : gardée avant tout envoi, un double toucher la retrouve, elle part seule avec sa clé', () async {
      final ProviderContainer c = await phone.start();
      final String token = await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.offline = true;

      final AlertResult first = await c.read(alertGatewayProvider).send(rideId);
      final AlertResult second = await c.read(alertGatewayProvider).send(rideId);

      expect(first, isA<AlertQueued>());
      final String key = (first as AlertQueued).idempotencyKey!;
      expect(second, isA<AlertQueued>().having((AlertQueued r) => r.idempotencyKey, 'clé', key));
      // Dans la base chiffrée, une seule ligne, avec la course et rien d'autre.
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.path, _alertsPath);
      expect(jsonDecode(kept.single.body!), <String, Object?>{'rideId': rideId});
      expect(phone.alertCalls.map(_key).toSet(), <String?>{key});

      phone.offline = false;
      phone.network.changes.add(true);
      await settle();

      expect(phone.alertCalls.map(_key).toSet(), <String?>{key}, reason: 'une seule clé, jamais une seconde');
      expect(phone.alertCalls.last.headers['Authorization'], 'Bearer $token');
      expect(phone.alertCalls.where((http.Request r) => r.headers['Authorization'] != 'Bearer $token'), isEmpty);
      expect(await phone.store.all(), isEmpty);
    });

    test('sans réseau : la position du geste est gardée avec l\'alerte et renvoyée telle quelle, même clé', () async {
      final FakeLocationReader reader = FakeLocationReader()
        ..known = const LocationFix(latitude: 12.5833, longitude: -16.2719);
      final ProviderContainer c = await phone.start(
        extra: <Override>[
          trackingConfigRefreshIntervalProvider.overrideWithValue(const Duration(minutes: 1)),
          trackingLocationReaderProvider.overrideWithValue(reader),
          openShiftIdProvider.overrideWithValue('shift-1'),
        ],
      );
      await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.offline = true;
      final Map<String, Object?> expected = <String, Object?>{
        'rideId': rideId,
        'position': <String, Object?>{'lat': 12.5833, 'lng': -16.2719},
      };

      final AlertResult queued = await c.read(alertGatewayProvider).send(rideId);
      final String key = (queued as AlertQueued).idempotencyKey!;
      expect(jsonDecode((await phone.store.all()).single.body!), expected);

      // Le tricycle a bougé avant le retour du réseau : l'alerte garde la position du geste.
      reader.known = const LocationFix(latitude: 12.6, longitude: -16.3);
      phone.offline = false;
      phone.network.changes.add(true);
      await settle();

      expect(phone.alertCalls, isNotEmpty);
      for (final http.Request call in phone.alertCalls) {
        expect(_key(call), key);
        expect(jsonDecode(call.body), expected);
      }
      expect(reader.reads, 0, reason: 'aucune lecture du GPS pour l\'alerte');
      expect(reader.requests, 0);
      expect(await phone.store.all(), isEmpty);
    });

    test('l\'écran dit « en attente », puis « envoyée » seulement sur la réponse du cœur', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.offline = true;

      c.read(alertControllerProvider.notifier).open(rideId);
      await c.read(alertControllerProvider.notifier).send();

      expect(alertState(c).phase, AlertPhase.queued);

      phone.offline = false;
      phone.network.changes.add(true);
      await settle();

      expect(alertState(c).phase, AlertPhase.sent);
      expect(phone.alertCalls.map(_key).toSet(), hasLength(1));
    });

    test('redémarrage : l\'alerte est toujours gardée, l\'état est relu depuis la file, puis elle part', () async {
      await phone.start();
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final AlertResult queued = await phone.container!.read(alertGatewayProvider).send(rideId);
      final String key = (queued as AlertQueued).idempotencyKey!;
      await phone.stop();
      phone.core.clear();

      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await settle();

      expect(alertState(c).phase, AlertPhase.queued);
      expect(alertState(c).rideId, rideId);
      expect(alertState(c).showsNotice, isTrue);
      expect((await phone.store.all()).single.idempotencyKey, key);

      c.read(outboxLifecycleProvider);
      phone.offline = false;
      phone.network.changes.add(true);
      await settle();

      expect(phone.alertCalls.map(_key).toSet(), <String?>{key});
      expect(alertState(c).phase, AlertPhase.sent);
      expect(await phone.store.all(), isEmpty);
    });

    test('refus définitif au renvoi (course terminée) : visible sur la course, la ligne quitte la file', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.offline = true;
      c.read(alertControllerProvider.notifier).open(rideId);
      await c.read(alertControllerProvider.notifier).send();
      c.read(alertControllerProvider.notifier).leave();

      phone.offline = false;
      phone.refuseAlerts = true;
      phone.network.changes.add(true);
      await settle();

      expect(alertState(c).phase, AlertPhase.failed);
      expect(alertState(c).failure, AlertFailure.notActive);
      expect(alertState(c).showsNotice, isTrue);
      expect(await phone.store.all(), isEmpty);
    });

    test('changement de compte : l\'alerte du chauffeur expiré n\'est ni envoyée, ni vue sous un autre jeton', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final AlertResult queued = await c.read(alertGatewayProvider).send(rideId);
      final String keyA = (queued as AlertQueued).idempotencyKey!;
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      final String tokenB = await phone.signIn('chauffeur-B');
      await settle();

      expect(phone.alertCalls.map(_key), isNot(contains(keyA)));
      expect(phone.alertCalls.where((http.Request r) => r.headers['Authorization'] != 'Bearer $tokenB'), isEmpty);
      expect(await c.read(alertGatewayProvider).watchPending().first, isEmpty);
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[keyA]);
      expect(kept.single.isolated, isTrue);
    });

    test('le même chauffeur se reconnecte : son alerte repart sous son nouveau jeton, avec sa clé d\'origine', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn('chauffeur-A');
      phone.offline = true;
      final AlertResult queued = await c.read(alertGatewayProvider).send(rideId);
      final String key = (queued as AlertQueued).idempotencyKey!;
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      final String renewed = await phone.signIn('chauffeur-A', marker: 'b');
      await settle();

      expect(phone.alertCalls, hasLength(1));
      expect(_key(phone.alertCalls.single), key);
      expect(phone.alertCalls.single.headers['Authorization'], 'Bearer $renewed');
      expect(await phone.store.all(), isEmpty);
    });
  });

  group('alerte indépendante des actions de course retenues (file réelle)', () {
    const String rideId = 'ride-1';
    AlertState alertState(ProviderContainer c) => c.read(alertControllerProvider);

    for (final int status in <int>[503, 429]) {
      test('ouverture de service retenue par $status : l\'alerte part tout de suite, l\'autre garde sa place', () async {
        final ProviderContainer c = await phone.start();
        c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
        final String token = await phone.signIn('chauffeur-A');
        c.read(outboxLifecycleProvider);
        phone.holdShifts = true;
        phone.heldStatus = status;
        final String shiftKey = await phone.queueOpenShift();
        expect(await phone.repository.pendingCount(), 1);

        c.read(alertControllerProvider.notifier).open(rideId);
        await c.read(alertControllerProvider.notifier).send();
        await settle();

        expect(alertState(c).phase, AlertPhase.sent, reason: 'confirmée par le 201 du cœur, sans attendre l\'autre');
        expect(phone.alertCalls, hasLength(1));
        expect(phone.alertCalls.single.headers['Authorization'], 'Bearer $token');
        final List<OutboxEntry> left = await phone.store.all();
        expect(left.map((OutboxEntry e) => e.idempotencyKey), <String>[shiftKey], reason: 'garde sa clé et sa place');
        expect(phone.shiftCalls.map(_key).toSet(), <String?>{shiftKey});
      });
    }

    test('alerte en échec (503) : une action créée après elle l\'attend, l\'alerte repart d\'abord', () async {
      final ProviderContainer c = await phone.start();
      await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.failAlerts = true;
      final AlertResult queued = await c.read(alertGatewayProvider).send(rideId);
      expect(queued, isA<AlertQueued>());
      final String alertKey = (queued as AlertQueued).idempotencyKey!;

      final EnqueueResult shift = await phone.repository.enqueue(
        operation: ApiOperation.openShift,
        body: <String, Object>{'startOdometerKm': 12486},
      );

      expect(shift, isA<Queued>(), reason: 'jamais devant une alerte en échec');
      expect(phone.shiftCalls, isEmpty);

      phone.failAlerts = false;
      phone.network.changes.add(true);
      await settle();

      final List<String> sequence = phone.core
          .map((http.Request r) => r.url.path)
          .where((String p) => p == _alertsPath || p == _shiftsPath)
          .toList();
      expect(sequence.skip(sequence.length - 2), <String>[_alertsPath, _shiftsPath],
          reason: 'l\'alerte part avant l\'action créée après elle');
      expect(_key(phone.alertCalls.last), alertKey);
      expect(await phone.store.all(), isEmpty);
    });

    test('action plus ancienne : elle part malgré l\'alerte en échec', () async {
      final ProviderContainer c = await phone.start();
      await phone.signIn('chauffeur-A');
      c.read(outboxLifecycleProvider);
      phone.holdShifts = true;
      final String shiftKey = await phone.queueOpenShift();
      phone.failAlerts = true;
      final AlertResult queued = await c.read(alertGatewayProvider).send(rideId);
      final String alertKey = (queued as AlertQueued).idempotencyKey!;

      phone.holdShifts = false;
      phone.network.changes.add(true);
      await settle();

      final List<OutboxEntry> left = await phone.store.all();
      expect(left.map((OutboxEntry e) => e.idempotencyKey), <String>[alertKey]);
      expect(phone.shiftCalls.map(_key).last, shiftKey);
    });
  });

  group('suivi des positions', () {
    testWidgets('file branchée et service ouvert : aucune position mesurée ni envoyée, suivi à l\'arrêt', (tester) async {
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases? databases = await tester.runAsync(
        () => LocalDatabases.open(directory: dir, keyStore: FakeSecureStore()),
      );
      // Un point gardé par une version allumée : `TrackingHost` vide la file au démarrage (#731).
      await tester.runAsync(
        () => DriftPositionStore(databases!.positions).add(
          StoredPosition(
            userId: 'chauffeur-1',
            shiftId: demoShift().id,
            recordedAt: DateTime.utc(2026, 12, 17, 9),
            latitude: 12.5,
            longitude: -16.2,
          ),
        ),
      );
      final FakeLocationReader reader = FakeLocationReader();
      final List<http.Request> core = <http.Request>[];

      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[
            ...chauffeurAppOverrides(authConfig: testConfig, apiConfig: _apiConfig, databases: databases!),
            apiHttpClientProvider.overrideWithValue(
              MockClient((http.Request request) async {
                core.add(request);
                return http.Response('{}', 200, headers: <String, String>{'content-type': 'application/json'});
              }),
            ),
            sessionControllerProvider.overrideWith(() => FakeSessionController(signedInState())),
            shiftGatewayProvider.overrideWithValue(FakeShiftGateway(context: ServiceContext(openShift: demoShift()))),
            closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
            driverSignOutProvider.overrideWithValue(FakeSignOut().call),
            rideGatewayProvider.overrideWithValue(FakeRideGateway()),
            hailedGatewayProvider.overrideWithValue(FakeHailedGateway()),
            trackingLocationReaderProvider.overrideWithValue(reader),
            networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
          ],
          child: const TrackingHost(child: OutboxHost(child: SizedBox.shrink())),
        ),
      );
      final ProviderContainer container = ProviderScope.containerOf(tester.element(find.byType(OutboxHost)));
      container.read(trackingInputsProvider);
      for (int i = 0; i < 8; i++) {
        await tester.pump(const Duration(seconds: 10));
      }

      // Le service est bien ouvert et la file est branchée...
      final TrackingInputs inputs = container.read(trackingInputsProvider);
      expect(inputs.userId, isNotNull);
      expect(inputs.shiftId, demoShift().id);
      expect(container.read(outboxRepositoryProvider), isA<OutboxRepository>());
      // ... et pourtant rien n'est mesuré ni envoyé : le suivi n'a pas de paramètres.
      expect(() => container.read(trackingConfigRefreshIntervalProvider), throwsA(anything));
      expect(container.read(trackingRunnerProvider), isNull);
      expect(container.read(optionalPositionTrackerProvider), isNull);
      expect(reader.reads, 0);
      expect(reader.requests, 0);
      expect(core.where((http.Request r) => r.url.path.startsWith('/api/v1/tracking')), isEmpty);
      expect(await tester.runAsync(() => container.read(positionStoreProvider).count()), 0);
      // L'alerte non plus ne joint rien (L1-SAF-01).
      reader.known = const LocationFix(latitude: 12.5, longitude: -16.2);
      expect(container.read(alertPositionProvider)(), isNull);

      await tester.pumpWidget(const SizedBox.shrink());
      await tester.runAsync(databases.close);
    });

    testWidgets('positions allumées et service ouvert : l\'alerte reçoit la position du suivi', (
      WidgetTester tester,
    ) async {
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases? databases = await tester.runAsync(
        () => LocalDatabases.open(directory: dir, keyStore: FakeSecureStore()),
      );
      const LocationFix fix = LocationFix(latitude: 12.5, longitude: -16.2);
      final FakeLocationReader reader = FakeLocationReader()..known = fix;

      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[
            ...chauffeurAppOverrides(
              authConfig: testConfig,
              apiConfig: _apiConfig,
              databases: databases!,
              positionConfig: DriverPositionConfig.parse('60'),
            ),
            apiHttpClientProvider.overrideWithValue(
              MockClient((http.Request request) async {
                return http.Response('{}', 200, headers: <String, String>{'content-type': 'application/json'});
              }),
            ),
            sessionControllerProvider.overrideWith(() => FakeSessionController(signedInState())),
            shiftGatewayProvider.overrideWithValue(FakeShiftGateway(context: ServiceContext(openShift: demoShift()))),
            closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
            driverSignOutProvider.overrideWithValue(FakeSignOut().call),
            rideGatewayProvider.overrideWithValue(FakeRideGateway()),
            hailedGatewayProvider.overrideWithValue(FakeHailedGateway()),
            trackingLocationReaderProvider.overrideWithValue(reader),
            networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
          ],
          child: const OutboxHost(child: SizedBox.shrink()),
        ),
      );
      final ProviderContainer container = ProviderScope.containerOf(tester.element(find.byType(OutboxHost)));
      container.read(trackingInputsProvider);
      for (int i = 0; i < 8; i++) {
        await tester.pump(const Duration(seconds: 10));
      }

      expect(container.read(openShiftIdProvider), demoShift().id);
      expect(container.read(alertPositionProvider)(), same(fix));

      await tester.pumpWidget(const SizedBox.shrink());
      await tester.runAsync(databases.close);
    });
  });
}
