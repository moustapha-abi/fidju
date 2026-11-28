import 'package:flutter/material.dart';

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

/// Profil de taille « grand » des composants (zones tactiles de 64 dp, boutons
/// de 72 dp, champs de 64 dp, textes de la colonne « Tablette » de la charte).
///
/// L'app chauffeur tourne sur un téléphone en portrait (ADR 0056) mais garde
/// ces tailles (ADR 0058) : elle les impose par `FidjuTheme.light(tablet: true)`,
/// quelle que soit la taille de l'écran. Sans ce profil, les composants se
/// règlent sur l'écran (voir [FidjuMetrics.isTablet]).
@immutable
class FidjuLayoutProfile extends ThemeExtension<FidjuLayoutProfile> {
  const FidjuLayoutProfile({required this.large});

  /// Vrai pour les tailles de la colonne « Tablette » de la charte.
  final bool large;

  @override
  FidjuLayoutProfile copyWith({bool? large}) => FidjuLayoutProfile(large: large ?? this.large);

  @override
  FidjuLayoutProfile lerp(ThemeExtension<FidjuLayoutProfile>? other, double t) =>
      other is FidjuLayoutProfile && t >= 0.5 ? other : this;
}

/// Dimensions des composants selon le profil de taille.
abstract final class FidjuMetrics {
  /// Vrai pour les tailles « tablette » : profil imposé par le thème
  /// ([FidjuLayoutProfile], app chauffeur), sinon écran dont le petit côté fait
  /// au moins 600 dp, même en paysage.
  static bool isTablet(BuildContext context) =>
      Theme.of(context).extension<FidjuLayoutProfile>()?.large ??
      MediaQuery.sizeOf(context).shortestSide >= 600;

  static double touchTarget(BuildContext context) => isTablet(context) ? 64 : 48;
  static double buttonHeight(BuildContext context) => isTablet(context) ? 72 : 60;
  static double fieldHeight(BuildContext context) => isTablet(context) ? 64 : 56;
}
