import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../l10n/generated/app_localizations.dart';

/// Écran d'accueil provisoire de l'app chauffeur, sans fonction métier.
///
/// Mise en page paysage reprenant la maquette « Course proposée » de
/// `docs/conception/maquettes.md` : zone principale à gauche, panneau noir à
/// droite. Le contenu réel (carte, course, caisse) arrive au lot 1.
class HomeScreen extends StatelessWidget {
  /// Crée l'écran d'accueil.
  const HomeScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme textTheme = Theme.of(context).textTheme;

    return Scaffold(
      body: Row(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Expanded(
            flex: 3,
            child: ColoredBox(
              color: FidjuColors.yellow,
              child: SafeArea(
                right: false,
                child: Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(32),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        Semantics(
                          header: true,
                          child: Text(
                            l10n.appTitle,
                            textAlign: TextAlign.center,
                            style: textTheme.displayMedium?.copyWith(
                              color: FidjuColors.black,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                        ),
                        const SizedBox(height: 16),
                        Text(
                          l10n.homeTagline,
                          textAlign: TextAlign.center,
                          style: textTheme.headlineSmall?.copyWith(color: FidjuColors.black),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          ),
          Expanded(
            flex: 2,
            child: ColoredBox(
              color: FidjuColors.black,
              child: SafeArea(
                left: false,
                child: Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(32),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        DecoratedBox(
                          decoration: BoxDecoration(
                            color: FidjuColors.green,
                            borderRadius: BorderRadius.circular(18),
                          ),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
                            child: Text(
                              l10n.homeStatus,
                              textAlign: TextAlign.center,
                              style: textTheme.titleLarge?.copyWith(
                                color: FidjuColors.white,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(height: 24),
                        Text(
                          l10n.currentLanguage,
                          textAlign: TextAlign.center,
                          style: textTheme.titleMedium?.copyWith(color: FidjuColors.white),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
