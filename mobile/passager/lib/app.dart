import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app_router.dart';
import 'features/account/account_deletion_guard.dart';
import 'features/auth/session_end_login.dart';
import 'features/auth/session_opening.dart';
import 'features/push/push_registration.dart';
import 'features/receipt/receipt_controller.dart';
import 'features/ride/tracking/ride_recovery.dart';
import 'features/rides/my_rides_controller.dart';
import 'l10n/generated/app_localizations.dart';

/// Application passager FIDJU, en français seul (ADR 0057) : la langue de l'appareil
/// n'est pas suivie et aucune bascule n'est proposée.
class PassagerApp extends ConsumerWidget {
  /// Crée l'application. À placer sous un `ProviderScope`.
  const PassagerApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // Course en cours retrouvée à l'ouverture d'une session : ouvre le suivi (L1-RID-01,
    // L1-RID-04, L1-ACC-01).
    ref.watch(rideRecoveryProvider);
    // Suppression du compte : session prise en compte écran ouvert ou non (L1-ACC-03). Avant
    // l'ouverture automatique de l'écran du numéro.
    ref.watch(accountDeletionGuardProvider);
    // Session renouvelée à l'ouverture de l'app et à chaque retour au premier plan, écran du
    // numéro ouvert quand elle prend fin (L1-ACC-01, ADR 0086).
    ref.watch(sessionOpeningProvider);
    ref.watch(sessionEndLoginProvider);
    // Jeton push de l'installation enregistré pour la session ouverte (L1-NOT-01). Sans
    // effet sans configuration Firebase.
    ref.watch(pushRegistrationProvider);
    // Reçu gardé en mémoire effacé dès que le compte s'en va (L1-PAY-04).
    ref.watch(receiptSessionGuardProvider);
    // Liste de « Mes courses » en mémoire effacée de même (L1-PAY-04).
    ref.watch(myRidesSessionGuardProvider);
    return MaterialApp.router(
      onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
      theme: FidjuTheme.light(),
      locale: const Locale('fr'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      routerConfig: ref.watch(appRouterProvider),
      // Pendant la lecture de la session (trousseau) au démarrage : écran
      // d'attente neutre, sans aucun contenu local (avis conformité, R2).
      builder: (BuildContext context, Widget? child) {
        final bool reading = ref.watch(sessionControllerProvider).isLoading;
        if (reading || child == null) {
          return Scaffold(
            body: LoadingState(message: AppLocalizations.of(context).startupLoading),
          );
        }
        return child;
      },
    );
  }
}
