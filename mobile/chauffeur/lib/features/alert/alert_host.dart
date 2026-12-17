import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_controller.dart';
import 'alert_state.dart';

/// Garde le suivi de l'alerte en vie pendant que l'app tourne (`main.dart`), comme
/// `OutboxHost` pour la file : une alerte restée dans la file est retrouvée dès le démarrage,
/// et son envoi tardif ou son refus se lisent sur la course, écran d'alerte fermé
/// (L1-SAF-01, partie chauffeur 2). Posé avant la file, pour que ses abonnements soient en
/// place avant le premier envoi. Absent des tests des écrans.
class AlertHost extends ConsumerWidget {
  const AlertHost({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.listen<AlertState>(alertControllerProvider, (AlertState? _, AlertState _) {});
    return child;
  }
}
