import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Bouton occupé pendant l'envoi : grisé, avec sous lui l'anneau (24 dp) et le
/// message au corps de texte de la charte (15 sp, adaptable). Un seul élément
/// pour les lecteurs d'écran : libellé puis message.
class BusyOrderButton extends StatelessWidget {
  /// Crée le bouton occupé.
  const BusyOrderButton({super.key, required this.label, required this.message});

  /// Libellé du bouton.
  final String label;

  /// Ce qui se passe (« Envoi de votre commande… »).
  final String message;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return MergeSemantics(
      child: Semantics(
        liveRegion: true,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Container(
              constraints: BoxConstraints(minHeight: FidjuMetrics.buttonHeight(context)),
              alignment: Alignment.center,
              padding: const EdgeInsets.symmetric(
                horizontal: FidjuSpacing.xl,
                vertical: FidjuSpacing.md,
              ),
              decoration: BoxDecoration(
                color: FidjuColors.gray200,
                borderRadius: BorderRadius.circular(FidjuRadii.button),
              ),
              child: Text(
                label,
                textAlign: TextAlign.center,
                style: text.labelLarge!.copyWith(color: FidjuColors.gray600),
              ),
            ),
            const SizedBox(height: FidjuSpacing.sm),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: <Widget>[
                // Disque noir : garde l'anneau jaune identifiable (contraste > 3).
                ExcludeSemantics(
                  child: Container(
                    padding: const EdgeInsets.all(FidjuSpacing.xs),
                    decoration: const BoxDecoration(
                      color: FidjuColors.black,
                      shape: BoxShape.circle,
                    ),
                    child: const SizedBox.square(
                      dimension: 24,
                      child: CircularProgressIndicator(
                        color: FidjuColors.yellow,
                        backgroundColor: FidjuColors.black,
                        strokeWidth: 3,
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: FidjuSpacing.sm),
                Flexible(child: Text(message, style: text.bodyMedium)),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
