import 'package:flutter/widgets.dart';

/// Espacements de la grille de 4 dp (charte, section 4).
abstract final class FidjuSpacing {
  static const double xs = 4;
  static const double sm = 8;
  static const double smPlus = 10;
  static const double md = 12;
  static const double mdPlus = 14;
  static const double lg = 16;
  static const double xl = 20;
  static const double xxl = 24;
  static const double xxxl = 32;
}

/// Rayons de la charte, sections 0 et 4.
abstract final class FidjuRadii {
  static const double small = 12;

  /// Plaque blanche du logo sans slogan et de l'icône (section 0).
  static const double logo = 14;

  /// Cartes compactes et encarts (14 à 16 px, section 4).
  static const double card = 14;
  static const double field = 16;
  static const double button = 18;
  static const double dialog = 24;
  static const double bottomSheet = 28;
}

/// Une tablette a un petit côté d'au moins 600 dp, même en paysage.
abstract final class FidjuMetrics {
  static bool isTablet(BuildContext context) =>
      MediaQuery.sizeOf(context).shortestSide >= 600;

  static double touchTarget(BuildContext context) => isTablet(context) ? 64 : 48;
  static double buttonHeight(BuildContext context) => isTablet(context) ? 72 : 60;
  static double fieldHeight(BuildContext context) => isTablet(context) ? 64 : 56;
}
