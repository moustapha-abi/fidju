import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/driver_token_checks.dart';
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

void main() {
  const String client = 'fidju-tablette-00000000-0000-4000-8000-000000000001';

  void expectRefused(String jwt, {String? expectedSubject}) => expect(
    () => verifyDriverToken(jwt, clientId: client, expectedSubject: expectedSubject),
    throwsA(isA<DriverLoginException>().having((e) => e.failure, 'failure', DriverLoginFailure.invalidToken)),
  );

  test('jeton conforme : rôle DRIVER, azp de cette tablette', () {
    verifyDriverToken(driverJwt(), clientId: client);
  });

  test('sans le rôle DRIVER : refusé', () {
    expectRefused(driverJwt(roles: <String>['PASSENGER']));
    expectRefused(driverJwt(roles: <String>['TABLET']));
    expectRefused(driverJwt(roles: <String>[]));
    expectRefused(driverJwt(roles: <String>['OPERATOR', 'ADMIN']));
  });

  test('avec un autre azp ou sans azp : refusé', () {
    expectRefused(driverJwt(azp: 'fidju-tablette-autre'));
    expectRefused(driverJwt(azp: 'fidju-driver-app'));
    expectRefused(driverJwt(azp: null));
  });

  test('au déverrouillage, un autre sub est refusé', () {
    verifyDriverToken(driverJwt(sub: 'chauffeur-1'), clientId: client, expectedSubject: 'chauffeur-1');
    expectRefused(driverJwt(sub: 'chauffeur-2'), expectedSubject: 'chauffeur-1');
  });

  test('jeton illisible ou sans sub : refusé', () {
    expectRefused('pas-un-jwt');
    expectRefused('a.b.c');
    expectRefused('');
  });

  test('les messages ne reprennent ni jeton ni revendication', () {
    final String jwt = driverJwt(sub: 'sub-secret', roles: <String>['PASSENGER']);
    try {
      verifyDriverToken(jwt, clientId: client);
      fail('doit échouer');
    } on DriverLoginException catch (error) {
      expect(error.toString(), isNot(contains('sub-secret')));
      expect(error.toString(), isNot(contains(jwt)));
    }
  });
}
