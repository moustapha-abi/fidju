import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';

/// Charge les vraies fontes pour les captures (les tests utilisent sinon Ahem).
Future<void> loadCaptureFonts() async {
  final FontLoader outfit = FontLoader(FidjuTypography.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    outfit.addFont(rootBundle.load('packages/fidju_shared/fonts/Outfit-$weight.ttf'));
  }
  await outfit.load();
  final FontLoader icons = FontLoader('MaterialIcons');
  icons.addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
  await icons.load();
}
