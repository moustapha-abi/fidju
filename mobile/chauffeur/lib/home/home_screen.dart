import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../l10n/generated/app_localizations.dart';

/// Clé du panneau noir, pour les tests de mise en page.
@visibleForTesting
const Key blackPanelKey = Key('panneau-noir');

/// Écran d'accueil provisoire de l'app chauffeur, sans fonction métier.
///
/// Mise en page portrait (360 × 800 dp, ADR 0056) : zone jaune avec le logo en
/// haut, panneau noir à coins supérieurs arrondis en bas, comme le gabarit
/// « course » de `docs/design/charte.md`. Le contenu réel (carte, course, caisse)
/// arrive avec les stories du lot 1.
class HomeScreen extends StatelessWidget {
  /// Crée l'écran d'accueil.
  const HomeScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme textTheme = Theme.of(context).textTheme;

    return Scaffold(
      // Fond jaune : derrière les coins arrondis du panneau noir, on voit le jaune
      // de la zone du dessus ; le bas de l'écran reste noir (le panneau va jusqu'en bas).
      backgroundColor: FidjuColors.yellow,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Expanded(
            flex: 3,
            child: ColoredBox(
              color: FidjuColors.yellow,
              child: SafeArea(
                bottom: false,
                child: Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(FidjuSpacing.lg),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        FidjuLogo(semanticLabel: l10n.logoLabel, width: 200),
                        const SizedBox(height: FidjuSpacing.lg),
                        Semantics(
                          header: true,
                          child: Text(
                            l10n.appTitle,
                            textAlign: TextAlign.center,
                            style: textTheme.headlineLarge,
                          ),
                        ),
                        const SizedBox(height: FidjuSpacing.sm),
                        Text(
                          l10n.homeTagline,
                          textAlign: TextAlign.center,
                          style: textTheme.bodyLarge,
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
            child: DecoratedBox(
              key: blackPanelKey,
              decoration: const BoxDecoration(
                color: FidjuColors.black,
                borderRadius: BorderRadius.vertical(top: Radius.circular(FidjuRadii.dialog)),
              ),
              child: SafeArea(
                top: false,
                child: Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(FidjuSpacing.lg),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        DecoratedBox(
                          decoration: BoxDecoration(
                            color: FidjuColors.green,
                            borderRadius: BorderRadius.circular(FidjuRadii.button),
                          ),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(
                              horizontal: FidjuSpacing.lg,
                              vertical: FidjuSpacing.md,
                            ),
                            child: Text(
                              l10n.homeStatus,
                              textAlign: TextAlign.center,
                              style: textTheme.titleLarge?.copyWith(color: FidjuColors.white),
                            ),
                          ),
                        ),
                        const SizedBox(height: FidjuSpacing.lg),
                        Text(
                          l10n.currentLanguage,
                          textAlign: TextAlign.center,
                          style: textTheme.bodyMedium?.copyWith(color: FidjuColors.white),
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
