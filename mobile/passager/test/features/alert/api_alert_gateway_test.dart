import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_state.dart';

import '../ride/order/support.dart' show FakeSession, signedInSession;
import '../ride/price/support.dart' show FakePriceClient, PostedCall;
import 'alert_fakes.dart';

/// Faux client : l'appelant décide de la réponse et on retient ce qui est parti.
class FakeTransport implements AlertTransport {
  /// Réponses successives ; la dernière se répète. Une `ApiResponse` est rendue, tout
  /// autre objet est levé.
  final List<Object> script = <Object>[];
  final List<(String path, Object body, String key)> writes = <(String, Object, String)>[];

  @override
  Future<ApiResponse> post(
    String path, {
    required Object body,
    required String idempotencyKey,
  }) async {
    writes.add((path, body, idempotencyKey));
    final Object next = script.length > 1 ? script.removeAt(0) : script.first;
    if (next is ApiResponse) return next;
    throw next;
  }
}

ApiResponse reply([int status = 201]) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: const <String, Object?>{});

void main() {
  late FakeTransport transport;
  late ApiAlertGateway gateway;
  const String key = '3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f';

  setUp(() {
    transport = FakeTransport();
    gateway = ApiAlertGateway(transport);
  });

  test('l\'opération est celle du contrat : POST /api/v1/safety/alerts', () {
    expect(triggerSafetyAlertOperation.operationId, 'triggerSafetyAlert');
    expect(triggerSafetyAlertOperation.method, 'POST');
    expect(triggerSafetyAlertOperation.path, '/api/v1/safety/alerts');
    expect(triggerSafetyAlertOperation.isModification, isTrue);
  });

  test('201 : envoyée ; la course est dans le corps, la clé dans l\'en-tête, rien d\'autre',
      () async {
    transport.script.add(reply());

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertSent>());
    expect(transport.writes, hasLength(1));
    expect(transport.writes.single.$1, '/api/v1/safety/alerts');
    // Pas de position jointe (question ouverte, réserve R1 de l'issue #545).
    expect(transport.writes.single.$2, <String, Object>{'rideId': rideId});
    expect(transport.writes.single.$3, key);
  });

  test('un succès autre que 201 n\'est jamais « envoyée »', () async {
    transport.script.add(reply(200));

    expect(await gateway.send(rideId, idempotencyKey: key), isA<AlertUnconfirmed>());
  });

  test('coupure ou délai dépassé : rien ne tranche, la clé peut être rejouée', () async {
    for (final NetworkFailure reason in NetworkFailure.values) {
      transport.script
        ..clear()
        ..add(NetworkUnavailable(reason));

      final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

      expect(
        result,
        isA<AlertRetry>().having((AlertRetry r) => r.failure, 'failure', AlertFailure.network),
        reason: '$reason',
      );
    }
  });

  test('coupure puis renvoi : la même clé repart et le renvoi aboutit', () async {
    transport.script.addAll(<Object>[const NetworkUnavailable(NetworkFailure.timeout), reply()]);

    final AlertResult first = await gateway.send(rideId, idempotencyKey: key);
    final AlertResult second = await gateway.send(rideId, idempotencyKey: key);

    expect(first, isA<AlertRetry>());
    expect(second, isA<AlertSent>());
    expect(transport.writes.map(((String, Object, String) w) => w.$3), <String>[key, key]);
  });

  test('409 RIDE_NOT_ACTIVE : refus définitif « course non active »', () async {
    transport.script.add(const ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE'));

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertRefused>());
    expect((result as AlertRefused).failure, AlertFailure.notActive);
  });

  test('4xx définitif : 401 session, 403 accès refusé, 404 course inconnue', () async {
    for (final (int status, AlertFailure expected) in <(int, AlertFailure)>[
      (401, AlertFailure.sessionRequired),
      (403, AlertFailure.forbidden),
      (404, AlertFailure.notFound),
    ]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));
      final AlertResult result = await gateway.send(rideId, idempotencyKey: key);
      expect((result as AlertRefused).failure, expected, reason: '$status');
    }
  });

  test('ACCOUNT_DISABLED : accès refusé', () async {
    transport.script.add(const ApiProblem(status: 403, code: 'ACCOUNT_DISABLED'));

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect((result as AlertRefused).failure, AlertFailure.forbidden);
  });

  test('un code ou un statut inconnu est un refus définitif', () async {
    transport.script.add(const ApiProblem(status: 422, code: 'CODE_DU_FUTUR'));

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect((result as AlertRefused).failure, AlertFailure.refused);
  });

  test('5xx : le cœur a pu enregistrer l\'alerte, la clé peut être rejouée', () async {
    transport.script.add(const ApiProblem(status: 503));

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect(result, isA<AlertRetry>());
    expect((result as AlertRetry).failure, AlertFailure.serverBusy);
  });

  test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : la même clé est déjà en cours', () async {
    transport.script.add(const ApiProblem(status: 409, code: ApiProblem.keyInProgress));

    final AlertResult result = await gateway.send(rideId, idempotencyKey: key);

    expect((result as AlertRetry).failure, AlertFailure.inProgress);
  });

  test('seuls les échecs qui ne tranchent pas peuvent être renvoyés', () {
    expect(
      <AlertFailure>[
        for (final AlertFailure f in AlertFailure.values)
          if (f.canRetry) f,
      ],
      <AlertFailure>[
        AlertFailure.network,
        AlertFailure.serverBusy,
        AlertFailure.inProgress,
        AlertFailure.unexpected,
      ],
    );
  });

  group('avec le contrôleur', () {
    late ProviderContainer container;

    setUp(() {
      container = ProviderContainer(
        overrides: <Override>[
          alertGatewayProvider.overrideWithValue(gateway),
          networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        ],
      );
      addTearDown(container.dispose);
      container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
    });

    test('coupure puis renvoi : une seule clé pour les deux appels, une seule alerte', () async {
      transport.script.addAll(<Object>[
        const NetworkUnavailable(NetworkFailure.timeout),
        reply(),
      ]);
      final AlertController controller = container.read(alertControllerProvider.notifier)
        ..open(rideId);
      await Future<void>.delayed(Duration.zero);

      await controller.send();
      expect(container.read(alertControllerProvider).phase, AlertPhase.failed);
      await controller.send();

      expect(container.read(alertControllerProvider).phase, AlertPhase.sent);
      expect(transport.writes, hasLength(2));
      expect(transport.writes[1].$3, transport.writes[0].$3);
      expect(IdempotencyKey.isValid(transport.writes[0].$3), isTrue);
    });

    test('4xx définitif : la clé suivante est une autre', () async {
      transport.script
        ..add(const ApiProblem(status: 403))
        ..add(reply());
      final AlertController controller = container.read(alertControllerProvider.notifier)
        ..open(rideId);
      await Future<void>.delayed(Duration.zero);

      await controller.send();
      expect(container.read(alertControllerProvider).failure, AlertFailure.forbidden);
      controller.open(rideId);
      await Future<void>.delayed(Duration.zero);
      await controller.send();

      expect(transport.writes[1].$3, isNot(transport.writes[0].$3));
      expect(container.read(alertControllerProvider).phase, AlertPhase.sent);
    });
  });

  group('transport du client d\'API', () {
    test('POST authentifié, corps et Idempotency-Key tels quels', () async {
      final FakePriceClient client = FakePriceClient((PostedCall call) async => reply());

      await ApiAlertTransport(client).post(
        '/api/v1/safety/alerts',
        body: <String, Object>{'rideId': rideId},
        idempotencyKey: key,
      );

      expect(client.calls, hasLength(1));
      expect(client.calls.single.path, '/api/v1/safety/alerts');
      expect(client.calls.single.body, <String, Object>{'rideId': rideId});
      expect(client.calls.single.idempotencyKey, key);
      expect(client.calls.single.authenticated, isTrue);
    });

    test('401 : jetons renouvelés, puis un seul renvoi avec la MÊME clé', () async {
      int attempts = 0;
      final FakePriceClient client = FakePriceClient((PostedCall call) async {
        attempts++;
        if (attempts == 1) throw const ApiProblem(status: 401);
        return reply();
      });
      final FakeSession session = FakeSession(signedInSession());

      final ApiResponse response = await ApiAlertTransport(
        client,
        runner: SessionRequestRunner(session),
      ).post('/api/v1/safety/alerts', body: <String, Object>{'rideId': rideId}, idempotencyKey: key);

      expect(response.status, 201);
      expect(client.calls, hasLength(2));
      expect(client.calls[1].idempotencyKey, key);
      expect(session.renewals, 1);
    });
  });
}
