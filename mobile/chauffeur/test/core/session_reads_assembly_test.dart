import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/core/session_reads.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/session/session_end_guard.dart';
import 'package:chauffeur/features/tracking/tracking_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/ride/api_ride_gateway_test.dart' show rideJson;
import '../features/ride/ride_fakes.dart' show demoRideId;

/// Lectures directes du cœur et fin de session (issue #697) : vraies passerelles, vrai
/// `SessionController`, vraie file locale, faux transport HTTP du cœur et de Keycloak, tout
/// assemblé comme dans `main()` (`chauffeurAppOverrides`).
///
/// Sans l'enveloppe de lecture (`SessionReads`), ces lectures partent sans passer par
/// `SessionRequestRunner` : un `401` ne renouvelle rien et ne termine rien, un
/// `403 TABLET_REVOKED` non plus ; chaque test de ce fichier échoue alors.

class _Signer implements ClientAssertionSigner {
  @override
  Future<String> sign({required Uri endpoint}) async => 'assertion';
}

http.Response _json(int status, Object body) =>
    http.Response(jsonEncode(body), status, headers: <String, String>{'content-type': 'application/json'});

http.Response _problem(int status, String code) =>
    _json(status, <String, Object?>{'status': status, 'code': code, 'title': 'refus'});

http.Response _tokens(String access) => _json(200, <String, Object?>{
  'access_token': access,
  'refresh_token': 'refresh-2',
  'expires_in': 300,
  'refresh_expires_in': 1800,
});

