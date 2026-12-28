import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../offer/offer_models.dart' show OfferPaymentMethod;
import 'ride_gateway.dart';
import 'ride_models.dart';
import 'ride_state.dart';

/// Intervalle de relecture de la course pendant le paiement Wave d'une course
/// `TERMINEE` (L1-PAY-02). Valeur technique d'attente, sans rapport avec le délai
/// d'attente du paiement, qui est un paramètre du cœur : elle tient lieu de
/// réception en direct (le WebSocket du chauffeur n'est pas encore branché dans l'app).
/// Remplaçable en test.
final Provider<Duration> waveRefreshIntervalProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 5),
);

/// Parcours de la course acceptée : « Vers le passager » (`ACCEPTEE`), « Sur
/// place » (`SUR_PLACE`), « En course » (`EN_COURSE`) puis « Course terminée »
/// (`TERMINEE`).
///
/// Règles :
/// - le statut affiché est toujours celui que le cœur a rendu : sans réponse du
///   cœur, « Je suis arrivé » (comme « Terminer la course ») est seulement
///   enregistré sur le téléphone et la course garde son statut (ADR 0014,
///   point 4) ;
/// - une action en cours, en file ou incertaine n'est jamais renvoyée par un
///   second toucher : une seule demande à la fois, une seule clé d'idempotence ;
/// - le résultat tardif d'une action en file n'est lu que s'il porte la clé de
///   cette action ;
/// - pour une course `TERMINEE` dont le mode prévu est Wave (L1-PAY-02), la course est
///   relue à intervalle régulier jusqu'à son passage à `PAYEE`, et l'étape « en
///   attente » ou « refusé, abandonné ou délai écoulé » vient de `paymentStatus` et de
///   l'échéance servies par le cœur. Une relecture qui échoue ne change rien à
///   l'écran, sauf l'indication « Pas de réseau » : l'attente et l'encaissement en
///   espèces restent affichés.
class RideController extends Notifier<RideState> {
  /// Suit le résultat de l'action restée en file, et d'elle seule.
  StreamSubscription<RideActionResult>? _queuedWatch;

  /// Clé de l'action suivie par [_queuedWatch], `null` sans attente suivie.
  String? _queuedKey;

  /// Change à chaque ouverture : une réponse arrivée après un changement de course
  /// est ignorée.
  int _generation = 0;

  /// Identifie l'envoi d'action en cours : la réponse d'un envoi dépassé (terminé par un état
  /// reçu en direct, puis remplacé par un second envoi) ne change ni phase, ni action, ni clé
  /// suivie. Avancé à chaque envoi, à chaque état réglé ([_settle]) et à chaque ouverture.
  int _sendToken = 0;

  /// Lectures REST de la course en cours (numéros d'ordre de départ) : le suivi automatique n'en
  /// lance pas une autre tant qu'il en reste une ([followReload]).
  final Set<int> _reads = <int>{};

  /// Dernier numéro d'ordre de lecture parti qui a réussi : l'échec d'une lecture partie avant
  /// lui est dépassé et n'efface rien.
  int _readSeq = 0;
  int _lastSuccessSeq = 0;

  /// Relecture régulière de la course pendant le paiement Wave, et son échéance.
  Timer? _waveRefresh;
  Timer? _waveDeadline;

  /// Une relecture du paiement Wave est en cours : jamais deux à la fois.
  bool _waveReading = false;

  /// L'écran de la course est fermé : plus aucune relecture jusqu'à la prochaine
  /// ouverture ([open]).
  bool _screenClosed = false;

  /// L'app est en arrière-plan : relecture suspendue jusqu'au retour ([resumeWave]).
  bool _inBackground = false;

  /// Le cœur a répondu 401, 403 ou 404 : ces refus sont définitifs, la relecture
  /// (pas le minuteur d'échéance) s'arrête jusqu'à une lecture réussie (« Actualiser », retour du
  /// réseau, du direct ou du premier plan) ou à la prochaine ouverture.
  /// [RideState.waveReadStopped] le dit à l'écran.
  bool _waveGaveUp = false;

  /// Un « Actualiser » d'une relecture Wave arrêtée est en cours : un second toucher n'en lance
  /// pas une autre.
  bool _waveManualReading = false;

  bool get _waveAllowed => !_screenClosed && !_inBackground && !_waveGaveUp;

  /// Le cœur a répondu 401 ou 403 à une lecture de la course ouverte : aucune relecture
  /// AUTOMATIQUE (suivi, retour du réseau ou du premier plan, Wave) jusqu'à un geste du chauffeur
  /// ([reload]) ou une nouvelle ouverture. En mémoire seulement.
  bool _autoHalted = false;

