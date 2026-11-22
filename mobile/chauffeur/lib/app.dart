import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app_router.dart';
import 'l10n/generated/app_localizations.dart';

/// Application chauffeur FIDJU, en français seul (ADR 0057) : la langue de l'appareil
/// n'est pas suivie et aucune bascule n'est proposée.
class ChauffeurApp extends ConsumerWidget {
  /// Crée l'application. À placer sous un `ProviderScope`.
  const ChauffeurApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return MaterialApp.router(
      onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
      theme: FidjuTheme.light(),
      locale: const Locale('fr'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: const <LocalizationsDelegate<dynamic>>[
        ...AppLocalizations.localizationsDelegates,
        ...WolofFallbackLocalizations.delegates,
      ],
      routerConfig: ref.watch(appRouterProvider),
    );
  }
}
