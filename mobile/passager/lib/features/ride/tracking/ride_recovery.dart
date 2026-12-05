import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../app_router.dart';
import '../order/order_controller.dart';
import 'tracking_route.dart';

/// Retrouve la course en cours au lancement (L1-RID-01, L1-RID-04).
///
/// Une seule fois, dès que la lecture de la session au démarrage est finie : si
/// un passager est connecté et qu'il a une course ouverte, l'app s'ouvre sur le
/// suivi au lieu de l'accueil. Sans session, sans course, sans réseau ou en cas
/// d'erreur, l'accueil reste affiché. Le passager qui est déjà sur un autre
/// écran (il a commencé une commande) n'est pas déplacé.
///
/// À surveiller depuis l'application (`ref.watch`).
final Provider<void> rideRecoveryProvider = Provider<void>((Ref ref) {
  bool checked = false;
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) {
    final SessionState? session = next.value;
    if (checked || session == null) return;
    checked = true;
    if (session is SessionSignedIn) unawaited(_recover(ref));
  }, fireImmediately: true);
});

Future<void> _recover(Ref ref) async {
  final bool found = await ref.read(orderProvider.notifier).recoverOpenRide();
  if (!found || !ref.mounted) return;
  final GoRouter router = ref.read(appRouterProvider);
  final String path = router.routerDelegate.currentConfiguration.uri.path;
  if (path.isEmpty || path == '/') {
    router.go(trackingRoutePath);
  }
}
