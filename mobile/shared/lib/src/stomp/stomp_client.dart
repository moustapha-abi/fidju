import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:math' as math;

import 'package:flutter/foundation.dart' show kDebugMode;

import '../api/api_config.dart';
import '../session/session_state.dart';
import 'stomp_auth.dart';
import 'stomp_config.dart';
import 'stomp_frame.dart';
import 'stomp_transport.dart';

/// Phase de la connexion du [StompClient].
enum StompStatus {
  /// Jamais démarré.
  idle,

  /// Jeton ou connexion en cours d'obtention, `CONNECT` envoyé ou attendu.
  connecting,

  /// `CONNECTED` reçu et les abonnements envoyés.
  connected,

  /// Connexion perdue ou refusée : nouvelle tentative programmée.
  waiting,

  /// Arrêté, sans nouvelle tentative (voir [StompClient.stopReason]).
  stopped,
}

/// Pourquoi le client ne se reconnecte plus.
enum StompStopReason {
  /// [StompClient.stop] a été appelé.
  requested,

  /// Aucune session ouverte : pas de jeton à présenter.
  noSession,

  /// Renouvellement du jeton refusé, ou `UNAUTHENTICATED` après renouvellement :
  /// la session est terminée et l'utilisateur doit se reconnecter.
  sessionExpired,

  /// `ACCOUNT_DISABLED` : jetons supprimés, aucune reconnexion automatique.
  accountDisabled,

  /// Refus qu'un nouvel essai ne lève pas (`FORBIDDEN` répété, tablette
  /// révoquée ou non reconnue) : l'app suit alors par interrogation REST.
  refused,
}

/// Enveloppe commune des messages (`docs/api/websocket.md`, section 2).
class StompEnvelope {
  /// Crée une enveloppe.
  const StompEnvelope({
    required this.type,
    required this.messageId,
    required this.sentAt,
    required this.data,
  });

  /// Lit un corps JSON. Rend `null` si ce n'est pas une enveloppe valable
  /// (JSON illisible, `type` ou `messageId` absents).
  static StompEnvelope? tryParse(String body) {
    final Object? json;
    try {
      json = jsonDecode(body);
    } on FormatException {
      return null;
    }
    if (json is! Map<String, Object?>) return null;
    final Object? type = json['type'];
    final Object? messageId = json['messageId'];
    if (type is! String || type.isEmpty) return null;
    if (messageId is! String || messageId.isEmpty) return null;
    final Object? sentAt = json['sentAt'];
    return StompEnvelope(
      type: type,
      messageId: messageId,
      sentAt: sentAt is String ? DateTime.tryParse(sentAt) : null,
      data: json['data'],
    );
  }

  /// Type de message ; un client ignore un type qu'il ne connaît pas.
  final String type;

  /// Identifiant unique, pour écarter un doublon.
  final String messageId;

  /// Heure d'émission par le serveur (UTC), si elle est lisible.
  final DateTime? sentAt;

  /// Contenu propre au type.
  final Object? data;
}

/// Message reçu sur une destination.
class StompMessage {
  /// Crée un message.
  const StompMessage({required this.destination, required this.envelope});

  /// Destination de l'abonnement.
  final String destination;

  /// Enveloppe lue dans le corps.
  final StompEnvelope envelope;
}

/// Reçoit les messages d'un abonnement.
typedef StompMessageHandler = void Function(StompMessage message);

/// Abonnement à une destination, rendu par [StompClient.subscribe].
class StompSubscription {
  StompSubscription._(
    this.id,
    this.destination,
    this._handler,
    this._onRefused,
    this._onOptionalRefused,
  );

  /// Identifiant STOMP de l'abonnement (en-tête `id`).
  final String id;

  /// Destination suivie.
  final String destination;

  final StompMessageHandler _handler;

  /// Présent pour un abonnement « à l'essai » (`subscribe(onRefused:)`).
  final void Function()? _onRefused;

