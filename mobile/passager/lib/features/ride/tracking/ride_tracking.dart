import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../order/order_controller.dart';
import '../order/order_models.dart';
import 'tracked_ride.dart';

/// Délai entre deux relectures de la course (`getRide`), remplaçable en test.
///
/// Le suivi relit la course ; le sujet STOMP `/topic/rides/{rideId}/status` du
/// contrat n'est pas branché : l'app n'a pas encore de client STOMP. La relecture
/// reste le repli prévu par le contrat (`docs/api/websocket.md`, section 5).
final Provider<Duration> trackingPollIntervalProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 5),
);

/// État du suivi : la dernière course connue, et si la dernière relecture a échoué.
class TrackingState {
  /// Crée un état.
  const TrackingState({this.ride, this.stale = false});

  /// Dernier état connu de la course ; `null` sans course commandée.
  final TrackedRide? ride;

  /// Vrai quand la dernière relecture a échoué (sans réseau, erreur du cœur) : le
  /// statut affiché est le dernier connu, l'écran le dit par un bandeau.
  final bool stale;
}

/// Suit la course commandée ou retrouvée (`orderProvider`).
///
/// - L'état de départ est celui de la course commandée ; le premier `getRide`
///   part aussitôt, puis un autre à chaque [trackingPollIntervalProvider], tant
///   que la course n'est ni `PAYEE` ni `ANNULEE`.
/// - Règle de fusion du contrat : un état dont la `revision` n'est pas plus
///   grande que celle déjà appliquée est ignoré.
/// - Une relecture en échec ne change ni le statut ni la course : seul `stale`
///   passe à vrai, et repasse à faux à la première relecture réussie.
/// - Une seule relecture à la fois ; rien n'est écrit dans un journal.
class RideTrackingController extends Notifier<TrackingState> {
  Timer? _timer;
  bool _reading = false;

  @override
  TrackingState build() {
    ref.onDispose(() => _timer?.cancel());
    final PlacedRide? placed = ref.watch(orderProvider.select((OrderState s) => s.ride));
    if (placed == null) return const TrackingState();
    final TrackedRide seed = TrackedRide.fromPlaced(placed);
    if (!seed.isClosed) {
      _timer = Timer.periodic(
        ref.watch(trackingPollIntervalProvider),
        (Timer timer) => unawaited(refresh()),
      );
      // Après la construction : `refresh` lit l'état, qui n'existe pas encore ici.
      scheduleMicrotask(() => unawaited(refresh()));
    }
    return TrackingState(ride: seed);
  }

  /// Relit la course et applique l'état reçu s'il est plus récent.
  Future<void> refresh() async {
    if (!ref.mounted) return;
    final TrackedRide? current = state.ride;
    if (current == null || current.isClosed || _reading) return;
    _reading = true;
    try {
      final TrackedRide fresh = await ref.read(rideApiProvider).getRide(current.id);
      if (!ref.mounted) return;
      final TrackedRide? known = state.ride;
      // La course suivie a changé pendant la lecture : cette réponse n'est plus la bonne.
      if (known == null || known.id != fresh.id) return;
      final TrackedRide applied = fresh.revision > known.revision ? fresh : known;
      state = TrackingState(ride: applied);
      if (applied.isClosed) _timer?.cancel();
    } on Object {
      if (!ref.mounted) return;
      state = TrackingState(ride: state.ride, stale: true);
    } finally {
      _reading = false;
    }
  }
}

/// Course suivie et fraîcheur de son état.
final NotifierProvider<RideTrackingController, TrackingState> rideTrackingProvider =
    NotifierProvider<RideTrackingController, TrackingState>(RideTrackingController.new);
