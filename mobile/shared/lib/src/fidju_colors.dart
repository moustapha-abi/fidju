import 'package:flutter/widgets.dart';

/// Couleurs de l'interface (charte, section 2), distinctes de celles du logo.
abstract final class FidjuColors {
  /// Jaune : action principale, marqueurs des tricycles.
  static const Color yellow = Color(0xFFF6C21C);

  /// Noir : texte, bandeaux d'état.
  static const Color black = Color(0xFF141414);

  /// Vert : disponible, succès, arrivée.
  static const Color green = Color(0xFF1B7A2E);

  /// Blanc : fonds clairs, texte sur fond noir ou vert.
  static const Color white = Color(0xFFFFFFFF);

  static const Color red = Color(0xFFB42318);
  static const Color gray50 = Color(0xFFF4F5F0);
  static const Color gray200 = Color(0xFFE2E4DB);
  static const Color gray600 = Color(0xFF5A5D55);
  static const Color yellowLight = Color(0xFFFEF3CD);
  static const Color greenLight = Color(0xFFE6F2E8);
  static const Color redLight = Color(0xFFFCE9E7);
}
