import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_gateway.dart';
import 'alert_models.dart';
import 'alert_state.dart';

/// Alerte de sécurité du passager depuis le suivi (L1-SAF-01, partie passager 1).
///
/// Règles :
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
///   état) : aucune clé ni course d'un compte ne sert au suivant (donnée personnelle).
class AlertController extends Notifier<AlertState> {
  String? _key;

  /// Course à laquelle appartient la clé gardée.
  String? _keyedRideId;

  StreamSubscription<bool>? _network;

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
    ref.onDispose(() => unawaited(_network?.cancel()));
    // `build()` peut être rejoué sur la MÊME instance (fournisseur invalidé) : les
    // champs privés survivent, donc la clé d'un essai ne doit pas servir au suivant.
    _generation++;
    _key = null;
    _keyedRideId = null;
    _network = null;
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
        _purge();
        return;
      }
      final bool switched = _userId != null && _userId != session.userId;
      _userId = session.userId;
      if (switched) _purge();
    });
    final SessionState? current = ref.read(sessionControllerProvider).value;
    _userId = current is SessionSignedIn ? current.userId : null;
    return const AlertState();
  }

  /// Oublie tout : course, clé d'idempotence, état et écoute du réseau. Une réponse
  /// d'envoi encore attendue est écartée (génération). La fenêtre ouverte se ferme
  /// d'elle-même en voyant la course disparaître de l'état.
  void _purge() {
    _generation++;
    _key = null;
    _keyedRideId = null;
    _offlineDuringSend = null;
    unawaited(_network?.cancel());
    _network = null;
    state = const AlertState();
  }

  AlertGateway get _gateway => ref.read(alertGatewayProvider);

  /// Ouvre la confirmation de l'alerte de la course [rideId]. Une clé gardée d'un essai
  /// sans réponse définitive de la MÊME course est conservée : refaire le geste ne
  /// crée pas une seconde alerte.
  void open(String rideId) {
    if (_keyedRideId != rideId) {
      _key = null;
      _keyedRideId = rideId;
    }
    state = AlertState(rideId: rideId);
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
  /// définitive est gardée pour le prochain geste sur la même course.
  void close() {
    unawaited(_network?.cancel());
    _network = null;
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
  /// pas). Sans effet hors de ces deux écrans, sans réseau, ou si un envoi est en cours.
  Future<void> send() async {
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final String key = _key ??= IdempotencyKey.generate();
    final int generation = _generation;
    _offlineDuringSend = null;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: AlertPhase.sending, clearFailure: true);
    final AlertResult result;
    try {
      result = await _gateway.send(rideId, idempotencyKey: key);
    } on SessionChanged {
      if (!ref.mounted || generation != _generation) return;
      // La session a changé pendant l'appel : fin de l'essai, sans renvoi proposé. La
      // clé n'est jamais rejouée sous une autre session.
      _key = null;
      _keyedRideId = null;
      state = state.copyWith(
        phase: AlertPhase.failed,
        failure: AlertFailure.sessionRequired,
        offline: _endSend(),
      );
      return;
    } on Object {
      if (!ref.mounted || generation != _generation) return;
      // Erreur interne : l'alerte a pu partir, on n'affirme rien et la clé est gardée.
      state = state.copyWith(
        phase: AlertPhase.failed,
        failure: AlertFailure.unexpected,
        offline: _endSend(),
      );
      return;
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    final bool offline = _endSend();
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
