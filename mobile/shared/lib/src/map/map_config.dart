import 'package:flutter/foundation.dart' show kDebugMode;

import '../api/api_config.dart';

/// Erreur de configuration de la carte : adresse invalide ou non sécurisée hors
/// mode debug. Le message ne reprend pas l'adresse fournie.
class MapConfigException implements Exception {
  const MapConfigException(this.message);

  final String message;

  @override
  String toString() => 'MapConfigException: $message';
}

/// Origine du fond de carte (ADR 0068, décision 3).
///
/// L'adresse vient de `--dart-define=FIDJU_MAP_BASE_URL=<adresse>` ; sans elle,
/// c'est celle de l'API suivie de `/carte` (même origine que le cœur en recette
/// et en production). Mêmes règles que [ApiConfig] : `https` obligatoire hors
/// mode debug, refus au démarrage sinon, aucun repli vers un service public de
/// tuiles. Aucun jeton n'est joint aux requêtes de la carte.
class MapConfig {
  const MapConfig({required this.baseUrl, this.debug = kDebugMode});

  static const String _fromEnvironment = String.fromEnvironment('FIDJU_MAP_BASE_URL');

  /// Nom du fichier de tuiles servi sous [baseUrl].
  static const String tilesFileName = 'ziguinchor.pmtiles';

  /// Lit `FIDJU_MAP_BASE_URL`, ou dérive l'adresse de celle de l'API.
  ///
  /// [mapBaseUrl], [api] et [debug] sont injectables pour les tests. Sans
  /// [mapBaseUrl] et sans [api], l'adresse de l'API est lue par
  /// [ApiConfig.fromEnvironment], qui lève une [ApiConfigException] si elle
  /// manque hors mode debug.
  factory MapConfig.fromEnvironment({
    bool debug = kDebugMode,
    String mapBaseUrl = _fromEnvironment,
    ApiConfig? api,
  }) {
    final String raw = mapBaseUrl.trim();
    final Uri source;
    if (raw.isEmpty) {
      final Uri apiBase = (api ?? ApiConfig.fromEnvironment(debug: debug)).baseUrl;
      source = apiBase.replace(pathSegments: <String>[..._segments(apiBase), 'carte']);
    } else {
      final Uri? parsed = Uri.tryParse(raw);
      if (parsed == null || !parsed.hasAuthority || parsed.host.isEmpty) {
        throw const MapConfigException("FIDJU_MAP_BASE_URL n'est pas une adresse valide.");
      }
      source = parsed;
    }
    if (source.userInfo.isNotEmpty || source.hasQuery || source.hasFragment) {
      throw const MapConfigException(
        "FIDJU_MAP_BASE_URL ne doit contenir ni identifiants, ni paramètres, ni fragment.",
      );
    }
    final bool secure =
        source.scheme == 'https' ||
        (debug && source.scheme == 'http' && ApiConfig.localHosts.contains(source.host));
    if (!secure) {
      throw const MapConfigException(
        'FIDJU_MAP_BASE_URL doit être en https (http est admis seulement en mode debug vers un hôte local).',
      );
    }
    return MapConfig(
      baseUrl: Uri(
        scheme: source.scheme,
        host: source.host,
        port: source.hasPort ? source.port : null,
        pathSegments: _segments(source),
      ),
      debug: debug,
    );
  }

  static List<String> _segments(Uri uri) =>
      uri.pathSegments.where((String s) => s.isNotEmpty).toList(growable: false);

  /// Mode debug : seul à admettre `http` vers un hôte local.
  final bool debug;

  /// Adresse du dossier de la carte, sans barre oblique finale
  /// (exemple : `https://recette.fidju.sn/carte`).
  final Uri baseUrl;

  String get _base {
    final String text = baseUrl.toString();
    return text.endsWith('/') ? text.substring(0, text.length - 1) : text;
  }

  /// Source des tuiles pour le style : `pmtiles://<adresse>/ziguinchor.pmtiles`.
  String get pmtilesSource => 'pmtiles://$_base/$tilesFileName';

  /// Modèle d'adresse des glyphes : `<adresse>/polices/{fontstack}/{range}.pbf`.
  String get glyphsTemplate => '$_base/polices/{fontstack}/{range}.pbf';

  /// Adresse sans barre oblique finale, pour le remplacement dans le style.
  String get baseText => _base;

  /// Page de la licence des données (attribution ODbL). Seule adresse extérieure
  /// de la carte : un lien ouvert dans le navigateur, jamais une ressource chargée.
  static final Uri copyrightUrl = Uri.parse('https://www.openstreetmap.org/copyright');
}
