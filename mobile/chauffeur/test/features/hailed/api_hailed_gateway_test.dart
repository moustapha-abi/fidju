import 'dart:async';

import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'hailed_fakes.dart';

ApiResponse okResponse(Object? json, {int status = 200}) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: json);

/// Course hélée telle que la sert le cœur : `EN_COURSE`, origine hélée, sans passager.
Map<String, Object?> hailedRideJson({Object? dropoff}) => <String, Object?>{
  'id': demoRideId,
  'origin': 'HELEE',
  'status': 'EN_COURSE',
  'version': 1,
  'revision': 1,
  'pickup': <String, Object?>{
    'point': <String, Object?>{'lat': 12.5681, 'lng': -16.2733},
  },
  'dropoff': dropoff,
  'announcedPriceXof': 500,
  'discountXof': 0,
  'amountDueXof': 500,
  'paymentMethod': 'CASH',
  'createdAt': '2026-12-05T10:25:00Z',
};

Map<String, Object?> landmarkJson(String id, String name, {Object? neighborhood}) => <String, Object?>{
  'id': id,
  'name': name,
  'neighborhood': neighborhood,
  'point': <String, Object?>{'lat': 12.56, 'lng': -16.27},
};

/// Faux transport : enregistre les appels et rend ce que le test a posé.
class FakeHailedTransport implements HailedTransport {
  final List<({String path, Map<String, String>? query})> gets =
      <({String path, Map<String, String>? query})>[];
  final List<ApiResponse> pages = <ApiResponse>[];
  Object? getError;
  final List<({ApiOperation operation, String path, Object? body, DateTime? occurredAt})> enqueued =
      <({ApiOperation operation, String path, Object? body, DateTime? occurredAt})>[];
  EnqueueResult enqueueResult = Sent(okResponse(hailedRideJson(), status: 201));
  Object? enqueueError;
  String? pending;
  final StreamController<OutboxOutcome> outcomeController = StreamController<OutboxOutcome>.broadcast();

  @override
  Future<ApiResponse> get(String path, {Map<String, String>? query}) async {
    gets.add((path: path, query: query));
    if (getError != null) throw getError!;
    return pages.removeAt(0);
  }

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    required String path,
    Object? body,
    DateTime? occurredAt,
  }) async {
    enqueued.add((operation: operation, path: path, body: body, occurredAt: occurredAt));
    if (enqueueError != null) throw enqueueError!;
    return enqueueResult;
  }

  @override
  Stream<OutboxOutcome> get outcomes => outcomeController.stream;

  @override
  Future<String?> pendingKey(ApiOperation operation, {required String path}) async {
    pendingQueries.add((operation, path));
    return pending;
  }

  final List<(ApiOperation, String)> pendingQueries = <(ApiOperation, String)>[];
}

