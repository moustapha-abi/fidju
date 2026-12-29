import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../hailed/hailed_controller.dart';
import '../hailed/hailed_state.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../service/close_controller.dart';
import '../service/close_state.dart';
import '../service/service_controller.dart';
import '../service/service_state.dart';
import '../service/shift_models.dart';
import 'continuous_location_reader.dart';
import 'geolocator_location_reader.dart';
import 'position_store.dart';
import 'position_tracker.dart';
import 'shared_access_location_reader.dart';
import 'tracking_gateway.dart';
import 'tracking_models.dart';

/// Lecteur de position du téléphone. Remplaçable en test.
///
/// Un seul pour toute l'app : le suivi et, quand les positions sont allumées, la course
/// hélée (`hailedLocationReaderProvider`, branché dans `chauffeurAppOverrides`) le lisent.
/// Les demandes d'autorisation simultanées n'en font qu'une ([SharedAccessLocationReader]).
/// Pendant un service, le suivi garde le GPS actif ([ContinuousLocationReader], issue #884).
/// Tant que les positions sont éteintes (`DriverPositionConfig`), personne ne le lit.
final Provider<LocationReader> trackingLocationReaderProvider = Provider<LocationReader>(
  (Ref ref) {
    const GeolocatorLocationReader device = GeolocatorLocationReader();
    final ContinuousLocationReader reader = ContinuousLocationReader(
      inner: device,
      openUpdates: device.updates,
      serviceEnabled: device.serviceEnabled,
    );
    ref.onDispose(reader.stopUpdates);
    return SharedAccessLocationReader(reader);
  },
);

/// Horloge du suivi (heure de la mesure), remplaçable en test.
final Provider<DateTime Function()> trackingClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Intervalle entre deux relectures de la configuration d'envoi. Paramètre fourni par
/// l'app quand les positions sont allumées (`DriverPositionConfig`, réglage de compilation ;
/// aucune valeur n'est fixée au contrat ni dans ce code) : tant qu'il manque,
/// le suivi reste à l'arrêt.
final Provider<Duration> trackingConfigRefreshIntervalProvider = Provider<Duration>(
  (Ref ref) => throw UnimplementedError('trackingConfigRefreshIntervalProvider doit être fourni par l\'app'),
);

/// Période du minuteur qui cadence les pas du suivi : granularité technique, sans
/// rapport avec les cadences de mesure (celles du cœur).
final Provider<Duration> trackingTickPeriodProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 1),
);

/// Ce que le suivi lit de l'app : chauffeur connecté, service ouvert, course en cours.
///
/// Un service est « ouvert » quand le cœur l'a accepté et ne l'a pas encore fermé ;
/// un service dont l'ouverture est seulement enregistrée sur le téléphone n'est pas
/// ouvert, et rien n'est mesuré (ADR 0065, décision 1). Sans session, l'état du
/// service n'est même pas lu.
final Provider<TrackingInputs> trackingInputsProvider = Provider<TrackingInputs>((Ref ref) {
  final SessionState? session = ref.watch(sessionControllerProvider).value;
  if (session is! SessionSignedIn) return const TrackingInputs();
  final Shift? shift = ref.watch(serviceControllerProvider.select((ServiceState state) => state.shift));
  final bool shiftClosed = ref.watch(serviceControllerProvider.select((ServiceState state) => state.shiftClosed));
  final ClosePhase closePhase = ref.watch(closeControllerProvider.select((CloseState state) => state.phase));
  final RideStatus? rideStatus = ref.watch(rideControllerProvider.select((RideState state) => state.ride?.status));
  final RideStatus? hailedStatus = ref.watch(
    hailedControllerProvider.select((HailedState state) => state.ride?.status),
  );
  final bool open = shift != null && !shiftClosed && closePhase != ClosePhase.closed;
  final bool onRide = rideStatus == RideStatus.inProgress || hailedStatus == RideStatus.inProgress;
  return TrackingInputs(userId: session.userId, shiftId: open ? shift.id : null, onRide: open && onRide);
});

/// [PositionStore] qui lit la base locale à chaque appel : tant que l'app ne la fournit
/// pas, l'échec se produit dans l'appel, où le suivi le traite (rien n'est
/// mesuré), et non au démarrage.
class ProviderPositionStore implements PositionStore {
  const ProviderPositionStore(this._ref);

  final Ref _ref;

  PositionStore get _real => _ref.read(positionStoreProvider);

