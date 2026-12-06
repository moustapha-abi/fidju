import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../hailed/hailed_controller.dart';
import '../ride/ride_controller.dart';
import 'close_controller.dart';
import 'service_controller.dart';

/// Vide l'état du service (service ouvert, relevé saisi, récapitulatif, course hélée) quand la
/// session prend fin ou change de compte : le chauffeur suivant ne retrouve rien
/// de celui d'avant (réserve R2 de l'avis de conformité de la PR #392).
class ServiceScopeListener implements UserScopeListener {
  const ServiceScopeListener(this._ref);

  final Ref _ref;

  @override
  Future<void> onUserChanged() async => _reset();

  @override
  Future<void> onSessionExpired() async => _reset();

  void _reset() {
    _ref
      ..invalidate(serviceControllerProvider)
      ..invalidate(closeControllerProvider)
      ..invalidate(hailedControllerProvider)
      ..invalidate(rideControllerProvider);
  }
}
