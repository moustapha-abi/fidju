import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'connected_driver_gateway.dart';
import 'connected_driver_store.dart';

/// Texte « Prénom N. » du chauffeur dont la session est ouverte ; `null` : inconnu, rien
/// n'est affiché et rien n'est inventé.
///
/// - Le texte gardé sur le téléphone pour ce compte est affiché d'abord (sans réseau).
/// - Le profil est relu à chaque arrivée sur l'accueil et au retour du réseau ; une lecture
///   qui échoue garde le texte.
/// - Une réponse arrivée après un changement de session, ou pour un autre compte, est écartée.
class ConnectedDriverController extends Notifier<String?> {
  StreamSubscription<bool>? _online;

  /// Jeton de la construction en cours (le contrôleur est reconstruit à la fin de session).
  Object _build = Object();

  bool _loading = false;

  /// Réseau revenu pendant une lecture : elle est refaite.
  bool _again = false;

  @override
  String? build() {
    _build = Object();
    _loading = false;
    _again = false;
    ref.watch(connectedDriverGatewayProvider);
    ref.watch(connectedDriverStoreProvider);
    ref.onDispose(() => unawaited(_online?.cancel()));
    _watchNetwork();
    unawaited(Future<void>.microtask(refresh));
    return null;
  }

  void _watchNetwork() {
    try {
      _online = ref.read(networkStatusProvider).onlineChanges.listen(
        (bool online) {
          if (!online) return;
          if (_loading) _again = true;
          unawaited(refresh());
        },
        // Surveillance du réseau indisponible : la prochaine arrivée sur l'accueil relit.
        onError: (Object _) {},
      );
    } on Object {
      _online = null;
    }
  }

  /// Relit le texte ; sans effet pendant une lecture.
  Future<void> refresh() async {
    if (!ref.mounted || _loading) return;
    _loading = true;
    final Object build = _build;
    bool current() => ref.mounted && identical(build, _build);
    try {
      do {
        _again = false;
        await _load(current);
      } while (current() && _again);
    } finally {
      if (identical(build, _build)) _loading = false;
    }
  }

  Future<void> _load(bool Function() current) async {
    if (!current()) return;
    final ConnectedDriverStore store = ref.read(connectedDriverStoreProvider);
    final String? userId = await store.currentUserId();
    if (userId == null || !current()) return;
    final String? kept = await store.read();
    if (!current()) return;
    if (kept != null) state = kept;
    try {
      final ConnectedDriver driver = await ref.read(connectedDriverGatewayProvider).load();
      if (!current() || driver.userId != userId) return;
      if (await store.currentUserId() != userId || !current()) return;
      final String? label = driver.label;
      state = label;
      if (label == null) {
        await store.clear();
      } else {
        await store.write(userId: userId, label: label);
      }
    } on Object {
      // Coupure, refus du cœur ou réponse illisible : le texte de cette session reste.
      // Aucun journal : la réponse porte des données personnelles.
    }
  }
}

final NotifierProvider<ConnectedDriverController, String?> connectedDriverProvider =
    NotifierProvider<ConnectedDriverController, String?>(ConnectedDriverController.new);
