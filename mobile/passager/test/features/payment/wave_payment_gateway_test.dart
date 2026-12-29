import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/payment/wave_payment_gateway.dart';

import '../ride/order/support.dart' show rideId;
import '../ride/price/support.dart';
import 'wave_payment_fakes.dart';

const String _key = '3b241101-e2bb-4255-8caf-4136c566a962';

ApiResponse _response(int status, Object? json) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: json);

void main() {
  test('demande : route, corps et clé du contrat', () async {
    final FakePriceClient client = FakePriceClient(
      (PostedCall call) async => _response(201, paymentJson()),
    );

    final CheckoutResult result = await ApiWavePaymentGateway(
      client,
    ).initiate(rideId, idempotencyKey: _key);

    expect(result, isA<CheckoutCreated>());
    final PostedCall call = client.calls.single;
    expect(call.path, '/api/v1/payments/mobile-money');
    expect(call.body, <String, Object?>{'rideId': rideId, 'provider': 'WAVE'});
    expect(call.idempotencyKey, _key);
  });

  test('réponses : clé gardée ou refus définitif', () async {
    Future<CheckoutResult> send(Object error) => ApiWavePaymentGateway(
      FakePriceClient((PostedCall call) async => throw error),
    ).initiate(rideId, idempotencyKey: _key);

    expect(
      await send(const NetworkUnavailable(NetworkFailure.timeout)),
      isA<CheckoutUnconfirmed>(),
    );
    expect(await send(problem(500)), isA<CheckoutUnconfirmed>());
    expect(
      await send(problem(409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS')),
      isA<CheckoutUnconfirmed>(),
    );
    expect(await send(problem(502, code: 'PAYMENT_PROVIDER_ERROR')), isA<CheckoutProviderError>());
    for (final (int status, String code, CheckoutRefusal refusal) in <(int, String, CheckoutRefusal)>[
      (409, 'PAYMENT_IN_PROGRESS', CheckoutRefusal.inProgress),
      (409, 'PAYMENT_ALREADY_COMPLETED', CheckoutRefusal.alreadyCompleted),
      (409, 'PAYMENT_NOT_ALLOWED_IN_STATUS', CheckoutRefusal.notPayable),
      (422, 'PAYMENT_PROVIDER_NOT_AVAILABLE', CheckoutRefusal.providerClosed),
    ]) {
      final CheckoutResult result = await send(problem(status, code: code));
      expect((result as CheckoutRefused).refusal, refusal, reason: code);
    }
  });

  test('le paiement ne montre jamais l\'adresse dans son texte', () {
    expect(payment().toString(), isNot(contains('pay.test')));
  });

  test('lecture : un paiement d\'une autre course est refusé', () async {
    final FakePriceClient client = FakePriceClient(
      (PostedCall call) async => throw StateError('POST interdit'),
      getHandler: (GotCall call) async => _response(200, <String, Object?>{
        'items': <Object?>[paymentJson(ride: 'autre')],
        'nextCursor': null,
      }),
    );

    expect(await ApiWavePaymentGateway(client).list(rideId), isA<PaymentsUnavailable>());
  });
}