/// Laisse les envois et nettoyages lancés en arrière-plan se terminer (entrées-sorties réelles).
Future<void> _settle() async {
  for (int i = 0; i < 40; i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

void main() {
  final ApiConfig apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
  final DateTime start = DateTime.utc(2026, 12, 17, 8);

  late Directory tmp;
  late LocalDatabases databases;
  late FakeSecureStore tokenStorage;
  late List<http.Request> core;
  late List<http.Request> keycloak;

  /// Retient la réponse du cœur tant qu'il n'est pas terminé (lecture en vol).
  Completer<void>? gate;

  /// Réponse du cœur ; par défaut `401` aux lectures et coupure aux envois.
  late http.Response Function(http.Request) coreAnswer;

  /// Réponse du point de jeton de Keycloak ; par défaut un renouvellement qui réussit.
  late http.Response Function(http.Request) keycloakAnswer;
  final String renewedToken = driverJwt(marker: 'b');

  setUpAll(DakarTime.ensureInitialized);

  setUp(() async {
    tmp = Directory.systemTemp.createTempSync('fidju_reads_test_');
    databases = await LocalDatabases.open(
      directory: Directory(p.join(tmp.path, 'fidju_db')),
      keyStore: FakeSecureStore(),
    );
    tokenStorage = FakeSecureStore();
    core = <http.Request>[];
    keycloak = <http.Request>[];
    gate = null;
    coreAnswer = (http.Request request) {
      if (request.method != 'GET') throw http.ClientException('coupé');
      return _problem(401, 'UNAUTHENTICATED');
    };
    keycloakAnswer = (http.Request request) => _tokens(renewedToken);
  });

  tearDown(() async {
    await databases.close();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  /// Conteneur de l'app : surcharges de `main()`, transports HTTP doublés.
  Future<ProviderContainer> signedIn() async {
    final ProviderContainer c = ProviderContainer(
      overrides: [
        ...chauffeurAppOverrides(
          authConfig: testConfig,
          apiConfig: apiConfig,
          databases: databases,
          keycloakHttpClient: MockClient((http.Request request) async {
            keycloak.add(request);
            return keycloakAnswer(request);
          }),
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            core.add(request);
            await gate?.future;
            return coreAnswer(request);
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(_Signer()),
        chauffeurSecureStoreProvider.overrideWithValue(tokenStorage),
        sessionClockProvider.overrideWithValue(() => start),
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
      ],
    );
    addTearDown(c.dispose);
    await c.read(sessionControllerProvider.future);
    await c.read(sessionControllerProvider.notifier).signIn(
      SessionGrant(
        accessToken: driverJwt(marker: 'a'),
        refreshToken: 'refresh-1',
        expiresIn: 300,
        refreshExpiresIn: 1800,
      ),
    );
    return c;
  }

  SessionState? sessionOf(ProviderContainer c) => c.read(sessionControllerProvider).value;

  int gets() => core.where((http.Request r) => r.method == 'GET').length;
  int renewals() => keycloak.where((http.Request r) => r.bodyFields['grant_type'] == 'refresh_token').length;

  Matcher problem(int status) =>
      throwsA(isA<ApiProblem>().having((ApiProblem e) => e.status, 'status', status));

  /// Garde une action sans réseau (ouverture de service) et rend sa clé d'idempotence.
  Future<String> queueOpenShift(ProviderContainer c) async {
    final EnqueueResult result = await c.read(outboxRepositoryProvider).enqueue(
      operation: ApiOperation.openShift,
      body: <String, Object>{'startOdometerKm': 12486},
    );
    expect(result, isA<Queued>());
    return (result as Queued).idempotencyKey!;
  }

  String ridePath() => ApiRideGateway.pathFor(ApiOperation.getRide, demoRideId);

  group('course ouverte : sa lecture reçoit un 401 (critère 1)', () {
    test('un seul renouvellement, un seul nouvel essai sous le nouveau jeton : la lecture réussit, rien ne se termine', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => request.headers['Authorization'] == 'Bearer $renewedToken'
          ? _json(200, rideJson())
          : _problem(401, 'UNAUTHENTICATED');

      final DriverRide ride = await c.read(rideGatewayProvider).loadRide(demoRideId);

      expect(ride.id, demoRideId);
      expect(gets(), 2);
      expect(core.every((http.Request r) => r.url.path == ridePath()), isTrue);
      expect(renewals(), 1);
      expect(sessionOf(c), isA<SessionSignedIn>());
      expect(sessionEndLocation(sessionOf(c)), isNull);
    });

    test('encore refusé : la session se termine, comme pour un envoi de la file (écran « session expirée »)', () async {
      final ProviderContainer c = await signedIn();

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(401));
      await _settle();

      expect(gets(), 2, reason: 'un seul nouvel essai');
      expect(renewals(), 1, reason: 'un seul renouvellement');
      expect(sessionOf(c), const SessionExpired(SessionEndReason.unauthorized));
      expect(sessionEndLocation(sessionOf(c)), sessionExpiredLocation);
      // Plus aucune requête ensuite : rien ne boucle.
      expect(gets(), 2);
    });

    test('renouvellement refusé par Keycloak : session expirée, pas de nouvel essai', () async {
      final ProviderContainer c = await signedIn();
      keycloakAnswer = (http.Request request) => _json(400, <String, Object?>{'error': 'invalid_grant'});

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(401));

      expect(gets(), 1);
      expect(sessionOf(c), const SessionExpired(SessionEndReason.refreshRejected));
      expect(sessionEndLocation(sessionOf(c)), sessionExpiredLocation);
    });

    test('coupure du réseau pendant le renouvellement : NetworkUnavailable, la session n\'est PAS terminée', () async {
      final ProviderContainer c = await signedIn();
      keycloakAnswer = (http.Request request) => throw http.ClientException('coupé');

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), throwsA(isA<NetworkUnavailable>()));
      await _settle();

      expect(gets(), 1);
      expect(sessionOf(c), isA<SessionSignedIn>());
    });

    test('point de jeton en panne (503) : lecture en coupure, la session n\'est PAS terminée', () async {
      final ProviderContainer c = await signedIn();
      keycloakAnswer = (http.Request request) => _json(503, <String, Object?>{'error': 'unavailable'});

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), throwsA(isA<NetworkUnavailable>()));

      expect(sessionOf(c), isA<SessionSignedIn>());
    });

    test('session terminée pendant la lecture : le 401 tardif ne renouvelle ni ne rejoue rien', () async {
      final ProviderContainer c = await signedIn();
      final Completer<void> release = Completer<void>();
      gate = release;

      final Future<Object?> outcome = c
          .read(rideGatewayProvider)
          .loadRide(demoRideId)
          .then<Object?>((DriverRide ride) => ride, onError: (Object error) => error);
      await _settle();
      expect(gets(), 1, reason: 'la lecture est partie et attend la réponse');
      await c.read(sessionControllerProvider.notifier).signOut();
      release.complete();

      final Object? error = await outcome;
      expect(error, isA<ApiProblem>().having((ApiProblem e) => e.status, 'status', 401));
      expect(gets(), 1, reason: 'jamais rejoué sous une autre session');
      expect(renewals(), 0);
      expect(sessionOf(c), isA<SessionSignedOut>());
    });
  });

  group('403 TABLET_REVOKED (critère 2)', () {
    test('la lecture de la course termine la session : écran « Ce téléphone est désactivé », sans nouvel essai', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => _problem(403, 'TABLET_REVOKED');

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(403));
      await _settle();

      expect(gets(), 1);
      expect(renewals(), 0);
      expect(sessionOf(c), const SessionExpired(SessionEndReason.tabletRevoked));
      expect(sessionEndLocation(sessionOf(c)), deviceDisabledLocation);
    });

    test('contrôleur de course réel : la session se termine, aucune relecture, aucune exception', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => _problem(403, 'TABLET_REVOKED');

      await c.read(rideControllerProvider.notifier).open(demoRideId);
      await _settle();

      expect(sessionOf(c), const SessionExpired(SessionEndReason.tabletRevoked));
      expect(gets(), 1);
    });
  });

  group('refus propre à la course : la session reste ouverte (critère 3)', () {
    for (final (int status, String code) in <(int, String)>[(403, 'FORBIDDEN'), (404, 'RESOURCE_NOT_FOUND')]) {
      test('$status $code : aucun renouvellement, session ouverte, action en file intacte', () async {
        final ProviderContainer c = await signedIn();
        final String key = await queueOpenShift(c);
        coreAnswer = (http.Request request) => _problem(status, code);

        await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(status));
        await _settle();

        expect(gets(), 1);
        expect(renewals(), 0);
        expect(sessionOf(c), isA<SessionSignedIn>());
        final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
        expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
        expect(kept.single.isolated, isFalse);
      });
    }

    test('contrôleur de course réel, 403 FORBIDDEN : « Lecture impossible » de la course, session ouverte, une seule lecture', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => _problem(403, 'FORBIDDEN');

      await c.read(rideControllerProvider.notifier).open(demoRideId);
      await _settle();

      final RideState state = c.read(rideControllerProvider);
      expect(state.phase, RidePhase.loadFailed);
      expect(state.failure, RideFailure.forbidden);
      expect(sessionOf(c), isA<SessionSignedIn>());
      expect(gets(), 1);
    });
  });

  group('actions en file gardées selon #687 (critère 4)', () {
    test('fin de session par la lecture : l\'action est mise à l\'écart, ni envoyée, ni purgée', () async {
      final ProviderContainer c = await signedIn();
      final String key = await queueOpenShift(c);
      core.clear();

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(401));
      await _settle();

      expect(sessionOf(c), const SessionExpired(SessionEndReason.unauthorized));
      final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.isolated, isTrue);
      expect(core.where((http.Request r) => r.method != 'GET'), isEmpty, reason: 'rien ne part sans session');
    });

    test('téléphone révoqué par la lecture : même mise à l\'écart', () async {
      final ProviderContainer c = await signedIn();
      final String key = await queueOpenShift(c);
      coreAnswer = (http.Request request) => _problem(403, 'TABLET_REVOKED');

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), problem(403));
      await _settle();

      final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.isolated, isTrue);
    });

    test('coupure pendant le renouvellement : l\'action reste en attente, non isolée', () async {
      final ProviderContainer c = await signedIn();
      final String key = await queueOpenShift(c);
      keycloakAnswer = (http.Request request) => throw http.ClientException('coupé');

      await expectLater(c.read(rideGatewayProvider).loadRide(demoRideId), throwsA(isA<NetworkUnavailable>()));
      await _settle();

      final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.isolated, isFalse);
    });
  });

  group('toutes les autres lectures de l\'app (critère 5)', () {
    final Map<String, Future<Object?> Function(ProviderContainer)> reads =
        <String, Future<Object?> Function(ProviderContainer)>{
          'service courant (getCurrentShift)': (ProviderContainer c) =>
              c.read(shiftGatewayProvider).loadContext(),
          'résumé du service (getShiftSummary)': (ProviderContainer c) =>
              c.read(closeGatewayProvider).readSummary('shift-1'),
          'dernier relevé du véhicule (getTabletReportingConfig, fermeture)': (ProviderContainer c) =>
              c.read(closeGatewayProvider).readLastOdometerKm(),
          'repères de la course hélée (listLandmarks)': (ProviderContainer c) =>
              c.read(hailedGatewayProvider).landmarks(),
          'proposition en cours (getCurrentDispatchOffer)': (ProviderContainer c) =>
              c.read(offerGatewayProvider).loadCurrent(),
          'configuration du suivi (getTabletReportingConfig, positions)': (ProviderContainer c) =>
              c.read(trackingGatewayProvider).loadConfig(),
        };

    for (final MapEntry<String, Future<Object?> Function(ProviderContainer)> read in reads.entries) {
      test('${read.key} : 401 deux fois, un renouvellement, un nouvel essai, session expirée', () async {
        final ProviderContainer c = await signedIn();

        await expectLater(read.value(c), problem(401));
        await _settle();

        expect(gets(), 2);
        expect(renewals(), 1);
        expect(sessionOf(c), const SessionExpired(SessionEndReason.unauthorized));
        expect(sessionEndLocation(sessionOf(c)), sessionExpiredLocation);
      });

      test('${read.key} : 403 TABLET_REVOKED, session terminée sans nouvel essai', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(403, 'TABLET_REVOKED');

        await expectLater(read.value(c), problem(403));
        await _settle();

        expect(gets(), 1);
        expect(renewals(), 0);
        expect(sessionOf(c), const SessionExpired(SessionEndReason.tabletRevoked));
        expect(sessionEndLocation(sessionOf(c)), deviceDisabledLocation);
      });

      test('${read.key} : 403 FORBIDDEN, la session reste ouverte', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(403, 'FORBIDDEN');

        await expectLater(read.value(c), problem(403));
        await _settle();

        expect(gets(), 1);
        expect(renewals(), 0);
        expect(sessionOf(c), isA<SessionSignedIn>());
      });
    }
  });

  group('SessionReads : issues du runner ramenées à ce que les écrans traitent', () {
    test('SessionChanged devient un 401, sans toucher à la session', () async {
      final ProviderContainer c = await signedIn();

      await expectLater(
        c.read(sessionReadsProvider).run<void>(() async => throw const SessionChanged()),
        problem(401),
      );

      expect(sessionOf(c), isA<SessionSignedIn>());
    });

    test('une coupure et un refus du cœur remontent tels quels', () async {
      final ProviderContainer c = await signedIn();

      await expectLater(
        c.read(sessionReadsProvider).run<void>(() async => throw const NetworkUnavailable(NetworkFailure.timeout)),
        throwsA(isA<NetworkUnavailable>().having((NetworkUnavailable e) => e.reason, 'reason', NetworkFailure.timeout)),
      );
      await expectLater(
        c.read(sessionReadsProvider).run<void>(() async => throw const ApiProblem(status: 503)),
        problem(503),
      );

      expect(sessionOf(c), isA<SessionSignedIn>());
      expect(renewals(), 0);
    });
  });
}
