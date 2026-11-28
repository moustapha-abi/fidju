import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('ApiConfig.fromEnvironment', () {
    test('publication sans adresse : refusée, sans repli', () {
      expect(
        () => ApiConfig.fromEnvironment(debug: false, baseUrl: ''),
        throwsA(isA<ApiConfigException>()),
      );
    });

    test('publication avec une adresse http : refusée', () {
      expect(
        () => ApiConfig.fromEnvironment(debug: false, baseUrl: 'http://api.exemple.test'),
        throwsA(isA<ApiConfigException>()),
      );
    });

    test('publication avec un hôte local en http : refusée', () {
      expect(
        () => ApiConfig.fromEnvironment(debug: false, baseUrl: 'http://10.0.2.2:8080'),
        throwsA(isA<ApiConfigException>()),
      );
    });

    test('publication avec une adresse https : acceptée', () {
      final ApiConfig config = ApiConfig.fromEnvironment(debug: false, baseUrl: 'https://api.exemple.test');
      expect(config.baseUrl.toString(), 'https://api.exemple.test');
      expect(config.allowsCredentials, isTrue);
    });

    test('adresse sans hôte : refusée', () {
      expect(
        () => ApiConfig.fromEnvironment(debug: true, baseUrl: 'pas une adresse'),
        throwsA(isA<ApiConfigException>()),
      );
    });

    test('le message d\'erreur ne reprend pas l\'adresse fournie', () {
      try {
        ApiConfig.fromEnvironment(debug: false, baseUrl: 'http://secret.exemple.test');
        fail('une ApiConfigException était attendue');
      } on ApiConfigException catch (e) {
        expect(e.toString(), isNot(contains('secret.exemple.test')));
      }
    });

    test('debug sans adresse : repli sur l\'émulateur', () {
      final ApiConfig config = ApiConfig.fromEnvironment(debug: true, baseUrl: '');
      expect(config.baseUrl.toString(), ApiConfig.developmentEmulatorBaseUrl);
      expect(config.allowsCredentials, isTrue);
    });

    test('debug : http admis vers un hôte local seulement', () {
      expect(ApiConfig.fromEnvironment(debug: true, baseUrl: 'http://localhost:8080').allowsCredentials, isTrue);
      expect(ApiConfig.fromEnvironment(debug: true, baseUrl: 'http://127.0.0.1:8080').allowsCredentials, isTrue);
      expect(
        () => ApiConfig.fromEnvironment(debug: true, baseUrl: 'http://api.exemple.test'),
        throwsA(isA<ApiConfigException>()),
      );
    });
  });
}