  /// Pas de relecture automatique avant cet instant (`Retry-After` du cœur), et le délai demandé :
  /// un délai restant plus long que celui-là (horloge reculée) est tenu pour écoulé. Jamais
  /// pour une action du chauffeur, ni pour « Actualiser ». Effacé par une lecture réussie.
  DateTime? _autoNotBefore;
  Duration _autoWait = Duration.zero;

  @override
  RideState build() {
    ref.watch(rideGatewayProvider);
    ref.onDispose(() {
      unawaited(_queuedWatch?.cancel());
      _stopWave();
    });
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    // Génération avancée (réponses en vol ignorées), clé et drapeaux remis à zéro.
    _generation++;
    _sendToken++;
    _queuedWatch = null;
    _queuedKey = null;
    _waveReading = false;
    _screenClosed = false;
    _inBackground = false;
    _waveGaveUp = false;
    _waveManualReading = false;
    _resetAutoReads();
    _reads.clear();
    return const RideState();
  }

  RideGateway get _gateway => ref.read(rideGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Ouvre le suivi de la course [rideId] et la lit.
  ///
  /// Une action (arrivée, départ ou fin de course) de cette course encore dans la file
  /// du téléphone (écran recréé, application relancée) est retrouvée AVANT la lecture : son
  /// résultat est suivi par sa clé et les boutons ne sont pas réactivés, la
  /// phase passe à « en file » dès que la course est lue au même statut.
  ///
  /// [initial] : course déjà connue (reprise après un redémarrage, L1-RID-04), appliquée comme
  /// première lecture, par `revision`, avant la relecture : un échec réseau de celle-ci la
  /// garde à l'écran (bandeau « Hors réseau »).
  Future<void> open(String rideId, {DriverRide? initial}) async {
    final int generation = ++_generation;
    _sendToken++;
    _stopWatching();
    _stopWave();
    _screenClosed = false;
    _waveGaveUp = false;
    _waveManualReading = false;
    _resetAutoReads();
    state = RideState(rideId: rideId);
    PendingRideAction? pending;
    try {
      pending = await _gateway.pendingAction(rideId);
    } on Object {
      // File illisible : on ouvre comme sans attente connue.
      pending = null;
    }
    if (!_current(generation)) return;
    if (pending != null) {
      // Course reçue en direct pendant la lecture de la file (`onLiveRide`) : elle est
      // appliquée de nouveau sur l'état qui porte l'action, par `revision`, au lieu d'être
      // perdue ; la course initiale, plus ancienne, la trouve alors déjà appliquée (#642).
      final DriverRide? early = state.ride;
      state = RideState(rideId: rideId, action: pending.action);
      _watch(pending.idempotencyKey);
      if (early != null) _onFreshRide(early);
    }
    if (initial != null && initial.id == rideId) _onFreshRide(initial);
    await _load(generation);
  }

  /// Ouvre le parcours sur une course que le cœur vient de rendre (course hélée
  /// créée par `createHailedRide`), sans la relire : elle est prête à être terminée.
  /// Remplace l'état en cours ; à n'appeler qu'hors d'une action en file ou en envoi.
  void begin(DriverRide ride) {
    _generation++;
    _sendToken++;
    _stopWatching();
    _stopWave();
    _waveGaveUp = false;
    _waveManualReading = false;
    _resetAutoReads();
    state = RideState(rideId: ride.id, phase: RidePhase.ready, ride: ride);
  }

  /// Une destination vient d'être ajoutée à la course hélée reprise (L1-RID-03) : [ride] est la
  /// course rendue par le cœur, sinon la destination est seulement enregistrée sur le
  /// téléphone. Le refus « destination requise » est levé : « Terminer la course » redevient
  /// possible (il part derrière la destination restée en file). La course rendue suit la règle
  /// de fusion d'une course relue ([_onFreshRide]), sauf à la même `revision` : la destination
  /// n'est alors pas perdue. Sans effet sur une autre course.
  void dropoffAdded([DriverRide? ride]) {
    final DriverRide? known = state.ride;
    if (!ref.mounted || known == null) return;
    if (ride != null && ride.id == known.id) {
      if (ride.status == known.status && _orderOf(ride) == _Order.same) {
        state = state.copyWith(ride: ride.keepingOriginOf(known));
      } else {
        _onFreshRide(ride);
      }
    }
    if (state.phase == RidePhase.refused && state.failure == RideFailure.dropoffRequired) {
      state = state.copyWith(
        phase: RidePhase.ready,
        clearAction: true,
        clearFailure: true,
      );
    }
  }

  /// « Actualiser » : relit la course. Un échec de lecture n'efface rien : la
  /// dernière course connue reste affichée, avec le bandeau « Hors réseau » si le
  /// cœur n'a pas répondu.
  Future<void> reload() async {
    // Relecture Wave arrêtée : un second toucher pendant la lecture n'en lance pas une autre.
    final bool stoppedWave = state.waveReadStopped;
    if (stoppedWave && _waveManualReading) return;
    final int generation = _generation;
    if (stoppedWave) _waveManualReading = true;
    // Geste du chauffeur : il lève l'arrêt sur 401 ou 403, jamais retardé par un `Retry-After`.
    _autoHalted = false;
    try {
      await _reloadNow();
    } finally {
      if (generation == _generation) _waveManualReading = false;
    }
  }

  /// Relecture déclenchée par un événement (retour du réseau, du direct ou du premier plan), non
  /// par le chauffeur : elle attend la fin d'un `Retry-After` et ne part pas après un 401 ou un
  /// 403. Sautée pendant le délai, elle reste due ([RideState.rereadPending]) : l'hôte la
  /// relance au premier battement qui suit l'échéance.
  Future<void> autoReload() async {
    if (state.rideId == null) return;
    if (_autoBlocked) {
      if (!_autoHalted) _keepRereadDue();
      return;
    }
    await _reloadNow();
  }

  Future<void> _reloadNow() async {
    final String? rideId = state.rideId;
    if (rideId == null) return;
    final int generation = _generation;
    // La relecture du paiement Wave arrêtée ne reprend qu'à une lecture réussie ([_read]).
    if (state.ride == null || state.phase == RidePhase.loadFailed) {
      // Une action en file n'est jamais effacée : sa clé reste suivie et son
      // action reste notée, la course relue la remettra « en file ».
      state = RideState(rideId: rideId, action: _queuedKey == null ? null : state.action);
    }
    await _load(generation);
  }

  /// Dernier échec de l'écran : refus définitif du cœur (401, 403, 404). Le suivi périodique
  /// ne relit plus, « Actualiser » reste possible.
  bool get _definitiveFailure => state.failure != null && _isDefinitive(state.failure!);

  /// Relecture du suivi périodique (REST de secours), distincte de « Actualiser » : sans effet
  /// après un refus définitif du cœur, et sans remettre à faux l'indicateur d'abandon de la
  /// relecture du paiement Wave. « Actualiser » passe par [reload], les événements (réseau, direct, premier plan) par [autoReload].
  Future<void> followReload() async {
    // Relecture Wave arrêtée par un refus (401, 403, 404) : le suivi périodique ne relit pas non plus.
    if (state.rideId == null ||
        _definitiveFailure ||
        state.waveReadStopped ||
        _autoBlocked ||
        _reads.isNotEmpty) {
      return;
    }
    await _load(_generation);
  }

  /// Une action attend une réponse (envoi ou file) : un échec de lecture ne
  /// l'efface pas.
  bool get _waiting => state.phase == RidePhase.queued || state.phase == RidePhase.sending;

  void _resetAutoReads() {
    _autoHalted = false;
    _autoNotBefore = null;
    _autoWait = Duration.zero;
  }

  /// Une relecture automatique doit-elle attendre ? Après un 401 ou un 403, ou pendant un
  /// `Retry-After` : le délai restant ne dépasse jamais le délai demandé (horloge reculée).
  bool get _autoBlocked {
    if (_autoHalted) return true;
    final DateTime? until = _autoNotBefore;
    if (until == null) return false;
    final Duration left = until.difference(ref.read(rideClockProvider)());
    if (left > Duration.zero && left <= _autoWait) return true;
    _autoNotBefore = null;
    return false;
  }

  /// Note le refus (401, 403) ou le délai (`Retry-After` positif ; nul ou négatif : ignoré, pas
  /// de boucle) d'une lecture de la course ouverte. Rend vrai si un délai est en cours.
  bool _noteReadProblem(ApiProblem problem) {
    if (problem.status == 401 || problem.status == 403) _autoHalted = true;
    final Duration? wait = problem.retryAfter;
    if (wait == null || wait <= Duration.zero) return false;
    _autoWait = wait;
    _autoNotBefore = ref.read(rideClockProvider)().add(wait);
    return true;
  }

  /// Lecture réussie : plus d'arrêt ni de délai.
  void _clearAutoReads() {
    _autoHalted = false;
    _autoNotBefore = null;
  }

  /// Une relecture sautée pendant un délai reste due : l'hôte relit à intervalle régulier tant
  /// que [RideState.rereadPending] est vrai. Pendant l'attente Wave, sa propre relecture suffit.
  void _keepRereadDue() {
    if (state.rideId == null || state.rereadPending || state.waveStage != null) return;
    state = state.copyWith(rereadPending: true);
  }

  Future<void> _load(int generation) async {
    final String? rideId = state.rideId;
    if (rideId == null) return;
    final int seq = ++_readSeq;
    _reads.add(seq);
    try {
      await _read(generation, rideId, seq);
    } finally {
      _reads.remove(seq);
    }
  }

  /// Une lecture partie après [seq] a déjà réussi : l'échec tardif de [seq] est dépassé et
  /// n'efface rien.
  bool _superseded(int seq) => seq < _lastSuccessSeq;

  Future<void> _read(int generation, String rideId, int seq) async {
    // La file est lue AVANT le cœur : une action déjà partie (donc acceptée) est
    // alors retrouvée par la lecture de la course, et une action disparue sans
    // résultat (refus manqué, purge par âge) n'est jamais confondue avec elle.
    final String? trackedKey = _queuedKey;
    final bool keyGone = trackedKey != null && await _leftQueue(rideId);
    if (!_current(generation)) return;
    try {
      final DriverRide ride = await _gateway.loadRide(rideId);
      if (!_current(generation)) return;
      if (seq > _lastSuccessSeq) _lastSuccessSeq = seq;
      _clearAutoReads();
      final bool wasStopped = _waveGaveUp;
      _waveGaveUp = false;
      _onFreshRide(ride, read: true);
      // Lecture réussie : « Actualiser » et la relecture automatique ont fait leur travail.
      if (state.readFailed || state.rereadPending || state.waveReadStopped) {
        state = state.copyWith(readFailed: false, rereadPending: false, clearWaveStop: true);
      }
      // Relecture du paiement Wave arrêtée par un refus : elle reprend (une course plus récente
      // l'a déjà relancée par [_settle]).
      final DriverRide? known = state.ride;
      if (wasStopped && _waveRefresh == null && known != null && state.phase == RidePhase.completed) {
        _syncWave(known, state.waveStage);
      }
      if (keyGone && _queuedKey == trackedKey) _expireWaiting();
    } on NetworkUnavailable {
      if (!_current(generation) || _superseded(seq)) return;
      _noteWaveStopCause(RideFailure.network);
      // Course déjà connue : on la garde, l'écran dit seulement que le réseau manque, et la
      // relecture automatique continue (hors attente Wave, qui relit déjà de son côté).
      state = state.ride == null
          ? state.copyWith(
              phase: RidePhase.loadFailed,
              failure: RideFailure.network,
              clearTraceId: true,
            )
          : state.copyWith(
              offline: true,
              readFailed: false,
              rereadPending: !_waiting && state.waveStage == null,
            );
    } on ApiProblem catch (problem) {
      if (!_current(generation) || _superseded(seq)) return;
      final bool delayed = _noteReadProblem(problem);
      final RideFailure failure = rideFailureFromProblem(problem);
      if (_inWaveStage && _isDefinitive(failure)) {
        // Paiement Wave : le refus ne fait pas perdre l'encaissement. La course, le montant et
        // les gestes restent, la relecture s'arrête et l'écran le dit (« Actualiser »).
        _giveUpWave(failure);
        state = state.copyWith(offline: false, readFailed: false, rereadPending: false);
        return;
      }
      if (_keepsKnownRide(failure)) {
        _keepAfterReadFailure();
        return;
      }
      // Pendant l'attente d'une action, l'échec de lecture n'est qu'une
      // indication : phase, course connue et suivi de la clé restent.
      state = state.copyWith(
        phase: _waiting ? null : RidePhase.loadFailed,
        failure: failure,
        traceId: problem.traceId,
        clearTraceId: problem.traceId == null,
        readFailed: false,
        // Délai du cœur sur un échec non définitif : la relecture reste due, après le délai.
        rereadPending: delayed && !_isDefinitive(failure) && state.waveStage == null,
      );
    } on Object {
      if (!_current(generation) || _superseded(seq)) return;
      if (_keepsKnownRide(RideFailure.unexpected)) {
        _keepAfterReadFailure();
        return;
      }
      state = state.copyWith(
        phase: _waiting ? null : RidePhase.loadFailed,
        failure: RideFailure.unexpected,
        clearTraceId: true,
        readFailed: false,
        rereadPending: false,
      );
    }
  }

  /// Le cœur a répondu mal (5xx, réponse illisible) : la course connue reste, sans le bandeau
  /// « Hors réseau » (le téléphone a du réseau). Hors attente Wave, qui relit déjà de son côté
  /// et n'affiche rien, [RideState.readFailed] ouvre le message et « Actualiser », et
  /// [RideState.rereadPending] la relecture automatique de l'hôte.
  void _keepAfterReadFailure() {
    _noteWaveStopCause(RideFailure.unexpected);
    final bool wave = state.waveStage != null;
    state = state.copyWith(offline: false, readFailed: !wave, rereadPending: !wave);
  }

  /// Étape Wave à l'écran : course `TERMINEE` en mode Wave, connue et affichée.
  bool get _inWaveStage =>
      state.phase == RidePhase.completed &&
      state.waveStage != null &&
      state.ride?.status == RideStatus.completed;

  /// Refus définitif (401, 403, 404) pendant l'étape Wave : plus de relecture automatique, et
  /// l'écran le dit. Le minuteur d'échéance reste : à l'échéance déjà servie par le cœur,
  /// l'écran passe à « non reçu » sans nouvelle lecture.
  void _giveUpWave(RideFailure cause) {
    _waveGaveUp = true;
    _stopWaveRefresh();
    if (_inWaveStage && state.waveStopCause != cause) state = state.copyWith(waveStopCause: cause);
  }

  /// « Actualiser » (ou une relecture automatique) a échoué sans refus définitif alors que la
  /// relecture Wave est arrêtée : le message dit la dernière réponse, sans second message.
  void _noteWaveStopCause(RideFailure cause) {
    if (state.waveReadStopped && state.waveStopCause != cause) {
      state = state.copyWith(waveStopCause: cause);
    }
  }

  /// Un refus définitif du cœur (401, 403, 404) : ni session, ni droit, ni course.
  static bool _isDefinitive(RideFailure failure) =>
      failure == RideFailure.forbidden ||
      failure == RideFailure.notFound ||
      failure == RideFailure.sessionRequired;

  /// Un échec de lecture (5xx, réponse illisible, erreur interne) ne remplace pas par l'écran
  /// d'erreur une course déjà connue, reçue en direct ou lue plus tôt, annulation comprise : elle
  /// reste à l'écran ([_keepAfterReadFailure]). Un refus définitif ([_isDefinitive]) affiche
  /// toujours l'erreur ; pendant l'attente d'une action ([_waiting]), l'indication de l'échec
  /// reste celle de l'attente.
  bool _keepsKnownRide(RideFailure failure) =>
      state.ride != null &&
      !_waiting &&
      state.phase != RidePhase.loadFailed &&
      !_isDefinitive(failure);

  /// Vrai si plus aucune action de la course [rideId] n'est en file. File
  /// illisible : faux, l'attente est gardée.
  ///
  /// `pendingKeyFor` (file d'envoi) rend `null` hors session ouverte, exactement
  /// comme pour une file vide : sans session, la clé paraît donc « partie ». C'est
  /// sans risque : sans session, la lecture de la course échoue aussi (401, donc
  /// `RideFailure.sessionRequired`) et [_load] n'atteint jamais [_expireWaiting],
  /// appelée seulement après une lecture réussie. La phase `expired` ne peut pas
  /// naître d'une session absente.
  Future<bool> _leftQueue(String rideId) async {
    try {
      return await _gateway.pendingAction(rideId) == null;
    } on Object {
      return false;
    }
  }

  /// L'action suivie a quitté la file sans résultat vu : aucun résultat ne viendra.
  /// Si la course n'a pas avancé, l'attente se termine sans rien affirmer (ni
  /// succès, ni renvoi) et le chauffeur peut refaire le geste, avec une nouvelle
  /// action. Un statut qui a avancé a déjà été réglé par la lecture.
  void _expireWaiting() {
    final RideAction? action = state.action;
    final DriverRide? ride = state.ride;
    if (state.phase != RidePhase.queued || action == null || ride == null) return;
    if (ride.status != _statusBefore(action)) return;
    _stopWatching();
    // `offline: false` garde l'état réseau de la dernière lecture : elle vient de réussir.
    state = state.copyWith(phase: RidePhase.expired, offline: false, clearFailure: true);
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
  /// Pendant une attente, l'indication d'un échec de lecture précédent se retire
  /// aussi : la lecture vient de réussir.
  void _liftOffline() {
    final bool staleReadFailure = _waiting && state.failure != null;
    if (state.offline || staleReadFailure) {
      state = state.copyWith(offline: false, clearFailure: staleReadFailure);
    }
  }

  /// Course reçue en direct (`/topic/rides/{rideId}/status`, course ouverte à l'écran,
  /// L1-RID-04) : elle suit la règle de fusion d'une course relue
  /// ([_onFreshRide]), par `revision`. Écartée si l'écran n'est pas ouvert sur cette course ;
  /// reçue avant la fin de la première lecture, elle est appliquée, et la lecture, si elle est
  /// plus ancienne, est ignorée à son tour.
  void onLiveRide(DriverRide ride) {
    if (!ref.mounted || state.rideId != ride.id) return;
    _onFreshRide(ride);
  }

  /// Course relue ([read] : réponse du cœur à une lecture, par opposition à un message direct ou
  /// à la course initiale) : elle remplace l'état, sauf si elle est plus ancienne ou égale à
  /// celle déjà appliquée, ou si une action en file n'a rien changé au statut
  /// (l'attente reste affichée).
  void _onFreshRide(DriverRide incoming, {bool read = false}) {
    final DriverRide? known = state.ride;
    // Un message direct peut arriver sans `origin` : l'origine déjà connue n'est pas perdue.
    final DriverRide ride = incoming.keepingOriginOf(known);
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
          return;
        }
        if (known != null && state.phase == RidePhase.loadFailed) {
          // Refus de lecture sur une course connue (401, 403, 404) : seule une lecture REST
          // réussie à la même révision retire l'écran d'erreur, avec la même suite qu'une
          // course plus récente (attente en file gardée, sinon phase fixée par le statut). Un
          // message direct de même révision ne prouve pas que le refus est levé : il ne change rien.
          if (read) break;
          return;
        }
        _liftOffline();
        return;
      case _Order.newer:
        break;
    }
    // L'action en file n'a rien changé au statut : l'attente reste affichée, que
    // l'écran l'ait lancée (phase en file) ou retrouvée à l'ouverture (clé suivie).
    final RideAction? waitingAction = state.action;
    final bool sending = state.phase == RidePhase.sending;
    if ((state.phase == RidePhase.queued || sending || _queuedKey != null) &&
        waitingAction != null &&
        ride.status == _statusBefore(waitingAction)) {
      // Envoi en cours : la course reçue en direct (même statut, révision plus récente) est
      // gardée, mais la phase « envoi » et l'action aussi, sinon le bouton serait réactivé.
      state = sending
          ? state.copyWith(ride: ride, clearFailure: true)
          : state.copyWith(phase: RidePhase.queued, ride: ride, offline: false, clearFailure: true);
      return;
    }
    _stopWatching();
    _settle(ride);
  }