  /// Présent pour un abonnement facultatif (`subscribeOptional`) : appelé au refus.
  final void Function()? _onOptionalRefused;

  /// Vrai pour un abonnement facultatif : il ne survit pas à la connexion qui l'a vu naître.
  bool get _optional => _onOptionalRefused != null;

  /// Refus `FORBIDDEN` consécutifs attribués à cet abonnement.
  int _refused = 0;
  bool _active = true;

  /// Faux une fois l'abonnement résilié.
  bool get isActive => _active;
}

/// Client STOMP 1.2 minimal : il se connecte, s'abonne, lit les enveloppes et
/// se reconnecte seul. Il n'envoie jamais de trame `SEND` (les clients ne font
/// que des `SUBSCRIBE` et `UNSUBSCRIBE`, `docs/api/websocket.md`, section 1).
///
/// - `CONNECT` porte le jeton d'accès Keycloak en `Authorization: Bearer`.
///   Après `CONNECTED`, les abonnements enregistrés sont envoyés, puis l'état
///   passe à [StompStatus.connected] : c'est le moment de relire par REST
///   (section 5, étapes 4 et 5).
/// - Battements de cœur dans les deux sens ; le silence du serveur au-delà de
///   la tolérance vaut perte de connexion.
/// - Un `messageId` déjà vu est écarté, toutes destinations confondues.
/// - Reconnexion à délai croissant, plafonné, avec part aléatoire
///   ([StompConfig]). Les trames `ERROR` sont traitées selon la section 5,
///   étape 3 : `TOKEN_EXPIRED` et `UNAUTHENTICATED` (la première fois) par un
///   renouvellement du jeton puis une reconnexion ; `UNAUTHENTICATED` après un
///   renouvellement, ou échec du renouvellement : session terminée ;
///   `ACCOUNT_DISABLED` : compte désactivé, aucune reconnexion ; `FORBIDDEN`
///   répété : arrêt, sans effet sur la session ; `TABLET_REVOKED` et
///   `TABLET_IDENTITY_REQUIRED` : arrêt sans reconnexion et fin de session comme
///   le `403` REST de même code (`StompAuth.tabletRefused`) ; tout autre refus (`RATE_LIMITED`, erreur du
///   serveur) : nouvelle tentative avec le délai croissant.
///
/// Le client ne consigne rien : ni jeton, ni contenu de message.
class StompClient {
  /// Crée un client. [timers] et [random] sont remplaçables en test.
  StompClient({
    required this.url,
    required this._auth,
    required StompConnector connect,
    this._config = const StompConfig(),
    math.Random? random,
    Timer Function(Duration delay, void Function() callback)? timers,
    bool debug = kDebugMode,
  }) : _connector = connect,
       _random = random ?? math.Random(),
       _timers = timers ?? Timer.new {
    // Jamais de jeton en clair : `wss` seulement, `ws` en debug vers un hôte local.
    final bool secure = url.scheme == 'wss';
    final bool localDebug =
        debug && url.scheme == 'ws' && ApiConfig.localHosts.contains(url.host);
    if (!secure && !localDebug) {
      throw ArgumentError.value(url.scheme, 'url', 'Le WebSocket exige wss (ws en debug vers un hôte local).');
    }
  }

  /// Adresse du point de connexion (`wss://<hôte>/ws`).
  final Uri url;

  final StompAuth _auth;
  final StompConnector _connector;
  final StompConfig _config;
  final math.Random _random;
  final Timer Function(Duration delay, void Function() callback) _timers;

  final StreamController<StompStatus> _statuses = StreamController<StompStatus>.broadcast();
  final Map<String, StompSubscription> _subscriptions = <String, StompSubscription>{};
  final LinkedHashSet<String> _seen = LinkedHashSet<String>();

  StompStatus _status = StompStatus.idle;
  StompStopReason? _stopReason;
  bool _disposed = false;