  @override
  Future<bool> add(StoredPosition position) async => _real.add(position);

  @override
  Future<StoredPosition?> oldest(String userId) async => _real.oldest(userId);

  @override
  Future<List<StoredPosition>> keyed(String batchKey) async => _real.keyed(batchKey);

  @override
  Future<List<StoredPosition>> unkeyedForShift(String userId, String shiftId, {required int limit}) async =>
      _real.unkeyedForShift(userId, shiftId, limit: limit);

  @override
  Future<void> assignKey(Iterable<int> ids, String batchKey) async => _real.assignKey(ids, batchKey);

  @override
  Future<void> clearKeys(Iterable<int> ids) async => _real.clearKeys(ids);

  @override
  Future<void> remove(Iterable<int> ids) async => _real.remove(ids);

  @override
  Future<int> removeOlderThan(DateTime cutoff) async => _real.removeOlderThan(cutoff);

  @override
  Future<int> removeNotOwnedBy(String userId) async => _real.removeNotOwnedBy(userId);

  @override
  Future<int> removeAll() async => _real.removeAll();

  @override
  Future<int> count() async => _real.count();
}

/// Le suivi des positions. Lève tant que l'app ne fournit pas ses paramètres.
final Provider<PositionTracker> positionTrackerProvider = Provider<PositionTracker>((Ref ref) {
  final OutboxConfig outbox = ref.watch(outboxConfigProvider);
  final PositionTracker tracker = PositionTracker(
    store: ProviderPositionStore(ref),
    gateway: ref.watch(trackingGatewayProvider),
    location: ref.watch(trackingLocationReaderProvider),
    inputs: () => ref.read(trackingInputsProvider),
    now: ref.watch(trackingClockProvider),
    configRefreshInterval: ref.watch(trackingConfigRefreshIntervalProvider),
    baseBackoff: outbox.baseBackoff,
    maxBackoff: outbox.maxBackoff,
    maxAge: outbox.maxAge,
    // Points rejetés hors de la période du service que l'app tient pour ouvert : le service a pu
    // être fermé ailleurs, il est relu une fois (`ServiceController.recheckOpenShift`).
    onShiftPeriodRefused: (String shiftId) {
      if (!ref.exists(serviceControllerProvider)) return;
      unawaited(ref.read(serviceControllerProvider.notifier).recheckOpenShift(shiftId: shiftId));
    },
  );
  ref.onDispose(() => unawaited(tracker.dispose()));
  return tracker;
});

/// Problème de position que l'écran « Disponible » doit dire au chauffeur.
enum PositionProblem {
  /// Localisation du téléphone coupée.
  serviceDisabled,

  /// Position introuvable (délai dépassé ou lecture impossible).
  notFound,

  /// Autorisation de localisation refusée ou retirée.
  denied,
}

/// Problème de position correspondant à un état du suivi ; `null` quand il n'y en a pas.
PositionProblem? positionProblemOf(TrackingStatus status) => switch (status) {
  TrackingStatus.locationServiceDisabled => PositionProblem.serviceDisabled,
  TrackingStatus.locationUnavailable => PositionProblem.notFound,
  TrackingStatus.locationDenied => PositionProblem.denied,
  TrackingStatus.noSession ||
  TrackingStatus.noShift ||
  TrackingStatus.noIntervals ||
  TrackingStatus.measuring ||
  TrackingStatus.tabletRevoked => null,
};

/// Le suivi s'il est fourni par l'app, `null` sinon (positions éteintes à la compilation,
/// ADR 0087, C34) : la lecture est synchrone et ne lève jamais.
final Provider<PositionTracker?> optionalPositionTrackerProvider = Provider<PositionTracker?>((Ref ref) {
  try {
    return ref.watch(positionTrackerProvider);
  } on Object {
    return null;
  }
});

/// Problème de position en cours, lu par l'écran « Disponible ». `null` : aucun, ou suivi
/// non fourni par l'app : l'écran reste alors à « Disponible », sans erreur.
final StreamProvider<PositionProblem?> positionProblemProvider = StreamProvider<PositionProblem?>((Ref ref) async* {
  final PositionTracker? tracker = ref.watch(optionalPositionTrackerProvider);
  if (tracker == null) {
    yield null;
    return;
  }
  yield positionProblemOf(tracker.status);
  yield* tracker.statusChanges.map(positionProblemOf);
});

