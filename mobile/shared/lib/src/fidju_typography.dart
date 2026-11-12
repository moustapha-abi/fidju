import 'dart:ui' show FontFeature;

import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';

/// Échelle de la section 3 ; tailles choisies dans les plages de la charte.
abstract final class FidjuTypography {
  /// Préfixe requis pour une police embarquée dans un paquet Flutter.
  static const String fontFamily = 'packages/fidju_shared/Outfit';
  static const List<String> fontFamilyFallback = ['Roboto', 'sans-serif'];

  static TextStyle _style(double size, FontWeight weight) => TextStyle(
    fontFamily: fontFamily,
    fontFamilyFallback: fontFamilyFallback,
    fontSize: size,
    fontWeight: weight,
    height: 1.35,
    color: FidjuColors.black,
  );

  static TextTheme theme({bool tablet = false}) => TextTheme(
    displayLarge: _style(tablet ? 48 : 36, FontWeight.w800).copyWith(
      fontFeatures: const [FontFeature.tabularFigures()],
    ),
    headlineLarge: _style(26, FontWeight.w800),
    titleLarge: _style(tablet ? 23 : 19, FontWeight.w700),
    labelLarge: _style(tablet ? 21 : 18, FontWeight.w700),
    bodyLarge: _style(tablet ? 17 : 16.5, FontWeight.w400),
    bodyMedium: _style(tablet ? 16.5 : 15, FontWeight.w500),
    bodySmall: _style(tablet ? 14 : 12.5, FontWeight.w600),
    labelMedium: _style(14, FontWeight.w600),
  );

  static TextTheme of(BuildContext context) =>
      theme(tablet: FidjuMetrics.isTablet(context));
}