  /// Change à chaque tentative et à chaque arrêt : une réponse tardive d'une
  /// tentative périmée est écartée.
  int _generation = 0;
  int _retries = 0;
  int _refusals = 0;
  int _nextSubscriptionId = 0;

  /// Le jeton vient d'être renouvelé après un refus : un nouveau
  /// `UNAUTHENTICATED` veut dire que la session est finie.
  bool _tokenRenewed = false;
  StompCredentials? _credentials;

  StompTransport? _transport;
  StreamSubscription<String>? _incomingSubscription;
  StompFrameDecoder _decoder = StompFrameDecoder();
  Timer? _retryTimer;
  Timer? _connectTimer;
  Timer? _stableTimer;

  /// Le prochain réveil de la reconnexion doit d'abord renouveler le jeton.
  bool _renewPending = false;

  /// Identifiants dont le serveur a refusé le jeton (`TOKEN_EXPIRED`, `UNAUTHENTICATED`) :
  /// ce jeton n'est plus jamais présenté, même après un arrêt et un redémarrage,
  /// tant qu'un renouvellement n'a pas changé la version des jetons.
  StompCredentials? _refusedCredentials;
  Timer? _heartbeatOutTimer;
  Timer? _heartbeatInTimer;
  Duration _heartbeatInInterval = Duration.zero;

  /// Phase actuelle.
  StompStatus get status => _status;

  /// Pourquoi le client est arrêté ; `null` tant qu'il tourne.
  StompStopReason? get stopReason => _stopReason;

  /// Changements de phase (flux multi-abonnés, sans valeur initiale).
  Stream<StompStatus> get statuses => _statuses.stream;

  /// Démarre la connexion. Sans effet si elle tourne déjà ; relance un client arrêté.
  void start() {
    if (_disposed) return;
    if (_status == StompStatus.connecting ||
        _status == StompStatus.connected ||
        _status == StompStatus.waiting) {
      return;
    }
    _stopReason = null;
    _retries = 0;
    _refusals = 0;
    _tokenRenewed = false;
    _renewPending = false;
    unawaited(_connect());
  }

  /// Ferme la connexion et ne se reconnecte plus. Les abonnements restent
  /// enregistrés : un nouveau [start] les renvoie.
  Future<void> stop() async {
    if (_status == StompStatus.stopped || _status == StompStatus.idle) {
      if (_status == StompStatus.idle) _stopReason = StompStopReason.requested;
      return;
    }
    _sendDisconnect();
    _halt(StompStopReason.requested);
  }

  /// Libère le client : arrêt, puis plus aucun événement.
  Future<void> dispose() async {
    if (_disposed) return;
    await stop();
    _disposed = true;
    await _statuses.close();
  }

  /// Abonne [handler] à [destination]. L'abonnement part tout de suite si la
  /// connexion est ouverte, sinon après le prochain `CONNECTED`.
  ///
  /// Avec [onRefused], l'abonnement est « à l'essai » (section 5, étape 8) : un `FORBIDDEN`
  /// reçu après `CONNECTED` lui est attribué, car les autres abonnements du client sont
  /// autorisés sans condition. Le client se reconnecte alors avec le délai croissant, sans
  /// compter ce refus parmi ceux qui arrêtent la session. Après
  /// [StompConfig.maxConsecutiveRefusals] refus consécutifs, l'abonnement est résilié, [onRefused]
  /// est appelé une fois et la reconnexion se fait sans lui ; les autres abonnements restent
  /// en direct. Un `FORBIDDEN` avant `CONNECTED` (refus du `CONNECT`) garde le traitement
  /// ordinaire. Le compte repart de zéro à chaque message reçu sur l'abonnement et après une
  /// connexion restée stable.
  StompSubscription subscribe(
    String destination,
    StompMessageHandler handler, {
    void Function()? onRefused,
  }) {
    final StompSubscription subscription = StompSubscription._(
      'sub-${_nextSubscriptionId++}',
      destination,
      handler,
      onRefused,
      null,
    );
    _subscriptions[subscription.id] = subscription;
    if (_status == StompStatus.connected) _sendSubscribe(subscription);
    return subscription;
  }

