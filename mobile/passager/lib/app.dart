import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app_router.dart';
import 'l10n/generated/app_localizations.dart';

/// Application passager FIDJU, en français seul (ADR 0057) : la langue de l'appareil
/// n'est pas suivie et aucune bascule n'est proposée.
class PassagerApp extends ConsumerWidget {
  /// Crée l'application. À placer sous un `ProviderScope`.
  const PassagerApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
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
