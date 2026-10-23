import 'package:flutter/material.dart';

import 'fidju_colors.dart';

/// Thème Material commun aux applications FIDJU.
abstract final class FidjuTheme {
  /// Famille de police de la charte.
  ///
  /// Les fichiers de la police Outfit ne sont pas encore embarqués : tant
  /// qu'ils manquent, Flutter utilise les polices de repli, puis la police
  /// du système.
  static const String fontFamily = 'Outfit';

  /// Polices de repli quand Outfit n'est pas disponible sur l'appareil.
  static const List<String> fontFamilyFallback = <String>['Roboto', 'sans-serif'];

  /// Thème clair de la charte.
  static ThemeData light() {
    return ThemeData(
      colorScheme: const ColorScheme.light(
        primary: FidjuColors.yellow,
        onPrimary: FidjuColors.black,
        secondary: FidjuColors.green,
        onSecondary: FidjuColors.white,
        surface: FidjuColors.white,
        onSurface: FidjuColors.black,
      ),
      scaffoldBackgroundColor: FidjuColors.white,
      fontFamily: fontFamily,
      fontFamilyFallback: fontFamilyFallback,
    );
  }
}
