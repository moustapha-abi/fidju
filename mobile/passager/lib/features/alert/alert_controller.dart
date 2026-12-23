import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_gateway.dart';
import 'alert_models.dart';
import 'alert_queue.dart';
import 'alert_state.dart';

/// Alerte de sécurité du passager depuis le suivi (L1-SAF-01, parties passager 1 et 2).
///
/// Deux modes, choisis par [alertQueueProvider] :
/// - **file locale ouverte** (partie 2) : l'alerte est enregistrée dans la file du téléphone
///   avec sa clé, puis envoyée par la file : une seule clé et une seule alerte par geste, même
///   sans réseau, avec un double toucher, une réponse perdue ou un redémarrage. « Envoyée »
///   n'est dit que sur le `201` ; avant, l'alerte est « en attente d'envoi » et part seule au
///   retour du réseau. Une alerte déjà gardée pour la course est retrouvée, pas recréée. L'état
///   est suivi tant que l'app tourne (relu dans la file au démarrage) : attente, envoi tardif et
///   refus se lisent aussi sur le suivi ([AlertState.showsNotice]). Une alerte gardée plus de
///   72 heures est dite non envoyée ([AlertFailure.expired]). Fin de session ou autre compte :
///   tout est oublié ici (la file garde l'alerte à l'écart de l'autre compte). Exception : une
///   session expirée ou un compte désactivé avec une alerte en attente le dit au passager
///   ([AlertState.session]) jusqu'à la prochaine connexion ;
/// - **sans file** (la base ne s'est pas ouverte) : envoi direct, comme en partie 1, décrit
///   ci-dessous.
///
/// Règles de l'envoi direct :
/// - l'alerte ne part qu'après la confirmation, par un geste volontaire sur
///   « Oui, envoyer l'alerte » ;
/// - « envoyée » n'est affiché que sur la réponse `201` du cœur ;
/// - l'envoi part en appel direct, jamais en file locale : sans réseau, il est
///   inactif et l'écran le dit, sans promettre un envoi ultérieur ;
/// - la clé d'idempotence est générée une fois par essai et gardée tant que le cœur
///   n'a pas répondu définitivement : un second toucher, ou un renvoi après une
///   coupure, la réutilise, donc une seule alerte est créée ;
/// - aucun renvoi automatique : chaque renvoi est un geste du passager ;
/// - à la fin de session ou au changement de compte, tout est oublié (course, clé,
///   état) : aucune clé ni course d'un compte ne sert au suivant (donnée personnelle). Seule
///   exception, le compte désactivé pendant l'envoi : « non envoyée » reste lisible jusqu'à la
///   prochaine connexion.
class AlertController extends Notifier<AlertState> {
  String? _key;

  /// Course à laquelle appartient la clé gardée.
  String? _keyedRideId;

  StreamSubscription<bool>? _network;

  /// Suivi de la file locale (mode file seulement).
  StreamSubscription<List<PendingAlert>>? _pending;
  StreamSubscription<AlertOutcome>? _outcomes;

  /// Dernière liste d'alertes gardées lue dans la file.
  List<PendingAlert> _inQueue = const <PendingAlert>[];

  /// Heure de mise en file de l'alerte suivie, si elle est connue.
  DateTime? _createdAt;

  /// Dernier état du réseau reçu pendant un envoi (`true` : sans réseau). L'état affiché
  /// ne bouge pas pendant l'appel ; ce dernier état est appliqué à sa fin, pour que le
  /// renvoi soit inactif, avec sa raison, si le réseau a été perdu entre-temps.
  bool? _offlineDuringSend;

  /// Compte connecté connu : un autre compte vide l'état.
  String? _userId;

  /// Avance à chaque `build()` et à chaque purge de session : une réponse d'envoi
  /// partie avant est ignorée.
  int _generation = 0;

