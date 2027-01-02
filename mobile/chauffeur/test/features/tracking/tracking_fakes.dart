import 'dart:async';

import 'package:chauffeur/features/tracking/location_updates.dart';
import 'package:chauffeur/features/tracking/position_store.dart';
import 'package:chauffeur/features/tracking/position_tracker.dart';
import 'package:chauffeur/features/tracking/tracking_gateway.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:fidju_shared/fidju_shared.dart';

const String demoUser = 'chauffeur-1';
const String demoShiftId = '11111111-2222-4333-8444-555555555555';

/// Cadences d'essai (valeurs de test, jamais celles de la production).
const ReportingIntervals testIntervals = ReportingIntervals(
  idle: Duration(seconds: 15),
  onRide: Duration(seconds: 5),
);

/// Lot vu par le faux cœur.
class Submitted {
  const Submitted({
    required this.userId,
    required this.shiftId,
    required this.key,
    required this.times,
  });

  final String userId;
  final String shiftId;
  final String key;

  /// `recordedAt` de chaque point, dans l'ordre d'envoi.
  final List<DateTime> times;

  int get size => times.length;
}

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeTrackingGateway implements TrackingGateway {
  FakeTrackingGateway({this.config = const TrackingConfig()});

  /// Rendu par [loadConfig] ; ignoré si [configError] est posé.
  TrackingConfig config;
  Object? configError;
  int configReads = 0;

  /// Si posé, [loadConfig] attend sa résolution (réseau lent) avant de répondre.
  Completer<void>? configGate;

  /// Si posé, [submit] attend sa résolution (réseau lent) avant de répondre.
  Completer<void>? submitGate;

  final List<Submitted> submitted = <Submitted>[];

  /// Réponses successives de [submit] ; au-delà, [fallback].
  final List<PositionBatchOutcome> script = <PositionBatchOutcome>[];
  PositionBatchOutcome fallback = const BatchAccepted();

  /// Appelé à chaque envoi, avant la réponse (le cœur « change » pendant l'appel).
  void Function(Submitted)? onSubmit;

  @override
  Future<TrackingConfig> loadConfig() async {
    configReads++;
    await configGate?.future;
    if (configError != null) throw configError!;
    return config;
  }

  @override
  Future<PositionBatchOutcome> submit({
    required String userId,
    required String shiftId,
    required List<StoredPosition> points,
    required String idempotencyKey,
  }) async {
    final Submitted seen = Submitted(
      userId: userId,
      shiftId: shiftId,
      key: idempotencyKey,
      times: <DateTime>[for (final StoredPosition point in points) point.recordedAt],
    );
    submitted.add(seen);
    onSubmit?.call(seen);
    await submitGate?.future;
    return script.isEmpty ? fallback : script.removeAt(0);
  }
}

/// Faux lecteur de position : une position différente à chaque lecture.
class FakeLocationReader implements LocationReader, LocationUpdates {
  FakeLocationReader({
    this.access = LocationAccess.granted,
    this.afterRequest = LocationAccess.granted,
  });

  LocationAccess access;
  LocationAccess afterRequest;
  Object? readError;

  /// Heure de mesure rendue avec la position ; `null` : le lecteur n'en donne pas.
  DateTime? measuredAt;
  int reads = 0;
  int requests = 0;

  /// Si posé, [read] attend sa résolution (GPS lent) avant de répondre.
  Completer<void>? readGate;

  /// Vrai tant que le suivi continu est demandé (GPS gardé actif).
  bool updating = false;

  /// Position déjà connue rendue sans lecture ; `null` : aucune.
  LocationFix? known;

  @override
  LocationFix? get recentFix => known;

  @override
  void startUpdates() => updating = true;

  @override
  void stopUpdates() => updating = false;

  @override
  Future<LocationAccess> checkAccess() async => access;

  @override
  Future<LocationAccess> requestAccess() async {
    requests++;
    access = afterRequest;
    return access;
  }

  @override
  Future<LocationFix> read({required Duration timeLimit}) async {
    reads++;
    await readGate?.future;
    if (readError != null) throw readError!;
    return LocationFix(latitude: 12.5 + reads / 1000, longitude: -16.2, measuredAt: measuredAt);
  }

  @override
  Future<bool> openAppSettings() async => true;

  @override
  Future<bool> openLocationSettings() async => true;
}

/// Suivi, faux cœur, faux GPS, horloge et file en mémoire réunis.
class TrackerHarness {
  TrackerHarness({
    TrackingConfig config = const TrackingConfig(intervals: testIntervals, maxBatchSize: 100),
    TrackingInputs? input,
    PositionStore? store,
    FakeTrackingGateway? gateway,
  }) : gateway = gateway ?? FakeTrackingGateway(config: config),
       store = store ?? InMemoryPositionStore(),
       input = input ?? const TrackingInputs(userId: demoUser, shiftId: demoShiftId) {
    tracker = buildTracker();
  }

  final FakeTrackingGateway gateway;
  final PositionStore store;
  final FakeLocationReader location = FakeLocationReader();

  /// Services pour lesquels le suivi a signalé des points rejetés hors de leur période.
  final List<String> shiftPeriodRefusals = <String>[];
  TrackingInputs input;
  DateTime now = DateTime.utc(2026, 12, 6, 8);
  int _keys = 0;

  static const Duration refresh = Duration(minutes: 5);
  static const Duration baseBackoff = Duration(seconds: 10);
  static const Duration maxBackoff = Duration(seconds: 80);
  static const Duration maxAge = Duration(hours: 72);

  late PositionTracker tracker;

  PositionTracker buildTracker() => PositionTracker(
    store: store,
    gateway: gateway,
    location: location,
    inputs: () => input,
    now: () => now,
    configRefreshInterval: refresh,
    baseBackoff: baseBackoff,
    maxBackoff: maxBackoff,
    maxAge: maxAge,
    onShiftPeriodRefused: shiftPeriodRefusals.add,
    newKey: () => 'key-${++_keys}',
  );

  InMemoryPositionStore get memory => store as InMemoryPositionStore;

  /// Avance l'horloge de [by] puis fait un pas.
  Future<void> advance(Duration by) async {
    now = now.add(by);
    await tracker.tick();
  }

  /// Ajoute un point mesuré [secondsAfterStart] secondes après 08:00:00 UTC.
  Future<void> addPoint(int secondsAfterStart, {String user = demoUser, String shift = demoShiftId}) =>
      store.add(
        StoredPosition(
          userId: user,
          shiftId: shift,
          recordedAt: DateTime.utc(2026, 12, 6, 7, 59).add(Duration(seconds: secondsAfterStart)),
          latitude: 12.5,
          longitude: -16.2,
        ),
      );
}
