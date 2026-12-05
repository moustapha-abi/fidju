import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'ride_gateway.dart';
import 'ride_models.dart';
import 'ride_state.dart';

/// Parcours de la course acceptée : « Vers le passager » (`ACCEPTEE`) puis « Sur
/// place » (`SUR_PLACE`).
///
/// Règles :
/// - le statut affiché est toujours celui que le cœur a rendu : sans réponse du
///   cœur, « Je suis arrivé » est seulement enregistré sur le téléphone et la
///   course reste « Vers le passager » (ADR 0014, point 4) ;
/// - une action en cours, en file ou incertaine n'est jamais renvoyée par un
///   second toucher : une seule demande à la fois, une seule clé d'idempotence ;
/// - le résultat tardif d'une action en file n'est lu que s'il porte la clé de
///   cette action.
class RideController extends Notifier<RideState> {
  /// Suit le résultat de l'action restée en file, et d'elle seule.
  StreamSubscription<RideActionResult>? _queuedWatch;

  /// Change à chaque ouverture : une réponse arrivée après un changement de course
  /// est ignorée.
  int _generation = 0;

  @override
  RideState build() {
    ref.watch(rideGatewayProvider);
    ref.onDispose(() => unawaited(_queuedWatch?.cancel()));
    return const RideState();
  }

