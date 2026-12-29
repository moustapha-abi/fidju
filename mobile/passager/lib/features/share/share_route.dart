import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'share_controller.dart';

/// Adresse de l'écran « Partager mon trajet », ouvert par-dessus le suivi (`/suivi`). Aucune
/// donnée n'y passe : ni course, ni numéro, ni clé. La course vient de [ShareController].
const String shareRoutePath = '/suivi/partage';

/// Ouvre le partage de la course [rideId] (`ACCEPTEE` à `EN_COURSE`). Rien n'est envoyé avant
/// « Envoyer le SMS ». Sans effet si l'écran est déjà ouvert (second toucher).
void openShare(BuildContext context, String rideId) {
  final ProviderContainer container = ProviderScope.containerOf(context, listen: false);
  final ShareController controller = container.read(shareControllerProvider.notifier);
  if (controller.isOpen) return;
  controller.open(rideId);
  unawaited(GoRouter.of(context).push<void>(shareRoutePath));
}
