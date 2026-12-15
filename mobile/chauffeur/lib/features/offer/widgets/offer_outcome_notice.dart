import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Fond des cartes sur le panneau noir (même valeur que l'écran de la course proposée).
const Color _card = Color(0xFF262626);

/// Message de fin de proposition, écrit seul sur l'écran Disponible, sans bouton
/// (maquette `c_offre_refusee` : message d'information au-dessus de l'état). Le
/// message est une région vive : il est lu à voix haute à son apparition.
class OfferOutcomeNotice extends StatelessWidget {
  const OfferOutcomeNotice({super.key, required this.text, this.icon = Icons.info_outline});

  final String text;

  /// Pictogramme jaune de la carte : information par défaut, coche pour un enregistrement
  /// réussi (« Signalement enregistré. »).
  final IconData icon;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return Semantics(
      liveRegion: true,
      container: true,
      child: Container(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        decoration: BoxDecoration(
          color: _card,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            ExcludeSemantics(child: Icon(icon, size: 28, color: FidjuColors.yellow)),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.white)),
            ),
          ],
        ),
      ),
    );
  }
}