  /// Le cœur a rendu la course : l'écran suit son statut.
  void _settle(DriverRide ride) {
    // L'envoi en cours, s'il y en a un, est terminé : sa réponse tardive est dépassée.
    _sendToken++;
    final RidePhase phase = switch (ride.status) {
      RideStatus.accepted || RideStatus.onSite || RideStatus.inProgress => RidePhase.ready,
      RideStatus.completed || RideStatus.paid => RidePhase.completed,
      _ => RidePhase.closed,
    };
    final DateTime now = ref.read(rideClockProvider)();
    final RideWaveStage? stage = phase == RidePhase.completed ? waveStageOf(ride, now) : null;
    // Hors étape Wave (payée, annulée…), il n'y a plus de relecture à reprendre.
    if (stage == null) _waveGaveUp = false;
    state = RideState(
      rideId: state.rideId,
      phase: phase,
      ride: ride,
      waveStage: stage,
      // Relecture arrêtée : le message reste tant que la course est à l'étape Wave et
      // qu'aucune lecture n'a réussi (un état reçu en direct ne prouve pas que le refus est levé).
      waveStopCause: stage != null && _waveGaveUp ? state.waveStopCause : null,
      // Une course vue en attente de Wave puis `PAYEE` : « Course payée » s'affiche.
      paidAfterWait:
          ride.status == RideStatus.paid && (state.waveStage != null || state.paidAfterWait),
    );
    _syncWave(ride, stage);
  }

