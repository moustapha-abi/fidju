import 'dart:convert';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart' show FlutterError;
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

ApiConfig api(String url, {bool debug = false}) => ApiConfig(baseUrl: Uri.parse(url), debug: debug);

void main() {
  group('MapConfig.fromEnvironment', () {
    test("sans réglage propre : adresse de l'API suivie de /carte", () {
      final MapConfig config = MapConfig.fromEnvironment(
        debug: false,
        mapBaseUrl: '',
        api: api('https://recette.fidju.sn'),
      );
      expect(config.baseText, 'https://recette.fidju.sn/carte');
      expect(config.pmtilesSource, 'pmtiles://https://recette.fidju.sn/carte/ziguinchor.pmtiles');
      expect(config.glyphsTemplate, 'https://recette.fidju.sn/carte/polices/{fontstack}/{range}.pbf');
    });

    test("l'adresse de l'API peut porter un chemin", () {
      final MapConfig config = MapConfig.fromEnvironment(
        debug: false,
        mapBaseUrl: '',
        api: api('https://api.exemple.test/fidju/'),
      );
      expect(config.baseText, 'https://api.exemple.test/fidju/carte');
    });

    test('FIDJU_MAP_BASE_URL prime sur celle de l\'API, barre finale retirée', () {
      final MapConfig config = MapConfig.fromEnvironment(
        debug: false,
        mapBaseUrl: 'https://recette.fidju.sn/carte/',
        api: api('https://autre.exemple.test'),
      );
      expect(config.baseText, 'https://recette.fidju.sn/carte');
    });

    test('port conservé', () {
      final MapConfig config = MapConfig.fromEnvironment(
        debug: false,
        mapBaseUrl: 'https://carte.exemple.test:8443/carte',
      );
      expect(config.baseText, 'https://carte.exemple.test:8443/carte');
    });

    test('publication : adresse http refusée, hôte local compris', () {
      for (final String url in <String>[
        'http://carte.exemple.test/carte',
        'http://10.0.2.2:8080/carte',
        'ftp://carte.exemple.test/carte',
      ]) {
        expect(
          () => MapConfig.fromEnvironment(debug: false, mapBaseUrl: url),
          throwsA(isA<MapConfigException>()),
          reason: url,
        );
      }
    });

    test('debug : http admis seulement vers un hôte local', () {
      final MapConfig local = MapConfig.fromEnvironment(
        debug: true,
        mapBaseUrl: 'http://10.0.2.2:8080/carte',
      );
      expect(local.baseText, 'http://10.0.2.2:8080/carte');
      expect(
        () => MapConfig.fromEnvironment(debug: true, mapBaseUrl: 'http://carte.exemple.test/carte'),
        throwsA(isA<MapConfigException>()),
      );
    });

    test('publication sans adresse de carte ni d\'API : refusée, sans repli', () {
      expect(
        () => MapConfig.fromEnvironment(debug: false, mapBaseUrl: '', api: null),
        throwsA(isA<ApiConfigException>()),
      );
    });

    test('adresse sans hôte, identifiants, paramètres ou fragment : refusée', () {
      for (final String url in <String>[
        'pas une adresse',
        'https://u:p@carte.exemple.test/carte',
        'https://carte.exemple.test/carte?cle=1',
        'https://carte.exemple.test/carte#x',
      ]) {
        expect(
          () => MapConfig.fromEnvironment(debug: false, mapBaseUrl: url),
          throwsA(isA<MapConfigException>()),
          reason: url,
        );
      }
    });

    test("le message d'erreur ne reprend pas l'adresse fournie", () {
      try {
        MapConfig.fromEnvironment(debug: false, mapBaseUrl: 'http://secret.exemple.test/carte');
        fail('une exception était attendue');
      } on MapConfigException catch (e) {
        expect(e.toString(), isNot(contains('secret')));
      }
    });
  });

  group('FidjuMapStyle', () {
    final MapConfig config = MapConfig.fromEnvironment(
      debug: false,
      mapBaseUrl: 'https://recette.fidju.sn/carte',
    );
    final String template = File('assets/map/fidju-carte.json').readAsStringSync();

    test('le modèle versionné ne contient aucune adresse en dur ni sprite', () {
      expect(template, isNot(contains('http://')));
      expect(template, isNot(contains('https://')));
      expect(jsonDecode(template), isA<Map<String, Object?>>());
      expect((jsonDecode(template) as Map<String, Object?>).containsKey('sprite'), isFalse);
      expect(template, contains(FidjuMapStyle.baseToken));
    });

    test('les adresses de tuiles et de glyphes viennent de la configuration', () {
      final Map<String, Object?> style =
          jsonDecode(FidjuMapStyle.fromTemplate(template, config)) as Map<String, Object?>;
      expect(style['version'], 8);
      expect(style['glyphs'], config.glyphsTemplate);
      final Map<String, Object?> sources = style['sources']! as Map<String, Object?>;
      expect((sources['protomaps']! as Map<String, Object?>)['url'], config.pmtilesSource);
      expect(sources, hasLength(1));
      expect(style.containsKey('sprite'), isFalse);
    });

    test("le style rendu ne parle qu'à l'origine de la carte", () {
      final String style = FidjuMapStyle.fromTemplate(template, config);
      final Iterable<RegExpMatch> urls = RegExp(r'https?://[^"/]+').allMatches(style);
      expect(urls.map((RegExpMatch m) => m.group(0)).toSet(), <String?>{'https://recette.fidju.sn'});
    });

    test('un modèle sans jeton ou invalide est refusé', () {
      expect(() => FidjuMapStyle.fromTemplate('{"version":8}', config), throwsFormatException);
      expect(() => FidjuMapStyle.fromTemplate('{"version":7,"a":"{{map-base}}"}', config), throwsFormatException);
    });

    test("le fond reprend la couleur de carte de la charte et les couches viennent d'une seule source", () {
      final Map<String, Object?> style = jsonDecode(template) as Map<String, Object?>;
      final List<Object?> layers = style['layers']! as List<Object?>;
      final Map<String, Object?> background = layers.first! as Map<String, Object?>;
      expect(background['id'], 'background');
      expect((background['paint']! as Map<String, Object?>)['background-color'], '#eef0e6');
      for (final Object? layer in layers.skip(1)) {
        final Map<String, Object?> l = layer! as Map<String, Object?>;
        expect(l['source'], 'protomaps', reason: '${l['id']}');
      }
    });

    test('load lit le modèle dans le lot d\'actifs fourni', () async {
      final AssetBundle bundle = _OneAssetBundle(template);
      final String style = await FidjuMapStyle.load(config, bundle: bundle);
      expect(style, contains('https://recette.fidju.sn/carte/ziguinchor.pmtiles'));
    });
  });
}

class _OneAssetBundle extends CachingAssetBundle {
  _OneAssetBundle(this.content);

  final String content;

  @override
  Future<ByteData> load(String key) async {
    if (key != FidjuMapStyle.assetKey) throw FlutterError('actif inconnu : $key');
    return ByteData.sublistView(const Utf8Encoder().convert(content));
  }
}
