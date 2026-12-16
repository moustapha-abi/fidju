import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'cancel_controller.dart';

/// Adresse de l'écran d'annulation, ouvert par-dessus le suivi (`/suivi`). Aucune donnée
/// n'y passe : ni course, ni raison, ni clé. La course vient de [CancelController].
const String cancelRoutePath = '/suivi/annulation';

/// Ouvre l'écran d'annulation de la course [rideId]. À appeler seulement avant la prise en
/// charge (`DEMANDEE` à `SUR_PLACE`). Rien n'est envoyé avant « Confirmer l'annulation ».
///
/// Une annulation restée non confirmée de la même course est reprise telle quelle : même
/// raison, même clé d'idempotence (ADR 0084, précisions de l'équipe). Sans effet si
/// l'écran est déjà ouvert (second toucher pendant l'ouverture).
void openCancellation(BuildContext context, String rideId) {
  final ProviderContainer container = ProviderScope.containerOf(context, listen: false);
  final CancelController controller = container.read(cancelControllerProvider.notifier);
  if (controller.isOpen) return;
  controller.open(rideId);
  unawaited(GoRouter.of(context).push<void>(cancelRoutePath));
}
