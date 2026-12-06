import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'offer_gateway.dart';
import 'offer_models.dart';
import 'offer_state.dart';

/// Minuterie du temps restant : une seconde entre deux appels. Remplaçable en test.
typedef OfferTimerFactory = Timer Function(Duration period, void Function(Timer timer) callback);

/// Nombre de secondes pendant lesquelles un échec d'appel garde l'écran « sans
/// réseau », avant que l'état du réseau du téléphone ne le lève : évite un
/// clignotement quand le téléphone se croit connecté mais que le cœur est injoignable.
const int _unreachableHoldTicks = 3;

/// Secondes entre deux rejeux automatiques d'une acceptation sans réponse.
const int _replayEveryTicks = 3;

/// Course proposée au chauffeur : lecture de la proposition en attente, temps
/// restant, puis « Accepter » ou « Refuser » (L1-DSP-01, partie chauffeur).
///
/// Règles :
/// - le temps restant se calcule d'après `expiresAt` et l'heure du serveur lue à la
///   réponse, jamais d'après l'horloge du téléphone seule ;
/// - la réponse part en appel direct, jamais en file locale (ADR 0076, point 5,
///   réserve R1) : sans réseau, « Accepter » et « Refuser » sont inactifs ;
/// - la clé d'idempotence est générée une fois par geste et gardée tant que le geste
///   n'a pas de réponse définitive : un renvoi du même geste la réutilise ;
/// - « acceptée » n'est affiché que sur la réponse du cœur, qui rend l'identifiant
///   de la course à l'appelant ([OfferState.rideId]).
class OfferController extends Notifier<OfferState> {
  Timer? _timer;

  /// Écart entre l'heure du serveur et celle du téléphone au moment de la lecture.
  Duration _clockOffset = Duration.zero;

  String? _acceptKey;
  String? _declineKey;

  /// Proposition à laquelle appartiennent les clés gardées.
  String? _keyedOfferId;

  int _unreachableTicks = 0;
  int _replayTicks = _replayEveryTicks;
  bool _syncing = false;

  @override
  OfferState build() {
    ref.watch(offerGatewayProvider);
    ref.onDispose(_stopTimer);
    unawaited(_load());
    return const OfferState();
  }

  OfferGateway get _gateway => ref.read(offerGatewayProvider);

  DateTime _now() => ref.read(offerClockProvider)();

  /// Relit la proposition en attente (« Actualiser »).
  Future<void> reload() async {
    _stopTimer();
    state = const OfferState();
    await _load();
  }

  Future<void> _load() async {
    try {
      final CurrentOffer? current = await _gateway.loadCurrent();
      if (!ref.mounted) return;
      if (current == null) {
        _stopTimer();
        state = const OfferState(phase: OfferPhase.none);
        return;
      }
      _present(current);
    } on NetworkUnavailable {
      if (!ref.mounted) return;
      _stopTimer();
      state = const OfferState(phase: OfferPhase.loadFailed, offline: true);
    } on ApiProblem catch (problem) {
      if (!ref.mounted) return;
      _stopTimer();
      state = OfferState(
        phase: OfferPhase.loadFailed,
        failure: offerFailureFromProblem(problem),
        traceId: problem.traceId,
      );
    } on Object {
      if (!ref.mounted) return;
      _stopTimer();
      state = const OfferState(phase: OfferPhase.loadFailed, failure: OfferFailure.unexpected);
    }
  }

  void _present(CurrentOffer current) {
    final DispatchOffer offer = current.offer;
    if (offer.id != _keyedOfferId) {
      // Autre proposition : les clés de la précédente ne servent plus.
      _acceptKey = null;
      _declineKey = null;
      _keyedOfferId = offer.id;
    }
    if (offer.status != OfferStatus.pending) {
      _stopTimer();
      state = OfferState(
        phase: offer.status == OfferStatus.expired ? OfferPhase.expired : OfferPhase.unavailable,
      );
      return;
    }
    final DateTime? serverTime = current.serverTime;
    _clockOffset = serverTime == null ? Duration.zero : serverTime.difference(_now());
    final Duration remaining = _remaining(offer);
    if (remaining == Duration.zero) {
      _stopTimer();
      state = OfferState(phase: OfferPhase.expired, offer: offer);
      return;
    }
    _unreachableTicks = 0;
    state = OfferState(
      phase: OfferPhase.offered,
      offer: offer,
      remaining: remaining,
      // Une acceptation partie sans réponse reste à trancher, clé gardée.
      acceptPending: _acceptKey != null,
    );
    _startTimer();
  }

