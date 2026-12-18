import 'dart:async';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/driver_position_config.dart';
import 'package:chauffeur/features/tracking/position_store.dart';
import 'package:chauffeur/features/tracking/tracking_gateway.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/hailed/hailed_fakes.dart' show FakeHailedGateway;
import '../features/payment/cash_fakes.dart' show FakeNetworkStatus;
import '../features/ride/ride_fakes.dart' show FakeRideGateway;
import '../features/service/service_fakes.dart'
    show FakeCloseGateway, FakeShiftGateway, FakeSignOut, demoLastKm, demoShift, demoVehicle;
import '../features/tracking/tracking_fakes.dart' show FakeLocationReader, FakeTrackingGateway, testIntervals;

/// Lecteur d'essai qui compte aussi les lectures de l'état de l'autorisation.
class _CountingReader extends FakeLocationReader {
  int checks = 0;

  @override
  Future<LocationAccess> checkAccess() {
    checks++;
    return super.checkAccess();
  }

  /// Aucune entrée-sortie du lecteur n'a eu lieu.
  bool get untouched => checks == 0 && requests == 0 && reads == 0;
}

final ApiConfig _apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);

/// Réglage d'essai : une valeur de test, jamais celle d'une compilation.
const String _refreshSeconds = '300';

/// L'app assemblée par `chauffeurAppOverrides`, avec les vraies bases chiffrées, le vrai suivi
/// et la vraie course hélée ; seuls le GPS, le cœur et l'horloge sont des doublures. Les essais
/// tournent en temps réel (pas de temps simulé) : la base est une vraie entrée-sortie.
class _App {
  _App(this.tmp);

  final Directory tmp;
  final _CountingReader reader = _CountingReader();
  final FakeTrackingGateway tracking = FakeTrackingGateway(
    config: const TrackingConfig(intervals: testIntervals, maxBatchSize: 100),
  );
  final FakeHailedGateway hailed = FakeHailedGateway();
  final List<http.Request> core = <http.Request>[];
  DateTime now = DateTime.utc(2026, 12, 18, 8);
  late final LocalDatabases databases;
  late final ProviderContainer container;

  /// Faux cœur du service : le test le « ferme » en changeant [FakeShiftGateway.context].
  late final FakeShiftGateway shifts;

  Future<void> start({required DriverPositionConfig positions, required bool serviceOpen}) async {
    databases = await LocalDatabases.open(
      directory: Directory(p.join(tmp.path, 'fidju_db')),
      keyStore: FakeSecureStore(),
    );
    shifts = FakeShiftGateway(context: ServiceContext(openShift: serviceOpen ? demoShift() : null));
    container = ProviderContainer(
      overrides: [
        ...chauffeurAppOverrides(
          authConfig: testConfig,
          apiConfig: _apiConfig,
          databases: databases,
          positionConfig: positions,
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            core.add(request);
            return http.Response('{}', 200, headers: <String, String>{'content-type': 'application/json'});
          }),
        ),
        sessionControllerProvider.overrideWith(() => FakeSessionController(signedInState())),
        shiftGatewayProvider.overrideWithValue(shifts),
        closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
        driverSignOutProvider.overrideWithValue(FakeSignOut().call),
        rideGatewayProvider.overrideWithValue(FakeRideGateway()),
        hailedGatewayProvider.overrideWithValue(hailed),
        trackingGatewayProvider.overrideWithValue(tracking),
        // Un seul remplacement du lecteur : la course hélée lit celui du suivi quand elle est allumée.
        trackingLocationReaderProvider.overrideWithValue(reader),
        trackingClockProvider.overrideWithValue(() => now),
        trackingTickPeriodProvider.overrideWithValue(const Duration(milliseconds: 20)),
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
      ],
    );
  }

  Future<void> stop() async {
    container.dispose();
    await databases.close();
  }

  /// Ce que `TrackingHost` fait dans l'app : lance le suivi (rien ne se lance sans lui).
  TrackingRunner? startTracking() => container.read(trackingRunnerProvider);

  Future<int> storedCount() => container.read(positionStoreProvider).count();

  /// Dernier nombre lu par [storedCountSync] (relu en tâche de fond à chaque appel).
  int _lastCount = -1;

  /// Pour [waitUntil], qui n'attend pas de Future : lance une relecture et rend la précédente.
  int get storedCountSync {
    unawaited(storedCount().then((int n) => _lastCount = n));
    return _lastCount;
  }
}

