import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Course telle que la sert le cœur au chauffeur : sans `passenger.id` (ADR 0069).
Map<String, Object?> rideJson({
  String status = 'ACCEPTEE',
  Object? passenger = const <String, Object?>{'displayName': 'Awa', 'phoneNumber': '+221770000000'},
  Object? pickup = const <String, Object?>{
    'point': <String, Object?>{'lat': 12.5681, 'lng': -16.2733},
    'label': 'Boucotte, près de la pharmacie',
  },
  Object? eta = 240,
  Object? dropoff = const <String, Object?>{
    'point': <String, Object?>{'lat': 12.5602, 'lng': -16.2791},
    'label': 'Marché Saint-Maur',
  },
}) => <String, Object?>{
  'id': demoRideId,
  'origin': 'APP',
  'status': status,
  'version': 2,
  'revision': 3,
  'passenger': passenger,
  'pickup': pickup,
  'dropoff': dropoff,
  'announcedPriceXof': 500,
  'discountXof': 0,
  'amountDueXof': 500,
  'paymentMethod': 'WAVE',
  'pickupEtaSeconds': eta,
  'createdAt': '2026-12-05T10:00:00Z',
};

ApiResponse okResponse(Object? json) =>
    ApiResponse(status: 200, headers: const <String, String>{}, json: json);

/// Faux transport : enregistre les appels et rend ce que le test a posé.
class FakeRideTransport implements RideTransport {
  final List<String> gets = <String>[];
  final List<({ApiOperation operation, String path, Object? body, DateTime? occurredAt})> enqueued =
      <({ApiOperation operation, String path, Object? body, DateTime? occurredAt})>[];
  ApiResponse getResponse = okResponse(rideJson());
  Object? getError;
  EnqueueResult enqueueResult = Sent(okResponse(rideJson(status: 'SUR_PLACE')));
  Object? enqueueError;
  final StreamController<OutboxOutcome> outcomeController = StreamController<OutboxOutcome>.broadcast();