  /// Nombre de refus `FORBIDDEN` consécutifs après lequel une app cesse de réessayer
  /// une destination (réglage technique, [StompConfig.maxConsecutiveRefusals]).
  int get maxConsecutiveRefusals => _config.maxConsecutiveRefusals;

  /// Abonnement **facultatif**, pour une destination dont l'autorisation dépend de l'état
  /// d'une course (`docs/api/websocket.md`, sections 3.5 et 5 : position du chauffeur côté
  /// passager). Différences avec [subscribe] :
  ///
  /// - il part tout de suite, sur une connexion **ouverte** seulement ; sinon rien n'est
  ///   enregistré et la méthode rend `null` (l'appelant réessaie après la resynchronisation
  ///   de la prochaine connexion) ;
  /// - il ne survit pas à la connexion : à la perte de la connexion, il est résilié, et le
  ///   client ne le renvoie pas à `CONNECTED`. L'appelant se réabonne après avoir relu l'état
  ///   de la course (section 5, étapes 4 et 7) ;
  /// - un `FORBIDDEN` reçu après `CONNECTED` lui est attribué : il est résilié, [onRefused] est
  ///   appelé une fois, et le client se reconnecte avec le délai croissant (étape 8) sans
  ///   compter ce refus parmi ceux qui arrêtent la session. Le plafond de refus consécutifs
  ///   est tenu par l'appelant ([maxConsecutiveRefusals]).
  ///
  /// Les abonnements ordinaires, dont l'app chauffeur se sert seule, ne changent pas.
  StompSubscription? subscribeOptional(
    String destination,
    StompMessageHandler handler, {
    required void Function() onRefused,
  }) {
    if (_disposed || _status != StompStatus.connected) return null;
    final StompSubscription subscription = StompSubscription._(
      'sub-${_nextSubscriptionId++}',
      destination,
      handler,
      null,
      onRefused,
    );
    _subscriptions[subscription.id] = subscription;
    _sendSubscribe(subscription);
    return subscription;
  }

  /// Résilie [subscription] (trame `UNSUBSCRIBE` si la connexion est ouverte).
  void unsubscribe(StompSubscription subscription) {
    if (!subscription._active) return;
    subscription._active = false;
    _subscriptions.remove(subscription.id);
    if (_status == StompStatus.connected) {
      _write(StompFrame('UNSUBSCRIBE', headers: <String, String>{'id': subscription.id}));
    }
  }

  /// Retour du réseau signalé par le système : si une nouvelle tentative est
  /// en attente, elle part tout de suite.
  void reconnectNow() {
    if (_disposed || _status != StompStatus.waiting) return;
    _retryTimer?.cancel();
    _retryTimer = null;
    _retryNow();
  }

  /// Fin de l'attente : renouvelle le jeton si un refus l'exige, sinon se reconnecte.
  void _retryNow() {
    if (_renewPending) {
      _renewPending = false;
      _renewAndReconnect(_credentials);
    } else {
      unawaited(_connect());
    }
  }

  // --- connexion -----------------------------------------------------------

