import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_gateway.dart';
import 'alert_models.dart';
import 'alert_state.dart';

/// Alerte de sécurité du chauffeur pendant la course (L1-SAF-01, parties chauffeur 1 et 2).
///
/// Règles :
/// - l'alerte ne part qu'après la confirmation, par un geste volontaire sur
///   « Envoyer l'alerte » ;
/// - elle est d'abord enregistrée dans la file locale chiffrée, avec sa clé d'idempotence,
///   puis envoyée par la file : jamais d'envoi direct à côté, donc une seule clé et une
///   seule alerte par geste, même avec un double toucher, une réponse perdue ou un
///   redémarrage ;
/// - « envoyée » n'est affiché que sur la réponse `201` du cœur : tant qu'elle n'est pas
///   venue, l'alerte est « en attente d'envoi » et part seule au retour du réseau ;
/// - une alerte déjà gardée pour la course est retrouvée, pas recréée ;
/// - l'état est suivi tant que l'app tourne (lu au démarrage depuis la file) : l'attente, l'envoi
///   tardif et le refus définitif se lisent aussi sur la course, écran d'alerte fermé
///   ([AlertState.showsNotice]) ;
/// - aucun renvoi manuel d'une alerte gardée : la file s'en charge. Rouvrir l'écran d'une
///   alerte gardée la relance pourtant tout de suite (`AlertGateway.retryNow`), avec la même clé,
///   sans attendre l'attente croissante et en respectant un `Retry-After` reçu. Seul un envoi dont l'issue
///   est inconnue ([AlertFailure.unexpected]) se refait par un geste, et crée alors une
///   nouvelle alerte.
///
/// Suit UNE alerte à la fois. L'alerte d'une autre course restée dans la file reste envoyée
/// par la file et visible dans « En attente d'envoi », mais n'est plus suivie ici.
class AlertController extends Notifier<AlertState> {
  /// Clé de l'alerte gardée suivie, `null` sans alerte gardée suivie.
  String? _key;

  StreamSubscription<bool>? _network;
  StreamSubscription<List<PendingAlert>>? _pending;
  StreamSubscription<AlertOutcome>? _outcomes;

  /// Dernière liste d'alertes gardées lue dans la file.
  List<PendingAlert> _inQueue = const <PendingAlert>[];

  /// Avance à chaque `build()` : une réponse d'envoi partie avant un rebuild est ignorée.
  int _generation = 0;

  @override
  AlertState build() {
    // La passerelle est lue à l'envoi (`ref.read`), jamais observée ici : un changement
    // du fournisseur ne doit pas reconstruire le contrôleur ni remettre l'état à zéro.
    ref.onDispose(_cancelAll);
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent,
    // donc la clé et les abonnements d'un chauffeur ne doivent pas servir au suivant.
    _generation++;
    _cancelAll();
    _key = null;
    _inQueue = const <PendingAlert>[];
    _watchQueue();
    return const AlertState();
  }

  AlertGateway get _gateway => ref.read(alertGatewayProvider);

  void _cancelAll() {
    unawaited(_network?.cancel());
    unawaited(_pending?.cancel());
    unawaited(_outcomes?.cancel());
    _network = null;
    _pending = null;
    _outcomes = null;
  }

  /// Suit la file : alertes gardées (retrouvées au démarrage) et résultats définitifs.
  /// Sans file lisible (tests de l'écran sans file), rien n'est suivi et le reste marche.
  void _watchQueue() {
    try {
      final AlertGateway gateway = ref.read(alertGatewayProvider);
      // Les résultats sont écoutés avant la liste, pour qu'aucun ne se perde.
      _outcomes = gateway.outcomes.listen(_onOutcome, onError: (Object _) {});
      _pending = gateway.watchPending().listen(_onPending, onError: (Object _) {});
    } on Object {
      // File illisible : on ne bloque pas le chauffeur.
    }
  }

  void _onPending(List<PendingAlert> alerts) {
    if (!ref.mounted) return;
    _inQueue = alerts;
    final String? key = _key;
    if (key != null) {
      if (state.phase == AlertPhase.queued && !alerts.any((PendingAlert a) => a.idempotencyKey == key)) {
        unawaited(_leftQueue(key, _generation));
      }
      return;
    }
    // Aucune alerte suivie : une alerte gardée est reprise (redémarrage), ou retrouvée pour
    // la course dont la confirmation est ouverte.
    if (state.rideId == null) {
      if (alerts.isNotEmpty) {
        final PendingAlert latest = alerts.reduce(
          (PendingAlert a, PendingAlert b) => b.createdAt.isAfter(a.createdAt) ? b : a,
        );
        _adopt(latest);
      }
    } else if (state.phase == AlertPhase.confirm) {
      for (final PendingAlert alert in alerts) {
        if (alert.rideId == state.rideId) {
          _adopt(alert);
          if (state.screenOpen) unawaited(_gateway.retryNow());
          return;
        }
      }
    }
  }

