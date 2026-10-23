import 'package:flutter/widgets.dart';

/// Couleurs de la charte FIDJU (voir `docs/conception/maquettes.md`).
abstract final class FidjuColors {
  /// Jaune : action principale, marqueurs des tricycles.
  static const Color yellow = Color(0xFFF6C21C);

  /// Noir : texte, bandeaux d'état.
  static const Color black = Color(0xFF141414);

  /// Vert : disponible, succès, arrivée.
  static const Color green = Color(0xFF1B7A2E);

  /// Blanc : fonds clairs, texte sur fond noir ou vert.
  static const Color white = Color(0xFFFFFFFF);
}