  /// Temps restant d'après `expiresAt`, recalé sur l'heure du serveur.
  Duration _remaining(DispatchOffer offer) {
    final Duration left = offer.expiresAt.difference(_now().add(_clockOffset));
    return left.isNegative ? Duration.zero : left;
  }

  void _startTimer() {
    _timer?.cancel();
    _timer = ref.read(offerTimerFactoryProvider)(const Duration(seconds: 1), (Timer _) => tick());
  }

  void _stopTimer() {
    _timer?.cancel();
    _timer = null;
  }

  /// Une seconde de plus : met à jour le temps restant, passe la proposition en
  /// « délai écoulé » à l'échéance et suit l'état du réseau. Appelée par la
  /// minuterie ; les tests l'appellent directement.
  void tick() {
    if (!ref.mounted) return;
    final OfferState current = state;
    final DispatchOffer? offer = current.offer;
    if (offer == null || (current.phase != OfferPhase.offered && current.phase != OfferPhase.sending)) {
      _stopTimer();
      return;
    }
    final Duration remaining = _remaining(offer);
    // Pendant l'envoi, c'est le cœur qui tranche (`OFFER_EXPIRED` ou acceptation).
    // Sauf acceptation sans réponse : le cœur a pu l'enregistrer, seul son rejeu tranche.
    if (current.phase == OfferPhase.offered && remaining == Duration.zero && !current.acceptPending) {
      _stopTimer();
      state = current.copyWith(phase: OfferPhase.expired, remaining: Duration.zero);
      return;
    }
    state = current.copyWith(remaining: remaining);
    if (_unreachableTicks > 0) {
      _unreachableTicks--;
    } else {
      unawaited(_syncNetwork());
    }
    if (current.acceptPending && !current.offline && current.phase == OfferPhase.offered) {
      if (_replayTicks > 0) {
        _replayTicks--;
      } else {
        _replayTicks = _replayEveryTicks;
        // Même clé : le cœur rend la course si l'acceptation avait réussi.
        unawaited(accept());
      }
    }
  }

  /// Aligne l'indicateur « sans réseau » sur l'état du réseau du téléphone.
  Future<void> _syncNetwork() async {
    if (_syncing) return;
    _syncing = true;
    try {
      bool online;
      try {
        online = await ref.read(networkStatusProvider).isOnline;
      } on Object {
        // État du réseau illisible : on ne bloque pas le chauffeur.
        online = true;
      }
      if (!ref.mounted) return;
      final OfferState current = state;
      if (current.phase != OfferPhase.offered) return;
      if (current.offline == !online) return;
      state = current.copyWith(offline: !online);
    } finally {
      _syncing = false;
    }
  }

  /// « Accepter ». Sans effet si la proposition n'est pas ouverte, sans réseau, si le
  /// cœur a dit que le chauffeur n'est plus disponible, ou si un envoi est en cours.
  Future<void> accept() async {
    if (!state.canAccept) return;
    await _answer(OfferGesture.accept);
  }

  /// « Refuser ». Sans effet si la proposition n'est pas ouverte, sans réseau ou si
  /// un envoi est en cours.
  Future<void> decline() async {
    if (!state.canDecline) return;
    await _answer(OfferGesture.decline);
  }

  String _keyFor(OfferGesture gesture) {
    if (gesture == OfferGesture.accept) return _acceptKey ??= IdempotencyKey.generate();
    return _declineKey ??= IdempotencyKey.generate();
  }

  void _forgetKey(OfferGesture gesture) {
    if (gesture == OfferGesture.accept) {
      _acceptKey = null;
    } else {
      _declineKey = null;
    }
  }