/// Un point resté dans la file des positions (gardé par une version allumée).
final StoredPosition _oldPoint = StoredPosition(
  userId: 'chauffeur-1',
  shiftId: '11111111-2222-4333-8444-555555555555',
  recordedAt: DateTime.utc(2026, 12, 17, 9),
  latitude: 12.5,
  longitude: -16.2,
);

/// Attend, en temps réel, que [condition] soit vraie.
Future<void> waitUntil(bool Function() condition, {String? reason}) async {
  for (int i = 0; i < 250 && !condition(); i++) {
    await Future<void>.delayed(const Duration(milliseconds: 20));
  }
  expect(condition(), isTrue, reason: reason ?? 'condition jamais atteinte');
}

/// Laisse le temps à une lecture qui n'aurait pas dû avoir lieu.
Future<void> idle() => Future<void>.delayed(const Duration(milliseconds: 300));

void main() {
  late Directory tmp;
  late _App app;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() {
    tmp = Directory.systemTemp.createTempSync('fidju_position_wiring_');
    app = _App(tmp);
  });
  tearDown(() async {
    await app.stop();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  bool trackingRequest(http.Request r) => r.url.path.startsWith('/api/v1/tracking');

  group('positions éteintes (aucun réglage)', () {
    test('service ouvert : le suivi est à l\'arrêt, aucune lecture, aucune demande, rien d\'envoyé', () async {
      await app.start(positions: DriverPositionConfig.off, serviceOpen: true);

      final TrackingRunner? runner = app.startTracking();
      // Écoute gardée : sans elle, la session puis le service ne sont relus qu'à la lecture suivante.
      app.container.listen(trackingInputsProvider, (_, _) {});
      await waitUntil(
        () => app.container.read(trackingInputsProvider).shiftId == demoShift().id,
        reason: 'service ouvert lu',
      );
      await idle();

      expect(() => app.container.read(trackingConfigRefreshIntervalProvider), throwsA(anything));
      expect(runner, isNull);
      expect(app.container.read(optionalPositionTrackerProvider), isNull);
      expect(app.reader.untouched, isTrue);
      expect(app.tracking.configReads, 0);
      expect(app.tracking.submitted, isEmpty);
      expect(app.core.where(trackingRequest), isEmpty);
      expect(await app.storedCount(), 0);
      expect(app.shifts.loadCount, 1, reason: 'le service n\'est lu qu\'une fois : aucune relecture sans suivi');
    });

    test('course hélée : « Position introuvable », ni lecture ni demande d\'autorisation, aucune course', () async {
      await app.start(positions: DriverPositionConfig.off, serviceOpen: true);

      expect(() => app.container.read(hailedLocationReaderProvider), throwsA(anything));
      await app.container.read(hailedControllerProvider.notifier).start();

      final HailedState state = app.container.read(hailedControllerProvider);
      expect(state.phase, HailedPhase.positionFailed);
      expect(state.positionFailure, HailedPositionFailure.unavailable);
      expect(app.reader.untouched, isTrue);
      expect(app.hailed.created, isEmpty);
    });

    test('démarrage éteint : la file des positions gardées est vidée, sans lecture ni envoi', () async {
      await app.start(positions: DriverPositionConfig.off, serviceOpen: true);
      await app.container.read(positionStoreProvider).add(_oldPoint);
      expect(await app.storedCount(), 1);

      app.container.read(positionQueueCleanupProvider);
      await waitUntil(() => app.storedCountSync == 0, reason: 'file vidée');

      expect(app.reader.untouched, isTrue);
      expect(app.tracking.configReads, 0);
      expect(app.tracking.submitted, isEmpty);
      expect(app.core.where(trackingRequest), isEmpty);
    });

    test('un réglage illisible, nul ou négatif donne le même état éteint', () async {
      for (final String raw in <String>['', 'abc', '0', '-30', '1.5']) {
        expect(DriverPositionConfig.parse(raw).enabled, isFalse, reason: raw);
      }
      await app.start(positions: DriverPositionConfig.parse('-30'), serviceOpen: true);
      expect(app.startTracking(), isNull);
      await app.container.read(hailedControllerProvider.notifier).start();
      expect(app.container.read(hailedControllerProvider).phase, HailedPhase.positionFailed);
      expect(app.reader.untouched, isTrue);
    });
  });

  group('positions allumées (réglage valide)', () {
    final DriverPositionConfig allumees = DriverPositionConfig.parse(_refreshSeconds);

    test('course hélée : la position du téléphone est lue et la course est créée avec elle', () async {
      await app.start(positions: allumees, serviceOpen: true);

      await app.container.read(hailedControllerProvider.notifier).start();

      expect(app.container.read(hailedControllerProvider).phase, HailedPhase.active);
      expect(app.reader.reads, 1);
      expect(app.hailed.created, hasLength(1));
      expect(app.hailed.created.single.latitude, 12.5 + 1 / 1000);
      expect(app.hailed.created.single.longitude, -16.2);
    });

    test('service ouvert : le suivi démarre avec les cadences du cœur et l\'intervalle du réglage', () async {
      await app.start(positions: allumees, serviceOpen: true);

      expect(app.container.read(trackingConfigRefreshIntervalProvider), const Duration(seconds: 300));
      expect(app.startTracking(), isNotNull);
      await waitUntil(() => app.reader.reads == 1, reason: 'première mesure');
      expect(app.tracking.configReads, greaterThanOrEqualTo(1));
      await waitUntil(() => app.tracking.submitted.isNotEmpty, reason: 'envoi du lot');
      expect(app.tracking.submitted.first.shiftId, demoShift().id);
      expect(app.tracking.submitted.first.userId, 'chauffeur-1');

      // Cadence « en service » du cœur (15 s dans cet essai) : pas de mesure avant, une après.
      app.now = app.now.add(testIntervals.idle - const Duration(seconds: 1));
      await idle();
      expect(app.reader.reads, 1);
      app.now = app.now.add(const Duration(seconds: 2));
      await waitUntil(() => app.reader.reads == 2, reason: 'mesure suivante');
    });

    test('sans service ouvert, rien n\'est mesuré, demandé ni envoyé (ADR 0065)', () async {
      await app.start(positions: allumees, serviceOpen: false);

      expect(app.startTracking(), isNotNull);
      await idle();

      expect(app.container.read(trackingInputsProvider).shiftId, isNull);
      expect(app.reader.reads, 0);
      expect(app.reader.requests, 0);
      expect(app.tracking.submitted, isEmpty);
      expect(await app.storedCount(), 0);
    });

    test('démarrage allumé : la file des positions n\'est pas vidée', () async {
      await app.start(positions: allumees, serviceOpen: false);
      await app.container.read(positionStoreProvider).add(_oldPoint);

      app.container.read(positionQueueCleanupProvider);
      await idle();

      expect(await app.storedCount(), 1);
    });

    test('points rejetés hors de la période du service : service relu une fois, mesure arrêtée', () async {
      // Un point par lot : le point gardé part en premier et est rejeté, celui de la mesure le suit.
      app.tracking.config = const TrackingConfig(intervals: testIntervals, maxBatchSize: 1);
      app.tracking.script.add(
        const BatchAccepted(
          rejected: <RejectedPosition>[RejectedPosition(index: 0, reason: 'OUTSIDE_SHIFT_PERIOD')],
          carriesIntervals: true,
          intervals: testIntervals,
        ),
      );
      await app.start(positions: allumees, serviceOpen: true);
      app.container.listen(trackingInputsProvider, (_, _) {});
      await waitUntil(
        () => app.container.read(trackingInputsProvider).shiftId == demoShift().id,
        reason: 'service ouvert lu',
      );
      expect(app.shifts.loadCount, 1);
      await app.container.read(positionStoreProvider).add(_oldPoint);

      // Le gestionnaire ferme le service pendant que le téléphone reste sur « Disponible ».
      app.shifts.context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm));
      expect(app.startTracking(), isNotNull);

      await waitUntil(
        () => app.container.read(trackingInputsProvider).shiftId == null,
        reason: 'service relu : plus de service mesuré',
      );
      expect(app.container.read(serviceControllerProvider).phase, ServicePhase.offDuty);
      await waitUntil(() => app.tracking.submitted.length == 2, reason: 'les deux points gardés sont envoyés');
      await waitUntil(() => app.storedCountSync == 0, reason: 'file vidée');

      // Cadence dépassée largement : plus aucune mesure, plus aucune lecture du service.
      app.now = app.now.add(const Duration(minutes: 10));
      await idle();
      expect(app.reader.reads, 1);
      expect(app.tracking.submitted, hasLength(2));
      expect(app.shifts.loadCount, 2, reason: 'une seule relecture du service');
    });

    test('la course hélée et le suivi lisent le même lecteur', () async {
      await app.start(positions: allumees, serviceOpen: true);

      expect(identical(app.container.read(hailedLocationReaderProvider), app.reader), isTrue);
      expect(identical(app.container.read(trackingLocationReaderProvider), app.reader), isTrue);
    });
  });
}
