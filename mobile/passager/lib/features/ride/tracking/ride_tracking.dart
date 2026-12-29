import 'dart:async';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart' show visibleForTesting;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/live_providers.dart';
import '../../share/share_controller.dart';
import '../order/order_controller.dart';
import '../order/order_models.dart';
import 'driver_position.dart';
import 'ride_live.dart';
import 'tracked_ride.dart';

/// Délai entre deux relectures de la course (`getRide`), remplaçable en test.
///
/// La relecture est le repli du temps réel (`docs/api/websocket.md`, section 5) :
/// elle suit la course tant que le direct (STOMP, `/topic/rides/{rideId}/status`)
/// n'est pas ouvert. Valeur technique de l'app, pas une règle métier.
final Provider<Duration> trackingPollIntervalProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 5),
);

/// Délai entre deux relectures de sécurité tant que le direct est ouvert,
/// remplaçable en test. Elle rattrape un message que le courtier, qui ne garde
/// rien (section 5), n'aurait pas remis. Valeur technique de l'app, pas une
/// règle métier ; arrondie au tour de [trackingPollIntervalProvider] supérieur.
final Provider<Duration> trackingLiveSafetyIntervalProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 60),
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

/// État du suivi : la dernière course connue, le problème de la dernière relecture, et la
/// dernière position du chauffeur (L1-RID-04, `docs/api/websocket.md`, section 3.5).
///
/// La position n'existe qu'en mémoire, pour la course suivie, de `ACCEPTEE` à `EN_COURSE`.
/// Tout état construit sans elle l'efface : course changée, session fermée, fin de course.
class TrackingState {
  /// Crée un état.
  const TrackingState({
    this.ride,
    this.issue,
    this.position,
    this.positionLive = false,
    this.positionStale = false,
    this.positionUnavailable = false,
  });

  /// Dernier état connu de la course ; `null` sans course commandée ou sans session.
  final TrackedRide? ride;

  /// Problème de la dernière relecture ; `null` quand elle a réussi.
  final TrackingIssue? issue;

  /// Dernière position du chauffeur reçue pour la course suivie ; `null` tant qu'aucune n'est
  /// arrivée, et après toute fin de suivi.
  final DriverPosition? position;

  /// Vrai quand [position] a été reçue sur l'abonnement actuellement ouvert, depuis moins de
  /// [driverPositionStaleDelay] : la position est alors « en direct ». Faux dès que le direct
  /// est coupé ou fermé, ou que ce délai est passé : la dernière position connue reste
  /// montrée, présentée comme ancienne, jamais comme actuelle.
  final bool positionLive;

  /// Vrai quand [position] est ancienne parce qu'aucune nouvelle position n'est arrivée
  /// pendant [driverPositionStaleDelay], le direct restant ouvert. Une coupure du direct le
  /// remet à faux : l'écran dit alors « Direct coupé ».
  final bool positionStale;

  /// Vrai quand la position n'est plus demandée pour cette course : le plafond de refus
  /// consécutifs est atteint (étape 8). Le suivi du statut continue seul ; l'écran dit que la
  /// position n'est pas disponible, et non qu'elle n'est « pas encore arrivée ».
  final bool positionUnavailable;

  /// Même position, autre course ou autre problème.
  TrackingState withRide(TrackedRide? ride, TrackingIssue? issue) => TrackingState(
    ride: ride,
    issue: issue,
    position: position,
    positionLive: positionLive,
    positionStale: positionStale,
    positionUnavailable: positionUnavailable,
  );

  /// Aucune coordonnée dans le texte (journaux, rapports d'erreur).
  @override
  String toString() => 'TrackingState(${ride?.status}, position masquée)';
}

