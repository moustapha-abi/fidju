import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../app_router.dart';
import '../../../core/router_locations.dart';
import '../../auth/return_location.dart';
import '../order/order_controller.dart';
import 'tracking_route.dart';

/// Retrouve la course en cours quand une session s'ouvre (L1-RID-01, L1-RID-04,
/// L1-ACC-01).
///
/// À chaque ouverture de session, au lancement comme à la reconnexion après une fin de
/// session : si un passager est connecté et qu'il a une course ouverte, l'app s'ouvre sur
/// le suivi au lieu de l'accueil. Sans session, sans course, sans réseau ou en cas
/// d'erreur, l'accueil reste affiché. Le passager qui est déjà sur un autre écran (il a
/// commencé une commande) n'est pas déplacé.
///
/// - Le renouvellement d'une session déjà ouverte ne relit rien.
/// - Quand l'écran de connexion est encore ouvert au moment où la course est trouvée, le
///   suivi attend qu'il se ferme : il ne s'ouvre que si le passager est alors à l'accueil.
/// - Le suivi, quand il est monté, relit lui aussi la course à la reconnexion
///   (`reopenOpenRide`) : `OrderController.recoverOpenRide` partage la lecture en cours,
///   il n'y en a qu'une.
///
/// À surveiller depuis l'application (`ref.watch`).
final Provider<void> rideRecoveryProvider = Provider<void>((Ref ref) {
  _TrackingOpening? pending;
  ref.onDispose(() => pending?.cancel());
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) {
    if (next.value is! SessionSignedIn) return;
    if (previous?.value is SessionSignedIn) return;
    unawaited(() async {
      final bool found = await ref.read(orderProvider.notifier).recoverOpenRide();
      if (!found || !ref.mounted) return;
      pending?.cancel();
      pending = _TrackingOpening(ref, ref.read(appRouterProvider))..start();
    }());
  }, fireImmediately: true);
});

/// Ouvre le suivi si le passager est à l'accueil, après la fermeture éventuelle de
/// l'écran de connexion.
class _TrackingOpening {
  _TrackingOpening(this._ref, this._router);

  final Ref _ref;
  final GoRouter _router;
  bool _done = false;

  void start() {
    _router.routerDelegate.addListener(_onRouteChange);
    _check();
  }

  /// Évalué hors de la notification du routeur : un `go` en pleine notification
  /// relancerait le routeur pendant qu'il notifie.
  void _onRouteChange() => scheduleMicrotask(_check);

  void cancel() {
    if (_done) return;
    _done = true;
    _router.routerDelegate.removeListener(_onRouteChange);
  }

  void _check() {
    if (_done) return;
    // Session fermée entre-temps : la course trouvée n'est plus celle d'un passager connecté.
    if (!_ref.mounted || _ref.read(sessionControllerProvider).value is! SessionSignedIn) {
      cancel();
      return;
    }
    final List<String> paths = openPaths(_router);
    // L'écran de connexion est encore ouvert : sa fermeture décidera de l'écran affiché.
    if (paths.contains(loginLocation)) return;
    cancel();
    // Routeur pas encore monté (lecture de la session) ou accueil : le suivi s'ouvre.
    if (paths.isEmpty || paths.last == '/') _router.go(trackingRoutePath);
  }
}
