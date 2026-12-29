import 'dart:async';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';

import 'location_updates.dart';
import 'position_store.dart';
import 'tracking_gateway.dart';
import 'tracking_models.dart';

/// Ce que le suivi lit de l'app à chaque pas : le chauffeur connecté, son service
/// ouvert et la course en cours.
class TrackingInputs {
  const TrackingInputs({this.userId, this.shiftId, this.onRide = false});

  /// Chauffeur de la session ouverte, `null` sans session.
  final String? userId;

  /// Service ouvert (accepté par le cœur et pas encore fermé), `null` sinon.
  final String? shiftId;

  /// Vrai pendant une course (`EN_COURSE`) : la cadence en course s'applique.
  final bool onRide;
}

/// Mesure, garde et envoie les positions du téléphone pendant le service (L1-TRK-01,
/// partie mobile 1).
///
/// Règles :
/// - **aucune mesure sans service ouvert**, à aucune heure (ADR 0065, décision 1) ;
/// - **aucune mesure ni envoi sans cadence** reçue du cœur : ni cadence, ni taille de
///   lot n'est jamais inventée (`reportingIntervals` et `maxBatchSize` absents ou
///   `null` tant que les paramètres n'ont jamais été saisis) ;
/// - mesure à la cadence « en service » au repos et « en course » pendant une course ;
/// - entre deux mesures, le GPS reste actif ([LocationUpdates]) **seulement** pendant un
///   service ouvert, avec une cadence, l'app au premier plan ; il est arrêté au plus tard au
///   pas qui suit la fin de l'une de ces conditions (issue #884) ;
/// - **aucune mesure en arrière-plan** ([onBackground]) ; les envois en attente continuent ;
/// - chaque point est gardé dans la file locale ([PositionStore]) puis envoyé en
///   lots d'au plus `maxBatchSize` points, chacun sous sa `Idempotency-Key` ; le même
///   lot renvoyé garde sa clé, un lot redécoupé en prend de nouvelles ;
/// - la file se vide aussi après la fermeture du service (rattrapage), sous la
///   session du chauffeur qui a mesuré les points ;
/// - la configuration est relue au premier pas de chaque session, à intervalle
///   régulier, et après un `422 POSITION_BATCH_TOO_LARGE` ; les cadences d'une
///   réponse d'envoi la remplacent aussitôt.
///
/// Aucun minuteur ici : [tick] est appelé par `TrackingRunner` ou par les tests, avec
/// une horloge injectée. N'écrit aucun journal et n'affiche rien.
class PositionTracker {
  PositionTracker({
    required this._store,
    required this._gateway,
    required this._location,
    required this._inputs,
    required this._now,
    required this.configRefreshInterval,
    required this.baseBackoff,
    required this.maxBackoff,
    required this.maxAge,
    this.keepOtherAccountsPoints = false,
    this.onShiftPeriodRefused,
    this.positionTimeLimit = const Duration(seconds: 10),
    String Function()? newKey,
  }) : _newKey = newKey ?? IdempotencyKey.generate;

  final PositionStore _store;
  final TrackingGateway _gateway;
  final LocationReader _location;
  final TrackingInputs Function() _inputs;
  final DateTime Function() _now;
  final String Function() _newKey;

  /// Intervalle entre deux relectures de la configuration (paramètre de l'app).
  final Duration configRefreshInterval;

  /// Attente avant le deuxième essai d'un envoi ou d'une lecture, doublée à chaque échec.
  final Duration baseBackoff;

  /// Plafond de l'attente croissante.
  final Duration maxBackoff;

  /// Âge maximal d'un point en file (`OutboxConfig.maxAge`, ADR 0014, point 7) : au-delà,
  /// il est supprimé sans envoi, avec ou sans session.
  final Duration maxAge;

  /// Choix ouvert C1 (option A appliquée en attendant le product owner) : à la connexion
  /// d'un autre compte, les points du compte précédent sont supprimés. Mettre `true`
  /// pour les garder jusqu'à l'âge maximal.
  final bool keepOtherAccountsPoints;

  /// Appelé avec le service quand le cœur rejette des points de ce service pour
  /// `OUTSIDE_SHIFT_PERIOD` alors que l'app le tient encore pour ouvert (même chauffeur, même
  /// service) : le service a pu être fermé ailleurs. Le suivi n'en déduit rien lui-même ; l'app
  /// relit le service. Jamais appelé pour un autre chauffeur, un service que l'app ne tient plus
  /// pour ouvert ou un lot sans point rejeté pour ce motif.
  final void Function(String shiftId)? onShiftPeriodRefused;

