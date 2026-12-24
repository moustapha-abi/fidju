import 'dart:async';

import 'outbox_repository.dart';
import 'outbox_types.dart';

/// Relance la file : au démarrage, au retour du réseau (sans attendre les
/// attentes croissantes, mais pas avant le `Retry-After` du cœur) et à
/// intervalle régulier.
class OutboxRunner {
  OutboxRunner({
    required this._repository,
    required this._network,
    required this._config,
  });

  final OutboxRepository _repository;
  final NetworkStatus _network;
  final OutboxConfig _config;

  StreamSubscription<bool>? _subscription;
  Timer? _timer;

  /// Premier cycle aussitôt (purge des actions trop anciennes comprise), puis
  /// écoute du réseau et cycles réguliers.
  void start() {
    if (_subscription != null) return;
    unawaited(_run(networkBack: false));
    _subscription = _network.onlineChanges.listen((bool online) {
      if (online) unawaited(_run(networkBack: true));
    });
    _timer = Timer.periodic(_config.cycleInterval, (_) => unawaited(_run(networkBack: false)));
  }

  Future<void> _run({required bool networkBack}) async {
    try {
      await (networkBack ? _repository.retryBackoffNow() : _repository.process());
    } on Object {
      // Une erreur de cycle ne doit pas arrêter la file ; rien n'est journalisé
      // (aucune donnée de requête dans les messages).
    }
  }

  Future<void> dispose() async {
    _timer?.cancel();
    _timer = null;
    await _subscription?.cancel();
    _subscription = null;
  }
}
