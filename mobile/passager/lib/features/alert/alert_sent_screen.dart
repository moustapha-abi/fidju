import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../l10n/generated/app_localizations.dart';

/// « Alerte envoyée » (maquette `p_alerte_envoyee`) : rouge de la charte, texte blanc.
///
/// N'est posé que sur la réponse `201` du cœur. Le texte ne promet aucun rappel
/// (proposition 14 de `docs/design/README.md`) et l'écran n'offre ni « Appeler
/// l'opérateur » ni position partagée : le numéro n'est pas servi à l'app, la
/// position n'est pas jointe. « Retour au suivi » ferme l'écran ; une seconde
/// alerte reste possible depuis le suivi.
class AlertSentScreen extends StatelessWidget {
  const AlertSentScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Scaffold(
      backgroundColor: FidjuColors.red,
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            key: const ValueKey<String>('alert-sent'),
            padding: const EdgeInsets.all(FidjuSpacing.xxl),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                const Center(
                  child: ExcludeSemantics(
                    child: DecoratedBox(
                      decoration: BoxDecoration(color: FidjuColors.white, shape: BoxShape.circle),
                      child: Padding(
                        padding: EdgeInsets.all(FidjuSpacing.xl),
                        child: Icon(Icons.verified_user_outlined, color: FidjuColors.red, size: 40),
                      ),
                    ),
                  ),
                ),
                const SizedBox(height: FidjuSpacing.xxl),
                Semantics(
                  header: true,
                  liveRegion: true,
                  child: Text(
                    l10n.alertSentTitle,
                    textAlign: TextAlign.center,
                    style: text.headlineLarge!.copyWith(color: FidjuColors.white),
                  ),
                ),
                const SizedBox(height: FidjuSpacing.md),
                Text(
                  l10n.alertSentText,
                  textAlign: TextAlign.center,
                  style: text.bodyLarge!.copyWith(color: FidjuColors.white),
                ),
                const SizedBox(height: FidjuSpacing.xxxl),
                FidjuButton(
                  key: const ValueKey<String>('alert-back-to-tracking'),
                  label: l10n.alertBackToTracking,
                  variant: FidjuButtonVariant.secondary,
                  onPressed: () => unawaited(Navigator.of(context).maybePop()),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
