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

  group('findOpenRide (listRides)', () {
    Future<PlacedRide?> lookup(FakePriceClient client) => RideApi(client).findOpenRide();

    FakePriceClient pageOf(List<Map<String, Object?>> items) => FakePriceClient(
      (PostedCall c) async => throw StateError('POST interdit'),
      getHandler: (GotCall c) async => ridePage(items),
    );

    test('GET /api/v1/rides avec le jeton, une petite page, et rend la course ouverte', () async {
      final FakePriceClient client = pageOf(<Map<String, Object?>>[listedRide(status: 'DEMANDEE', method: 'CASH', due: 700)]);

      final PlacedRide? ride = await lookup(client);

      expect(client.gets.single.path, ApiOperation.listRides.path);
      expect(client.gets.single.query, <String, String>{'limit': '2'});
      expect(ride!.id, rideId);
      expect(ride.status, 'DEMANDEE');
      expect(ride.amountDueXof, 700);
      expect(ride.paymentMethod, PassengerPaymentMethod.cash);
      expect(ride.destinationName, 'Gare routière');
    });

    test('les statuts ouverts, de DEMANDEE à EN_COURSE, et TERMINEE sont repris, eux seuls', () async {
      expect(RideApi.resumableStatuses, <String>{
        'DEMANDEE',
        'RECHERCHE',
        'DISPATCH_OPERATEUR',
        'ACCEPTEE',
        'SUR_PLACE',
        'EN_COURSE',
        'TERMINEE',
      });
      for (final String status in RideApi.resumableStatuses) {
        final PlacedRide? ride = await lookup(pageOf(<Map<String, Object?>>[listedRide(status: status)]));
        expect(ride?.status, status);
      }
    });

    test('TERMINEE n\'est reprise que si c\'est la course la plus récente', () async {
      final PlacedRide? behindCancelled = await lookup(pageOf(<Map<String, Object?>>[
        listedRide(status: 'ANNULEE'),
        listedRide(status: 'TERMINEE'),
      ]));
      expect(behindCancelled, isNull);

      final PlacedRide? behindPaid = await lookup(pageOf(<Map<String, Object?>>[
        listedRide(status: 'PAYEE'),
        listedRide(status: 'TERMINEE'),
      ]));
      expect(behindPaid, isNull);

      final PlacedRide? latest = await lookup(pageOf(<Map<String, Object?>>[
        listedRide(status: 'TERMINEE'),
        listedRide(status: 'PAYEE'),
      ]));
      expect(latest?.status, 'TERMINEE');
    });

    test('PAYEE et ANNULEE ne sont pas reprises', () async {
      final PlacedRide? ride = await lookup(pageOf(<Map<String, Object?>>[
        listedRide(status: 'PAYEE'),
        listedRide(status: 'ANNULEE'),
      ]));
      expect(ride, isNull);
    });

    test('la course ouverte est retrouvée parmi des courses closes', () async {
      final PlacedRide? ride = await lookup(pageOf(<Map<String, Object?>>[
        listedRide(status: 'ANNULEE'),
        listedRide(status: 'RECHERCHE'),
        listedRide(status: 'PAYEE'),
      ]));
      expect(ride?.status, 'RECHERCHE');
    });

    test('aucune course : null', () async {
      expect(await lookup(pageOf(<Map<String, Object?>>[])), isNull);
    });

    test('sans libellé d\'arrivée, le nom reste vide', () async {
      final PlacedRide? ride = await lookup(pageOf(<Map<String, Object?>>[listedRide(label: null)]));
      expect(ride, isNotNull);
      expect(ride!.destinationName, isNull);
    });

    test('une course ORANGE_MONEY (illisible pour le passager) est ignorée', () async {
      final PlacedRide? ride = await lookup(pageOf(<Map<String, Object?>>[listedRide(method: 'ORANGE_MONEY')]));
      expect(ride, isNull);
    });

    test('erreurs classées en OrderFailure, sans reprendre de donnée', () async {
      Future<OrderFailureKind> kindOf(Object error) async {
        final FakePriceClient client = FakePriceClient(
          (PostedCall c) async => throw StateError('POST interdit'),
          getHandler: (GotCall c) async => throw error,
        );
        try {
          await lookup(client);
        } on OrderFailure catch (failure) {
          return failure.kind;
        }
        fail('Une erreur était attendue');
      }

      expect(await kindOf(const NetworkUnavailable(NetworkFailure.unreachable)), OrderFailureKind.offline);
      expect(await kindOf(const NetworkUnavailable(NetworkFailure.timeout)), OrderFailureKind.failed);
      expect(await kindOf(problem(503)), OrderFailureKind.failed);
      expect(await kindOf(problem(401)), OrderFailureKind.sessionExpired);
    });

    test('une réponse qui n\'est pas une page de courses : échec, pas de plantage', () async {
      final FakePriceClient client = FakePriceClient(
        (PostedCall c) async => throw StateError('POST interdit'),
        getHandler: (GotCall c) async =>
            ApiResponse(status: 200, headers: const <String, String>{}, json: const <String, Object?>{'x': 1}),
      );
      await expectLater(
        lookup(client),
        throwsA(isA<OrderFailure>().having((OrderFailure f) => f.kind, 'kind', OrderFailureKind.failed)),
      );
    });
  });
}
