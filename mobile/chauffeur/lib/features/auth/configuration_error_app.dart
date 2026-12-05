import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../l10n/generated/app_localizations.dart';

/// Écran affiché à la place de l'app quand la configuration de connexion est
/// absente ou invalide (voir `DriverAuthConfig.fromEnvironment`). L'app ne
/// démarre pas, mais ne se ferme pas en boucle : le chauffeur est renvoyé au
/// gestionnaire de flotte. Le message ne reprend aucune valeur de configuration.
class ConfigurationErrorApp extends StatelessWidget {
  const ConfigurationErrorApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: Builder(
      builder: (BuildContext context) {
        final AppLocalizations l10n = AppLocalizations.of(context);
        return Scaffold(
          backgroundColor: FidjuColors.black,
          body: SafeArea(
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Center(
                child: Text(
                  l10n.configurationMissing,
                  style: Theme.of(context).textTheme.headlineLarge?.copyWith(color: FidjuColors.white),
                ),
              ),
            ),
          ),
        );
      },
    ),
  );
}
