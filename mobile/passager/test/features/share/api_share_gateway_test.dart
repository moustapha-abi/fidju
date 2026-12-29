import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/share/share_gateway.dart';

import '../ride/price/support.dart';
import 'share_fakes.dart' show linkUrl, rideId, sentPhone;

void main() {
  const String key = '0192b5a0-aaaa-4000-8000-000000000001';

  Future<ShareResult> send(FakePriceClient client) =>
      ApiShareGateway(client).sendBySms(rideId, recipientPhone: sentPhone, idempotencyKey: key);

  FakePriceClient answering(int status, Object? json) => FakePriceClient(
    (PostedCall call) async =>
        ApiResponse(status: status, headers: const <String, String>{}, json: json),
  );

  FakePriceClient throwing(Object error) =>
      FakePriceClient((PostedCall call) async => throw error);

  test('createRideShareLink : chemin, numéro dans le corps, clé, jeton joint', () async {
    final FakePriceClient client = answering(201, <String, Object?>{'smsSent': true, 'url': linkUrl});
    final ShareResult result = await send(client);
    expect(result, isA<ShareCreated>().having((ShareCreated r) => r.smsSent, 'smsSent', isTrue));
    final PostedCall call = client.calls.single;
    expect(call.path, '/api/v1/rides/$rideId/share-links');
    expect(call.body, <String, Object>{'recipientPhone': sentPhone});
    expect(call.idempotencyKey, key);
    expect(call.authenticated, isTrue);
  });

  test('201 sans SMS', () async {
    final ShareResult result = await send(
      answering(201, <String, Object?>{'smsSent': false, 'url': linkUrl}),
    );
    expect(result, isA<ShareCreated>().having((ShareCreated r) => r.smsSent, 'smsSent', isFalse));
  });

  test('succès illisible ou autre que 201 : rien n\'est affirmé', () async {
    expect(await send(answering(201, null)), isA<ShareUnconfirmed>());
    expect(
      await send(answering(200, <String, Object?>{'smsSent': true, 'url': linkUrl})),
      isA<ShareUnconfirmed>(),
    );
  });

  test('lien sans SMS : requête sans corps, clé, jeton joint, adresse rendue', () async {
    final FakePriceClient client = answering(201, <String, Object?>{
      'smsSent': false,
      'url': linkUrl,
    });
    final ShareResult result = await ApiShareGateway(client).createLink(rideId, idempotencyKey: key);
    expect(result, isA<ShareCreated>().having((ShareCreated r) => r.url, 'url', linkUrl));
    final PostedCall call = client.calls.single;
    expect(call.path, '/api/v1/rides/$rideId/share-links');
    expect(call.body, isNull);
    expect(call.idempotencyKey, key);
    expect(call.authenticated, isTrue);
  });

  test('201 sans adresse web (lien échu rejoué) : aucune adresse à partager', () async {
    for (final Object? url in <Object?>[null, '', 'jeton-efface-lien-expire', 'ftp://exemple.invalid']) {
      final ShareResult result = await send(
        answering(201, <String, Object?>{'smsSent': false, 'url': url}),
      );
      expect(result, isA<ShareCreated>().having((ShareCreated r) => r.url, 'url', isNull));
    }
  });

  test('coupure et délai : rien n\'est affirmé', () async {
    for (final NetworkFailure reason in NetworkFailure.values) {
      expect(await send(throwing(NetworkUnavailable(reason))), isA<ShareUnconfirmed>());
    }
  });

  for (final (int status, String? code, Type type) in <(int, String?, Type)>[
    (302, null, ShareUnconfirmed),
    (401, 'UNAUTHENTICATED', ShareRefused),
    (403, 'FORBIDDEN', ShareRefused),
    (404, 'RESOURCE_NOT_FOUND', ShareRefused),
    (408, null, ShareUnconfirmed),
    (409, 'RIDE_NOT_ACTIVE', ShareRideNotActive),
    (409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', ShareUnconfirmed),
    (422, 'INVALID_PHONE_NUMBER', ShareInvalidPhone),
    (422, 'IDEMPOTENCY_KEY_REUSED', ShareRefused),
    (429, 'RATE_LIMITED', ShareRateLimited),
    (500, null, ShareServerError),
    (502, null, ShareUnconfirmed),
    (503, null, ShareServerError),
    (504, null, ShareUnconfirmed),
  ]) {
    test('$status ${code ?? ''} : $type', () async {
      final ShareResult result = await send(throwing(ApiProblem(status: status, code: code)));
      expect(result.runtimeType, type);
    });
  }
}