  /// Relit la course tant qu'une course `TERMINEE` en mode Wave n'est pas `PAYEE`, et
  /// bascule l'écran à l'échéance du délai servie par le cœur. Relecture arrêtée par un refus :
  /// seule l'échéance reste suivie. Écran fermé ou app en arrière-plan : ni l'un ni l'autre.
  void _syncWave(DriverRide ride, RideWaveStage? stage) {
    _stopWave();
    if (_screenClosed ||
        _inBackground ||
        ride.status != RideStatus.completed ||
        ride.paymentMethod != OfferPaymentMethod.wave) {
      return;
    }
    if (_waveAllowed) {
      _waveRefresh = Timer.periodic(
        ref.read(waveRefreshIntervalProvider),
        (Timer _) => unawaited(_refreshWave()),
      );
    }
    final DateTime? deadline = ride.mobilePaymentDeadlineAt;
    if (stage == RideWaveStage.waiting && deadline != null) {
      final Duration left = deadline.difference(ref.read(rideClockProvider)());
      _waveDeadline = Timer(
        left.isNegative ? Duration.zero : left,
        () => _onWaveDeadline(ride.id),
      );
    }
  }

  void _stopWaveRefresh() {
    _waveRefresh?.cancel();
    _waveRefresh = null;
  }

