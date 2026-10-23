import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import 'home/home_screen.dart';
import 'l10n/generated/app_localizations.dart';

/// Application chauffeur FIDJU, pour la tablette fixée au tricycle.
class ChauffeurApp extends StatelessWidget {
  /// Crée l'application. [locale] force une langue (tests, futur choix
  /// « FR · WO ») ; sans valeur, la langue de la tablette est utilisée, avec
  /// repli sur le français.
  const ChauffeurApp({super.key, this.locale});

  /// Langue imposée, ou `null` pour suivre la tablette.
  final Locale? locale;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
      theme: FidjuTheme.light(),
      locale: locale,
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: const <LocalizationsDelegate<dynamic>>[
        ...AppLocalizations.localizationsDelegates,
        ...WolofFallbackLocalizations.delegates,
      ],
      home: const HomeScreen(),
    );
  }
}
