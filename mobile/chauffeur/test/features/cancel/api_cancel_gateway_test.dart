import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'cancel_fakes.dart';

/// Faux transport : enregistre l'appel et rend ce que le test a posé.
class FakeCancelTransport implements CancelTransport {
  final List<({String path, Object body, String key})> posts =
      <({String path, Object body, String key})>[];
  ApiResponse response = const ApiResponse(status: 200, headers: <String, String>{});
  Object? error;

  @override
  Future<ApiResponse> post(
    String path, {
    required Object body,
    required String idempotencyKey,
  }) async {
    posts.add((path: path, body: body, key: idempotencyKey));
    if (error != null) throw error!;
    return response;
  }
}

void main() {
  late FakeCancelTransport transport;
  late ApiCancelGateway gateway;
  final String key = IdempotencyKey.generate();

  setUp(() {
    transport = FakeCancelTransport();
    gateway = ApiCancelGateway(transport);
  });

  Future<CancelResult> cancel() =>
      gateway.cancel(demoRideId, reason: demoReason, idempotencyKey: key);

  test('opération déclarée au contrat : POST /api/v1/rides/{rideId}/cancel', () {
    expect(ApiOperation.cancelRide.operationId, 'cancelRide');
    expect(ApiOperation.cancelRide.method, 'POST');
    expect(ApiOperation.cancelRide.path, '/api/v1/rides/{rideId}/cancel');
    expect(ApiOperation.declared, contains(ApiOperation.cancelRide));
    expect(ApiCancelGateway.pathFor(demoRideId), '/api/v1/rides/$demoRideId/cancel');
  });

  test('le corps ne porte que le motif : ni position, ni heure', () async {
    await cancel();

    expect(transport.posts, hasLength(1));
    expect(transport.posts.single.path, '/api/v1/rides/$demoRideId/cancel');
    expect(transport.posts.single.body, <String, Object>{'reason': demoReason});
    expect(transport.posts.single.key, key, reason: 'la clé d\'idempotence est jointe telle quelle');
  });

  test('200 : annulation enregistrée', () async {
    expect(await cancel(), isA<CancelDone>());
  });

  test('409 RIDE_NOT_CANCELLABLE : course non annulable, avec la trace', () async {
    transport.error = const ApiProblem(status: 409, code: 'RIDE_NOT_CANCELLABLE', traceId: 'T-9');

    final CancelResult result = await cancel();

    expect(result, isA<CancelNotCancellable>());
    expect((result as CancelNotCancellable).traceId, 'T-9');
  });

  test('un autre 409 n\'est pas « course non annulable » : refus définitif', () async {
    transport.error = const ApiProblem(status: 409, code: 'INVALID_RIDE_TRANSITION');

    final CancelResult result = await cancel();

    expect(result, isA<CancelRefused>());
    expect((result as CancelRefused).failure, CancelFailure.refused);
  });

  test('refus définitifs rangés pour l\'interface', () async {
    final Map<int, CancelFailure> cases = <int, CancelFailure>{
      401: CancelFailure.sessionRequired,
      403: CancelFailure.forbidden,
      404: CancelFailure.notFound,
      400: CancelFailure.refused,
      422: CancelFailure.refused,
    };
    for (final MapEntry<int, CancelFailure> entry in cases.entries) {
      transport.error = ApiProblem(status: entry.key, traceId: 'T-${entry.key}');

      final CancelResult result = await cancel();

      expect(result, isA<CancelRefused>(), reason: '${entry.key}');
      expect((result as CancelRefused).failure, entry.value, reason: '${entry.key}');
      expect(result.traceId, 'T-${entry.key}');
    }
  });

  test('coupure : à renvoyer avec la même clé, sans réponse du cœur', () async {
    transport.error = const NetworkUnavailable(NetworkFailure.unreachable);

    final CancelResult result = await cancel();

    expect(result, isA<CancelRetry>());
    expect((result as CancelRetry).offline, isTrue);
    expect(result.failure, isNull);
  });

  test('délai dépassé : issue incertaine, jamais « pas de réseau »', () async {
    transport.error = const NetworkUnavailable(NetworkFailure.timeout);

    final CancelResult result = await cancel();

    expect(result, isA<CancelRetry>());
    expect((result as CancelRetry).offline, isFalse);
    expect(result.failure, CancelFailure.serverBusy);
  });

  test('panne passagère (5xx, 429) : à renvoyer avec la même clé', () async {
    for (final int status in <int>[500, 502, 503, 429]) {
      transport.error = ApiProblem(status: status);

      final CancelResult result = await cancel();

      expect(result, isA<CancelRetry>(), reason: '$status');
      expect((result as CancelRetry).offline, isFalse);
      expect(result.failure, CancelFailure.serverBusy);
    }
  });

  test('demande de même clé en cours : à renvoyer plus tard', () async {
    transport.error = const ApiProblem(status: 409, code: ApiProblem.keyInProgress);

    final CancelResult result = await cancel();

    expect(result, isA<CancelRetry>());
    expect((result as CancelRetry).failure, CancelFailure.inProgress);
  });
}