  /// Arrête la relecture et le minuteur d'échéance.
  void _stopWave() {
    _stopWaveRefresh();
    _waveDeadline?.cancel();
    _waveDeadline = null;
  }

  /// L'échéance du délai d'attente de la course [rideId] est atteinte : l'écran propose
  /// l'encaissement. Sans effet si la course affichée n'est pas celle-là.
  void _onWaveDeadline(String rideId) {
    if (!ref.mounted || state.phase != RidePhase.completed) return;
    final DriverRide? ride = state.ride;
    if (ride == null || ride.id != rideId) return;
    final RideWaveStage? stage = waveStageOf(ride, ref.read(rideClockProvider)());
    if (stage != null && stage != state.waveStage) state = state.copyWith(waveStage: stage);
  }

  /// Relecture régulière pendant le paiement Wave. Un échec ne change ni la phase ni
  /// la course affichées : seul « Pas de réseau » est indiqué quand le cœur n'a pas
  /// répondu.
  Future<void> _refreshWave() async {
    final String? rideId = state.rideId;
    if (!_waveAllowed || _waveReading || rideId == null || state.phase != RidePhase.completed) {
      return;
    }
    // `Retry-After` en cours : ce battement est sauté, le suivant (après le délai) relit.
    if (_autoBlocked) return;
    _waveReading = true;
    final int generation = _generation;
    try {
      final DriverRide ride = await _gateway.loadRide(rideId);
      if (!_current(generation) || !_waveAllowed) return;
      _clearAutoReads();
      _onFreshRide(ride, read: true);
    } on NetworkUnavailable {
      if (_current(generation) && !state.offline) state = state.copyWith(offline: true);
    } on ApiProblem catch (problem) {
      // 401, 403 et 404 sont définitifs : ni session, ni droit, ni course. On n'insiste pas.
      // Seulement pour la course encore ouverte : le refus tardif d'une course A ne
      // touche ni aux indicateurs ni aux minuteurs de la course B ouverte depuis.
      if (_current(generation)) {
        _noteReadProblem(problem);
        if (problem.status == 401 || problem.status == 403 || problem.status == 404) {
          _giveUpWave(rideFailureFromProblem(problem));
        }
      }
    } on Object {
      // Réponse refusée ou illisible : l'état affiché reste, la prochaine relecture réessaie.
    } finally {
      _waveReading = false;
    }
  }