  Future<void> _answer(OfferGesture gesture) async {
    final OfferState before = state;
    final DispatchOffer offer = before.offer!;
    final String key = _keyFor(gesture);
    // Posé avant tout `await` : un second appui pendant l'envoi est ignoré.
    state = before.copyWith(
      phase: OfferPhase.sending,
      gesture: gesture,
      clearFailure: before.failure != OfferFailure.driverNotAvailable,
    );
    final OfferAnswerResult result;
    try {
      result = gesture == OfferGesture.accept
          ? await _gateway.accept(offer.id, idempotencyKey: key)
          : await _gateway.decline(offer.id, idempotencyKey: key);
    } on Object {
      if (!ref.mounted) return;
      state = state.copyWith(
        phase: OfferPhase.offered,
        clearGesture: true,
        failure: OfferFailure.unexpected,
      );
      return;
    }
    if (!ref.mounted) return;
    _apply(result, gesture, offer);
  }

  void _apply(OfferAnswerResult result, OfferGesture gesture, DispatchOffer offer) {
    final bool accepting = gesture == OfferGesture.accept;
    switch (result) {
      case OfferAccepted(:final String? rideId):
        _closeOffer();
        state = state.copyWith(
          phase: OfferPhase.accepted,
          rideId: rideId ?? offer.rideId,
          acceptPending: false,
          clearGesture: true,
          clearFailure: true,
        );
      case OfferDeclined():
        _closeOffer();
        state = state.copyWith(phase: OfferPhase.declined, clearGesture: true, clearFailure: true);
      case OfferAnswerRetry(:final bool offline, :final bool inProgress, :final String? traceId):
        // La clé est gardée : un nouvel appui sur le même geste, ou le rejeu automatique,
        // la réutilise. Une acceptation sans réponse reste « en suspens » : le cœur a pu
        // l'enregistrer.
        if (accepting) _replayTicks = _replayEveryTicks;
        if (offline) {
          _unreachableTicks = _unreachableHoldTicks;
          state = state.copyWith(
            phase: OfferPhase.offered,
            offline: true,
            acceptPending: accepting ? true : null,
            clearGesture: true,
            clearFailure: true,
          );
        } else {
          state = state.copyWith(
            phase: OfferPhase.offered,
            acceptPending: accepting ? true : null,
            clearGesture: true,
            failure: inProgress ? OfferFailure.inProgress : OfferFailure.serverBusy,
            traceId: traceId,
          );
        }
      case OfferAnswerRefused(:final OfferFailure failure, :final String? traceId):
        // Rejeu d'une acceptation en suspens : seuls « chauffeur non disponible » et les cas
        // déjà traités (course rendue, délai écoulé, déjà traitée, inconnue) tranchent. Un
        // 401, un 403, un code inconnu ou une erreur interne gardent la clé ET le suspens :
        // le cœur a pu enregistrer l'acceptation, seul un rejeu réussi le dira.
        final bool keepPending =
            accepting && state.acceptPending && failure != OfferFailure.driverNotAvailable;
        // Refus définitif hors suspens : la clé de ce geste est épuisée.
        if (!keepPending) _forgetKey(gesture);
        final bool settled = accepting ? false : state.acceptPending;
        switch (failure) {
          case OfferFailure.expired:
            _closeOffer();
            state = state.copyWith(
              phase: OfferPhase.expired,
              acceptPending: false,
              clearGesture: true,
              clearFailure: true,
            );
          case OfferFailure.alreadyAnswered || OfferFailure.notFound:
            _closeOffer();
            state = state.copyWith(
              phase: OfferPhase.unavailable,
              acceptPending: false,
              clearGesture: true,
              clearFailure: true,
            );
          default:
            state = state.copyWith(
              phase: OfferPhase.offered,
              acceptPending: keepPending ? true : settled,
              clearGesture: true,
              failure: failure,
              traceId: traceId,
            );
        }
    }
  }

  /// La proposition n'attend plus de réponse : minuterie et clés sont libérées.
  void _closeOffer() {
    _stopTimer();
    _acceptKey = null;
    _declineKey = null;
  }
}

/// Horloge du téléphone, remplaçable en test.
final Provider<DateTime Function()> offerClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Fabrique de la minuterie du temps restant, remplaçable en test.
final Provider<OfferTimerFactory> offerTimerFactoryProvider = Provider<OfferTimerFactory>(
  (Ref ref) =>
      (Duration period, void Function(Timer timer) callback) => Timer.periodic(period, callback),
);

/// État de la course proposée.
final NotifierProvider<OfferController, OfferState> offerControllerProvider =
    NotifierProvider<OfferController, OfferState>(OfferController.new);