  /// Délai technique d'une lecture de position (pas une règle métier).
  final Duration positionTimeLimit;

  TrackingStatus _currentStatus = TrackingStatus.noSession;
  final StreamController<TrackingStatus> _statusChanges = StreamController<TrackingStatus>.broadcast();
  TrackingConfig? _config;
  String? _userId;
  String? _shiftId;
  String? _purgedFor;
  bool _revoked = false;
  bool _background = false;
  bool _askedAccess = false;
  bool _measuring = false;
  bool _networking = false;
  DateTime? _lastMeasureAt;
  DateTime? _lastRecordedAt;
  DateTime? _configNotBefore;
  DateTime? _sendNotBefore;
  int _configFailures = 0;
  int _sendFailures = 0;

  /// État du suivi. L'écran « Disponible » n'en lit que les états de position
  /// (autorisation refusée, localisation coupée, position introuvable).
  TrackingStatus get status => _currentStatus;

  /// Changements d'état, un événement par changement réel (jamais de répétition).
  Stream<TrackingStatus> get statusChanges => _statusChanges.stream;

  TrackingStatus get _status => _currentStatus;

  set _status(TrackingStatus value) {
    if (value == _currentStatus) return;
    _currentStatus = value;
    if (!_statusChanges.isClosed) _statusChanges.add(value);
  }

  /// « Réessayer la position » : une lecture immédiate par appui, seulement pendant un
  /// service ouvert avec une cadence reçue du cœur ; la cadence reprend ensuite de ce
  /// point ; aucune autre mesure, aucun autre envoi. C'est un pas ordinaire ([tick])
  /// dont l'attente est levée. Sans effet si une lecture est déjà en cours (son
  /// résultat arrive de lui-même).
  Future<void> retryPosition() async {
    if (_measuring) return;
    _lastMeasureAt = null;
    await tick();
  }

  /// Suivi continu du lecteur, `null` s'il ne sait lire que ponctuellement.
  LocationUpdates? get _updates => switch (_location) {
    final LocationUpdates updates => updates,
    _ => null,
  };

  /// L'app quitte le premier plan (autre app, appel, écran éteint) : le GPS est arrêté tout
  /// de suite et plus rien n'est mesuré jusqu'à [onForeground].
  void onBackground() {
    _background = true;
    _updates?.stopUpdates();
  }

  /// L'app revient au premier plan : la mesure reprend au prochain pas, à sa cadence.
  void onForeground() => _background = false;

  /// Vrai si une mesure est permise maintenant : le GPS ne reste actif que dans ce cas.
  bool _mayMeasure() {
    if (_background || _revoked || _config?.intervals == null) return false;
    final TrackingInputs input = _inputs();
    return input.userId != null && input.userId == _userId && input.shiftId != null;
  }

  /// Arrête le suivi continu dès qu'une mesure n'est plus permise, même pendant une lecture.
  void _stopUpdatesIfIdle() {
    bool allowed = false;
    try {
      allowed = _mayMeasure();
    } on Object {
      // Entrées illisibles : dans le doute, le GPS est arrêté.
    }
    if (!allowed) _updates?.stopUpdates();
  }

  /// Arrête le suivi continu et la diffusion des changements d'état.
  Future<void> dispose() {
    _updates?.stopUpdates();
    return _statusChanges.close();
  }

  /// Dernière configuration lue, `null` tant qu'aucune lecture n'a abouti.
  TrackingConfig? get config => _config;

  /// Un pas : mesure si c'est le moment, puis relit la configuration si c'est le moment
  /// et envoie les lots en attente. Ne lève jamais : une panne de la base locale, du
  /// réseau ou du socle laisse les points où ils sont, le pas suivant reprend.
  ///
  /// Deux protections indépendantes : la mesure ne tient que le temps de la mesure, le
  /// réseau (lecture de configuration et envoi) tient le temps de l'appel. Un envoi lent
  /// continue donc sans empêcher les mesures suivantes, et n'est jamais doublé.
  Future<void> tick() async {
    _stopUpdatesIfIdle();
    if (_measuring) return;
    _measuring = true;
    String? userId;
    try {
      userId = await _step();
    } on Object {
      // Rien n'est perdu : les points déjà gardés restent dans la file.
    } finally {
      _measuring = false;
    }
    if (userId != null) await _network(userId);
  }