  /// Le cœur vient d'enregistrer un paiement de la course [rideId] (déclaration « payé par
  /// Wave » ou encaissement en espèces, réponse directe ou résultat tardif de la file), ou
  /// de dire qu'elle était déjà payée : « Course terminée » et toute réouverture d'un écran
  /// de paiement voient la course payée, même si l'écran de paiement se ferme par le
  /// retour Android. Sans effet si la course affichée n'est pas cette course `TERMINEE`.
  /// La prochaine lecture du cœur remplace cette course locale.
  void paymentRecorded(String rideId) {
    final DriverRide? ride = state.ride;
    if (!ref.mounted || ride == null || ride.id != rideId) return;
    if (state.phase != RidePhase.completed || ride.status != RideStatus.completed) return;
    _settle(ride.asPaid());
    // « Course payée » avec « Je suis disponible », comme pour un paiement arrivé en attente.
    state = state.copyWith(paidAfterWait: true);
  }

  /// L'écran de la course se ferme : la relecture du paiement Wave s'arrête. Aucun
  /// changement d'état (appelée pendant la destruction de l'écran).
  void stopWave() {
    _screenClosed = true;
    _stopWave();
  }

  /// L'app passe en arrière-plan : la relecture et le minuteur d'échéance sont suspendus.
  void suspendWave() {
    _inBackground = true;
    _stopWave();
  }

