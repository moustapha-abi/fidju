import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../offer_format.dart';

/// Fond de la barre de temps restant sur le panneau noir.
const Color _track = Color(0xFF3A3A3A);

/// Barre et compte à rebours du temps restant pour répondre (maquette c_offre) :
/// barre jaune qui se vide, légende, secondes restantes.
///
/// La valeur est lue en secondes : le pictogramme de l'horloge et le nombre doublent
/// la barre, la couleur ne porte rien seule. Le lecteur d'écran lit une phrase
/// complète, sans annonce à chaque seconde.
class OfferCountdown extends StatelessWidget {
  const OfferCountdown({super.key, required this.remaining, required this.share});

  /// Temps restant.
  final Duration remaining;

  /// Part du délai restant, de 1 à 0.
  final double share;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final int seconds = remainingSeconds(remaining);
    return Semantics(
      container: true,
      label: l10n.offerRemainingSemantics(seconds),
      child: ExcludeSemantics(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            ClipRRect(
              borderRadius: BorderRadius.circular(FidjuRadii.small),
              child: SizedBox(
                height: 12,
                child: Stack(
                  children: <Widget>[
                    const Positioned.fill(child: ColoredBox(color: _track)),
                    Positioned.fill(
                      child: Align(
                        alignment: Alignment.centerLeft,
                        child: FractionallySizedBox(
                          key: const ValueKey<String>('offer-countdown-bar'),
                          widthFactor: share.clamp(0.0, 1.0),
                          heightFactor: 1,
                          child: const ColoredBox(color: FidjuColors.yellow),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: FidjuSpacing.sm),
            Row(
              children: <Widget>[
                const Icon(Icons.schedule, size: 24, color: FidjuColors.gray200),
                const SizedBox(width: FidjuSpacing.sm),
                Expanded(
                  child: Text(
                    l10n.offerRemainingLabel,
                    style: text.bodyMedium!.copyWith(
                      color: FidjuColors.gray200,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                const SizedBox(width: FidjuSpacing.sm),
                Text(
                  l10n.offerRemainingSeconds(seconds),
                  key: const ValueKey<String>('offer-countdown-seconds'),
                  style: text.titleLarge!.copyWith(
                    color: FidjuColors.white,
                    fontFeatures: const <FontFeature>[FontFeature.tabularFigures()],
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
