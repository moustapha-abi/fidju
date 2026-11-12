import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_typography.dart';

/// Thème Material commun aux applications FIDJU.
abstract final class FidjuTheme {
  /// Famille embarquée dans le paquet, graisses 400 à 800.
  static const String fontFamily = FidjuTypography.fontFamily;

  /// Polices de repli quand Outfit n'est pas disponible sur l'appareil.
  static const List<String> fontFamilyFallback = FidjuTypography.fontFamilyFallback;

  /// Thème clair de la charte.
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
      textSelectionTheme: const TextSelectionThemeData(
        cursorColor: FidjuColors.black,
        selectionColor: FidjuColors.yellow,
        selectionHandleColor: FidjuColors.black,
      ),
    );
  }
}