  /// L'app revient au premier plan : la course est relue tout de suite et la relecture
  /// reprend si le paiement Wave attend encore.
  void resumeWave() {
    if (!_inBackground) return;
    _inBackground = false;
    final DriverRide? ride = state.ride;
    if (ride == null || state.phase != RidePhase.completed) return;
    _syncWave(ride, state.waveStage);
    unawaited(_refreshWave());
  }

  /// « Je suis arrivé » (course `ACCEPTEE`).
  Future<void> arrive() => _perform(RideAction.arrive, RideStatus.accepted);

  /// « Démarrer la course » (course `SUR_PLACE`).
  Future<void> start() => _perform(RideAction.start, RideStatus.onSite);

  /// « Terminer la course » (course `EN_COURSE`). Le montant dû et le statut
  /// `TERMINEE` viennent du cœur ; rien n'est calculé ni simulé ici.
  Future<void> complete() => _perform(RideAction.complete, RideStatus.inProgress);

  Future<void> _perform(RideAction action, RideStatus expected) async {
    final DriverRide? ride = state.ride;
    // Sans effet hors de l'écran prêt (ou de l'action non envoyée, à refaire), au
    // bon statut : jamais deux demandes à la fois.
    if ((state.phase != RidePhase.ready && state.phase != RidePhase.expired) || ride == null || ride.status != expected) return;
    final int generation = _generation;
    final int token = ++_sendToken;
    // Une action est un geste du chauffeur : elle lève l'arrêt sur 401 ou 403 (pas un `Retry-After`).
    _autoHalted = false;
    state = state.copyWith(phase: RidePhase.sending, action: action, clearFailure: true);
    final RideActionResult result;
    try {
      result = await _gateway.perform(ride.id, action, occurredAt: ref.read(rideClockProvider)());
    } on Object {
      if (!_current(generation)) return;
      // Envoi dépassé (état reçu en direct, second envoi) : l'état affiché reste.
      if (token != _sendToken) return;
      // Erreur interne : l'action a pu être mise en file, on n'affirme rien.
      state = state.copyWith(phase: RidePhase.uncertain, clearFailure: true);
      return;
    }
    if (!_current(generation)) return;
    // Envoi dépassé (statut avancé ou annulation reçu en direct, éventuellement suivi d'un second
    // envoi) : une réponse perdue, inconnue ou refusée ne change rien ; l'action en file est
    // rejouée par sa clé sans suivi ici. Une réponse acceptée est fusionnée par `revision`, sans
    // perturber l'envoi en cours (même statut : la phase « envoi » est gardée).
    if (token != _sendToken) {
      if (result is RideActionDone) _onFreshRide(result.ride);
      return;
    }
    _apply(result);
  }