  RideGateway get _gateway => ref.read(rideGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Ouvre le suivi de la course [rideId] et la lit.
  Future<void> open(String rideId) async {
    final int generation = ++_generation;
    _stopWatching();
    state = RideState(rideId: rideId);
    await _load(generation);
  }

  /// « Actualiser » : relit la course. Un échec de lecture n'efface rien : la
  /// dernière course connue reste affichée, avec le bandeau « Hors réseau » si le
  /// cœur n'a pas répondu.
  Future<void> reload() async {
    final String? rideId = state.rideId;
    if (rideId == null) return;
    final int generation = _generation;
    if (state.ride == null || state.phase == RidePhase.loadFailed) {
      state = RideState(rideId: rideId);
    }
    await _load(generation);
  }

  Future<void> _load(int generation) async {
    final String? rideId = state.rideId;
    if (rideId == null) return;
    try {
      final DriverRide ride = await _gateway.loadRide(rideId);
      if (!_current(generation)) return;
      _onFreshRide(ride);
    } on NetworkUnavailable {
      if (!_current(generation)) return;
      // Course déjà connue : on la garde, l'écran dit seulement que le réseau manque.
      state = state.ride == null
          ? state.copyWith(phase: RidePhase.loadFailed, failure: RideFailure.network)
          : state.copyWith(offline: true);
    } on ApiProblem catch (problem) {
      if (!_current(generation)) return;
      state = state.copyWith(
        phase: RidePhase.loadFailed,
        failure: rideFailureFromProblem(problem),
        traceId: problem.traceId,
      );
    } on Object {
      if (!_current(generation)) return;
      state = state.copyWith(phase: RidePhase.loadFailed, failure: RideFailure.unexpected);
    }
  }

  /// Place de [incoming] par rapport à la course déjà appliquée (`Ride.revision`,
  /// jeton d'ordre du contrat : une révision inférieure ou égale à celle déjà
  /// appliquée est ignorée).
  ///
  /// Sans comparaison possible, on applique : course différente, ou révision
  /// absente d'un côté (le contrat la sert toujours, son absence est une
  /// anomalie). Ignorer à tort un état sans révision figerait l'écran, alors
  /// qu'appliquer garde le comportement d'avant le jeton d'ordre.
  _Order _orderOf(DriverRide incoming) {
    final DriverRide? known = state.ride;
    final int? knownRevision = known?.revision;
    final int? incomingRevision = incoming.revision;
    if (known == null ||
        known.id != incoming.id ||
        knownRevision == null ||
        incomingRevision == null) {
      return _Order.newer;
    }
    if (incomingRevision < knownRevision) return _Order.older;
    if (incomingRevision == knownRevision) return _Order.same;
    return _Order.newer;
  }

  /// Une réponse est arrivée : le bandeau « Hors réseau » se retire.
  void _liftOffline() {
    if (state.offline) state = state.copyWith(offline: false);
  }

  /// Course relue : elle remplace l'état, sauf si elle est plus ancienne ou égale à
  /// celle déjà appliquée, ou si une action en file n'a rien changé au statut
  /// (l'attente reste affichée).
  void _onFreshRide(DriverRide ride) {
    final DriverRide? known = state.ride;
    switch (_orderOf(ride)) {
      case _Order.older:
        // Lecture dépassée (arrivée après un résultat plus récent) : rien ne change,
        // la phase en cours, dont l'attente en file, est conservée.
        _liftOffline();
        return;
      case _Order.same:
        // Même révision : ni statut ni course ne changent. Seule une phase
        // d'incertitude ou de refus, que « Actualiser » doit trancher, se termine.
        if (known != null &&
            (state.phase == RidePhase.uncertain || state.phase == RidePhase.refused)) {
          _stopWatching();
          _settle(known);
        } else {
          _liftOffline();
        }
        return;
      case _Order.newer:
        break;
    }
    if (state.phase == RidePhase.queued && known != null && known.status == ride.status) {
      state = state.copyWith(ride: ride, offline: false);
      return;
    }
    _stopWatching();
    _settle(ride);
  }

  /// Le cœur a rendu la course : l'écran suit son statut.
  void _settle(DriverRide ride) {
    final bool handled = ride.status == RideStatus.accepted || ride.status == RideStatus.onSite;
    state = RideState(
      rideId: state.rideId,
      phase: handled ? RidePhase.ready : RidePhase.closed,
      ride: ride,
    );
  }

  /// « Je suis arrivé » (course `ACCEPTEE`).
  Future<void> arrive() => _perform(RideAction.arrive, RideStatus.accepted);

  /// « Démarrer la course » (course `SUR_PLACE`).
  Future<void> start() => _perform(RideAction.start, RideStatus.onSite);

  Future<void> _perform(RideAction action, RideStatus expected) async {
    final DriverRide? ride = state.ride;
    // Sans effet hors de l'écran prêt, au bon statut : jamais deux demandes à la fois.
    if (state.phase != RidePhase.ready || ride == null || ride.status != expected) return;
    final int generation = _generation;
    state = state.copyWith(phase: RidePhase.sending, action: action, clearFailure: true);
    final RideActionResult result;
    try {
      result = await _gateway.perform(ride.id, action, occurredAt: ref.read(rideClockProvider)());
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : l'action a pu être mise en file, on n'affirme rien.
      state = state.copyWith(phase: RidePhase.uncertain, clearFailure: true);
      return;
    }
    if (!_current(generation)) return;
    _apply(result);
  }

  void _onQueuedOutcome(RideActionResult result) {
    // Seule une action restée en file attend un résultat tardif.
    if (state.phase != RidePhase.queued) return;
    _stopWatching();
    _apply(result);
  }

  void _apply(RideActionResult result) {
    switch (result) {
      case RideActionDone(:final DriverRide ride):
        _stopWatching();
        final DriverRide? known = state.ride;
        // Résultat plus ancien ou égal à la course déjà appliquée (une lecture a
        // pris les devants) : on garde la course connue, mais l'action est
        // terminée, donc l'envoi ou l'attente se termine aussi.
        _settle(known != null && _orderOf(ride) != _Order.newer ? known : ride);
      case RideActionQueued(:final String? idempotencyKey):
        state = state.copyWith(phase: RidePhase.queued, offline: true, clearFailure: true);
        _watch(idempotencyKey);
      case RideActionUnknown():
        state = state.copyWith(phase: RidePhase.uncertain, clearFailure: true);
      case RideActionRefused(:final RideFailure failure, :final String? traceId):
        state = state.copyWith(phase: RidePhase.refused, failure: failure, traceId: traceId);
    }
  }

  void _watch(String? idempotencyKey) {
    _stopWatching();
    if (idempotencyKey == null) return;
    _queuedWatch = _gateway.queuedOutcomes(idempotencyKey).listen(_onQueuedOutcome);
  }

  void _stopWatching() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
  }
}

/// Ordre d'une course reçue par rapport à celle déjà appliquée.
enum _Order { older, same, newer }

/// État du parcours « Vers le passager » et « Sur place ».
final NotifierProvider<RideController, RideState> rideControllerProvider =
    NotifierProvider<RideController, RideState>(RideController.new);
