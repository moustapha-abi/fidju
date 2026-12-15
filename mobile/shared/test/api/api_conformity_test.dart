import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:yaml/yaml.dart';

/// Contrat d'API, relu depuis la racine du dépôt (le test tourne dans
/// `mobile/shared`). Jamais affiché.
YamlMap _loadContract() =>
    loadYaml(File('../../docs/api/openapi.yaml').readAsStringSync()) as YamlMap;

/// Écarts entre les opérations [declared] et le contrat : opération absente,
/// méthode ou chemin différents. Liste vide si tout est conforme.
List<String> contractProblems(YamlMap contract, Iterable<ApiOperation> declared) {
  final YamlMap paths = contract['paths'] as YamlMap;
  final Map<String, (String, String)> byId = <String, (String, String)>{};
  for (final MapEntry<dynamic, dynamic> pathEntry in paths.entries) {
    final dynamic item = pathEntry.value;
    if (item is! YamlMap) continue;
    for (final String method in <String>['get', 'post', 'put', 'patch', 'delete']) {
      final dynamic operation = item[method];
      if (operation is YamlMap && operation['operationId'] is String) {
        byId[operation['operationId'] as String] = (method.toUpperCase(), pathEntry.key as String);
      }
    }
  }
  final List<String> problems = <String>[];
  for (final ApiOperation operation in declared) {
    final (String, String)? found = byId[operation.operationId];
    if (found == null) {
      problems.add('${operation.operationId} : absente du contrat');
    } else if (found.$1 != operation.method || found.$2 != operation.path) {
      problems.add(
        '${operation.operationId} : le contrat déclare ${found.$1} ${found.$2}, '
        'le client ${operation.method} ${operation.path}',
      );
    }
  }
  return problems;
}

void main() {
  final YamlMap contract = _loadContract();

  test('chaque opération déclarée par le client existe au contrat, même méthode et même chemin', () {
    expect(ApiOperation.declared, isNotEmpty);
    expect(contractProblems(contract, ApiOperation.declared), isEmpty);
  });

  test('exemples : getMyProfile et listLandmarks', () {
    expect(ApiOperation.getMyProfile.method, 'GET');
    expect(ApiOperation.getMyProfile.path, '/api/v1/me');
    expect(ApiOperation.listLandmarks.path, '/api/v1/places/landmarks');
    expect(ApiOperation.createPriceEstimate.method, 'POST');
    expect(ApiOperation.createPriceEstimate.path, '/api/v1/pricing/estimates');
    expect(ApiOperation.createPassengerRide.method, 'POST');
    expect(ApiOperation.createPassengerRide.path, '/api/v1/rides');
    expect(ApiOperation.createPassengerRide.isModification, isTrue);
    expect(ApiOperation.declared, contains(ApiOperation.createPassengerRide));
    expect(ApiOperation.declared, containsAll(<ApiOperation>[
      ApiOperation.getMyProfile, ApiOperation.listLandmarks,
    ]));
  });

  test('fermeture du service et récapitulatif : déclarés, chemins à paramètre', () {
    expect(ApiOperation.closeShift.method, 'POST');
    expect(ApiOperation.closeShift.path, '/api/v1/driver/shifts/{shiftId}/close');
    expect(ApiOperation.closeShift.isModification, isTrue);
    expect(ApiOperation.getShiftSummary.method, 'GET');
    expect(ApiOperation.getShiftSummary.path, '/api/v1/shifts/{shiftId}/summary');
    expect(ApiOperation.declared, containsAll(<ApiOperation>[ApiOperation.closeShift, ApiOperation.getShiftSummary]));
  });

  test('course hélée : création et destination déclarées, chemin à paramètre pour la destination', () {
    expect(ApiOperation.createHailedRide.method, 'POST');
    expect(ApiOperation.createHailedRide.path, '/api/v1/driver/hailed-rides');
    expect(ApiOperation.createHailedRide.isModification, isTrue);
    expect(ApiOperation.setRideDropoff.method, 'PUT');
    expect(ApiOperation.setRideDropoff.path, '/api/v1/rides/{rideId}/dropoff');
    expect(ApiOperation.setRideDropoff.isModification, isTrue);
    expect(
      ApiOperation.declared,
      containsAll(<ApiOperation>[ApiOperation.createHailedRide, ApiOperation.setRideDropoff]),
    );
  });

  test('signalement après la course : déclaré, la course est dans le corps', () {
    expect(ApiOperation.reportRideIssue.operationId, 'reportRideIssue');
    expect(ApiOperation.reportRideIssue.method, 'POST');
    expect(ApiOperation.reportRideIssue.path, '/api/v1/safety/reports');
    expect(ApiOperation.reportRideIssue.isModification, isTrue);
    expect(ApiOperation.declared, contains(ApiOperation.reportRideIssue));
  });

  test('le test échoue pour une opération absente, une méthode ou un chemin faux', () {
    const ApiOperation absent = ApiOperation(
      operationId: 'operationQuiNExistePas', method: 'GET', path: '/api/v1/inconnu',
    );
    const ApiOperation mauvaiseMethode = ApiOperation(
      operationId: 'getMyProfile', method: 'POST', path: '/api/v1/me',
    );
    const ApiOperation mauvaisChemin = ApiOperation(
      operationId: 'listLandmarks', method: 'GET', path: '/api/v1/landmarks',
    );
    expect(contractProblems(contract, <ApiOperation>[absent]), hasLength(1));
    expect(contractProblems(contract, <ApiOperation>[mauvaiseMethode]), hasLength(1));
    expect(contractProblems(contract, <ApiOperation>[mauvaisChemin]), hasLength(1));
    expect(
      contractProblems(contract, <ApiOperation>[...ApiOperation.declared, absent]),
      hasLength(1),
    );
  });

  test('les modifications portent Idempotency-Key, pas les lectures', () {
    expect(ApiOperation.getMyProfile.isModification, isFalse);
    expect(
      const ApiOperation(operationId: 'x', method: 'POST', path: '/x').isModification,
      isTrue,
    );
  });
}
