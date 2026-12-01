import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/order/order_models.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';

import '../price/support.dart';
import 'support.dart';

const DestinationSelection destination = DestinationSelection(
  id: 'gare',
  name: 'Gare routière',
  point: GeoPoint(lat: 12.59, lng: -16.26),
);

Future<PlacedRide> send(FakePriceClient client, {String key = '11111111-1111-4111-8111-111111111111'}) =>
    RideApi(client).createPassengerRide(
      idempotencyKey: key,
      priceEstimateId: authEstimateId,
      pickup: pickupPoint,
      destination: destination,
      paymentMethod: PassengerPaymentMethod.cash,
    );

Future<OrderFailureKind> failureOf(Object error) async {
  try {
    await send(failingWith(error));
  } on OrderFailure catch (failure) {
    return failure.kind;
  }
  fail('Une erreur était attendue');
}

void main() {
  group('createPassengerRide', () {
    test('POST /api/v1/rides avec le jeton, la clé donnée et le corps du contrat', () async {
      final FakePriceClient client = FakePriceClient((PostedCall c) async => rideResponse(method: 'CASH'));

      final PlacedRide ride = await send(client);

      final PostedCall call = client.calls.single;
      expect(call.path, ApiOperation.createPassengerRide.path);
      expect(call.authenticated, isTrue);
      expect(call.idempotencyKey, '11111111-1111-4111-8111-111111111111');
      expect(call.body, <String, Object?>{
        'priceEstimateId': authEstimateId,
        'pickup': <String, Object?>{'point': <String, Object?>{'lat': 12.581, 'lng': -16.271}},
        'dropoff': <String, Object?>{
          'point': <String, Object?>{'lat': 12.59, 'lng': -16.26},
          'label': 'Gare routière',
          'landmarkId': 'gare',
        },
        'paymentMethod': 'CASH',
      });
      expect(ride.id, rideId);
      expect(ride.status, 'RECHERCHE');
      expect(ride.amountDueXof, 500);
      expect(ride.paymentMethod, PassengerPaymentMethod.cash);
      expect(ride.destinationName, 'Gare routière');
    });

    test('Orange Money n\'est jamais proposé : la valeur du contrat est WAVE ou CASH', () {
      expect(PassengerPaymentMethod.values.map((m) => m.apiValue), <String>['WAVE', 'CASH']);
      expect(PassengerPaymentMethod.fromApi('ORANGE_MONEY'), isNull);
    });

    test('classement des erreurs', () async {
      expect(await failureOf(const NetworkUnavailable(NetworkFailure.unreachable)), OrderFailureKind.offline);
      expect(await failureOf(const NetworkUnavailable(NetworkFailure.timeout)), OrderFailureKind.failed);
      expect(await failureOf(problem(500)), OrderFailureKind.failed);
      expect(await failureOf(problem(503)), OrderFailureKind.failed);
      expect(await failureOf(problem(429)), OrderFailureKind.busy);
      expect(await failureOf(problem(409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS')), OrderFailureKind.busy);
      expect(await failureOf(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN')), OrderFailureKind.rideAlreadyOpen);
      expect(await failureOf(problem(422, code: 'OUTSIDE_SERVICE_AREA')), OrderFailureKind.outsideZone);
      expect(await failureOf(problem(422, code: 'ESTIMATE_EXPIRED')), OrderFailureKind.estimateExpired);
      expect(await failureOf(problem(404, code: 'RESOURCE_NOT_FOUND')), OrderFailureKind.estimateExpired);
      expect(await failureOf(problem(422, code: 'PAYMENT_PROVIDER_NOT_AVAILABLE')), OrderFailureKind.paymentUnavailable);
      expect(await failureOf(problem(401)), OrderFailureKind.sessionExpired);
      expect(await failureOf(problem(403, code: 'ACCOUNT_DISABLED')), OrderFailureKind.accountDisabled);
      expect(await failureOf(problem(403, code: 'FORBIDDEN')), OrderFailureKind.rejected);
      expect(await failureOf(problem(400, code: 'VALIDATION_FAILED')), OrderFailureKind.rejected);
      expect(await failureOf(problem(422, code: 'IDEMPOTENCY_KEY_REUSED')), OrderFailureKind.rejected);
      expect(await failureOf(problem(422)), OrderFailureKind.rejected);
    });

    test('quelles erreurs gardent la clé', () {
      const Set<OrderFailureKind> keep = <OrderFailureKind>{
        OrderFailureKind.offline,
        OrderFailureKind.failed,
        OrderFailureKind.busy,
      };
      for (final OrderFailureKind kind in OrderFailureKind.values) {
        expect(OrderFailure(kind).keepsKey, keep.contains(kind), reason: kind.name);
      }
    });

    test('un 201 illisible est un échec renvoyable, jamais une course inventée', () async {
      for (final Object? body in <Object?>[
        null,
        'texte',
        <String, Object?>{},
        <String, Object?>{'id': 'x', 'status': 'RECHERCHE', 'amountDueXof': 1.5, 'paymentMethod': 'WAVE'},
        <String, Object?>{'id': 'x', 'status': 'RECHERCHE', 'amountDueXof': 500, 'paymentMethod': 'ORANGE_MONEY'},
      ]) {
        final FakePriceClient client = FakePriceClient(
          (PostedCall c) async => ApiResponse(status: 201, headers: const <String, String>{}, json: body),
        );
        await expectLater(
          send(client),
          throwsA(isA<OrderFailure>().having((OrderFailure f) => f.kind, 'kind', OrderFailureKind.failed)),
          reason: '$body',
        );
      }
    });

    test('aucun message d\'erreur ne reprend un point ou un jeton', () async {
      try {
        await send(failingWith(problem(500)));
      } on OrderFailure catch (failure) {
        expect(failure.toString(), 'OrderFailure(failed)');
      }
      expect(PlacedRide.fromJson(rideResponse().json, destinationName: 'Gare routière').toString(), 'PlacedRide(RECHERCHE)');
    });
  });
}
