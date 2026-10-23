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

  test('la police Outfit est déclarée avec ses polices de repli', () {
    final TextStyle? body = FidjuTheme.light().textTheme.bodyMedium;

    expect(body?.fontFamily, FidjuTheme.fontFamily);
    expect(body?.fontFamilyFallback, FidjuTheme.fontFamilyFallback);
  });

  test('les couples texte et fond de la charte respectent le contraste WCAG AA', () {
    const double minimumAA = 4.5;

    expect(contrastRatio(FidjuColors.black, FidjuColors.yellow), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.white, FidjuColors.green), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.white, FidjuColors.black), greaterThanOrEqualTo(minimumAA));
    expect(contrastRatio(FidjuColors.black, FidjuColors.white), greaterThanOrEqualTo(minimumAA));
  });
}