  Future<void> _connect() async {
    final int generation = ++_generation;
    _setStatus(StompStatus.connecting);
    final StompCredentials? credentials;
    try {
      credentials = await _auth.credentials();
    } on Object {
      if (generation == _generation) _scheduleRetry();
      return;
    }
    if (generation != _generation) return;
    if (credentials == null) {
      _halt(StompStopReason.noSession);
      return;
    }
    final String token = credentials.token;
    if (token.contains('\n') || token.contains('\r') || token.contains('\u0000')) {
      // Un jeton qui casserait la trame n'est jamais envoyé : un nouvel essai donnerait le même.
      _halt(StompStopReason.refused);
      return;
    }
    final StompCredentials? refused = _refusedCredentials;
    if (refused != null) {
      if (refused.epoch == credentials.epoch && refused.tokenVersion == credentials.tokenVersion) {
        // Même jeton que celui refusé : il est renouvelé avant tout `CONNECT`.
        _credentials = refused;
        unawaited(_renew(generation, refused));
        return;
      }
      _refusedCredentials = null;
    }
    _credentials = credentials;
    final StompTransport transport;
    Future<StompTransport>? opening;
    try {
      opening = _connector(url);
      transport = await opening.timeout(_config.connectTimeout);
    } on Object {
      // Un canal rendu après le délai (futur abandonné) est fermé, jamais gardé ouvert.
      if (opening != null) {
        unawaited(opening.then<void>(_closeQuietly, onError: (Object _) {}));
      }
      if (generation == _generation) _scheduleRetry();
      return;
    }
    if (generation != _generation) {
      unawaited(_closeQuietly(transport));
      return;
    }
    _transport = transport;
    _decoder = StompFrameDecoder(maxBufferLength: _config.maxFrameLength);
    _incomingSubscription = transport.incoming.listen(
      (String data) => _onData(generation, data),
      onError: (Object _) => _onClosed(generation),
      onDone: () => _onClosed(generation),
      cancelOnError: true,
    );
    _write(
      StompFrame(
        'CONNECT',
        headers: <String, String>{
          'accept-version': '1.2',
          'host': _config.host,
          'Authorization': 'Bearer ${credentials.token}',
          'heart-beat':
              '${_config.heartbeatOutgoing.inMilliseconds},${_config.heartbeatIncoming.inMilliseconds}',
        },
      ),
    );
    _connectTimer = _timers(_config.connectTimeout, () {
      if (generation == _generation && _status == StompStatus.connecting) _onClosed(generation);
    });
  }

  void _onData(int generation, String data) {
    if (generation != _generation) return;
    // Tout octet reçu, battement de cœur compris, prouve que le serveur répond.
    _armIncomingWatchdog(generation);
    final List<StompFrame> frames = _decoder.add(data);
    if (_decoder.overflowed) {
      _onClosed(generation);
      return;
    }
    for (final StompFrame frame in frames) {
      if (generation != _generation) return;
      _onFrame(generation, frame);
    }
  }

  void _onFrame(int generation, StompFrame frame) {
    switch (frame.command) {
      case 'CONNECTED':
        _onConnected(generation, frame);
      case 'MESSAGE':
        _onMessage(frame);
      case 'ERROR':
        _onError(frame.headers['message']);
      default:
        // `RECEIPT` et commandes inconnues : sans effet.
        break;
    }
  }

  void _onConnected(int generation, StompFrame frame) {
    if (_status != StompStatus.connecting) return;
    _connectTimer?.cancel();
    _connectTimer = null;
    _tokenRenewed = false;
    // Le délai de reconnexion ne repart de zéro qu'après une session restée ouverte.
    _stableTimer = _timers(_config.stableConnection, () {
      if (generation != _generation || _status != StompStatus.connected) return;
      _retries = 0;
      for (final StompSubscription s in _subscriptions.values) {
        s._refused = 0;
      }
    });
    for (final StompSubscription subscription in _subscriptions.values.toList()) {
      _sendSubscribe(subscription);
    }
    _setStatus(StompStatus.connected);
    _startHeartbeats(generation, frame.headers['heart-beat']);
  }

  void _onMessage(StompFrame frame) {
    final StompSubscription? subscription = _subscriptions[frame.headers['subscription']];
    if (subscription == null) return;
    final StompEnvelope? envelope = StompEnvelope.tryParse(frame.body);
    if (envelope == null) return;
    // Un message reçu : la destination est bien ouverte, le compte de refus repart de zéro.
    _refusals = 0;
    subscription._refused = 0;
    if (!_remember(envelope.messageId)) return;
    try {
      subscription._handler(
        StompMessage(destination: subscription.destination, envelope: envelope),
      );
    } on Object catch (error, stackTrace) {
      // Une erreur du récepteur ne coupe pas la connexion : elle est remontée
      // à la zone, comme toute erreur non rattrapée.
      Zone.current.handleUncaughtError(error, stackTrace);
    }
  }

