import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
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

/// Nombre de tours de relecture sautés après un `429`.
const int rateLimitedSkippedTicks = 3;

/// Problème de la dernière relecture, que l'écran dit au passager.
enum TrackingIssue {
  /// Aucun réseau : bandeau « Pas de connexion », dernier état connu gardé.
  offline,

  /// Le cœur ne répond pas ou répond mal (délai, panne, `429`) : dernier état
  /// connu gardé, la relecture continue (espacée après un `429`).
  unavailable,

  /// Session refusée (`401` définitif) : reconnexion nécessaire. La relecture s'arrête.
  sessionExpired,

  /// Compte désactivé (`403 ACCOUNT_DISABLED`). La relecture s'arrête.
  accountDisabled,

  /// Course introuvable ou refusée (`404`, autre `403`). La relecture s'arrête.
  notFound,
}

/// État du suivi : la dernière course connue, et le problème de la dernière relecture.
class TrackingState {
  /// Crée un état.
  const TrackingState({this.ride, this.issue});

  /// Dernier état connu de la course ; `null` sans course commandée ou sans session.
  final TrackedRide? ride;

  /// Problème de la dernière relecture ; `null` quand elle a réussi.
  final TrackingIssue? issue;
}

/// Suit la course commandée ou retrouvée (`orderProvider`).
///
/// - La relecture ne tourne que tant que l'écran de suivi est monté : il appelle
///   [start] à l'ouverture et [stop] à la fermeture, de sorte qu'aucun minuteur
///   ne survit à l'écran. Le premier `getRide` part aussitôt, puis un autre à
///   chaque [trackingPollIntervalProvider], tant que la course n'est ni `PAYEE`
///   ni `ANNULEE`.
/// - Règle de fusion du contrat : un état dont la `revision` n'est pas plus
///   grande que celle déjà appliquée est ignoré.
/// - Une relecture en échec ne change ni le statut ni la course : seul
///   [TrackingState.issue] change, et repasse à `null` à la première relecture
///   réussie. `401`, `403` et `404` arrêtent la relecture ; `429` l'espace.
/// - Quand la session n'est plus ouverte, la relecture s'arrête et la course
///   suivie est vidée ; le motif de la fin de session ([TrackingIssue.sessionExpired]
///   ou [TrackingIssue.accountDisabled]) reste, déduit de l'état de session si
///   l'écouteur passe avant l'échec de la relecture. À la reconnexion (même
///   compte ou autre), la course de l'ancienne session n'est jamais reprise :
///   la course ouverte du compte connecté est cherchée, et suivie si elle existe.
/// - Une seule relecture à la fois ; rien n'est écrit dans un journal.
class RideTrackingController extends Notifier<TrackingState> {
  Timer? _timer;
  bool _reading = false;
  bool _active = false;
  int _skippedTicks = 0;

  /// La session s'est fermée depuis la dernière course suivie.
  bool _sessionEnded = false;

  /// Compte de la dernière session ouverte vue par le suivi.
  String? _userId;