  void _adopt(PendingAlert alert) {
    _key = alert.idempotencyKey;
    state = AlertState(
      rideId: alert.rideId,
      phase: AlertPhase.queued,
      offline: state.offline,
      screenOpen: state.screenOpen,
    );
  }

  /// L'alerte suivie a quitté la file. Son résultat arrive en général juste avant ou juste
  /// après la liste : on lui laisse un tour de la boucle d'événements. Sans résultat, elle a
  /// été purgée (âge maximal) ou mise à l'écart (compte refusé) : rien n'est affirmé.
  Future<void> _leftQueue(String key, int generation) async {
    await Future<void>.delayed(Duration.zero);
    if (!ref.mounted || generation != _generation) return;
    if (_key != key || state.phase != AlertPhase.queued) return;
    state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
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
      case AlertRefused(:final AlertFailure failure, :final String? traceId):
        // Refus définitif : la clé est épuisée.
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: failure, traceId: traceId);
      case AlertUnconfirmed():
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
      case AlertQueued():
        break;
    }
  }

  /// Ouvre l'écran d'alerte de la course [rideId]. Une alerte déjà gardée pour cette course
  /// (ou en cours d'envoi) est retrouvée telle quelle : refaire le geste ne crée pas une
  /// seconde alerte. Sinon, l'écran repart de la confirmation.
  void open(String rideId) {
    final bool same = state.rideId == rideId;
    if (same && (state.phase == AlertPhase.queued || state.phase == AlertPhase.sending)) {
      state = state.copyWith(screenOpen: true);
    } else {
      _key = null;
      state = AlertState(rideId: rideId, screenOpen: true);
      for (final PendingAlert alert in _inQueue) {
        if (alert.rideId == rideId) {
          _adopt(alert);
          break;
        }
      }
    }
    // Alerte gardée : on rouvre l'écran, donc on relance l'envoi tout de suite, avec la même clé.
    if (state.phase == AlertPhase.queued) unawaited(_gateway.retryNow());
    unawaited(_network?.cancel());
    _network = null;
    try {
      _network = ref.read(networkStatusProvider).onlineChanges.listen(_onNetwork);
    } on Object {
      // Flux illisible : on ne bloque pas le chauffeur.
    }
    unawaited(_syncNetwork());
  }

  /// L'écran d'alerte est fermé. La confirmation et les résultats déjà lus (« envoyée »,
  /// refus) sont rendus à l'état de repos ; une alerte gardée ou en cours d'envoi reste suivie
  /// et se lit sur la course.
  void leave() {
    unawaited(_network?.cancel());
    _network = null;
    if (!ref.mounted || state.rideId == null) return;
    switch (state.phase) {
      case AlertPhase.confirm:
        state = const AlertState();
      case AlertPhase.sent || AlertPhase.failed:
        _key = null;
        state = const AlertState();
      case AlertPhase.queued || AlertPhase.sending:
        state = state.copyWith(screenOpen: false, offline: false);
    }
  }

  /// « Compris » sur la course : le chauffeur a lu que l'alerte est partie, ou ne l'a pas été.
  void acknowledge() {
    if (state.phase != AlertPhase.sent && state.phase != AlertPhase.failed) return;
    _key = null;
    state = const AlertState();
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
      // État du réseau illisible : on ne bloque pas le chauffeur.
      online = true;
    }
    if (!ref.mounted) return;
    _setOffline(!online);
  }

  void _setOffline(bool offline) {
    if (state.rideId == null || state.offline == offline || !state.screenOpen) return;
    // Pendant l'envoi ou une fois l'alerte envoyée, l'état du réseau ne change rien.
    if (state.phase == AlertPhase.sending || state.phase == AlertPhase.sent) return;
    state = state.copyWith(offline: offline);
  }

  /// « Envoyer l'alerte » (ou « Réessayer l'envoi » après un envoi dont l'issue est inconnue).
  /// Sans effet hors de ces deux écrans, ou si un envoi est en cours. Même sans réseau, l'alerte
  /// est enregistrée dans la file : l'écran dit alors « en attente d'envoi ».
  Future<void> send() async {
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final int generation = _generation;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: AlertPhase.sending, clearFailure: true);
    final AlertResult result;
    try {
      result = await _gateway.send(rideId);
    } on Object {
      if (!ref.mounted || generation != _generation) return;
      // Erreur interne : on n'affirme rien. Une alerte peut être dans la file : le renvoi la
      // retrouve au lieu d'en créer une seconde.
      state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
      return;
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    switch (result) {
      case AlertSent():
        _key = null;
        state = state.copyWith(phase: AlertPhase.sent, clearFailure: true);
      case AlertRefused(:final AlertFailure failure, :final String? traceId):
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: failure, traceId: traceId);
      case AlertQueued(:final String? idempotencyKey):
        _key = idempotencyKey;
        state = state.copyWith(phase: AlertPhase.queued, clearFailure: true);
      case AlertUnconfirmed():
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
    }
  }
}

/// État du parcours de l'alerte.
final NotifierProvider<AlertController, AlertState> alertControllerProvider =
    NotifierProvider<AlertController, AlertState>(AlertController.new);
