import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../features/alert/alert_status_strip.dart';
import '../l10n/generated/app_localizations.dart';

/// Écran d'accueil provisoire de l'app passager, sans fonction métier.
///
/// Il sera remplacé au lot 1 par l'accueil décrit dans
/// `docs/conception/maquettes.md` (carte, « Où allez-vous ? », repères).
class HomeScreen extends StatelessWidget {
  /// Crée l'écran d'accueil.
  const HomeScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme textTheme = Theme.of(context).textTheme;

    return Scaffold(
      backgroundColor: FidjuColors.yellow,
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                // Alerte gardée, envoyée plus tard ou non envoyée (L1-SAF-01).
                const AlertNotice(rideId: null),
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
                const SizedBox(height: 12),
                Text(
                  l10n.homeTagline,
                  textAlign: TextAlign.center,
                  style: textTheme.titleLarge?.copyWith(color: FidjuColors.black),
                ),
                const SizedBox(height: 32),
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: FidjuColors.green,
                    borderRadius: BorderRadius.circular(18),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
                    child: Text(
                      l10n.homeStatus,
                      textAlign: TextAlign.center,
                      style: textTheme.titleMedium?.copyWith(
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
                  style: textTheme.bodyLarge?.copyWith(color: FidjuColors.black),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