  @override
  TrackingState build() {
    ref.onDispose(() {
      _timer?.cancel();
      _timer = null;
    });
    // L'écouteur s'appuie sur les champs du contrôleur, qui survivent aux
    // reconstructions, et non sur l'état précédent qu'il reçoit : aucune
    // transition n'est perdue si le suivi se reconstruit entre deux événements.
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session == null) return;
      if (session is! SessionSignedIn) {
        _cancelTimer();
        _sessionEnded = true;
        state = TrackingState(issue: _issueOfSession(session));
        return;
      }
      final bool switched = _userId != null && _userId != session.userId;
      _userId = session.userId;
      if (_sessionEnded || switched) {
        // Reconnexion, ou connexion d'un autre compte : la course de l'ancienne
        // session n'est jamais reprise. Le suivi est vidé, puis la course ouverte
        // du compte connecté est cherchée ; si elle existe, le suivi repart d'elle.
        _sessionEnded = false;
        _cancelTimer();
        state = const TrackingState();
        unawaited(ref.read(orderProvider.notifier).reopenOpenRide());
      }
    });
    // Suivie avant tout retour anticipé : une course retrouvée après une
    // reconnexion doit reconstruire le suivi, même si la dernière construction
    // s'est faite pendant que la session était fermée.
    final PlacedRide? placed = ref.watch(orderProvider.select((OrderState s) => s.ride));
    final SessionState? session = ref.read(sessionControllerProvider).value;
    if (session != null && session is! SessionSignedIn) {
      _sessionEnded = true;
      return TrackingState(issue: _issueOfSession(session));
    }
    if (session is SessionSignedIn) {
      final bool switched = _userId != null && _userId != session.userId;
      _userId = session.userId;
      // Le suivi peut se reconstruire avant que l'écouteur reçoive l'ouverture de
      // session (la nouvelle souscription ne voit pas l'événement en cours) :
      // la reprise se décide donc aussi ici.
      if (_sessionEnded || switched) {
        _sessionEnded = false;
        _cancelTimer();
        scheduleMicrotask(() {
          if (ref.mounted) unawaited(ref.read(orderProvider.notifier).reopenOpenRide());
        });
        return const TrackingState();
      }
    }
    if (placed == null) return const TrackingState();
    final TrackedRide seed = TrackedRide.fromPlaced(placed);
    _skippedTicks = 0;
    // Course commandée ou retrouvée alors que l'écran est déjà monté : la relecture repart.
    if (_active && !seed.isClosed) scheduleMicrotask(start);
    return TrackingState(ride: seed);
  }

  /// Motif de fin de session à dire au passager ; `null` pour une déconnexion volontaire.
  TrackingIssue? _issueOfSession(SessionState session) => switch (session) {
    SessionExpired(:final SessionEndReason reason) =>
      reason == SessionEndReason.accountDisabled
          ? TrackingIssue.accountDisabled
          : TrackingIssue.sessionExpired,
    _ => null,
  };

  /// Démarre la relecture (l'écran de suivi s'ouvre). Sans effet sur une course close.
  void start() {
    if (!ref.mounted) return;
    _active = true;
    _cancelTimer();
    final TrackedRide? current = state.ride;
    if (current == null || current.isClosed) return;
    _timer = Timer.periodic(
      ref.read(trackingPollIntervalProvider),
      (Timer timer) => unawaited(_tick()),
    );
    unawaited(refresh());
  }

  /// Arrête la relecture (l'écran de suivi se ferme). Ne touche pas à l'état.
  void stop() {
    _active = false;
    _cancelTimer();
  }

  void _cancelTimer() {
    _timer?.cancel();
    _timer = null;
  }

  Future<void> _tick() async {
    if (_skippedTicks > 0) {
      _skippedTicks--;
      return;
    }
    await refresh();
  }

  /// Relit la course et applique l'état reçu s'il est plus récent.
  Future<void> refresh() async {
    if (!ref.mounted) return;
    final TrackedRide? current = state.ride;
    if (current == null || current.isClosed || _reading) return;
    _reading = true;
    final int epoch = ref.read(sessionControllerProvider.notifier).sessionEpoch;
    try {
      final TrackedRide fresh = await ref.read(rideApiProvider).getRide(current.id);
      if (!ref.mounted) return;
      final TrackedRide? known = state.ride;
      // La course suivie a changé pendant la lecture : cette réponse n'est plus la bonne.
      if (known == null || known.id != fresh.id) return;
      final TrackedRide applied = fresh.revision > known.revision ? fresh : known;
      state = TrackingState(ride: applied);
      if (applied.isClosed) _cancelTimer();
    } on TrackingFailure catch (failure) {
      if (!ref.mounted || _staleRead(current, epoch)) return;
      _fail(failure);
    } on Object {
      // Cause imprévue : dernier état connu gardé, la relecture continue.
      if (!ref.mounted || _staleRead(current, epoch)) return;
      final TrackedRide? known = state.ride;
      if (known == null || known.id != current.id) return;
      state = TrackingState(ride: known, issue: TrackingIssue.unavailable);
    } finally {
      _reading = false;
    }
  }

  /// Vrai quand une lecture n'appartient plus au suivi courant : la session a
  /// changé depuis son départ, ou une autre course est suivie. Son échec n'est
  /// alors appliqué à rien (un ancien `401`, `403` ou `404` ne touche pas la
  /// nouvelle course). Une course vidée par la fin de la même session laisse
  /// passer l'échec, qui ne peut plus dire que le motif de fin de session.
  bool _staleRead(TrackedRide read, int epoch) {
    if (ref.read(sessionControllerProvider.notifier).sessionEpoch != epoch) return true;
    final TrackedRide? known = state.ride;
    return known != null && known.id != read.id;
  }

  void _fail(TrackingFailure failure) {
    final TrackingFailureKind kind = failure.kind;
    final TrackedRide? ride = state.ride;
    final TrackingIssue issue = switch (kind) {
      TrackingFailureKind.offline => TrackingIssue.offline,
      TrackingFailureKind.failed || TrackingFailureKind.rateLimited => TrackingIssue.unavailable,
      TrackingFailureKind.sessionExpired => TrackingIssue.sessionExpired,
      TrackingFailureKind.accountDisabled => TrackingIssue.accountDisabled,
      TrackingFailureKind.forbidden || TrackingFailureKind.notFound => TrackingIssue.notFound,
    };
    // Sans course (la session s'est fermée avant), seul un motif de fin de session se dit.
    if (ride == null &&
        issue != TrackingIssue.sessionExpired &&
        issue != TrackingIssue.accountDisabled) {
      return;
    }
    if (kind == TrackingFailureKind.rateLimited) _skippedTicks = rateLimitedSkippedTicks;
    if (failure.isFinal) _cancelTimer();
    state = TrackingState(ride: ride, issue: issue);
  }
}

/// Course suivie et fraîcheur de son état.
final NotifierProvider<RideTrackingController, TrackingState> rideTrackingProvider =
    NotifierProvider<RideTrackingController, TrackingState>(RideTrackingController.new);
