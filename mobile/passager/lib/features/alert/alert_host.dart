import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_controller.dart';
import 'alert_state.dart';

/// Garde le suivi de l'alerte en vie pendant que l'app tourne (`main.dart`), à côté de
/// `OutboxHost` : une alerte restée dans la file locale est retrouvée dès le démarrage, et son
/// envoi tardif ou son refus se lisent sur le suivi, confirmation fermée (L1-SAF-01, partie
/// passager 2). Posé avant la file, pour que ses abonnements soient en place avant le premier
/// envoi. Absent quand la base locale ne s'est pas ouverte, et des tests des écrans.
class AlertHost extends ConsumerWidget {
  const AlertHost({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.listen<AlertState>(alertControllerProvider, (AlertState? _, AlertState _) {});
    return child;
  }
}
