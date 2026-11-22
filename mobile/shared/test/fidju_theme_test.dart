import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

/// Rapport de contraste WCAG 2.x entre deux couleurs opaques.
double contrastRatio(Color a, Color b) {
  final double luminanceA = a.computeLuminance();
  final double luminanceB = b.computeLuminance();
  final double lighter = luminanceA > luminanceB ? luminanceA : luminanceB;
  final double darker = luminanceA > luminanceB ? luminanceB : luminanceA;
  return (lighter + 0.05) / (darker + 0.05);
}

void main() {
  test('les couleurs de la charte ont les valeurs attendues', () {
    expect(FidjuColors.yellow, const Color(0xFFF6C21C));
    expect(FidjuColors.black, const Color(0xFF141414));
    expect(FidjuColors.green, const Color(0xFF1B7A2E));
  });

  test('le thème reprend les couleurs de la charte', () {
    final ThemeData theme = FidjuTheme.light();

    expect(theme.colorScheme.primary, FidjuColors.yellow);
    expect(theme.colorScheme.onPrimary, FidjuColors.black);
    expect(theme.colorScheme.secondary, FidjuColors.green);
    expect(theme.colorScheme.onSecondary, FidjuColors.white);
    expect(theme.colorScheme.onSurface, FidjuColors.black);
  });

  test('le thème applique Outfit avec ses polices de repli, valeurs littérales de la charte', () {
    for (final TextStyle? style in [
      FidjuTheme.light().textTheme.bodyMedium,
      FidjuTheme.light(tablet: true).textTheme.displayLarge,
    ]) {
      expect(style?.fontFamily, 'packages/fidju_shared/Outfit');
      expect(style?.fontFamilyFallback, ['Roboto', 'sans-serif']);
    }
    expect(FidjuTheme.light().fontFamily, 'packages/fidju_shared/Outfit');
  });

  test('les couples texte et fond de la charte respectent le contraste WCAG AA', () {
    const double minimumAA = 4.5;

    expect(contrastRatio(FidjuColors.black, FidjuColors.yellow), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.white, FidjuColors.green), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.white, FidjuColors.black), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.black, FidjuColors.white), greaterThanOrEqualTo(minimumAA));

    // Tous les couples supplémentaires utilisés par les composants.
    for (final (Color foreground, Color background) pair in [
      (FidjuColors.white, FidjuColors.red),
      (FidjuColors.red, FidjuColors.white),
      (FidjuColors.red, FidjuColors.gray50),
      (FidjuColors.red, FidjuColors.redLight),
      (FidjuColors.green, FidjuColors.greenLight),
      (FidjuColors.black, FidjuColors.yellowLight),
      (FidjuColors.black, FidjuColors.gray50),
      (FidjuColors.gray600, FidjuColors.gray50),
      (FidjuColors.gray600, FidjuColors.white),
      (FidjuColors.gray600, FidjuColors.gray200),
    ]) {
      expect(contrastRatio(pair.$1, pair.$2), greaterThanOrEqualTo(minimumAA));
    }
    // Icône hors réseau et anneau : contraste non textuel AA (seuil 3).
    expect(contrastRatio(FidjuColors.yellow, FidjuColors.black), greaterThanOrEqualTo(3));
  });

  test('l’échelle téléphone et tablette suit les rôles de la charte', () {
    for (final bool tablet in [false, true]) {
      final TextTheme theme = FidjuTheme.light(tablet: tablet).textTheme;
      expect(theme.displayLarge!.fontSize, tablet ? 48 : 36);
      expect(theme.displayLarge!.fontWeight, FontWeight.w800);
      expect(theme.headlineLarge!.fontSize, 26);
      expect(theme.labelLarge!.fontSize, tablet ? 21 : 18);
      expect(theme.labelLarge!.fontWeight, FontWeight.w700);
      expect(theme.bodySmall!.fontSize, tablet ? 14 : 12.5);
    }
  });
}
