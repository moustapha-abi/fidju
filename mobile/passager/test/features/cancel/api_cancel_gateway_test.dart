import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/cancel/cancel_gateway.dart';
import 'package:passager/features/cancel/cancel_models.dart';

import '../ride/price/support.dart' show FakePriceClient, PostedCall;
import '../ride/tracking/support.dart' show trackedRideJson;
import 'cancel_fakes.dart';

/// Faux client : l'appelant décide de la réponse et on retient ce qui est parti.
class FakeTransport implements CancelTransport {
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

ApiResponse reply([int status = 200, Object? json]) => ApiResponse(
  status: status,
  headers: const <String, String>{},
  json: json ?? trackedRideJson(status: 'ANNULEE', revision: 7),
);

void main() {
  late FakeTransport transport;
  late ApiCancelGateway gateway;
  const String key = '3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f';
  const String reason = "L'attente est trop longue";

  setUp(() {
    transport = FakeTransport();
    gateway = ApiCancelGateway(transport);
  });

  Future<CancelResult> send() => gateway.cancel(rideId, reason: reason, idempotencyKey: key);

  test('l\'opération est celle du contrat : POST /api/v1/rides/{rideId}/cancel', () {
    expect(ApiOperation.cancelRide.operationId, 'cancelRide');
    expect(ApiOperation.cancelRide.method, 'POST');
    expect(ApiOperation.cancelRide.path, '/api/v1/rides/{rideId}/cancel');
    expect(ApiOperation.cancelRide.isModification, isTrue);
    expect(ApiCancelGateway.pathFor(rideId), '/api/v1/rides/$rideId/cancel');
  });

  test('200 : annulée ; chemin, corps et clé exacts, ni position ni autre champ', () async {
    transport.script.add(reply());

    final CancelResult result = await send();

    expect(result, isA<CancelDone>());
    expect((result as CancelDone).ride!.status, 'ANNULEE');
    expect(transport.writes, hasLength(1));
    expect(transport.writes.single.$1, '/api/v1/rides/$rideId/cancel');
    // Le corps ne porte que le motif : jamais de position (ADR 0084, décision 5).
    expect(transport.writes.single.$2, <String, Object>{'reason': reason});
    expect((transport.writes.single.$2 as Map<String, Object>).containsKey('position'), isFalse);
    expect(transport.writes.single.$3, key);
  });

  test('un identifiant de course est encodé dans le chemin', () {
    expect(ApiCancelGateway.pathFor('a/b c'), '/api/v1/rides/a%2Fb%20c/cancel');
  });

  test('200 avec un corps illisible : annulée quand même, sans course', () async {
    transport.script.add(reply(200, <String, Object?>{'inattendu': true}));

    final CancelResult result = await send();

    expect(result, isA<CancelDone>());
    expect((result as CancelDone).ride, isNull);
  });

  test('un succès autre que 200 n\'est jamais « annulée »', () async {
    for (final int status in <int>[201, 202, 204]) {
      transport.script
        ..clear()
        ..add(reply(status));

      final CancelResult result = await send();

      expect(
        result,
        isA<CancelUnconfirmed>().having(
          (CancelUnconfirmed r) => r.cause,
          'cause',
          CancelDoubtCause.network,
        ),
        reason: '$status',
      );
    }
  });

  test('coupure ou délai dépassé : rien ne tranche, la clé peut être rejouée', () async {
    for (final NetworkFailure failure in NetworkFailure.values) {
      transport.script
        ..clear()
        ..add(NetworkUnavailable(failure));

      final CancelResult result = await send();

      expect(
        result,
        isA<CancelUnconfirmed>().having(
          (CancelUnconfirmed r) => r.cause,
          'cause',
          CancelDoubtCause.network,
        ),
        reason: '$failure',
      );
    }
  });

  test('coupure puis renvoi : la même clé repart et le renvoi aboutit', () async {
    transport.script.addAll(<Object>[const NetworkUnavailable(NetworkFailure.timeout), reply()]);

    final CancelResult first = await send();
    final CancelResult second = await send();

    expect(first, isA<CancelUnconfirmed>());
    expect(second, isA<CancelDone>());
    expect(transport.writes.map(((String, Object, String) w) => w.$3), <String>[key, key]);
  });

  test('409 RIDE_NOT_CANCELLABLE : course non annulable', () async {
    transport.script.add(const ApiProblem(status: 409, code: 'RIDE_NOT_CANCELLABLE'));

    expect(await send(), isA<CancelNotCancellable>());
  });

  test('401, 403, 404 : refus définitifs rangés', () async {
    for (final (int status, CancelRefusal expected) in <(int, CancelRefusal)>[
      (401, CancelRefusal.sessionRequired),
      (403, CancelRefusal.forbidden),
      (404, CancelRefusal.notFound),
      (400, CancelRefusal.refused),
    ]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));

      final CancelResult result = await send();

      expect(result, isA<CancelRefused>(), reason: '$status');
      expect((result as CancelRefused).refusal, expected, reason: '$status');
    }
  });

  test('les codes du contrat l\'emportent sur le statut', () async {
    for (final (String code, int status, CancelRefusal expected) in <(String, int, CancelRefusal)>[
      ('UNAUTHENTICATED', 401, CancelRefusal.sessionRequired),
      ('FORBIDDEN', 403, CancelRefusal.forbidden),
      ('ACCOUNT_DISABLED', 403, CancelRefusal.forbidden),
      ('RESOURCE_NOT_FOUND', 404, CancelRefusal.notFound),
    ]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status, code: code));

      expect(((await send()) as CancelRefused).refusal, expected, reason: code);
    }
  });

  test('un code ou un statut inconnu est un refus définitif', () async {
    transport.script.add(const ApiProblem(status: 422, code: 'CODE_DU_FUTUR'));

    expect(((await send()) as CancelRefused).refusal, CancelRefusal.refused);
  });

  test('409 d\'un autre code que RIDE_NOT_CANCELLABLE : refus définitif, pas « annulation impossible »', () async {
    transport.script.add(const ApiProblem(status: 409, code: ApiProblem.keyReused));

    final CancelResult result = await send();

    expect(result, isA<CancelRefused>());
  });

  test('3xx et 408 : le cœur a pu enregistrer l\'annulation, jamais « rien annulé »', () async {
    for (final int status in <int>[301, 302, 307, 408]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));

      expect(await send(), isA<CancelUnconfirmed>(), reason: '$status');
    }
    for (final int status in <int>[301, 302, 304]) {
      transport.script
        ..clear()
        ..add(reply(status, null));

      expect(await send(), isA<CancelUnconfirmed>(), reason: 'réponse $status');
    }
  });

  test('5xx et 429 : le cœur a pu enregistrer l\'annulation, la clé peut être rejouée', () async {
    for (final int status in <int>[500, 502, 503, 429]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));

      final CancelResult result = await send();

      expect(
        result,
        isA<CancelUnconfirmed>().having(
          (CancelUnconfirmed r) => r.cause,
          'cause',
          CancelDoubtCause.serverBusy,
        ),
        reason: '$status',
      );
    }
  });

  test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : la même clé est déjà en cours', () async {
    transport.script.add(const ApiProblem(status: 409, code: ApiProblem.keyInProgress));

    final CancelResult result = await send();

    expect((result as CancelUnconfirmed).cause, CancelDoubtCause.inProgress);
  });

  group('transport du client d\'API', () {
    test('POST authentifié, corps et Idempotency-Key tels quels', () async {
      final FakePriceClient client = FakePriceClient((PostedCall call) async => reply());

      final CancelResult result = await ApiCancelGateway(
        ApiCancelTransport(client),
      ).cancel(rideId, reason: reason, idempotencyKey: key);

      expect(result, isA<CancelDone>());
      expect(client.calls, hasLength(1));
      expect(client.calls.single.path, '/api/v1/rides/$rideId/cancel');
      expect(client.calls.single.body, <String, Object>{'reason': reason});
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

      final CancelResult result = await ApiCancelGateway(
        ApiCancelTransport(client, runner: SessionRequestRunner(session)),
      ).cancel(rideId, reason: reason, idempotencyKey: key);

      expect(result, isA<CancelDone>());
      expect(client.calls, hasLength(2));
      expect(client.calls[1].idempotencyKey, key);
      expect(client.calls[1].body, client.calls[0].body);
      expect(session.renewals, 1);
    });

    test('401 qui persiste : refus « session terminée », rien d\'annulé', () async {
      final FakePriceClient client = FakePriceClient(
        (PostedCall call) async => throw const ApiProblem(status: 401),
      );
      final FakeSession session = FakeSession(signedInSession());

      final CancelResult result = await ApiCancelGateway(
        ApiCancelTransport(client, runner: SessionRequestRunner(session)),
      ).cancel(rideId, reason: reason, idempotencyKey: key);

      expect((result as CancelRefused).refusal, CancelRefusal.sessionRequired);
      expect(session.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
    });
  });
}
