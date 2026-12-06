import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Faux client : l'appelant décide de la réponse et on retient ce qui est parti.
class FakeTransport implements AlertTransport {
  ApiResponse? response;
  Object? error;
  final List<(String path, Object body, String key)> writes = <(String, Object, String)>[];

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) async {
    writes.add((path, body, idempotencyKey));
    if (error != null) throw error!;
    return response!;
  }
}

ApiResponse created([int status = 201]) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: const <String, Object?>{});

void main() {
  late FakeTransport transport;
  late ApiAlertGateway gateway;
  const String key = '3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f';
  const String rideId = '7c9e6679-7425-40de-944b-e07fc1f90ae7';

  setUp(() {
    transport = FakeTransport();
    gateway = ApiAlertGateway(transport);
  });

  test('l\'opération est celle du contrat : POST /api/v1/safety/alerts', () {
    expect(triggerSafetyAlertOperation.operationId, 'triggerSafetyAlert');
    expect(triggerSafetyAlertOperation.method, 'POST');
    expect(triggerSafetyAlertOperation.path, '/api/v1/safety/alerts');
  });

  test('201 : envoyée ; la course est dans le corps, la clé dans l\'en-tête, rien d\'autre', () async {
    transport.response = created();

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertSent>());
    expect(transport.writes, hasLength(1));
    expect(transport.writes.single.$1, '/api/v1/safety/alerts');
    expect(transport.writes.single.$2, <String, Object>{'rideId': rideId});
    expect(transport.writes.single.$3, key);
  });

  test('un succès autre que 201 n\'est jamais « envoyée »', () async {
    transport.response = created(200);

    expect(await gateway.send(rideId, idempotencyKey: key), isA<AlertUnconfirmed>());
  });

  test('coupure ou délai dépassé : rien ne tranche, la clé peut être rejouée', () async {
    transport.error = const NetworkUnavailable(NetworkFailure.timeout);

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertRetry>().having((AlertRetry r) => r.failure, 'failure', AlertFailure.network));
  });

  test('409 RIDE_NOT_ACTIVE : refus définitif « course non active »', () async {
    transport.error = const ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE', traceId: 'tr-1');

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertRefused>());
    expect((result as AlertRefused).failure, AlertFailure.notActive);
    expect(result.traceId, 'tr-1');
  });

  test('401 : session ; 403 : accès refusé ; 404 : course inconnue', () async {
    for (final (int status, AlertFailure expected) in <(int, AlertFailure)>[
      (401, AlertFailure.sessionRequired),
      (403, AlertFailure.forbidden),
      (404, AlertFailure.notFound),
    ]) {
      transport.error = ApiProblem(status: status);
      final AlertResult result = await gateway.send(rideId, idempotencyKey: key);
      expect((result as AlertRefused).failure, expected, reason: '$status');
    }
  });

  test('TABLET_REVOKED et ACCOUNT_DISABLED : accès refusé', () async {
    for (final String code in <String>['TABLET_REVOKED', 'ACCOUNT_DISABLED']) {
      transport.error = ApiProblem(status: 403, code: code);
      final AlertResult result = await gateway.send(rideId, idempotencyKey: key);
      expect((result as AlertRefused).failure, AlertFailure.forbidden, reason: code);
    }
  });

  test('un code ou un statut inconnu est un refus définitif', () async {
    transport.error = const ApiProblem(status: 422, code: 'CODE_DU_FUTUR');

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect((result as AlertRefused).failure, AlertFailure.refused);
  });

  test('5xx : le cœur a pu enregistrer l\'alerte, la clé peut être rejouée', () async {
    transport.error = const ApiProblem(status: 503, traceId: 'tr-2');

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertRetry>());
    expect((result as AlertRetry).failure, AlertFailure.serverBusy);
    expect(result.traceId, 'tr-2');
  });

  test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : la même clé est déjà en cours', () async {
    transport.error = const ApiProblem(status: 409, code: ApiProblem.keyInProgress);

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect((result as AlertRetry).failure, AlertFailure.inProgress);
  });

  test('seuls les échecs qui ne tranchent pas peuvent être renvoyés', () {
    expect(<AlertFailure>[
      for (final AlertFailure f in AlertFailure.values)
        if (f.canRetry) f,
    ], <AlertFailure>[
      AlertFailure.network,
      AlertFailure.serverBusy,
      AlertFailure.inProgress,
      AlertFailure.unexpected,
    ]);
  });
}
