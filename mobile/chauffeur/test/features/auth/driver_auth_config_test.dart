import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  DriverAuthConfig parse({String? origin, String? client, String? redirect}) => DriverAuthConfig.parse(
    origin: origin ?? 'https://keycloak.exemple.test',
    clientId: client ?? 'fidju-tablette-00000000-0000-4000-8000-000000000001',
    redirectUri: redirect ?? 'sn.fidju.chauffeur:/retour-test',
  );

  test('valeurs valides', () {
    final DriverAuthConfig config = parse(origin: 'https://keycloak.exemple.test:8443/');
    expect(config.keycloakOrigin.toString(), 'https://keycloak.exemple.test:8443');
    expect(
      config.authorizationEndpoint.toString(),
      'https://keycloak.exemple.test:8443/auth/realms/fidju/protocol/openid-connect/auth',
    );
    expect(config.redirectUri.toString(), 'sn.fidju.chauffeur:/retour-test');
  });

  test('origine : https seulement, sans chemin, paramètre ni identifiants', () {
    for (final String origin in <String>[
      'http://keycloak.exemple.test',
      'https://keycloak.exemple.test/auth',
      'https://keycloak.exemple.test/?x=1',
      'https://utilisateur@keycloak.exemple.test',
      '',
      'keycloak.exemple.test',
    ]) {
      expect(() => parse(origin: origin), throwsA(isA<DriverAuthConfigException>()), reason: origin);
    }
  });

  test('identifiant du client : forme exacte fidju-tablette-<UUID> en minuscules (ADR 0087)', () {
    for (final String client in <String>[
      '',
      ' ',
      'fidju-tablette-test',
      'fidju-tablette-',
      '00000000-0000-4000-8000-000000000001',
      'FIDJU-TABLETTE-00000000-0000-4000-8000-000000000001',
      'fidju-tablette-00000000-0000-4000-8000-00000000000A',
      'fidju-tablette-00000000-0000-4000-8000-00000000000',
      'fidju-tablette-00000000-0000-4000-8000-0000000000012',
      ' fidju-tablette-00000000-0000-4000-8000-000000000001',
      'fidju-tablette-00000000-0000-4000-8000-000000000001\n',
      'fidju-tablette-00000000-0000-4000-8000-000000000001-suite',
      'fidju-tablette-fidju-tablette-00000000-0000-4000-8000-000000000001',
    ]) {
      expect(() => parse(client: client), throwsA(isA<DriverAuthConfigException>()), reason: client);
    }
    expect(parse(client: 'fidju-tablette-0a1b2c3d-4e5f-4000-8000-00000000abcd').clientId, 'fidju-tablette-0a1b2c3d-4e5f-4000-8000-00000000abcd');
  });

  test('un identifiant refusé n’est pas repris dans le message', () {
    try {
      parse(client: 'fidju-tablette-secret');
      fail('doit échouer');
    } on DriverAuthConfigException catch (error) {
      expect(error.toString(), isNot(contains('secret')));
    }
  });

  test('client absent et adresse de retour avec paramètre ou fragment refusés', () {
    expect(() => parse(client: ' '), throwsA(isA<DriverAuthConfigException>()));
    expect(() => parse(redirect: 'sn.fidju.chauffeur:/retour?x=1'), throwsA(isA<DriverAuthConfigException>()));
    expect(() => parse(redirect: 'sn.fidju.chauffeur:/retour#x'), throwsA(isA<DriverAuthConfigException>()));
    expect(() => parse(redirect: ''), throwsA(isA<DriverAuthConfigException>()));
    // Seul un schéma privé de l'app est admis comme retour : jamais http ni https.
    expect(() => parse(redirect: 'https://keycloak.exemple.test/retour'), throwsA(isA<DriverAuthConfigException>()));
    expect(() => parse(redirect: 'http://exemple.test/retour'), throwsA(isA<DriverAuthConfigException>()));
  });

  test('les messages d’erreur ne reprennent aucune valeur', () {
    try {
      parse(origin: 'http://secret.exemple.test');
      fail('doit échouer');
    } on DriverAuthConfigException catch (error) {
      expect(error.toString(), isNot(contains('secret.exemple.test')));
    }
  });
}
