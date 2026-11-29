import 'dart:convert';

import 'package:flutter/services.dart' show AssetBundle, rootBundle;

import 'map_config.dart';

/// Style de carte des apps (ADR 0068, décision 3), versionné dans
/// `assets/map/fidju-carte.json` et produit par `mobile/scripts/generer-style-carte.mjs`.
///
/// Le fichier ne contient aucune adresse : le jeton `{{map-base}}` est remplacé
/// par l'adresse de [MapConfig]. Pas de sprite, pas de service tiers.
abstract final class FidjuMapStyle {
  /// Clé de l'actif, vue depuis une app qui dépend de `fidju_shared`.
  static const String assetKey = 'packages/fidju_shared/assets/map/fidju-carte.json';

  /// Jeton remplacé par l'adresse de la carte.
  static const String baseToken = '{{map-base}}';

  /// Style prêt à donner à la carte : modèle lu dans [bundle] (par défaut
  /// `rootBundle`), adresse injectée.
  static Future<String> load(MapConfig config, {AssetBundle? bundle}) async =>
      fromTemplate(await (bundle ?? rootBundle).loadString(assetKey), config);

  /// Remplace [baseToken] par l'adresse de [config] et vérifie que le résultat
  /// est un style JSON dont les seules adresses sont celles de la carte.
  static String fromTemplate(String template, MapConfig config) {
    if (!template.contains(baseToken)) {
      throw const FormatException('Style de carte sans adresse à renseigner.');
    }
    final String style = template.replaceAll(baseToken, config.baseText);
    final Object? decoded = jsonDecode(style);
    if (decoded is! Map<String, Object?> || decoded['version'] != 8) {
      throw const FormatException('Style de carte invalide.');
    }
    return style;
  }
}
