import 'package:chauffeur/features/tracking/driver_position_config.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('DriverPositionConfig.parse', () {
    test('une valeur valide allume les positions et donne l\'intervalle en secondes', () {
      final DriverPositionConfig config = DriverPositionConfig.parse('90');
      expect(config.enabled, isTrue);
      expect(config.configRefreshInterval, const Duration(seconds: 90));
    });

    test('espaces autour et zéros devant sont admis', () {
      expect(DriverPositionConfig.parse(' 007 ').configRefreshInterval, const Duration(seconds: 7));
    });

    test('absent, vide ou blanc : éteintes', () {
      for (final String? raw in <String?>[null, '', '   ']) {
        expect(DriverPositionConfig.parse(raw).enabled, isFalse, reason: '$raw');
        expect(DriverPositionConfig.parse(raw).configRefreshInterval, isNull, reason: '$raw');
      }
    });

    test('nul ou négatif : éteintes', () {
      for (final String raw in <String>['0', '00', '-1', '-300']) {
        expect(DriverPositionConfig.parse(raw).enabled, isFalse, reason: raw);
      }
    });

    test('illisible : éteintes (décimale, exposant, préfixe, signe, texte, unité)', () {
      for (final String raw in <String>[
        '1.5',
        '1e3',
        '0x10',
        '+5',
        'abc',
        '5 s',
        '5s',
        '1 0',
        '٣٠',
        'true',
      ]) {
        expect(DriverPositionConfig.parse(raw).enabled, isFalse, reason: raw);
      }
    });

    test('un nombre hors de la borne technique : éteintes, sans lever', () {
      expect(DriverPositionConfig.parse('9007199254').enabled, isTrue);
      expect(DriverPositionConfig.parse('9007199255').enabled, isFalse);
      expect(DriverPositionConfig.parse('99999999999999999999999').enabled, isFalse);
    });

    test('le réglage de compilation absent de ce test donne l\'état éteint', () {
      expect(DriverPositionConfig.buildConfigRefreshSeconds, isEmpty);
      expect(DriverPositionConfig.fromEnvironment().enabled, isFalse);
      expect(DriverPositionConfig.off.enabled, isFalse);
    });

    test('toString ne donne pas la valeur', () {
      expect(DriverPositionConfig.parse('123').toString(), isNot(contains('123')));
    });
  });
}