  /// Retour du réseau : les attentes croissantes sont levées, le prochain pas renvoie.
  void onNetworkRestored() {
    _sendNotBefore = null;
    _sendFailures = 0;
    if (_config == null) _configNotBefore = null;
  }

  /// Purge, puis mesure. Rend le chauffeur pour qui le réseau peut travailler ensuite,
  /// `null` s'il n'y a rien à envoyer à ce pas (pas de session, tablette révoquée).
  Future<String?> _step() async {
    final TrackingInputs input = _inputs();
    // Âge maximal : à chaque pas, tous comptes, avec ou sans session, même révoquée.
    await _store.removeOlderThan(_now().toUtc().subtract(maxAge));
    if (input.userId != _userId) _resetFor(input.userId);
    final String? userId = input.userId;
    if (userId != null && _purgedFor != userId) {
      // Un autre compte se connecte : les points du précédent ne lui sont jamais attribués.
      if (!keepOtherAccountsPoints) await _store.removeNotOwnedBy(userId);
      _purgedFor = userId;
    }
    if (userId == null) {
      _status = TrackingStatus.noSession;
      return null;
    }
    if (_revoked) {
      _status = TrackingStatus.tabletRevoked;
      return null;
    }
    // Sans cadence connue, la mesure attend la configuration ; avec une cadence connue,
    // la relecture se fait côté réseau, sans retarder la mesure.
    if (_config?.intervals == null && _configDue()) await _readConfigAlone();
    if (_revoked) {
      _status = TrackingStatus.tabletRevoked;
      return null;
    }
    // L'attente a pu durer : les entrées sont relues, celles du début du pas sont périmées.
    final TrackingInputs fresh = _inputs();
    if (fresh.userId != userId) return null;
    await _measure(fresh, userId);
    return userId;
  }

  /// Lecture de la configuration (si c'est le moment) puis envoi des lots, au plus un
  /// travail réseau à la fois.
  Future<void> _network(String userId) async {
    if (_networking) return;
    _networking = true;
    try {
      if (_configDue()) await _readConfig();
      if (_revoked) {
        _status = TrackingStatus.tabletRevoked;
        return;
      }
      await _send(userId);
    } on Object {
      // Rien n'est perdu : les points déjà gardés restent dans la file.
    } finally {
      _networking = false;
    }
  }

  /// Lecture de la configuration seule, sous la protection du réseau ; sans effet si un
  /// travail réseau est déjà en cours.
  Future<void> _readConfigAlone() async {
    if (_networking) return;
    _networking = true;
    try {
      await _readConfig();
    } finally {
      _networking = false;
    }
  }

  void _resetFor(String? userId) {
    _userId = userId;
    _purgedFor = null;
    _shiftId = null;
    _config = null;
    _revoked = false;
    _lastMeasureAt = null;
    _configNotBefore = null;
    _sendNotBefore = null;
    _configFailures = 0;
    _sendFailures = 0;
  }

  bool _configDue() {
    final DateTime? notBefore = _configNotBefore;
    return notBefore == null || !_now().isBefore(notBefore);
  }

  Future<void> _readConfig() async {
    final String? owner = _userId;
    try {
      final TrackingConfig loaded = await _gateway.loadConfig();
      // Le chauffeur a changé pendant l'attente : la réponse n'est pas pour le nouveau.
      if (_userId != owner) return;
      _config = loaded;
      _configFailures = 0;
      _configNotBefore = _now().add(configRefreshInterval);
    } on Object catch (error) {
      if (_userId != owner) return;
      if (error is ApiProblem && _isRevocation(error.code)) {
        _revoked = true;
        return;
      }
      // La configuration déjà connue reste en vigueur ; nouvel essai après une attente croissante.
      _configFailures++;
      _configNotBefore = _now().add(_backoff(_configFailures));
    }
  }

  bool _isRevocation(String? code) => code == 'TABLET_REVOKED' || code == 'TABLET_IDENTITY_REQUIRED';

