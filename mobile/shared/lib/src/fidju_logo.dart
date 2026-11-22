import 'package:flutter/widgets.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';

enum FidjuLogoVariant { complete, wordmark, icon }

/// PNG officiel intact, sur une plaque blanche avec sa zone de protection.
///
/// [width] désigne l'image, hors protection ; une valeur inférieure à la taille
/// minimale de la charte est relevée à cette taille. L'appelant fournit le libellé
/// traduit : « FIDJU » ou « FIDJU. Petit prix, grand confort ! ».
/// Prévoir la place de la plaque ; choisir l'icône dans un espace plus petit.
class FidjuLogo extends StatelessWidget {
  const FidjuLogo({
    super.key,
    required this.semanticLabel,
    this.variant = FidjuLogoVariant.wordmark,
    this.width,
  }) : assert(semanticLabel != '');

  final FidjuLogoVariant variant;
  final String semanticLabel;
  final double? width;

  @override
  Widget build(BuildContext context) {
    final (String file, double ratio, double minimumWidth) = switch (variant) {
      FidjuLogoVariant.complete => ('complet', 1044 / 374, 240),
      FidjuLogoVariant.wordmark => ('sans-slogan', 1026 / 247, 32 * 1026 / 247),
      FidjuLogoVariant.icon => ('icone', 1, 32),
    };
    // Taille minimale de la charte garantie aussi en production : une largeur
    // trop petite est relevée au minimum, jamais affichée telle quelle.
    final double imageWidth = width == null || width! < minimumWidth
        ? minimumWidth
        : width!;
    final double imageHeight = imageWidth / ratio;
    // Pour le complet, la référence reste la hauteur des lettres sans slogan.
    final double protection = variant == FidjuLogoVariant.complete
        ? imageWidth * 247 / 1044 / 4
        : imageHeight / 4;
    return Semantics(
      image: true,
      label: semanticLabel,
      child: ExcludeSemantics(
        child: Container(
          padding: EdgeInsets.all(protection),
          decoration: BoxDecoration(
            color: FidjuColors.white,
            borderRadius: BorderRadius.circular(
              variant == FidjuLogoVariant.complete
                  ? FidjuRadii.dialog
                  : FidjuRadii.logo,
            ),
          ),
          child: Image.asset(
            'assets/logo/logo-fidju-$file.png',
            package: 'fidju_shared',
            width: imageWidth,
            height: imageHeight,
            fit: BoxFit.contain,
          ),
        ),
      ),
    );
  }
}
