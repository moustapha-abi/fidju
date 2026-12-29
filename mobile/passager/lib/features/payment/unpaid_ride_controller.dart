import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/order/order_controller.dart';
import '../ride/order/order_models.dart';
import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';

/// Course terminée et pas encore payée, rappelée sur l'accueil.
class UnpaidRideState {
  /// Crée un état.
  const UnpaidRideState({this.ride, this.offline = false, this.retry = false});

  /// La course à payer ; `null` sans course impayée connue.
  final PlacedRide? ride;

  /// La dernière lecture n'a pas pu partir, ou le réseau est coupé.
  final bool offline;

  /// La dernière lecture a échoué sur une erreur passagère (réseau, délai, panne
  /// du serveur, trop de demandes) : elle est à refaire.
  final bool retry;
}

/// Course qui reste à payer (L1-PAY-02, ADR 0071, décision 1).
///
/// - Gardée en mémoire seulement, pour le compte connecté : rien n'est écrit sur
///   le téléphone, comme pour la course suivie.
/// - Lue par `listRides` (`status=TERMINEE`) à chaque [show] : ouverture de
///   l'accueil, retour à l'accueil, retour au premier plan.
/// - Le passager qui quitte l'écran de paiement la transmet par [leftTracking] :
///   l'accueil la rappelle aussi sans réseau.
/// - Une lecture en échec ne retire rien. Tant que l'accueil montre la course, ou
///   que la lecture a échoué sur une erreur passagère, elle est relue au retour du
///   réseau et au rythme de sécurité du suivi ([trackingLiveSafetyIntervalProvider]).
class UnpaidRideController extends Notifier<UnpaidRideState> {
  Timer? _timer;
  StreamSubscription<bool>? _network;

  /// Change avec le compte et avec la course quittée : une réponse plus ancienne
  /// est ignorée.
  int _generation = 0;

  /// Génération de la lecture en cours ; `null` sans lecture.
  int? _readingGeneration;

  /// L'accueil est affiché.
  bool _visible = false;

  String? _userId;

  @override
  UnpaidRideState build() {
    ref.onDispose(_release);
    final SessionState? session = ref.read(sessionControllerProvider).value;
    _userId = session is SessionSignedIn ? session.userId : null;
    ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      if (_followAccount() && _visible) unawaited(refresh());
    });
    return const UnpaidRideState();
  }

  /// Vide la course gardée quand le compte change. Vrai si le compte a changé.
  bool _followAccount() {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    if (session == null) return false;
    final String? userId = session is SessionSignedIn ? session.userId : null;
    if (userId == _userId) return false;
    _userId = userId;
    _generation++;
    state = const UnpaidRideState();
    _sync();
    return true;
  }

  /// L'accueil s'affiche.
  void show() {
    if (!ref.mounted) return;
    _visible = true;
    _followAccount();
    _sync();
    unawaited(refresh());
  }

  /// L'accueil se ferme ou l'app passe en arrière-plan. Ne touche pas à l'état
  /// (appelé pendant la libération des widgets).
  void hide() {
    _visible = false;
    _release();
  }

  /// Le passager quitte l'écran de suivi ou de paiement avec la course [ride].
  void leftTracking(TrackedRide? ride) {
    if (!ref.mounted || ride == null) return;
    _followAccount();
    if (_userId == null) return;
    switch (ride.stage) {
      case TrackingStage.completed:
        _generation++;
        state = UnpaidRideState(
          ride: PlacedRide(
            id: ride.id,
            status: ride.status,
            amountDueXof: ride.amountDueXof,
            paymentMethod: ride.paymentMethod,
            destinationName: ride.destinationName,
          ),
        );
      case TrackingStage.paid || TrackingStage.cancelled:
        if (state.ride?.id != ride.id) return;
        _generation++;
        state = const UnpaidRideState();
      default:
        return;
    }
    _sync();
  }

  /// Relit la course impayée du compte connecté.
  Future<void> refresh() async {
    if (!ref.mounted) return;
    _followAccount();
    if (_userId == null || _readingGeneration == _generation) return;
    final int generation = _generation;
    _readingGeneration = generation;
    try {
      final int epoch = ref.read(sessionControllerProvider.notifier).sessionEpoch;
      final PlacedRide? ride = await ref.read(rideApiProvider).findUnpaidRide();
      if (!ref.mounted || generation != _generation) return;
      if (ref.read(sessionControllerProvider.notifier).sessionEpoch != epoch) return;
      state = UnpaidRideState(ride: ride);
      _sync();
    } on OrderFailure catch (failure) {
      if (!ref.mounted || generation != _generation) return;
      state = UnpaidRideState(
        ride: state.ride,
        offline: failure.kind == OrderFailureKind.offline,
        // Sans réponse définitive du cœur, la lecture est à refaire.
        retry: failure.keepsKey,
      );
      _sync();
    } on Object {
      // Cause imprévue : la course connue est gardée.
    } finally {
      if (_readingGeneration == generation) _readingGeneration = null;
    }
  }

  /// Relecture périodique et écoute du réseau, seulement quand elles servent.
  void _sync() {
    if (!_visible || _userId == null || (state.ride == null && !state.retry)) {
      _release();
      return;
    }
    _timer ??= Timer.periodic(
      ref.read(trackingLiveSafetyIntervalProvider),
      (Timer timer) => unawaited(refresh()),
    );
    _network ??= ref.read(networkStatusProvider).onlineChanges.listen(
      _onNetwork,
      onError: (Object error) {},
    );
  }

  void _onNetwork(bool online) {
    if (!ref.mounted) return;
    if (online) {
      unawaited(refresh());
    } else if (state.ride != null) {
      state = UnpaidRideState(ride: state.ride, offline: true, retry: state.retry);
    }
  }

  void _release() {
    _timer?.cancel();
    _timer = null;
    unawaited(_network?.cancel());
    _network = null;
  }
}

/// Course qui reste à payer.
final NotifierProvider<UnpaidRideController, UnpaidRideState> unpaidRideProvider =
    NotifierProvider<UnpaidRideController, UnpaidRideState>(UnpaidRideController.new);
