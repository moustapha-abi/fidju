import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app_router.dart';
import 'features/service/closed_recap.dart';
import 'features/service/closed_recap_screen.dart';
import 'l10n/generated/app_localizations.dart';

/// Application chauffeur FIDJU, en français seul (ADR 0057) : la langue de l'appareil
/// n'est pas suivie et aucune bascule n'est proposée.
class ChauffeurApp extends ConsumerWidget {
  /// Crée l'application. À placer sous un `ProviderScope`.
  const ChauffeurApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // Une nouvelle connexion efface le récapitulatif d'un service fermé, déjà
    // déconnecté ; il n'est de toute façon jamais écrit sur l'appareil.
    ref.listen(sessionControllerProvider, (previous, next) {
      if (next.value is SessionSignedIn) ref.read(closedRecapProvider.notifier).clearAfterSignOut();
    });
    return MaterialApp.router(
      debugShowCheckedModeBanner: false,
      onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
      // Profil « grandes tailles » : le téléphone du tricycle se lit à bras tendu
      // (zones tactiles de 64 dp, boutons de 72 dp ; charte, ADR 0056 et 0058).
      theme: FidjuTheme.light(tablet: true),
      locale: const Locale('fr'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      // Le récapitulatif du service fermé reste affiché après la fin de session,
      // jusqu'au geste « Terminer » (ADR 0010).
      builder: (BuildContext context, Widget? child) =>
          ClosedRecapOverlay(child: child ?? const SizedBox.shrink()),
      routerConfig: ref.watch(appRouterProvider),
    );
  }
}
