import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';

/// Ne montre l'écran protégé qu'une fois la session ouverte. Pendant la lecture
/// du stockage au démarrage, et jusqu'à ce que la garde ramène à la connexion,
/// un écran d'attente neutre s'affiche : aucun contenu local (planning,
/// récapitulatif, course) n'est rendu avant la décision de la session (réserve R2
/// de l'avis de conformité de la PR #392).
class SessionGate extends ConsumerWidget {
  const SessionGate({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final SessionState? session = ref.watch(sessionControllerProvider).value;
    if (session is SessionSignedIn) return child;
    return const NeutralWaitScreen();
  }
}

/// Écran d'attente : le logo n'y figure pas, seulement l'anneau et un libellé.
class NeutralWaitScreen extends StatelessWidget {
  const NeutralWaitScreen({super.key});

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(child: LoadingState(message: AppLocalizations.of(context).startupLoading)),
  );
}