  /// Retient [messageId]. Faux si le message a déjà été traité.
  bool _remember(String messageId) {
    if (!_seen.add(messageId)) return false;
    while (_seen.length > _config.dedupeCapacity) {
      _seen.remove(_seen.first);
    }
    return true;
  }

  // --- trames ERROR (section 5, étape 3) -------------------------------------

  void _onError(String? code) {
    final StompCredentials? used = _credentials;
    switch (code) {
      case 'TOKEN_EXPIRED':
        _renewOrWait(used);
      case 'UNAUTHENTICATED':
        if (_tokenRenewed) {
          _halt(StompStopReason.sessionExpired);
          if (used != null) unawaited(_runAuth(() => _auth.sessionRefused(used)));
        } else {
          _renewOrWait(used);
        }
      case 'ACCOUNT_DISABLED':
        _halt(StompStopReason.accountDisabled);
        if (used != null) unawaited(_runAuth(() => _auth.accountDisabled(used)));
      case 'TABLET_REVOKED':
        _haltTablet(used, SessionEndReason.tabletRevoked);
      case 'TABLET_IDENTITY_REQUIRED':
        _haltTablet(used, SessionEndReason.tabletIdentityRequired);
      case 'FORBIDDEN':
        if (_refuseOptionalSubscriptions()) return;
        if (_refuseTrialSubscription()) return;
        _refusals++;
        if (_refusals >= _config.maxConsecutiveRefusals) {
          _halt(StompStopReason.refused);
        } else {
          _scheduleRetry();
        }
      default:
        // `RATE_LIMITED`, erreur du serveur ou code inconnu : délai croissant.
        _scheduleRetry();
    }
  }

  /// `FORBIDDEN` reçu après `CONNECTED` alors qu'un abonnement facultatif est ouvert : le refus
  /// lui est attribué. Il est résilié, son [StompSubscription._onOptionalRefused] est appelé,
  /// et la session reprend avec le délai croissant. Faux sans abonnement facultatif.
  bool _refuseOptionalSubscriptions() {
    if (_status != StompStatus.connected) return false;
    final List<void Function()> callbacks = <void Function()>[
      for (final StompSubscription s in _subscriptions.values)
        if (s._optional) s._onOptionalRefused!,
    ];
    if (callbacks.isEmpty) return false;
    // La reprise résilie les abonnements facultatifs (voir `_closeTransport`).
    _scheduleRetry();
    for (final void Function() callback in callbacks) {
      try {
        callback();
      } on Object catch (error, stackTrace) {
        Zone.current.handleUncaughtError(error, stackTrace);
      }
    }
    return true;
  }

  /// `FORBIDDEN` reçu après `CONNECTED` alors qu'un abonnement à l'essai est ouvert : le refus
  /// lui est attribué (les autres abonnements sont autorisés sans condition). Faux avant
  /// `CONNECTED` (refus du `CONNECT`) ou sans abonnement à l'essai : traitement ordinaire.
  bool _refuseTrialSubscription() {
    if (_status != StompStatus.connected) return false;
    final List<StompSubscription> trials = _subscriptions.values
        .where((StompSubscription s) => s._onRefused != null)
        .toList();
    if (trials.isEmpty) return false;
    final List<void Function()> dropped = <void Function()>[];
    for (final StompSubscription trial in trials) {
      trial._refused++;
      if (trial._refused >= _config.maxConsecutiveRefusals) {
        trial._active = false;
        _subscriptions.remove(trial.id);
        dropped.add(trial._onRefused!);
      }
    }
    _scheduleRetry();
    for (final void Function() callback in dropped) {
      try {
        callback();
      } on Object catch (error, stackTrace) {
        Zone.current.handleUncaughtError(error, stackTrace);
      }
    }
    return true;
  }