  Future<void> _measure(TrackingInputs input, String userId) async {
    final String? shiftId = input.shiftId;
    if (shiftId == null) {
      _shiftId = null;
      _status = TrackingStatus.noShift;
      return;
    }
    if (shiftId != _shiftId) {
      _shiftId = shiftId;
      _lastMeasureAt = null;
    }
    final ReportingIntervals? intervals = _config?.intervals;
    if (intervals == null) {
      _status = TrackingStatus.noIntervals;
      return;
    }
    if (_status == TrackingStatus.noShift || _status == TrackingStatus.noIntervals || _status == TrackingStatus.noSession) {
      _status = TrackingStatus.measuring;
    }
    if (_background) return;
    final DateTime now = _now();
    final DateTime? last = _lastMeasureAt;
    final Duration interval = input.onRide ? intervals.onRide : intervals.idle;
    if (last != null && now.difference(last) < interval) return;
    _lastMeasureAt = now;

    LocationAccess access = await _location.checkAccess();
    if (access == LocationAccess.notGranted && !_askedAccess) {
      // Une seule demande au système par lancement de l'app ; le refus n'ouvre aucun écran de l'app.
      _askedAccess = true;
      access = await _location.requestAccess();
    }
    if (access != LocationAccess.granted) {
      _updates?.stopUpdates();
      _status = TrackingStatus.locationDenied;
      return;
    }
    // Les attentes ci-dessus ont pu durer : plus de lecture si le service est fermé ou le compte changé.
    if (!_mayKeep(userId, shiftId)) return;
    final LocationFix fix;
    try {
      _updates?.startUpdates();
      fix = await _location.read(timeLimit: positionTimeLimit);
    } on LocationReadException catch (error) {
      // Lecture interrompue (service fermé, révocation, arrière-plan…) : pas un problème de GPS.
      if (!_mayKeep(userId, shiftId)) return;
      _status = switch (error.failure) {
        LocationFailure.denied => TrackingStatus.locationDenied,
        LocationFailure.serviceDisabled => TrackingStatus.locationServiceDisabled,
        LocationFailure.timeout || LocationFailure.unknown => TrackingStatus.locationUnavailable,
      };
      return;
    }
    // Le service a pu se fermer pendant la lecture : aucun point n'est gardé hors service ouvert.
    if (!_mayKeep(userId, shiftId)) return;
    // Heure de la mesure : à la milliseconde, strictement croissante (un point par `recordedAt`).
    // Heure de la mesure GPS si le lecteur la donne (jamais dans le futur), sinon l'horloge.
    final int nowMs = _now().millisecondsSinceEpoch;
    final int measuredMs = fix.measuredAt?.millisecondsSinceEpoch ?? nowMs;
    final DateTime recordedAt = DateTime.fromMillisecondsSinceEpoch(math.min(measuredMs, nowMs), isUtc: true);
    final DateTime? previous = _lastRecordedAt;
    if (previous != null && !recordedAt.isAfter(previous)) return;
    _lastRecordedAt = recordedAt;
    await _store.add(
      StoredPosition(
        userId: userId,
        shiftId: shiftId,
        recordedAt: recordedAt,
        latitude: fix.latitude,
        longitude: fix.longitude,
      ),
    );
    _status = TrackingStatus.measuring;
  }

  /// Vrai si la mesure commencée pour ce chauffeur et ce service est encore permise : rien n'est lu
  /// ni gardé après une révocation, une cadence effacée ou un passage en arrière-plan.
  bool _mayKeep(String userId, String shiftId) => _mayMeasure() && _sameService(userId, shiftId);

  /// Vrai si les entrées actuelles sont encore celles de la mesure : même chauffeur, même service ouvert.
  bool _sameService(String userId, String shiftId) {
    final TrackingInputs current = _inputs();
    return current.userId == userId && current.shiftId == shiftId;
  }

  Future<void> _send(String userId) async {
    while (true) {
      if (_revoked || _inputs().userId != userId) return;
      final TrackingConfig? config = _config;
      final int? maxBatchSize = config?.maxBatchSize;
      // Sans cadence ni taille de lot, rien ne part : aucune valeur n'est inventée.
      if (config?.intervals == null || maxBatchSize == null) return;
      final DateTime? notBefore = _sendNotBefore;
      if (notBefore != null && _now().isBefore(notBefore)) return;
      final _Lot? lot = await _nextLot(userId, maxBatchSize);
      if (lot == null) return;
      final PositionBatchOutcome outcome = await _gateway.submit(
        userId: userId,
        shiftId: lot.shiftId,
        points: lot.points,
        idempotencyKey: lot.key,
      );
      if (!await _apply(userId, lot, outcome)) return;
    }
  }

