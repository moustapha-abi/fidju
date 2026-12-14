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
/// - aucun renvoi automatique : chaque renvoi est un geste du passager.
class AlertController extends Notifier<AlertState> {
  String? _key;

  /// Course à laquelle appartient la clé gardée.
  String? _keyedRideId;

  StreamSubscription<bool>? _network;

  /// Avance à chaque `build()` : une réponse d'envoi partie avant un rebuild est ignorée.
  int _generation = 0;

  @override
  AlertState build() {
    // La passerelle est lue à l'envoi (`ref.read`), jamais observée ici : un changement
    // du fournisseur ne doit pas reconstruire le contrôleur ni remettre l'état à zéro.
    ref.onDispose(() => unawaited(_network?.cancel()));
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent,
    // donc la clé d'idempotence d'un compte ne doit pas servir au suivant.
    _generation++;
    _key = null;
    _keyedRideId = null;
    _network = null;
    return const AlertState();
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
    if (state.rideId == null || state.offline == offline) return;
    // Pendant l'envoi ou une fois l'alerte envoyée, l'état du réseau ne change rien.
    if (state.phase == AlertPhase.sending || state.phase == AlertPhase.sent) return;
    state = state.copyWith(offline: offline);
  }

  /// « Oui, envoyer l'alerte » (ou « Réessayer l'envoi » après un échec qui ne tranche
  /// pas). Sans effet hors de ces deux écrans, sans réseau, ou si un envoi est en cours.
  Future<void> send() async {
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final String key = _key ??= IdempotencyKey.generate();
    final int generation = _generation;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: AlertPhase.sending, clearFailure: true);
    final AlertResult result;
    try {
      result = await _gateway.send(rideId, idempotencyKey: key);
    } on Object {
      if (!ref.mounted || generation != _generation) return;
      // Erreur interne : l'alerte a pu partir, on n'affirme rien et la clé est gardée.
      state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
      return;
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    switch (result) {
      case AlertSent():
        _key = null;
        state = state.copyWith(phase: AlertPhase.sent, clearFailure: true);
      case AlertRefused(:final AlertFailure failure):
        // Refus définitif : la clé de cet essai est épuisée.
        _key = null;
        state = state.copyWith(phase: AlertPhase.failed, failure: failure);
      case AlertRetry(:final AlertFailure failure):
        state = state.copyWith(phase: AlertPhase.failed, failure: failure);
      case AlertUnconfirmed():
        state = state.copyWith(phase: AlertPhase.failed, failure: AlertFailure.unexpected);
    }
  }
}

/// État du parcours de l'alerte.
final NotifierProvider<AlertController, AlertState> alertControllerProvider =
    NotifierProvider<AlertController, AlertState>(AlertController.new);