  /// Refus du téléphone (`TABLET_REVOKED`, `TABLET_IDENTITY_REQUIRED`) : arrêt sans
  /// reconnexion, et même fin de session qu'un `403` REST de même code. Valable pour
  /// toute la session : jamais rattaché à une course.
  void _haltTablet(StompCredentials? used, SessionEndReason reason) {
    _halt(StompStopReason.refused);
    if (used != null) unawaited(_runAuth(() => _auth.tabletRefused(used, reason)));
  }

  /// Renouvelle tout de suite pour un premier refus ; si un renouvellement vient
  /// d'avoir lieu sans session stable depuis (refus répétés), attend d'abord le
  /// délai croissant pour ne pas enchaîner renouvellement et `CONNECT` en boucle.
  void _renewOrWait(StompCredentials? used) {
    // Ce jeton est refusé, quelle que soit la branche : jamais représenté.
    if (used != null) _refusedCredentials = used;
    if (_retries > 0) {
      _renewPending = true;
      _scheduleRetry();
    } else {
      _renewAndReconnect(used);
    }
  }

  void _renewAndReconnect(StompCredentials? used) {
    if (used != null) _refusedCredentials = used;
    _closeTransport();
    final int renewing = ++_generation;
    _setStatus(StompStatus.connecting);
    unawaited(_renew(renewing, used));
  }

  Future<void> _renew(int generation, StompCredentials? used) async {
    if (used == null) {
      _halt(StompStopReason.noSession);
      return;
    }
    final bool renewed;
    try {
      renewed = await _auth.renew(used);
    } on Object {
      // Panne passagère (réseau, serveur d'identité) : la prochaine tentative
      // renouvelle d'abord, elle ne présente jamais le jeton refusé.
      if (generation == _generation) {
        _renewPending = true;
        _scheduleRetry();
      }
      return;
    }
    if (generation != _generation) return;
    if (!renewed) {
      _halt(StompStopReason.sessionExpired);
      return;
    }
    _tokenRenewed = true;
    _refusedCredentials = null;
    _retries++;
    unawaited(_connect());
  }

  Future<void> _runAuth(Future<void> Function() action) async {
    try {
      await action();
    } on Object {
      // La session a déjà changé ou le stockage est indisponible : rien à défaire ici.
    }
  }

  // --- perte, attente, arrêt --------------------------------------------------

  void _onClosed(int generation) {
    if (generation != _generation) return;
    if (_status == StompStatus.stopped || _disposed) return;
    _scheduleRetry();
  }

  void _scheduleRetry() {
    _closeTransport();
    final int generation = ++_generation;
    final Duration delay = _retryDelay(_retries);
    _retries++;
    _setStatus(StompStatus.waiting);
    _retryTimer = _timers(delay, () {
      if (generation != _generation) return;
      _retryTimer = null;
      _retryNow();
    });
  }

  /// Délai avant la tentative numéro [retries] (0 pour la première) : il double
  /// à chaque échec jusqu'au plafond, puis une part aléatoire en est retranchée.
  Duration _retryDelay(int retries) {
    final double doubled =
        _config.initialRetryDelay.inMilliseconds * math.pow(2, math.min(retries, 20)).toDouble();
    final double capped = math.min(doubled, _config.maxRetryDelay.inMilliseconds.toDouble());
    final double jitter = _config.retryJitter.clamp(0.0, 1.0).toDouble();
    final double delay = capped * (1 - jitter * _random.nextDouble());
    return Duration(milliseconds: math.max(1, delay.round()));
  }

  void _halt(StompStopReason reason) {
    _generation++;
    _closeTransport();
    _retryTimer?.cancel();
    _retryTimer = null;
    _renewPending = false;
    _stopReason = reason;
    _setStatus(StompStatus.stopped);
  }

