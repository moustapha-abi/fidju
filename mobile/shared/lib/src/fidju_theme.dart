import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

/// Thème Material commun aux applications FIDJU.
abstract final class FidjuTheme {
  /// Famille embarquée dans le paquet, graisses 400 à 800.
  static const String fontFamily = FidjuTypography.fontFamily;

  /// Polices de repli quand Outfit n'est pas disponible sur l'appareil.
  static const List<String> fontFamilyFallback = FidjuTypography.fontFamilyFallback;

  /// Thème clair de la charte. [tablet] impose le profil de taille « grand »
  /// ([FidjuLayoutProfile]) : app chauffeur, quelle que soit la taille de l'écran.
  static ThemeData light({bool tablet = false}) {
    return ThemeData(
      colorScheme: const ColorScheme.light(
        primary: FidjuColors.yellow,
        onPrimary: FidjuColors.black,
        secondary: FidjuColors.green,
        onSecondary: FidjuColors.white,
        surface: FidjuColors.white,
        onSurface: FidjuColors.black,
        error: FidjuColors.red,
        onError: FidjuColors.white,
      ),
      scaffoldBackgroundColor: FidjuColors.white,
      fontFamily: fontFamily,
      fontFamilyFallback: fontFamilyFallback,
      textTheme: FidjuTypography.theme(tablet: tablet),
      extensions: <ThemeExtension<dynamic>>[if (tablet) const FidjuLayoutProfile(large: true)],
      textSelectionTheme: const TextSelectionThemeData(
        cursorColor: FidjuColors.black,
        selectionColor: FidjuColors.yellow,
        selectionHandleColor: FidjuColors.black,
      ),
    );
  }
}
