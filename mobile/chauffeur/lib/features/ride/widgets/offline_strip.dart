import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Bandeau « Hors réseau » de la charte : fond `#262626`, filet jaune à gauche,
/// icône jaune, texte blanc. Il dit l'état du réseau et ce qui en découle pour
/// les actions du chauffeur.
class RideOfflineStrip extends StatelessWidget {
  const RideOfflineStrip({super.key, required this.message}) : assert(message != '');

  final String message;

  /// Fond des bandeaux et des cartes sombres du panneau.
  static const Color background = Color(0xFF262626);

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: ClipRRect(
      borderRadius: BorderRadius.circular(FidjuRadii.card),
      child: ColoredBox(
        color: background,
        child: IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              const ColoredBox(color: FidjuColors.yellow, child: SizedBox(width: 4)),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: FidjuSpacing.lg,
                    vertical: FidjuSpacing.md,
                  ),
                  child: Row(
                    children: <Widget>[
                      const ExcludeSemantics(
                        child: Icon(Icons.wifi_off_outlined, color: FidjuColors.yellow, size: 24),
                      ),
                      const SizedBox(width: FidjuSpacing.md),
                      Expanded(
                        child: Text(
                          message,
                          style: FidjuTypography.of(context).bodyMedium!.copyWith(
                            color: FidjuColors.white,
                            fontSize: 14.5,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