  void _sendDisconnect() {
    if (_transport == null || _status != StompStatus.connected) return;
    _write(const StompFrame('DISCONNECT'));
  }

  /// Ferme le canal et les minuteurs de la connexion en cours (pas celui de la
  /// nouvelle tentative).
  void _closeTransport() {
    // Un abonnement facultatif appartient à la connexion qui se ferme.
    for (final StompSubscription s in _subscriptions.values.toList()) {
      if (!s._optional) continue;
      s._active = false;
      _subscriptions.remove(s.id);
    }
    _connectTimer?.cancel();
    _connectTimer = null;
    _stableTimer?.cancel();
    _stableTimer = null;
    _heartbeatOutTimer?.cancel();
    _heartbeatOutTimer = null;
    _heartbeatInTimer?.cancel();
    _heartbeatInTimer = null;
    final StreamSubscription<String>? subscription = _incomingSubscription;
    _incomingSubscription = null;
    if (subscription != null) unawaited(subscription.cancel());
    final StompTransport? transport = _transport;
    _transport = null;
    if (transport != null) unawaited(_closeQuietly(transport));
  }

  Future<void> _closeQuietly(StompTransport transport) async {
    try {
      await transport.close();
    } on Object {
      // Déjà fermé ou en panne : rien à faire.
    }
  }

  // --- battements de cœur -----------------------------------------------------

  void _startHeartbeats(int generation, String? header) {
    int serverOutgoing = 0;
    int serverIncoming = 0;
    final List<String> parts = (header ?? '').split(',');
    if (parts.length == 2) {
      serverOutgoing = int.tryParse(parts[0].trim()) ?? 0;
      serverIncoming = int.tryParse(parts[1].trim()) ?? 0;
    }
    final int ours = _config.heartbeatOutgoing.inMilliseconds;
    final int wanted = _config.heartbeatIncoming.inMilliseconds;
    // STOMP 1.2 : un sens est actif si les deux côtés le veulent, au plus lent des deux.
    final int outgoing = (ours == 0 || serverIncoming == 0) ? 0 : math.max(ours, serverIncoming);
    final int incoming = (wanted == 0 || serverOutgoing == 0) ? 0 : math.max(wanted, serverOutgoing);
    if (outgoing > 0) _scheduleBeat(generation, Duration(milliseconds: outgoing));
    _heartbeatInInterval = Duration(milliseconds: incoming);
    _armIncomingWatchdog(generation);
  }

  void _scheduleBeat(int generation, Duration interval) {
    _heartbeatOutTimer = _timers(interval, () {
      if (generation != _generation || _status != StompStatus.connected) return;
      _transport?.send('\n');
      _scheduleBeat(generation, interval);
    });
  }

  void _armIncomingWatchdog(int generation) {
    _heartbeatInTimer?.cancel();
    _heartbeatInTimer = null;
    if (_heartbeatInInterval == Duration.zero || _status != StompStatus.connected) return;
    _heartbeatInTimer = _timers(_heartbeatInInterval * _config.heartbeatTolerance, () {
      _onClosed(generation);
    });
  }

  // --- écriture ---------------------------------------------------------------

  void _sendSubscribe(StompSubscription subscription) {
    _write(
      StompFrame(
        'SUBSCRIBE',
        headers: <String, String>{
          'id': subscription.id,
          'destination': subscription.destination,
          'ack': 'auto',
        },
      ),
    );
  }

  void _write(StompFrame frame) {
    try {
      _transport?.send(frame.encode());
    } on Object {
      // Canal déjà fermé : la fin du flux entrant déclenche la reconnexion.
    }
  }

  void _setStatus(StompStatus next) {
    if (_status == next) return;
    _status = next;
    if (!_disposed && !_statuses.isClosed) _statuses.add(next);
  }
}