  @override
  Future<ApiResponse> get(String path) async {
    gets.add(path);
    if (getError != null) throw getError!;
    return getResponse;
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

  /// Actions en attente de la file, par chemin concret.
  final Map<String, String> pendingKeys = <String, String>{};
  final List<(ApiOperation, String)> pendingAsked = <(ApiOperation, String)>[];

  @override
  Future<String?> pendingKey(ApiOperation operation, {required String path}) async {
    pendingAsked.add((operation, path));
    return pendingKeys['${operation.method} $path'];
  }
}

void main() {
  late FakeRideTransport transport;
  late ApiRideGateway gateway;

  setUp(() {
    transport = FakeRideTransport();
    gateway = ApiRideGateway(transport);
  });

  group('contrat', () {
    test('les quatre opérations sont déclarées avec le chemin du contrat', () {
      expect(
        ApiOperation.declared,
        containsAll(<ApiOperation>[
          ApiOperation.getRide,
          ApiOperation.markRideArrived,
          ApiOperation.startRide,
          ApiOperation.completeRide,
        ]),
      );
      expect(ApiOperation.completeRide.method, 'POST');
      expect(ApiOperation.completeRide.path, '/api/v1/rides/{rideId}/complete');
      expect(ApiOperation.completeRide.isModification, isTrue);
      expect(ApiOperation.getRide.path, '/api/v1/rides/{rideId}');
      expect(ApiOperation.markRideArrived.path, '/api/v1/rides/{rideId}/arrive');
      expect(ApiOperation.startRide.path, '/api/v1/rides/{rideId}/start');
      expect(ApiOperation.markRideArrived.isModification, isTrue);
      expect(ApiOperation.startRide.isModification, isTrue);
    });
  });

  group('loadRide', () {
    test('lit la route getRide et ne garde que ce que le chauffeur voit', () async {
      final DriverRide ride = await gateway.loadRide(demoRideId);

      expect(transport.gets, <String>['/api/v1/rides/$demoRideId']);
      expect(ride.id, demoRideId);
      expect(ride.status, RideStatus.accepted);
      expect(ride.passengerName, 'Awa');
      expect(ride.pickupLabel, 'Boucotte, près de la pharmacie');
      expect(ride.pickupEtaSeconds, 240);
      expect(ride.revision, 3);
    });

    test('course en cours : arrivée, montant dû et mode de paiement tels que servis', () async {
      transport.getResponse = okResponse(rideJson(status: 'EN_COURSE'));

      final DriverRide ride = await gateway.loadRide(demoRideId);

      expect(ride.status, RideStatus.inProgress);
      expect(ride.dropoffLabel, 'Marché Saint-Maur');
      expect(ride.amountDueXof, 500);
      expect(ride.paymentMethod, OfferPaymentMethod.wave);
    });

    test('paiement Wave : statut du dernier paiement et échéance servis par le cœur (getRide)', () async {
      transport.getResponse = okResponse(<String, Object?>{
        ...rideJson(status: 'TERMINEE'),
        'paymentStatus': 'PENDING',
        'mobilePaymentDeadlineAt': '2026-12-05T10:35:00Z',
      });

      final DriverRide ride = await gateway.loadRide(demoRideId);

      expect(transport.gets, <String>['/api/v1/rides/$demoRideId']);
      expect(ride.status, RideStatus.completed);
      expect(ride.paymentStatus, RidePaymentStatus.pending);
      expect(ride.mobilePaymentDeadlineAt, DateTime.utc(2026, 12, 5, 10, 35));
    });

    test('heure de fin de course : lue en UTC, absente ou illisible = null', () async {
      transport.getResponse = okResponse(<String, Object?>{
        ...rideJson(status: 'TERMINEE'),
        'completedAt': '2026-12-05T10:32:00Z',
      });
      DriverRide ride = await gateway.loadRide(demoRideId);
      expect(ride.completedAt, DateTime.utc(2026, 12, 5, 10, 32));

      for (final Object? value in <Object?>[null, 'pas une date', 42]) {
        transport.getResponse = okResponse(<String, Object?>{
          ...rideJson(status: 'TERMINEE'),
          'completedAt': value,
        });
        ride = await gateway.loadRide(demoRideId);
        expect(ride.completedAt, isNull);
      }
    });

    test('paiement absent, nul ou inconnu : aucun statut ni échéance inventés', () async {
      transport.getResponse = okResponse(<String, Object?>{
        ...rideJson(status: 'TERMINEE'),
        'paymentStatus': null,
        'mobilePaymentDeadlineAt': null,
      });
      DriverRide ride = await gateway.loadRide(demoRideId);
      expect(ride.paymentStatus, isNull);
      expect(ride.mobilePaymentDeadlineAt, isNull);

      transport.getResponse = okResponse(<String, Object?>{
        ...rideJson(status: 'TERMINEE'),
        'paymentStatus': 'STATUT_FUTUR',
        'mobilePaymentDeadlineAt': 'pas une date',
      });
      ride = await gateway.loadRide(demoRideId);
      expect(ride.paymentStatus, isNull);
      expect(ride.mobilePaymentDeadlineAt, isNull);
    });

    test('les cinq statuts de paiement du contrat', () async {
      for (final (String wire, RidePaymentStatus status) in <(String, RidePaymentStatus)>[
        ('PENDING', RidePaymentStatus.pending),
        ('SUCCEEDED', RidePaymentStatus.succeeded),
        ('FAILED', RidePaymentStatus.failed),
        ('CANCELLED', RidePaymentStatus.cancelled),
        ('EXPIRED', RidePaymentStatus.expired),
      ]) {
        transport.getResponse = okResponse(<String, Object?>{
          ...rideJson(status: 'TERMINEE'),
          'paymentStatus': wire,
        });
        expect((await gateway.loadRide(demoRideId)).paymentStatus, status, reason: wire);
      }
    });

    test('course hélée sans destination : arrivée absente, pas de texte inventé', () async {
      transport.getResponse = okResponse(rideJson(status: 'EN_COURSE', dropoff: null));

      expect((await gateway.loadRide(demoRideId)).dropoffLabel, isNull);
    });

    test('modes de paiement du contrat', () async {
      for (final (String wire, OfferPaymentMethod method) in <(String, OfferPaymentMethod)>[
        ('CASH', OfferPaymentMethod.cash),
        ('WAVE', OfferPaymentMethod.wave),
        ('ORANGE_MONEY', OfferPaymentMethod.orangeMoney),
      ]) {
        transport.getResponse = okResponse(<String, Object?>{...rideJson(), 'paymentMethod': wire});
        expect((await gateway.loadRide(demoRideId)).paymentMethod, method);
      }
    });

    test('course sans nom, sans libellé ni estimation : champs vides, pas de texte inventé', () async {
      transport.getResponse = okResponse(
        rideJson(
          passenger: <String, Object?>{'displayName': null, 'phoneNumber': null},
          pickup: <String, Object?>{
            'point': <String, Object?>{'lat': 12.5, 'lng': -16.2},
          },
          eta: null,
        ),
      );

      final DriverRide ride = await gateway.loadRide(demoRideId);

      expect(ride.passengerName, isNull);
      expect(ride.pickupLabel, isNull);
      expect(ride.pickupEtaSeconds, isNull);
    });

    test('course anonymisée : `pickup` absent, `passenger` sans nom', () async {
      final Map<String, Object?> json = rideJson(passenger: <String, Object?>{'displayName': null})
        ..remove('pickup');
      transport.getResponse = okResponse(json);

      final DriverRide ride = await gateway.loadRide(demoRideId);

      expect(ride.pickupLabel, isNull);
      expect(ride.passengerName, isNull);
    });

    test('réponse sans la forme du contrat ou statut inconnu : UnexpectedRideResponse', () async {
      transport.getResponse = okResponse(<String, Object?>{'id': demoRideId});
      await expectLater(gateway.loadRide(demoRideId), throwsA(isA<UnexpectedRideResponse>()));

      transport.getResponse = okResponse(rideJson(status: 'STATUT_FUTUR'));
      await expectLater(gateway.loadRide(demoRideId), throwsA(isA<UnexpectedRideResponse>()));

      transport.getResponse = okResponse(null);
      await expectLater(gateway.loadRide(demoRideId), throwsA(isA<UnexpectedRideResponse>()));
    });

    test('laisse passer la coupure et le refus du cœur', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.unreachable);
      await expectLater(gateway.loadRide(demoRideId), throwsA(isA<NetworkUnavailable>()));

      transport.getError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      await expectLater(gateway.loadRide(demoRideId), throwsA(isA<ApiProblem>()));
    });

    test('l’identifiant est encodé dans le chemin', () async {
      await gateway.loadRide('a/b c');

      expect(transport.gets.single, '/api/v1/rides/a%2Fb%20c');
    });
  });

  group('perform', () {
    test('« Je suis arrivé » : markRideArrived par la file, chemin de la course, heure du téléphone', () async {
      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.arrive,
        occurredAt: demoNow,
      );

      final op = transport.enqueued.single;
      expect(op.operation, ApiOperation.markRideArrived);
      expect(op.path, '/api/v1/rides/$demoRideId/arrive');
      expect(op.body, <String, Object>{'occurredAt': '2026-12-05T10:25:00.000Z'});
      expect(op.occurredAt, demoNow);
      expect(result, isA<RideActionDone>());
      expect((result as RideActionDone).ride.status, RideStatus.onSite);
    });

    test('« Démarrer la course » : startRide par la file', () async {
      transport.enqueueResult = Sent(okResponse(rideJson(status: 'EN_COURSE')));

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.start,
        occurredAt: demoNow,
      );

      final op = transport.enqueued.single;
      expect(op.operation, ApiOperation.startRide);
      expect(op.path, '/api/v1/rides/$demoRideId/start');
      expect((result as RideActionDone).ride.status, RideStatus.inProgress);
    });

    test('« Terminer la course » : completeRide par la file, chemin de la course, heure du téléphone', () async {
      transport.enqueueResult = Sent(okResponse(rideJson(status: 'TERMINEE')));

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.complete,
        occurredAt: demoNow,
      );

      final op = transport.enqueued.single;
      expect(op.operation, ApiOperation.completeRide);
      expect(op.path, '/api/v1/rides/$demoRideId/complete');
      expect(op.body, <String, Object>{'occurredAt': '2026-12-05T10:25:00.000Z'});
      expect(op.occurredAt, demoNow);
      final RideActionDone done = result as RideActionDone;
      expect(done.ride.status, RideStatus.completed);
      expect(done.ride.amountDueXof, 500);
    });

    test('« Terminer la course » : sans réseau, action gardée avec sa clé ; destination manquante : refus en clair', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k3');
      final RideActionResult queued = await gateway.perform(
        demoRideId,
        RideAction.complete,
        occurredAt: demoNow,
      );
      expect((queued as RideActionQueued).idempotencyKey, 'k3');

      transport.enqueueResult = const Rejected(
        ApiProblem(status: 422, code: 'DROPOFF_REQUIRED', traceId: 'T-422'),
      );
      final RideActionResult refused = await gateway.perform(
        demoRideId,
        RideAction.complete,
        occurredAt: demoNow,
      );
      expect((refused as RideActionRefused).failure, RideFailure.dropoffRequired);
      expect(refused.traceId, 'T-422');
    });

    test('rien n’est envoyé hors de la file : la lecture n’est jamais appelée', () async {
      await gateway.perform(demoRideId, RideAction.arrive, occurredAt: demoNow);

      expect(transport.gets, isEmpty);
    });

    test('sans réseau : action gardée avec sa clé, la course n’est pas rendue', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k1');

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.arrive,
        occurredAt: demoNow,
      );

      expect(result, isA<RideActionQueued>());
      expect((result as RideActionQueued).idempotencyKey, 'k1');
    });

    test('refus du cœur : code rangé, référence du support gardée', () async {
      transport.enqueueResult = const Rejected(
        ApiProblem(status: 409, code: 'INVALID_RIDE_TRANSITION', traceId: 'T-409'),
      );

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.arrive,
        occurredAt: demoNow,
      );

      expect(result, isA<RideActionRefused>());
      expect((result as RideActionRefused).failure, RideFailure.invalidTransition);
      expect(result.traceId, 'T-409');
    });

    test('réponse acceptée mais illisible : état inconnu, ni accepté ni refusé', () async {
      transport.enqueueResult = Sent(okResponse(<String, Object?>{'inattendu': true}));

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.arrive,
        occurredAt: demoNow,
      );

      expect(result, isA<RideActionUnknown>());
    });

    test('aucune session : refus « session », rien d’enregistré', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      final RideActionResult result = await gateway.perform(
        demoRideId,
        RideAction.arrive,
        occurredAt: demoNow,
      );

      expect((result as RideActionRefused).failure, RideFailure.sessionRequired);
    });
  });

  group('pendingAction', () {
    final String arrivePath = '/api/v1/rides/$demoRideId/arrive';
    final String startPath = '/api/v1/rides/$demoRideId/start';
    final String completePath = '/api/v1/rides/$demoRideId/complete';

    test('aucune action en attente de cette course : null', () async {
      expect(await gateway.pendingAction(demoRideId), isNull);
      expect(
        transport.pendingAsked.map(((ApiOperation, String) e) => e.$2),
        <String>[arrivePath, startPath, completePath],
      );
    });

    test('fin de course en attente : action et clé rendues', () async {
      transport.pendingKeys['POST $completePath'] = 'k-complete';

      final PendingRideAction? pending = await gateway.pendingAction(demoRideId);

      expect(pending!.action, RideAction.complete);
      expect(pending.idempotencyKey, 'k-complete');
    });

    test('arrivée en attente : action et clé rendues', () async {
      transport.pendingKeys['POST $arrivePath'] = 'k-arrive';

      final PendingRideAction? pending = await gateway.pendingAction(demoRideId);

      expect(pending!.action, RideAction.arrive);
      expect(pending.idempotencyKey, 'k-arrive');
    });

    test('départ en attente : action et clé rendues', () async {
      transport.pendingKeys['POST $startPath'] = 'k-start';

      final PendingRideAction? pending = await gateway.pendingAction(demoRideId);

      expect(pending!.action, RideAction.start);
      expect(pending.idempotencyKey, 'k-start');
    });

    test('l’action d’une autre course n’est jamais rendue', () async {
      transport.pendingKeys['POST /api/v1/rides/autre-course/arrive'] = 'k-autre';

      expect(await gateway.pendingAction(demoRideId), isNull);
    });
  });

  group('queuedOutcomes', () {
    test('ne rend que le résultat de la clé suivie, jamais celui d’une autre action', () async {
      final List<RideActionResult> seen = <RideActionResult>[];
      final StreamSubscription<RideActionResult> sub = gateway.queuedOutcomes('k1').listen(seen.add);
      // Le générateur (`async*`) ne s'abonne à la file qu'après un tour de la boucle
      // d'événements, et le flux de test est diffusé : un résultat émis avant serait perdu.
      await Future<void>.delayed(Duration.zero);

      transport.outcomeController
        ..add(OutboxOutcome('autre', Sent(okResponse(rideJson(status: 'SUR_PLACE')))))
        ..add(OutboxOutcome('k1', Sent(okResponse(rideJson(status: 'SUR_PLACE')))))
        ..add(
          const OutboxOutcome('k1', Rejected(ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE'))),
        );
      await Future<void>.delayed(Duration.zero);
      await sub.cancel();

      expect(seen, hasLength(2));
      expect((seen[0] as RideActionDone).ride.status, RideStatus.onSite);
      expect((seen[1] as RideActionRefused).failure, RideFailure.notActive);
    });
  });

  group('rideFailureFromProblem', () {
    RideFailure of(int status, [String? code]) =>
        rideFailureFromProblem(ApiProblem(status: status, code: code));

    test('codes du contrat', () {
      expect(of(409, 'INVALID_RIDE_TRANSITION'), RideFailure.invalidTransition);
      expect(of(409, 'RIDE_NOT_ACTIVE'), RideFailure.notActive);
      expect(of(422, 'DROPOFF_REQUIRED'), RideFailure.dropoffRequired);
      expect(of(404, 'RESOURCE_NOT_FOUND'), RideFailure.notFound);
      expect(of(403, 'FORBIDDEN'), RideFailure.forbidden);
      expect(of(403, 'ACCOUNT_DISABLED'), RideFailure.forbidden);
      expect(of(403, 'TABLET_REVOKED'), RideFailure.forbidden);
      expect(of(403, 'TABLET_IDENTITY_REQUIRED'), RideFailure.forbidden);
      expect(of(401, 'UNAUTHENTICATED'), RideFailure.sessionRequired);
    });

    test('code inconnu ou absent : le statut HTTP décide, sinon refus générique', () {
      expect(of(401), RideFailure.sessionRequired);
      expect(of(403, 'CODE_FUTUR'), RideFailure.forbidden);
      expect(of(404), RideFailure.notFound);
      expect(of(409, 'CODE_FUTUR'), RideFailure.refused);
      expect(of(400, 'VALIDATION_ERROR'), RideFailure.refused);
    });
  });
}