  @override
  AlertState build() {
    // La passerelle est lue à l'envoi (`ref.read`), jamais observée ici : un changement
    // du fournisseur ne doit pas reconstruire le contrôleur ni remettre l'état à zéro.
    ref.onDispose(_cancelAll);
    // `build()` peut être rejoué sur la MÊME instance (fournisseur invalidé) : les
    // champs privés survivent, donc la clé d'un essai ne doit pas servir au suivant.
    _generation++;
    _cancelAll();
    _key = null;
    _keyedRideId = null;
    _createdAt = null;
    _inQueue = const <PendingAlert>[];
    _offlineDuringSend = null;
    // Fin de session ou autre compte : même purge que le suivi et la commande. Le
    // contrôleur ne dépend d'aucun écran pour oublier la course et la clé.
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session == null) return;
      if (session is! SessionSignedIn) {
        _userId = null;
        if (session is SessionExpired) {
          _loseSession(session.reason);
        } else {
          _purge();
        }
        return;
      }
      if (_userId == session.userId) return;
      // Ce qui a été dit d'une session perdue ne se montre pas à la suivante.
      final bool switched = _userId != null || state.session != AlertSessionStatus.open;
      _userId = session.userId;
      if (switched) _purge();
      // Le suivi de la file repart à chaque ouverture de session : il relit la file du compte
      // connecté (il s'arrête à la fin de la session précédente).
      _cancelQueue();
      _watchQueue();
    });
    final SessionState? current = ref.read(sessionControllerProvider).value;
    _userId = current is SessionSignedIn ? current.userId : null;
    _watchQueue();
    return _fresh();
  }

  AlertQueue? get _queue => ref.read(alertQueueProvider);

  /// État de repos, ou confirmation de [rideId].
  AlertState _fresh({String? rideId, bool screenOpen = false}) =>
      AlertState(rideId: rideId, keepsOffline: _queue != null, screenOpen: screenOpen);

  void _cancelAll() {
    unawaited(_network?.cancel());
    _network = null;
    _cancelQueue();
  }

  void _cancelQueue() {
    unawaited(_pending?.cancel());
    unawaited(_outcomes?.cancel());
    _pending = null;
    _outcomes = null;
  }

  /// Suit la file : alertes gardées (retrouvées au démarrage) et résultats définitifs. Les
  /// résultats sont écoutés avant la liste, pour qu'aucun ne se perde. Sans file, ou file
  /// illisible, rien n'est suivi et le passager n'est pas bloqué.
  void _watchQueue() {
    final AlertQueue? queue = _queue;
    if (queue == null || _pending != null) return;
    try {
      _outcomes = queue.outcomes.listen(_onOutcome, onError: (Object _) {});
      _pending = queue.watchPending().listen(_onPending, onError: (Object _) {});
    } on Object {
      // File illisible : on ne bloque pas le passager.
    }
  }

  /// Oublie tout : course, clé d'idempotence, état et écoute du réseau. Une réponse
  /// d'envoi encore attendue est écartée (génération). La fenêtre ouverte se ferme
  /// d'elle-même en voyant la course disparaître de l'état.
  void _purge() {
    _generation++;
    _key = null;
    _keyedRideId = null;
    _createdAt = null;
    _inQueue = const <PendingAlert>[];
    _offlineDuringSend = null;
    _cancelAll();
    state = _fresh();
  }

  /// Fin de session non demandée ([reason]). Une alerte en attente ou en cours d'envoi n'est
  /// pas effacée sans un mot : le passager lit qu'elle n'est pas partie (compte désactivé) ou
  /// qu'elle partira après reconnexion (session expirée, avec la file locale). La file garde
  /// l'action à l'écart ; la clé et le suivi de la file sont oubliés ici.
  void _loseSession(SessionEndReason reason) {
    // Déjà dit : une seconde fin de session n'y change rien.
    if (state.session != AlertSessionStatus.open) return;
    final bool disabled = reason == SessionEndReason.accountDisabled;
    final bool sending = state.phase == AlertPhase.sending;
    final bool kept = state.phase == AlertPhase.queued;
    if (state.rideId == null || !(sending || kept) || (!disabled && _queue == null)) {
      _purge();
      return;
    }
    final AlertSessionStatus lost = disabled
        ? AlertSessionStatus.accountDisabled
        : AlertSessionStatus.awaitingLogin;
    _key = null;
    _keyedRideId = null;
    _createdAt = null;
    _inQueue = const <PendingAlert>[];
    _offlineDuringSend = null;
    _cancelAll();
    if (sending) {
      // La réponse de l'envoi en cours dira ce qu'il en est (voir [_settleLostSession]).
      state = state.copyWith(session: lost);
    } else {
      state = state.copyWith(
        session: lost,
        phase: disabled ? AlertPhase.failed : AlertPhase.queued,
        failure: disabled ? AlertFailure.accountDisabled : null,
        offline: false,
      );
    }
  }

  /// Résultat d'un envoi dont la session a pris fin entre-temps.
  void _settleLostSession(AlertResult result) {
    final bool disabled = state.session == AlertSessionStatus.accountDisabled;
    switch (result) {
      case AlertSent():
        state = state.copyWith(phase: AlertPhase.sent, clearFailure: true);
      case AlertQueued() when !disabled:
        state = state.copyWith(phase: AlertPhase.queued, clearFailure: true);
      case AlertQueued() || AlertRefused() when disabled:
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.accountDisabled);
      case AlertRefused(:final AlertFailure failure):
        state = state.copyWith(phase: AlertPhase.failed, failure: failure);
      case AlertQueued() || AlertRetry() || AlertUnconfirmed():
        // Sans réponse du cœur, rien n'est affirmé.
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
    }
  }

  AlertGateway get _gateway => ref.read(alertGatewayProvider);

  /// Ouvre la confirmation de l'alerte de la course [rideId]. Une clé gardée d'un essai
  /// sans réponse définitive de la MÊME course est conservée : refaire le geste ne
  /// crée pas une seconde alerte. Avec la file, une alerte déjà gardée pour cette course
  /// (ou en cours d'envoi) est retrouvée telle quelle et relancée aussitôt, avec sa clé.
  void open(String rideId) {
    final AlertQueue? queue = _queue;
    if (queue == null) {
      if (_keyedRideId != rideId) {
        _key = null;
        _keyedRideId = rideId;
      }
      state = AlertState(rideId: rideId, screenOpen: true);
    } else {
      final bool same = state.rideId == rideId;
      if (same && (state.phase == AlertPhase.queued || state.phase == AlertPhase.sending)) {
        state = state.copyWith(screenOpen: true);
      } else {
        _key = null;
        _createdAt = null;
        state = _fresh(rideId: rideId, screenOpen: true);
        for (final PendingAlert alert in _inQueue) {
          if (alert.rideId == rideId) {
            _adopt(alert);
            break;
          }
        }
      }
      if (state.phase == AlertPhase.queued) unawaited(queue.retryNow());
    }
    _offlineDuringSend = null;
    unawaited(_network?.cancel());
    _network = null;
    try {
      _network = ref.read(networkStatusProvider).onlineChanges.listen(_onNetwork);
    } on Object {
      // Flux illisible : on ne bloque pas le passager.
    }
    unawaited(_syncNetwork());
  }

  /// Ferme le parcours : l'écoute du réseau s'arrête. La clé d'un essai sans réponse
  /// définitive est gardée pour le prochain geste sur la même course. Avec la file : la
  /// confirmation et un « envoyée » déjà lu reviennent au repos ; une alerte gardée, en cours
  /// d'envoi ou refusée reste suivie et se lit sur le suivi (jusqu'à « Compris »).
  void close() {
    unawaited(_network?.cancel());
    _network = null;
    if (!ref.mounted ||
        state.rideId == null ||
        (_queue == null && state.session != AlertSessionStatus.accountDisabled)) {
      return;
    }
    switch (state.phase) {
      case AlertPhase.confirm || AlertPhase.sent:
        _key = null;
        state = _fresh();
      case AlertPhase.queued || AlertPhase.sending || AlertPhase.failed:
        state = state.copyWith(screenOpen: false, offline: false);
    }
  }

  /// « Compris » sur le suivi : le passager a lu que l'alerte est partie, ou ne l'est pas.
  void acknowledge() {
    if (state.phase != AlertPhase.sent && state.phase != AlertPhase.failed) return;
    _key = null;
    state = _fresh();
  }

  void _onPending(List<PendingAlert> alerts) {
    if (!ref.mounted || _userId == null) return;
    _inQueue = alerts;
    final String? key = _key;
    if (key != null) {
      final Iterable<PendingAlert> mine = alerts.where((PendingAlert a) => a.idempotencyKey == key);
      if (mine.isNotEmpty) {
        _createdAt = mine.first.createdAt;
      } else if (state.phase == AlertPhase.queued) {
        unawaited(_leftQueue(key, _generation));
      }
      return;
    }
    // Aucune alerte suivie : une alerte gardée est reprise (redémarrage), ou retrouvée pour la
    // course dont la confirmation est ouverte.
    if (state.rideId == null) {
      if (alerts.isNotEmpty) {
        _adopt(
          alerts.reduce((PendingAlert a, PendingAlert b) => b.createdAt.isAfter(a.createdAt) ? b : a),
        );
      }
    } else if (state.phase == AlertPhase.confirm) {
      for (final PendingAlert alert in alerts) {
        if (alert.rideId == state.rideId) {
          _adopt(alert);
          if (state.screenOpen) unawaited(_queue?.retryNow());
          return;
        }
      }
    }
  }

  /// Suit l'alerte [alert] de la file. Au-delà de l'âge maximal de la file, elle ne part plus :
  /// elle est dite non envoyée, jamais « en attente ».
  void _adopt(PendingAlert alert) {
    _createdAt = alert.createdAt;
    final bool expired = _queue?.isExpired(alert.createdAt) ?? false;
    _key = expired ? null : alert.idempotencyKey;
    state = AlertState(
      rideId: alert.rideId,
      phase: expired ? AlertPhase.failed : AlertPhase.queued,
      failure: expired ? AlertFailure.expired : null,
      offline: state.offline,
      keepsOffline: true,
      screenOpen: state.screenOpen,
    );
  }

  /// L'alerte suivie a quitté la file. Son résultat arrive en général juste avant ou juste
  /// après la liste : on lui laisse un tour de la boucle d'événements. Sans résultat, elle a
  /// été purgée (âge maximal) ou mise à l'écart : rien n'est affirmé, sauf l'âge maximal dépassé.
  Future<void> _leftQueue(String key, int generation) async {
    await Future<void>.delayed(Duration.zero);
    if (!ref.mounted || generation != _generation) return;
    if (_key != key || state.phase != AlertPhase.queued) return;
    final DateTime? created = _createdAt;
    final bool expired = created != null && (_queue?.isExpired(created) ?? false);
    state = state.copyWith(
      phase: AlertPhase.failed,
      failure: expired ? AlertFailure.expired : AlertFailure.unexpected,
    );
  }

  void _onOutcome(AlertOutcome outcome) {
    if (!ref.mounted) return;
    final String? key = _key;
    if (key == null || outcome.idempotencyKey != key) return;
    if (state.phase != AlertPhase.queued && state.phase != AlertPhase.failed) return;
    switch (outcome.result) {
      case AlertSent():
        _key = null;
        state = state.copyWith(phase: AlertPhase.sent, clearFailure: true);
      case AlertRefused(:final AlertFailure failure):
        // Refus définitif : la clé est épuisée.
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: failure);
      case AlertQueued():
        break;
      case AlertRetry() || AlertUnconfirmed():
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
    }
  }

  void _onNetwork(bool online) {
    if (!ref.mounted) return;
    _setOffline(!online);
  }

  Future<void> _syncNetwork() async {
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      // État du réseau illisible : on ne bloque pas le passager.
      online = true;
    }
    if (!ref.mounted) return;
    _setOffline(!online);
  }

  void _setOffline(bool offline) {
    if (state.rideId == null) return;
    // Pendant l'envoi, l'état affiché ne change pas, mais le dernier état du réseau est
    // retenu : il s'applique à la fin de l'appel (voir [_endSend]).
    if (state.phase == AlertPhase.sending) {
      _offlineDuringSend = offline;
      return;
    }
    if (state.offline == offline) return;
    // Une fois l'alerte envoyée, l'état du réseau ne change rien.
    if (state.phase == AlertPhase.sent) return;
    state = state.copyWith(offline: offline);
  }

  /// Fin de l'appel : l'état du réseau le plus récent, reçu pendant l'envoi ou, à
  /// défaut, celui déjà affiché.
  bool _endSend() {
    final bool offline = _offlineDuringSend ?? state.offline;
    _offlineDuringSend = null;
    return offline;
  }

  /// « Oui, envoyer l'alerte » (ou « Réessayer l'envoi » après un échec qui ne tranche
  /// pas). Sans effet hors de ces deux écrans, ou si un envoi est en cours ; sans file, aussi
  /// sans réseau. Avec la file, même sans réseau, l'alerte est enregistrée : l'écran dit alors
  /// « en attente d'envoi ».
  Future<void> send() async {
    if (!state.canSend) return;
    final AlertQueue? queue = _queue;
    final String rideId = state.rideId!;
    final String? directKey = queue == null ? (_key ??= IdempotencyKey.generate()) : null;
    final int generation = _generation;
    _offlineDuringSend = null;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: AlertPhase.sending, clearFailure: true);
    final AlertResult result;
    try {
      result = queue != null
          ? await queue.send(rideId)
          : await _gateway.send(rideId, idempotencyKey: directKey!);
    } on SessionChanged {
      if (!ref.mounted || generation != _generation) return;
      // La session a changé pendant l'appel : fin de l'essai, sans renvoi proposé. La
      // clé n'est jamais rejouée sous une autre session.
      _key = null;
      _keyedRideId = null;
      if (state.session != AlertSessionStatus.open) {
        _settleLostSession(const AlertRefused(AlertFailure.sessionRequired));
        return;
      }
      state = state.copyWith(
        phase: AlertPhase.failed,
        failure: AlertFailure.sessionRequired,
        offline: _endSend(),
      );
      return;
    } on Object {
      if (!ref.mounted || generation != _generation) return;
      // Erreur interne : l'alerte a pu partir, on n'affirme rien et la clé est gardée.
      if (state.session != AlertSessionStatus.open) {
        _settleLostSession(const AlertUnconfirmed());
        return;
      }
      state = state.copyWith(
        phase: AlertPhase.failed,
        failure: AlertFailure.unexpected,
        offline: _endSend(),
      );
      return;
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    final bool offline = _endSend();
    if (state.session != AlertSessionStatus.open) {
      _settleLostSession(result);
      return;
    }
    switch (result) {
      case AlertSent():
        _key = null;
        state = state.copyWith(phase: AlertPhase.sent, clearFailure: true, offline: offline);
      case AlertRefused(:final AlertFailure failure):
        // Refus définitif : la clé de cet essai est épuisée.
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: failure, offline: offline);
      case AlertRetry(:final AlertFailure failure):
        state = state.copyWith(phase: AlertPhase.failed, failure: failure, offline: offline);
      case AlertQueued(:final String? idempotencyKey):
        // Gardée dans la file : pas envoyée, elle partira seule.
        _key = idempotencyKey;
        _createdAt = null;
        for (final PendingAlert alert in _inQueue) {
          if (alert.idempotencyKey == idempotencyKey) _createdAt = alert.createdAt;
        }
        state = state.copyWith(phase: AlertPhase.queued, clearFailure: true, offline: offline);
      case AlertUnconfirmed():
        state = state.copyWith(
          phase: AlertPhase.failed,
          failure: AlertFailure.unexpected,
          offline: offline,
        );
    }
  }
}

/// État du parcours de l'alerte.
final NotifierProvider<AlertController, AlertState> alertControllerProvider =
    NotifierProvider<AlertController, AlertState>(AlertController.new);
