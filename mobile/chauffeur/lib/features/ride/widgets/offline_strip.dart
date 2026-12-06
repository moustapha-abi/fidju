import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../queue/widgets/strip_see_link.dart';

/// Bandeau « Hors réseau » de la charte : fond `#262626`, filet jaune à gauche,
/// icône jaune, texte blanc. Il dit l'état du réseau et ce qui en découle pour
/// les actions du chauffeur.
///
/// Avec [onSee] et [seeLabel] (« Voir »), le bandeau entier est touchable (48 dp au
/// moins) et ouvre l'écran « En attente d'envoi ».
class RideOfflineStrip extends StatelessWidget {
  const RideOfflineStrip({super.key, required this.message, this.onSee, this.seeLabel, this.seeSemanticLabel})
    : assert(message != ''),
      assert(onSee == null || (seeLabel != null && seeLabel != ''));

  final String message;

  /// Ouvre l'écran de la file locale ; `null` : bandeau seulement informatif.
  final VoidCallback? onSee;

  /// Mot du lien, requis avec [onSee].
  final String? seeLabel;

  /// Libellé accessible du bandeau touchable (« Hors réseau, voir les actions en attente »).
  final String? seeSemanticLabel;

  /// Fond des bandeaux et des cartes sombres du panneau.
  static const Color background = Color(0xFF262626);

  @override
  Widget build(BuildContext context) {
    // Texte agrandi : le mot « Voir » passe sous le message au lieu de lui voler
    // sa largeur (le message ferait sinon une colonne de quelques lettres).
    final bool stacked = onSee != null && MediaQuery.textScalerOf(context).scale(14) / 14 > 1.3;
    final Widget messageText = Text(
      this.message,
      style: FidjuTypography.of(context).bodyMedium!.copyWith(
        color: FidjuColors.white,
        fontSize: 14.5,
        fontWeight: FontWeight.w700,
      ),
    );
    final Widget content = IntrinsicHeight(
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
                    child: stacked
                        ? Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: <Widget>[
                              messageText,
                              const SizedBox(height: FidjuSpacing.sm),
                              StripSeeLink(label: seeLabel!),
                            ],
                          )
                        : messageText,
                  ),
                  if (onSee != null && !stacked) ...<Widget>[
                    const SizedBox(width: FidjuSpacing.sm),
                    StripSeeLink(label: seeLabel!),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    );
    return Semantics(
      liveRegion: true,
      container: true,
      child: ClipRRect(
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        child: onSee == null
            ? ColoredBox(color: background, child: content)
            : Material(
                color: background,
                child: Semantics(
                  button: true,
                  label: seeSemanticLabel ?? message,
                  excludeSemantics: true,
                  onTap: onSee,
                  child: InkWell(
                    onTap: onSee,
                    child: ConstrainedBox(constraints: const BoxConstraints(minHeight: 48), child: content),
                  ),
                ),
              ),
      ),
    );
  }
}