void main() {
  late FakeHailedTransport transport;
  late ApiHailedGateway gateway;

  setUp(() {
    transport = FakeHailedTransport();
    gateway = ApiHailedGateway(transport);
  });

  group('création (createHailedRide)', () {
    test('POST /api/v1/driver/hailed-rides par la file locale : départ, heure du geste', () async {
      final HailedResult result = await gateway.create(
        latitude: 12.5681,
        longitude: -16.2733,
        occurredAt: demoNow,
      );

      expect(transport.enqueued, hasLength(1));
      final call = transport.enqueued.single;
      expect(call.operation, ApiOperation.createHailedRide);
      expect(call.operation.method, 'POST');
      expect(call.path, '/api/v1/driver/hailed-rides');
      expect(call.occurredAt, demoNow);
      expect(call.body, <String, Object>{
        'pickup': <String, Object>{'lat': 12.5681, 'lng': -16.2733},
        'occurredAt': '2026-12-05T10:25:00.000Z',
      });
      // La clé d'idempotence est générée une seule fois par la file locale, jamais ici.
      expect(call.body.toString(), isNot(contains('Idempotency')));
      expect(result, isA<HailedDone>());
      final DriverRide ride = (result as HailedDone).ride;
      expect(ride.status, RideStatus.inProgress);
      expect(ride.amountDueXof, 500);
      expect(ride.paymentMethod, OfferPaymentMethod.cash);
      expect(ride.dropoffLabel, isNull);
    });

    test('réponse rejouée (Idempotent-Replayed) : même résultat, pas de doublon côté app', () async {
      transport.enqueueResult = Sent(
        ApiResponse(
          status: 201,
          headers: const <String, String>{'idempotent-replayed': 'true'},
          json: hailedRideJson(),
          replayed: true,
        ),
      );

      final HailedResult result = await gateway.create(
        latitude: 1,
        longitude: 2,
        occurredAt: demoNow,
      );

      expect(result, isA<HailedDone>());
      expect(transport.enqueued, hasLength(1));
    });

    test('sans réponse du cœur : gardée dans la file, avec la clé de l\'action', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k1');

      final HailedResult result = await gateway.create(
        latitude: 1,
        longitude: 2,
        occurredAt: demoNow,
      );

      expect(result, isA<HailedQueued>());
      expect((result as HailedQueued).idempotencyKey, 'k1');
    });

    test('refus du cœur : 409 service non ouvert, 409 course en cours, 422, 403, 401', () async {
      for (final (int status, String code, HailedFailure expected) in <(int, String, HailedFailure)>[
        (409, 'NO_OPEN_SHIFT', HailedFailure.noOpenShift),
        (409, 'RIDE_IN_PROGRESS', HailedFailure.rideInProgress),
        (422, 'VALIDATION_FAILED', HailedFailure.refused),
        (403, 'FORBIDDEN', HailedFailure.forbidden),
        (401, 'UNAUTHENTICATED', HailedFailure.sessionRequired),
      ]) {
        transport.enqueueResult = Rejected(ApiProblem(status: status, code: code, traceId: 'T-$status'));

        final HailedResult result = await gateway.create(
          latitude: 1,
          longitude: 2,
          occurredAt: demoNow,
        );

        expect(result, isA<HailedRefused>(), reason: code);
        expect((result as HailedRefused).failure, expected, reason: code);
        expect(result.traceId, 'T-$status');
      }
    });

    test('aucune session ouverte : rien n\'est enregistré, reconnexion demandée', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      final HailedResult result = await gateway.create(
        latitude: 1,
        longitude: 2,
        occurredAt: demoNow,
      );

      expect(result, isA<HailedRefused>());
      expect((result as HailedRefused).failure, HailedFailure.sessionRequired);
    });

    test('201 sans course lisible : état inconnu, ni acceptée ni refusée', () async {
      transport.enqueueResult = Sent(okResponse(<String, Object?>{'id': 'x'}, status: 201));

      final HailedResult result = await gateway.create(
        latitude: 1,
        longitude: 2,
        occurredAt: demoNow,
      );

      expect(result, isA<HailedUnknown>());
    });
  });

  group('destination (setRideDropoff)', () {
    test('PUT /api/v1/rides/{rideId}/dropoff : repère choisi (point, libellé, repère)', () async {
      transport.enqueueResult = Sent(
        okResponse(
          hailedRideJson(
            dropoff: <String, Object?>{
              'point': <String, Object?>{'lat': 12.5602, 'lng': -16.2791},
              'label': 'Marché Saint-Maur',
            },
          ),
        ),
      );

      final HailedResult result = await gateway.setDropoff(
        demoRideId,
        demoLandmarks.first,
        occurredAt: demoNow,
      );

      final call = transport.enqueued.single;
      expect(call.operation, ApiOperation.setRideDropoff);
      expect(call.operation.method, 'PUT');
      expect(call.path, '/api/v1/rides/$demoRideId/dropoff');
      expect(call.body, <String, Object>{
        'dropoff': <String, Object>{
          'point': <String, Object>{'lat': 12.5602, 'lng': -16.2791},
          'label': 'Marché Saint-Maur',
          'landmarkId': '0b1d7c5e-1111-4a2b-8c3d-000000000001',
        },
        'occurredAt': '2026-12-05T10:25:00.000Z',
      });
      expect((result as HailedDone).ride.dropoffLabel, 'Marché Saint-Maur');
    });

    test('refus : hors zone de service, destination non modifiable, course introuvable', () async {
      for (final (int status, String code, HailedFailure expected) in <(int, String, HailedFailure)>[
        (422, 'OUTSIDE_SERVICE_AREA', HailedFailure.outsideServiceArea),
        (409, 'DROPOFF_NOT_EDITABLE', HailedFailure.dropoffNotEditable),
        (404, 'RESOURCE_NOT_FOUND', HailedFailure.notFound),
      ]) {
        transport.enqueueResult = Rejected(ApiProblem(status: status, code: code));

        final HailedResult result = await gateway.setDropoff(
          demoRideId,
          demoLandmarks.first,
          occurredAt: demoNow,
        );

        expect((result as HailedRefused).failure, expected, reason: code);
      }
    });

    test('sans réponse du cœur : gardée dans la file', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'd1');

      final HailedResult result = await gateway.setDropoff(
        demoRideId,
        demoLandmarks.first,
        occurredAt: demoNow,
      );

      expect((result as HailedQueued).idempotencyKey, 'd1');
    });

    test('l\'identifiant de course est encodé dans le chemin', () {
      expect(ApiHailedGateway.dropoffPath('a b/c'), '/api/v1/rides/a%20b%2Fc/dropoff');
    });
  });

  group('repères (listLandmarks)', () {
    test('lit toutes les pages par curseur, avec le jeton du chauffeur', () async {
      transport.pages
        ..add(
          okResponse(<String, Object?>{
            'items': <Object?>[
              landmarkJson('id1', 'Marché Saint-Maur', neighborhood: 'Saint-Maur'),
            ],
            'nextCursor': 'c2',
          }),
        )
        ..add(
          okResponse(<String, Object?>{
            'items': <Object?>[landmarkJson('id2', 'Gare routière')],
            'nextCursor': null,
          }),
        );

      final List<Landmark> landmarks = await gateway.landmarks();

      expect(landmarks.map((Landmark l) => l.name), <String>['Marché Saint-Maur', 'Gare routière']);
      expect(landmarks.first.neighborhood, 'Saint-Maur');
      expect(landmarks.last.neighborhood, isNull);
      expect(transport.gets.map((g) => g.path).toSet(), <String>{'/api/v1/places/landmarks'});
      expect(transport.gets.first.query, <String, String>{'limit': '100'});
      expect(transport.gets.last.query, <String, String>{'limit': '100', 'cursor': 'c2'});
    });

    test('un repère illisible est écarté, les autres sont gardés', () async {
      transport.pages.add(
        okResponse(<String, Object?>{
          'items': <Object?>[
            landmarkJson('id1', 'Marché Saint-Maur'),
            <String, Object?>{'id': 'id2', 'name': 'Sans point'},
            'n\'importe quoi',
          ],
          'nextCursor': null,
        }),
      );

      expect((await gateway.landmarks()).single.id, 'id1');
    });

    test('réponse hors contrat ou curseur répété : erreur, rien n\'est déduit', () async {
      transport.pages.add(okResponse(<Object?>[]));
      await expectLater(gateway.landmarks(), throwsA(isA<UnexpectedHailedResponse>()));

      transport.pages
        ..add(okResponse(<String, Object?>{'items': <Object?>[], 'nextCursor': 'c'}))
        ..add(okResponse(<String, Object?>{'items': <Object?>[], 'nextCursor': 'c'}));
      await expectLater(gateway.landmarks(), throwsA(isA<UnexpectedHailedResponse>()));
    });

    test('sans réseau ou refus du cœur : l\'erreur est rendue telle quelle', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.unreachable);
      await expectLater(gateway.landmarks(), throwsA(isA<NetworkUnavailable>()));

      transport.getError = const ApiProblem(status: 403, code: 'FORBIDDEN');
      await expectLater(gateway.landmarks(), throwsA(isA<ApiProblem>()));
    });

    test('Landmark.tryParse : bornes du contrat, jamais de coordonnées dans un texte', () {
      expect(Landmark.tryParse(landmarkJson('a', 'B')), isNotNull);
      expect(
        Landmark.tryParse(<String, Object?>{
          'id': 'a',
          'name': 'B',
          'point': <String, Object?>{'lat': 91, 'lng': 0},
        }),
        isNull,
      );
      expect(Landmark.tryParse(null), isNull);
      expect(Landmark.tryParse(landmarkJson('a', 'B')).toString(), isNot(contains('12.56')));
    });
  });

  group('file locale', () {
    test('retrouve la création restée en file par son chemin', () async {
      transport.pending = 'k9';

      expect(await gateway.pendingCreateKey(), 'k9');
      expect(transport.pendingQueries.single.$1, ApiOperation.createHailedRide);
      expect(transport.pendingQueries.single.$2, '/api/v1/driver/hailed-rides');
    });

    test('retrouve la destination restée en file par le chemin de sa course', () async {
      transport.pending = 'd9';

      expect(await gateway.pendingDropoffKey('ride-1'), 'd9');
      expect(transport.pendingQueries.single.$1, ApiOperation.setRideDropoff);
      expect(transport.pendingQueries.single.$2, ApiHailedGateway.dropoffPath('ride-1'));

      transport.pending = null;
      expect(await gateway.pendingDropoffKey('ride-1'), isNull);
    });

    test('ne rend que le résultat de l\'action suivie', () async {
      final List<HailedResult> seen = <HailedResult>[];
      final StreamSubscription<HailedResult> sub = gateway.queuedOutcomes('k1').listen(seen.add);
      addTearDown(sub.cancel);

      transport.outcomeController
        ..add(OutboxOutcome('autre', Sent(okResponse(hailedRideJson(), status: 201))))
        ..add(OutboxOutcome('k1', Rejected(const ApiProblem(status: 409, code: 'RIDE_IN_PROGRESS'))))
        ..add(OutboxOutcome('k1', Sent(okResponse(hailedRideJson(), status: 201))));
      await pumpEventQueue();

      expect(seen, hasLength(2));
      expect((seen.first as HailedRefused).failure, HailedFailure.rideInProgress);
      expect(seen.last, isA<HailedDone>());
    });
  });
}