  /// Prochain lot : celui déjà formé (même clé) s'il tient dans la taille actuelle,
  /// sinon un lot neuf des plus anciens points d'un même service.
  Future<_Lot?> _nextLot(String userId, int maxBatchSize) async {
    final StoredPosition? first = await _store.oldest(userId);
    if (first == null) return null;
    final String? existingKey = first.batchKey;
    if (existingKey != null) {
      final List<StoredPosition> keyed = await _store.keyed(existingKey);
      if (keyed.isNotEmpty && keyed.length <= maxBatchSize) {
        return _Lot(existingKey, first.shiftId, keyed);
      }
      // Lot devenu trop grand : redécoupé, sous de nouvelles clés.
      await _store.clearKeys(_ids(keyed));
    }
    final List<StoredPosition> points = await _store.unkeyedForShift(userId, first.shiftId, limit: maxBatchSize);
    if (points.isEmpty) return null;
    final String key = _newKey();
    await _store.assignKey(_ids(points), key);
    return _Lot(key, first.shiftId, points);
  }

  Iterable<int> _ids(List<StoredPosition> points) => <int>[
    for (final StoredPosition point in points)
      if (point.id != null) point.id!,
  ];

  /// Applique le résultat d'un lot. Rend vrai s'il reste à envoyer sans attendre.
  Future<bool> _apply(String userId, _Lot lot, PositionBatchOutcome outcome) async {
    switch (outcome) {
      case BatchAccepted(
        :final bool carriesIntervals,
        :final ReportingIntervals? intervals,
        :final List<RejectedPosition> rejected,
      ):
        // Enregistrés, doublons et points rejetés quittent tous la file : un renvoi
        // ne changerait rien (`OUTSIDE_SHIFT_PERIOD`, `BEFORE_TABLET_ASSOCIATION`…).
        await _store.remove(_ids(lot.points));
        if (carriesIntervals) _config = _config?.withIntervals(intervals);
        _sendFailures = 0;
        _sendNotBefore = null;
        // Un point hors de la période d'un service que l'app tient pour ouvert : il a pu être
        // fermé ailleurs. Une alerte par lot, seulement si c'est toujours le service mesuré du
        // même chauffeur (la réponse d'un chauffeur précédent n'est jamais suivie d'effet).
        if (rejected.any((RejectedPosition point) => point.isOutsideShiftPeriod) &&
            _sameService(userId, lot.shiftId)) {
          onShiftPeriodRefused?.call(lot.shiftId);
        }
        return true;
      case BatchTooLarge():
        await _store.clearKeys(_ids(lot.points));
        await _readConfig();
        final int? size = _config?.maxBatchSize;
        if (_revoked || size == null || size >= lot.points.length) {
          // La configuration ne demande pas de lots plus petits : pas de boucle.
          _scheduleRetry(null);
          return false;
        }
        return true;
      case BatchRevoked():
        _revoked = true;
        _status = TrackingStatus.tabletRevoked;
        return false;
      case BatchNotFound():
      case BatchMalformed():
        await _store.remove(_ids(lot.points));
        return true;
      case BatchAuthRequired():
        _scheduleRetry(null);
        return false;
      case BatchRetry(:final Duration? retryAfter, :final bool freshKey):
        if (freshKey) await _store.clearKeys(_ids(lot.points));
        _scheduleRetry(retryAfter);
        return false;
    }
  }

  void _scheduleRetry(Duration? requested) {
    _sendFailures++;
    _sendNotBefore = _now().add(requested ?? _backoff(_sendFailures));
  }

  /// Attente croissante : base, doublée à chaque échec, plafonnée.
  Duration _backoff(int failures) {
    final int factor = 1 << math.min(failures - 1, 20);
    final Duration wait = baseBackoff * factor;
    return wait > maxBackoff ? maxBackoff : wait;
  }
}

/// Lot formé : clé d'idempotence, service et points.
class _Lot {
  const _Lot(this.key, this.shiftId, this.points);

  final String key;
  final String shiftId;
  final List<StoredPosition> points;
}