/// Suit la course commandée ou retrouvée (`orderProvider`).
///
/// - Le suivi ne tourne que tant que l'écran de suivi est monté : il appelle
///   [start] à l'ouverture et [stop] à la fermeture, de sorte qu'aucun minuteur
///   ni connexion ne survit à l'écran. Le premier `getRide` part aussitôt, puis
///   un autre à chaque [trackingPollIntervalProvider], tant que la course n'est
///   ni `PAYEE` ni `ANNULEE`.
/// - **Direct** : si un client STOMP est branché ([rideLiveClientProvider]),
///   [start] s'abonne à `/topic/rides/{rideId}/status` (`RIDE_STATUS_CHANGED`,
///   `RIDE_UPDATED`, et les messages du cycle de paiement qui portent la course).
///   À chaque (re)connexion, l'ordre de la section 5 est suivi : abonnement,
///   puis relecture REST, puis fusion. Tant que le direct est ouvert, la
///   relecture ne tourne plus qu'à [trackingLiveSafetyIntervalProvider] ;
///   dès qu'il ne l'est plus (coupure, refus, pas de client), elle reprend au
///   rythme normal : c'est le repli du contrat. L'abonnement et la connexion
///   se ferment quand la course est `PAYEE` ou `ANNULEE`.
/// - [pause] et [resume] suspendent le suivi (relecture et direct) quand l'app
///   passe en arrière-plan, et le reprennent, relecture immédiate comprise, au
///   retour au premier plan.
/// - Règle de fusion du contrat, unique pour les messages et les réponses REST :
///   un état dont la `revision` n'est pas plus grande que celle déjà appliquée
///   est ignoré.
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

  /// Terminé quand la lecture en cours finit ; `null` sans lecture en cours.
  Completer<void>? _readDone;
  bool _active = false;
  int _skippedTicks = 0;

  /// L'app est en arrière-plan : ni relecture ni direct.
  bool _paused = false;

  /// Une relecture a été demandée par le direct pendant qu'une autre tournait :
  /// elle repart dès que la première finit (l'abonnement doit précéder la lecture).
  bool _resyncPending = false;

  StompClient? _liveClient;
  StompSubscription? _liveSubscription;
  StreamSubscription<StompStatus>? _liveStatusSubscription;
  String? _liveRideId;

  /// Le direct est ouvert (`CONNECTED` reçu, abonnement envoyé).
  bool _liveConnected = false;

  /// Tours de relecture sautés depuis la dernière relecture de sécurité.
  int _liveTicks = 0;

  /// Abonnement à la position du chauffeur (facultatif, ouvert après la relecture REST).
  StompSubscription? _positionSubscription;
  String? _positionRideId;

  /// Court depuis la dernière position reçue en direct ([driverPositionStaleDelay]).
  Timer? _staleTimer;

  /// Vrai tant que le délai de péremption d'une position court.
  @visibleForTesting
  bool get staleTimerPending => _staleTimer?.isActive ?? false;

  /// Numéro de la connexion ouverte : il change à chaque `CONNECTED`.
  int _connectionEpoch = 0;

  /// Numéro de la connexion dont l'état de course a été relu par REST après l'abonnement
  /// au statut (section 5, étapes 4 et 5). L'abonnement à la position n'est permis que
  /// lorsqu'il égale [_connectionEpoch].
  int _syncedEpoch = -1;

  /// Refus consécutifs de la position pour [_refusedRideId] (étape 8).
  int _positionRefusals = 0;
  String? _refusedRideId;

  /// Course dont la position n'est plus demandée après trop de refus : le statut continue.
  String? _positionGaveUpRideId;

  /// La session s'est fermée depuis la dernière course suivie.
  bool _sessionEnded = false;

  /// Compte de la dernière session ouverte vue par le suivi.
  String? _userId;

  @override
  TrackingState build() {
    ref.onDispose(() {
      _timer?.cancel();
      _timer = null;
      _closeLive();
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
        _closeLive();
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
        _closeLive();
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
        _closeLive();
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
    if (_paused) return;
    final TrackedRide? current = state.ride;
    if (current == null || current.isClosed) {
      _closeLive();
      return;
    }
    _timer = Timer.periodic(
      ref.read(trackingPollIntervalProvider),
      (Timer timer) => unawaited(_tick()),
    );
    // L'abonnement part avant la relecture : rien n'est manqué entre les deux.
    _openLive();
    unawaited(refresh());
  }

  /// Arrête la relecture et le direct (l'écran de suivi se ferme). Ne touche pas
  /// à l'état.
  void stop() {
    _active = false;
    _paused = false;
    _resyncPending = false;
    _cancelTimer();
    _closeLive();
    _forgetPositionLater();
  }

  /// Suspend le suivi : l'app passe en arrière-plan. Plus de relecture, direct
  /// fermé (le système coupe de toute façon les connexions d'une app en veille).
  void pause() {
    if (_paused) return;
    _paused = true;
    _resyncPending = false;
    _cancelTimer();
    _closeLive();
    // Arrière-plan : la position n'est ni montrée ni gardée en mémoire.
    _syncPosition();
  }

  /// Reprend le suivi au retour au premier plan : direct rouvert et relecture
  /// immédiate, comme à l'ouverture de l'écran. Sans effet si le suivi n'était
  /// pas suspendu.
  void resume() {
    if (!_paused) return;
    _paused = false;
    if (_active) start();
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
    // Direct ouvert : seule la relecture de sécurité part, à son rythme.
    if (_liveConnected) {
      _liveTicks++;
      if (_liveTicks < _safetyTicks()) return;
      _liveTicks = 0;
    }
    await refresh();
  }

  /// Nombre de tours de [trackingPollIntervalProvider] entre deux relectures de
  /// sécurité du direct.
  int _safetyTicks() {
    final int poll = ref.read(trackingPollIntervalProvider).inMicroseconds;
    final int safety = ref.read(trackingLiveSafetyIntervalProvider).inMicroseconds;
    if (poll <= 0) return 1;
    return math.max(1, (safety / poll).ceil());
  }

  /// Relit la course et applique l'état reçu s'il est plus récent. Rend `true` quand
  /// le cœur a répondu pour la course suivie (relecture réussie), `false` sinon :
  /// échec, course close, lecture déjà en cours ou course changée entre-temps.
  ///
  /// [resync] : relecture demandée par le direct après (ré)abonnement ; si une
  /// lecture est déjà en cours, une autre repart derrière elle, car la lecture en
  /// cours a pu partir avant l'abonnement.
  Future<bool> refresh({bool resync = false}) async {
    if (!ref.mounted) return false;
    final TrackedRide? current = state.ride;
    if (current == null || current.isClosed) return false;
    if (_reading) {
      if (resync) _resyncPending = true;
      return false;
    }
    _reading = true;
    final Completer<void> done = _readDone = Completer<void>();
    bool read = false;
    final int epoch = ref.read(sessionControllerProvider.notifier).sessionEpoch;
    // Une lecture qui part sur une connexion ouverte, après son abonnement au statut,
    // est la resynchronisation qui autorise l'abonnement à la position (étapes 4 à 7).
    final int connectionAtStart = _liveConnected ? _connectionEpoch : -2;
    try {
      final TrackedRide fresh = await ref.read(rideApiProvider).getRide(current.id);
      if (!ref.mounted) return false;
      final TrackedRide? known = state.ride;
      // La course suivie a changé pendant la lecture : cette réponse n'est plus la bonne.
      if (known == null || known.id != fresh.id) return false;
      final TrackedRide applied = fresh.revision > known.revision ? fresh : known;
      state = state.withRide(applied, null);
      _tellShare(applied);
      read = true;
      if (applied.isClosed) {
        _cancelTimer();
        _closeLive();
      }
      if (_liveConnected && connectionAtStart == _connectionEpoch) _syncedEpoch = connectionAtStart;
      _syncPosition();
    } on TrackingFailure catch (failure) {
      if (!ref.mounted || _staleRead(current, epoch)) return false;
      _fail(failure);
    } on Object {
      // Cause imprévue : dernier état connu gardé, la relecture continue.
      if (!ref.mounted || _staleRead(current, epoch)) return false;
      final TrackedRide? known = state.ride;
      if (known == null || known.id != current.id) return false;
      state = state.withRide(known, TrackingIssue.unavailable);
    } finally {
      _reading = false;
      if (identical(_readDone, done)) _readDone = null;
      if (!done.isCompleted) done.complete();
      // Relecture différée : seulement si le suivi est encore actif au premier plan.
      if (_resyncPending) {
        _resyncPending = false;
        if (ref.mounted && _active && !_paused) unawaited(refresh());
      }
    }
    return read;
  }

  /// Relit la course à la demande du passager (« Retour au suivi » après une annulation
  /// dont l'issue est incertaine). Une lecture déjà partie a pu précéder l'annulation :
  /// elle est attendue, puis une lecture neuve part. Rend `true` seulement si le cœur a
  /// répondu pour la course suivie.
  Future<bool> reload() async {
    final Completer<void>? pending = _readDone;
    if (pending != null) await pending.future;
    return refresh();
  }

  /// Applique une course reçue en réponse à une demande du passager (`200` de
  /// `cancelRide`), avec la règle de fusion du contrat : un état dont la `revision`
  /// n'est pas plus grande que celle déjà appliquée est ignoré.
  void applyRide(TrackedRide incoming) {
    if (!ref.mounted) return;
    final TrackedRide? known = state.ride;
    if (known == null || known.id != incoming.id || incoming.revision <= known.revision) return;
    _applyIncoming(incoming);
  }

  /// Le partage oublie le numéro du proche quand la course n'est plus partageable. Appel
  /// direct : l'écoute d'un contrôleur que personne ne regarde serait en pause.
  void _tellShare(TrackedRide ride) {
    if (!ref.exists(shareControllerProvider)) return;
    ref
        .read(shareControllerProvider.notifier)
        .onRide(ride.id, shareable: ride.hasDriverPosition);
  }

  // --- direct (STOMP) ---------------------------------------------------------

  /// Ouvre le direct pour la course suivie : abonnement d'abord, connexion
  /// ensuite (les abonnements enregistrés partent à `CONNECTED`). Sans client
  /// branché, sans écran, en arrière-plan ou sur une course close, rien ne se
  /// passe : la relecture suit seule la course.
  void _openLive() {
    final StompClient? client = ref.read(rideLiveClientProvider);
    final TrackedRide? current = state.ride;
    if (client == null || !_active || _paused || current == null || current.isClosed) return;
    if (_liveClient != null && !identical(_liveClient, client)) _closeLive();
    if (_liveClient == null) {
      _liveClient = client;
      _liveStatusSubscription = client.statuses.listen(_onLiveStatus);
    }
    bool subscribed = false;
    if (_liveRideId != current.id) {
      final StompSubscription? previous = _liveSubscription;
      if (previous != null) client.unsubscribe(previous);
      // Autre course : l'ancienne position n'est plus suivie ; `_syncPosition` l'efface.
      _dropPositionSubscription();
      final String rideId = current.id;
      _liveSubscription = client.subscribe(
        rideStatusTopic(rideId),
        (StompMessage message) => _onLiveMessage(rideId, message),
      );
      _liveRideId = rideId;
      subscribed = true;
    }
    client.start();
    // Connexion déjà ouverte (course changée) : l'abonnement est parti tout de
    // suite, la relecture suit.
    if (client.status == StompStatus.connected) {
      _liveConnected = true;
      _liveTicks = 0;
      if (subscribed) {
        _connectionEpoch++;
        unawaited(refresh(resync: true));
      }
    }
  }

  /// Ferme le direct : désabonnement, puis arrêt de la connexion. Sans effet
  /// quand il n'est pas ouvert.
  void _closeLive() {
    final StompClient? client = _liveClient;
    final StreamSubscription<StompStatus>? statuses = _liveStatusSubscription;
    final StompSubscription? subscription = _liveSubscription;
    _liveClient = null;
    _liveStatusSubscription = null;
    _liveSubscription = null;
    _liveRideId = null;
    _liveConnected = false;
    _liveTicks = 0;
    // Le client est arrêté plus bas : la position n'a plus d'abonnement. Elle est effacée
    // de l'état par `_syncPosition` (jamais ici : cette méthode peut tourner dans `build`).
    final StompSubscription? position = _positionSubscription;
    _positionSubscription = null;
    _positionRideId = null;
    _cancelStaleTimer();
    _positionRefusals = 0;
    _refusedRideId = null;
    _positionGaveUpRideId = null;
    if (statuses != null) unawaited(statuses.cancel());
    if (client == null) return;
    if (position != null && position.isActive) client.unsubscribe(position);
    if (subscription != null) client.unsubscribe(subscription);
    unawaited(client.stop());
  }

  void _onLiveStatus(StompStatus status) {
    if (!ref.mounted) return;
    final bool connected = status == StompStatus.connected;
    if (connected == _liveConnected) return;
    _liveConnected = connected;
    _liveTicks = 0;
    if (connected) {
      // Ordre de la section 5 : abonné au statut, puis relecture REST, puis fusion, puis
      // seulement la position (`_syncPosition`, appelée à la fin de la relecture).
      _connectionEpoch++;
      unawaited(refresh(resync: true));
    } else {
      // Direct coupé : le client ne renverra pas la position à la reconnexion. La dernière
      // position connue reste, présentée comme ancienne.
      _dropPositionSubscription();
      _markPositionOld();
    }
  }

  // --- position du chauffeur (section 3.5) -------------------------------------

  /// Abonne ou désabonne la position selon l'état appliqué de la course.
  ///
  /// Abonnement seulement si : la course est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`,
  /// l'écran est ouvert au premier plan, le direct est ouvert, et l'état de la course a été
  /// relu par REST depuis l'abonnement au statut de cette connexion (étapes 4 à 7). Sinon
  /// la position est désabonnée ; hors des statuts, le suivi, le premier plan ou le direct,
  /// elle est aussi effacée de l'état. Un refus ou une panne de la position ne touche ni
  /// au statut ni à la relecture.
  void _syncPosition() {
    if (!ref.mounted) return;
    final TrackedRide? ride = state.ride;
    final StompClient? client = _liveClient;
    if (ride == null ||
        !ride.hasDriverPosition ||
        client == null ||
        !_active ||
        _paused) {
      _dropPositionSubscription();
      _clearPosition();
      return;
    }
    final StompSubscription? current = _positionSubscription;
    if (current != null) {
      if (_positionRideId != ride.id) {
        _dropPositionSubscription();
        _clearPosition();
      } else if (!current.isActive) {
        _dropPositionSubscription();
        _markPositionOld();
      }
    }
    if (_positionSubscription != null) return;
    if (!_liveConnected || _syncedEpoch != _connectionEpoch) return;
    if (_positionGaveUpRideId == ride.id) return;
    final String rideId = ride.id;
    _positionSubscription = client.subscribeOptional(
      driverPositionTopic(rideId),
      (StompMessage message) => _onPositionMessage(rideId, message),
      onRefused: () => _onPositionRefused(rideId, client),
    );
    if (_positionSubscription != null) _positionRideId = rideId;
  }

  /// Message de position : appliqué s'il est bien formé, pour la course suivie, et plus
  /// récent que la position déjà montrée (règle 5 de la section 2, par `recordedAt` : jamais
  /// par l'horloge du téléphone).
  void _onPositionMessage(String rideId, StompMessage message) {
    if (!ref.mounted) return;
    final TrackedRide? ride = state.ride;
    if (ride == null || ride.id != rideId || _positionRideId != rideId) return;
    if (!ride.hasDriverPosition) return;
    final DriverPosition? incoming = DriverPosition.fromEnvelope(message.envelope, rideId: rideId);
    if (incoming == null) return;
    final DriverPosition? known = state.position;
    if (known != null && !incoming.recordedAt.isAfter(known.recordedAt)) return;
    _positionRefusals = 0;
    state = TrackingState(
      ride: ride,
      issue: state.issue,
      position: incoming,
      positionLive: true,
    );
    _cancelStaleTimer();
    _staleTimer = Timer(driverPositionStaleDelay, _onPositionStale);
  }

  /// Aucune nouvelle position depuis [driverPositionStaleDelay] : la dernière reste montrée,
  /// comme ancienne. L'abonnement reste ouvert, la position suivante la remet en direct.
  void _onPositionStale() {
    _staleTimer = null;
    if (!ref.mounted || !state.positionLive) return;
    state = TrackingState(
      ride: state.ride,
      issue: state.issue,
      position: state.position,
      positionStale: true,
    );
  }

  void _cancelStaleTimer() {
    _staleTimer?.cancel();
    _staleTimer = null;
  }

  /// Refus de la position (`FORBIDDEN`, étape 8) : le client a déjà résilié l'abonnement et
  /// reprend la session avec le délai croissant ; la relecture suivante dira si la course est
  /// encore dans les statuts. Après le plafond de refus consécutifs, la position n'est plus
  /// demandée pour cette course et le statut continue seul.
  void _onPositionRefused(String rideId, StompClient client) {
    _positionSubscription = null;
    _positionRideId = null;
    _cancelStaleTimer();
    if (!ref.mounted) return;
    if (_refusedRideId != rideId) {
      _refusedRideId = rideId;
      _positionRefusals = 0;
    }
    _positionRefusals++;
    if (_positionRefusals >= client.maxConsecutiveRefusals) {
      _positionGaveUpRideId = rideId;
      final TrackingState current = state;
      if (current.ride?.id == rideId) {
        state = TrackingState(
          ride: current.ride,
          issue: current.issue,
          position: current.position,
          positionUnavailable: true,
        );
        return;
      }
    }
    _markPositionOld();
  }

  /// Résilie l'abonnement à la position, sans toucher à l'état affiché.
  void _dropPositionSubscription() {
    final StompSubscription? subscription = _positionSubscription;
    _positionSubscription = null;
    _positionRideId = null;
    _cancelStaleTimer();
    if (subscription != null && subscription.isActive) _liveClient?.unsubscribe(subscription);
  }

  /// La position gardée n'est plus en direct : elle est montrée comme ancienne.
  void _markPositionOld() {
    // Une position périmée redevient « Direct coupé » quand le direct se coupe ensuite.
    if (!ref.mounted || (!state.positionLive && !state.positionStale)) return;
    state = TrackingState(
      ride: state.ride,
      issue: state.issue,
      position: state.position,
      positionUnavailable: state.positionUnavailable,
    );
  }

  /// Efface la position de l'état.
  void _clearPosition() {
    if (!ref.mounted) return;
    final TrackingState current = state;
    if (current.position == null && !current.positionLive && !current.positionUnavailable) return;
    state = TrackingState(ride: current.ride, issue: current.issue);
  }

  /// Fermeture de l'écran : la position est effacée dès que l'arbre de widgets est libéré
  /// (l'état ne se modifie pas pendant la libération des widgets).
  void _forgetPositionLater() {
    scheduleMicrotask(() {
      if (ref.mounted && !_active) _clearPosition();
    });
  }

  /// Fusionne un message du direct par `revision` (règle unique du contrat).
  void _onLiveMessage(String rideId, StompMessage message) {
    if (!ref.mounted) return;
    final TrackedRide? incoming = rideOfLiveMessage(message.envelope);
    final TrackedRide? known = state.ride;
    if (incoming == null || known == null) return;
    if (known.id != rideId || incoming.id != known.id) return;
    if (incoming.revision <= known.revision) return;
    _applyIncoming(incoming);
  }

  /// Applique une course plus récente que la connue. Une réponse du cœur prouve que le
  /// réseau répond : un bandeau « hors ligne » ou « indisponible » tombe ; un motif de
  /// fin de session reste.
  void _applyIncoming(TrackedRide incoming) {
    final TrackingIssue? issue = state.issue;
    final bool transient = issue == TrackingIssue.offline || issue == TrackingIssue.unavailable;
    state = state.withRide(incoming, transient ? null : issue);
    _tellShare(incoming);
    if (incoming.isClosed) {
      _cancelTimer();
      _closeLive();
    }
    // Entrée dans les statuts de la position, ou sortie (`TERMINEE`, `ANNULEE`) : section 3.5.
    _syncPosition();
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
    if (failure.isFinal) {
      _cancelTimer();
      _closeLive();
      // Relecture arrêtée : ni direct, ni position gardée.
      state = TrackingState(ride: ride, issue: issue);
      return;
    }
    state = state.withRide(ride, issue);
  }
}

/// Course suivie et fraîcheur de son état.
final NotifierProvider<RideTrackingController, TrackingState> rideTrackingProvider =
    NotifierProvider<RideTrackingController, TrackingState>(RideTrackingController.new);