/// « Réessayer la position » : relance une lecture tout de suite. Sans suivi fourni par
/// l'app, ne fait rien. Remplaçable en test.
final Provider<Future<void> Function()> positionRetryProvider = Provider<Future<void> Function()>(
  (Ref ref) => () async {
    final PositionTracker? tracker = ref.read(optionalPositionTrackerProvider);
    if (tracker != null) await tracker.retryPosition();
  },
);

/// Fait battre le suivi : un pas par période, et un pas au retour du réseau.
class TrackingRunner {
  TrackingRunner({required this.tracker, required this.tickPeriod, required this.network});

  final PositionTracker tracker;
  final Duration tickPeriod;
  final NetworkStatus network;

  Timer? _timer;
  StreamSubscription<bool>? _networkWatch;

  /// Démarre le minuteur et l'écoute du réseau.
  void start() {
    _timer = Timer.periodic(tickPeriod, (Timer _) => unawaited(tracker.tick()));
    _networkWatch = network.onlineChanges.listen((bool online) {
      if (!online) return;
      tracker.onNetworkRestored();
      unawaited(tracker.tick());
    });
    unawaited(tracker.tick());
  }

  /// Arrête le minuteur et l'écoute du réseau.
  void dispose() {
    _timer?.cancel();
    _timer = null;
    unawaited(_networkWatch?.cancel());
    _networkWatch = null;
  }
}

/// Lanceur du suivi ; `null` tant que l'app ne fournit pas ses paramètres (le suivi
/// reste alors à l'arrêt, sans erreur).
final Provider<TrackingRunner?> trackingRunnerProvider = Provider<TrackingRunner?>((Ref ref) {
  final PositionTracker tracker;
  try {
    tracker = ref.watch(positionTrackerProvider);
  } on Object {
    return null;
  }
  final TrackingRunner runner = TrackingRunner(
    tracker: tracker,
    tickPeriod: ref.watch(trackingTickPeriodProvider),
    network: ref.watch(networkStatusProvider),
  )..start();
  ref.onDispose(runner.dispose);
  return runner;
});

/// Positions éteintes à la compilation : vide, une fois au démarrage, la file des positions
/// que l'app aurait gardées quand elles étaient allumées (leurs purges par âge et par compte
/// vivent dans `PositionTracker`, jamais créé ici). Sans lecture GPS, sans demande
/// d'autorisation, sans envoi, et sans toucher à la file des actions (autre base).
///
/// Allumées (`trackingConfigRefreshIntervalProvider` fourni), ne fait rien : le suivi gère
/// lui-même sa file. Un échec (base illisible) ne bloque pas l'app et n'est pas retenté avant
/// le prochain démarrage : les points restent alors sur le téléphone, chiffrés.
final Provider<void> positionQueueCleanupProvider = Provider<void>((Ref ref) {
  try {
    ref.read(trackingConfigRefreshIntervalProvider);
    return;
  } on Object {
    // Pas de paramètre : positions éteintes.
  }
  unawaited(_clearPositionQueue(ref));
});

Future<void> _clearPositionQueue(Ref ref) async {
  try {
    await ref.read(positionStoreProvider).removeAll();
  } on Object {
    // Rien n'est dit ni affiché : l'app démarre, la file sera revue au prochain démarrage.
  }
}

/// Place le suivi dans l'arbre de l'app (`main.dart`) : le lanceur vit tant que l'app.
/// Absent des tests des écrans, qui n'ont donc ni minuteur ni écoute du réseau.
///
/// Dit aussi au suivi quand l'app quitte ou retrouve le premier plan : rien n'est mesuré
/// en arrière-plan.
class TrackingHost extends ConsumerStatefulWidget {
  const TrackingHost({super.key, required this.child});

  final Widget child;

  @override
  ConsumerState<TrackingHost> createState() => _TrackingHostState();
}

class _TrackingHostState extends ConsumerState<TrackingHost> {
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onStateChange: _onLifecycle);
  }

  void _onLifecycle(AppLifecycleState state) {
    final PositionTracker? tracker = ref.read(optionalPositionTrackerProvider);
    switch (state) {
      // « inactive » : app encore visible (volet de notifications, dialogue d'autorisation).
      case AppLifecycleState.resumed || AppLifecycleState.inactive:
        tracker?.onForeground();
      case AppLifecycleState.hidden || AppLifecycleState.paused || AppLifecycleState.detached:
        tracker?.onBackground();
    }
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(trackingRunnerProvider);
    ref.watch(positionQueueCleanupProvider);
    return widget.child;
  }
}