  /// Statut de la course avant que [action] soit acceptée par le cœur.
  static RideStatus _statusBefore(RideAction action) => switch (action) {
    RideAction.arrive => RideStatus.accepted,
    RideAction.start => RideStatus.onSite,
    RideAction.complete => RideStatus.inProgress,
  };

  void _onQueuedOutcome(RideActionResult result) {
    // Action retrouvée à l'ouverture, course pas encore lue : seul un résultat
    // qui porte la course peut être appliqué.
    final bool unread = state.ride == null && _queuedKey != null;
    // Seule une action restée en file attend un résultat tardif.
    if (state.phase != RidePhase.queued && !unread) return;
    _stopWatching();
    if (unread && result is! RideActionDone) {
      // Sans course connue, un refus ou un état inconnu ne peut pas s'afficher :
      // la course est relue, c'est elle qui tranche.
      state = RideState(rideId: state.rideId);
      unawaited(_load(_generation));
      return;
    }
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
        final bool older = known != null && _orderOf(ride) != _Order.newer;
        _settle(older ? known : ride.keepingOriginOf(known));
      case RideActionQueued(:final String? idempotencyKey):
        state = state.copyWith(phase: RidePhase.queued, offline: true, clearFailure: true);
        _watch(idempotencyKey);
      case RideActionUnknown():
        state = state.copyWith(phase: RidePhase.uncertain, clearFailure: true);
      case RideActionRefused(:final RideFailure failure, :final String? traceId):
        state = state.copyWith(
          phase: RidePhase.refused,
          failure: failure,
          traceId: traceId,
          clearTraceId: traceId == null,
        );
    }
  }

  void _watch(String? idempotencyKey) {
    _stopWatching();
    if (idempotencyKey == null) return;
    _queuedKey = idempotencyKey;
    _queuedWatch = _gateway.queuedOutcomes(idempotencyKey).listen(_onQueuedOutcome);
  }

  void _stopWatching() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _queuedKey = null;
  }
}

/// Ordre d'une course reçue par rapport à celle déjà appliquée.
enum _Order { older, same, newer }

/// État du parcours de la course (de « Vers le passager » à « Course terminée »).
final NotifierProvider<RideController, RideState> rideControllerProvider =
    NotifierProvider<RideController, RideState>(RideController.new);
