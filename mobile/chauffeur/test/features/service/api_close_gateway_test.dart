
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/service_format.dart';
import 'package:chauffeur/features/service/shift_summary.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'api_shift_gateway_test.dart' show FakeTransport, ok, shiftJson;

const String shiftId = '11111111-2222-4333-8444-555555555555';

Map<String, Object?> summaryJson({
  String status = 'CLOSED',
  Object? cash = 4500,
  Object? handover = 'a1b2c3d4-0000-4000-8000-000000000042',
}) => <String, Object?>{
  'shift': <String, Object?>{
    ...shiftJson(status: status),
    'endedAt': status == 'CLOSED' ? '2026-12-05T15:02:00Z' : null,
    'endOdometerKm': status == 'CLOSED' ? 12538 : null,
  },
  'rideCount': 12,
  'ridesByOrigin': <String, Object?>{'APP': 6, 'OPERATEUR': 3, 'HELEE': 3},
  'cancelledRideCount': 1,
  'cashCollectedXof': cash,
  'mobileMoneyCollectedXof': 1000,
  'unpaidRideCount': 1,
  'cashHandoverId': handover,
};

void main() {
  late FakeTransport transport;
  late ApiCloseGateway gateway;
  final DateTime at = DateTime.utc(2026, 12, 5, 15, 2);

  setUp(() {
    transport = FakeTransport();
    gateway = ApiCloseGateway(transport);
  });

  group('opérations du contrat', () {
    test('closeShift et getShiftSummary sont déclarées avec leur chemin à paramètre', () {
      expect(ApiOperation.closeShift.method, 'POST');
      expect(ApiOperation.closeShift.path, '/api/v1/driver/shifts/{shiftId}/close');
      expect(ApiOperation.closeShift.isModification, isTrue);
      expect(ApiOperation.getShiftSummary.method, 'GET');
      expect(ApiOperation.getShiftSummary.path, '/api/v1/shifts/{shiftId}/summary');
      expect(
        ApiOperation.declared,
        containsAll(<ApiOperation>[ApiOperation.closeShift, ApiOperation.getShiftSummary]),
      );
    });

    test('chemins réels', () {
      expect(closeShiftPath(shiftId), '/api/v1/driver/shifts/$shiftId/close');
      expect(shiftSummaryPath(shiftId), '/api/v1/shifts/$shiftId/summary');
    });
  });

  group('closeShift', () {
    test('le corps porte le relevé de fin et l’heure de l’action, par la file locale, sur le chemin réel', () async {
      transport.enqueueResult = Sent(ok(200, summaryJson()));

      await gateway.closeShift(shiftId: shiftId, endOdometerKm: 12538, occurredAt: at);

      final Map<String, Object?> call = transport.enqueued.single;
      expect(call['operation'], ApiOperation.closeShift);
      expect(call['path'], '/api/v1/driver/shifts/$shiftId/close');
      expect(call['body'], <String, Object>{
        'endOdometerKm': 12538,
        'occurredAt': '2026-12-05T15:02:00.000Z',
      });
      expect(call['occurredAt'], at);
    });

    test('200 : service fermé, récapitulatif et remise de caisse lus', () async {
      transport.enqueueResult = Sent(ok(200, summaryJson()));

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect(result, isA<ShiftClosed>());
      final ShiftSummary summary = (result as ShiftClosed).summary;
      expect(summary.cashCollectedXof, 4500);
      expect(summary.mobileMoneyCollectedXof, 1000);
      expect(summary.rideCount, 12);
      expect(summary.heleeRideCount, 3);
      expect(summary.unpaidRideCount, 1);
      expect(summary.cashHandoverId, 'a1b2c3d4-0000-4000-8000-000000000042');
      expect(summary.endedAt, at);
      expect(summary.endOdometerKm, 12538);
    });

    test('200 sans récapitulatif lisible, ou d’un service resté ouvert : état inconnu', () async {
      transport.enqueueResult = Sent(ok(200, <String, Object?>{'x': 1}));
      expect(
        await gateway.closeShift(shiftId: shiftId, endOdometerKm: 1, occurredAt: at),
        isA<CloseUnknown>(),
      );

      transport.enqueueResult = Sent(ok(200, summaryJson(status: 'OPEN', handover: null)));
      expect(
        await gateway.closeShift(shiftId: shiftId, endOdometerKm: 1, occurredAt: at),
        isA<CloseUnknown>(),
      );
    });

    test('200 d’un autre service : état inconnu, jamais « fermé »', () async {
      final Map<String, Object?> other = summaryJson();
      (other['shift']! as Map<String, Object?>)['id'] = '99999999-2222-4333-8444-555555555555';
      transport.enqueueResult = Sent(ok(200, other));

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect(result, isA<CloseUnknown>());
    });

    test('coupure : la fermeture est gardée dans la file avec sa clé, jamais fermée', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k-ferm');

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect(result, isA<CloseQueued>());
      expect((result as CloseQueued).idempotencyKey, 'k-ferm');
    });

    test('refus du cœur : le code est rangé, la trace gardée', () async {
      transport.enqueueResult = const Rejected(
        ApiProblem(status: 409, code: 'WAVE_PAYMENT_PENDING', traceId: 'trace-3'),
      );

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect(result, isA<CloseRefused>());
      expect((result as CloseRefused).failure, CloseFailure.wavePaymentPending);
      expect(result.traceId, 'trace-3');
    });

    test('aucune session : rien n’est enregistré, reconnexion demandée', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect((result as CloseRefused).failure, CloseFailure.sessionRequired);
    });
  });

  group('pendingWaveRides du refus WAVE_PAYMENT_PENDING (contrat 3.22.0)', () {
    const String rideA = 'aaaaaaaa-0000-4000-8000-000000000001';
    const String rideB = 'bbbbbbbb-0000-4000-8000-000000000002';

    Map<String, Object?> entry(String id, {Object? amount = 500, Object? deadline = '2026-12-05T10:35:00Z'}) =>
        <String, Object?>{'rideId': id, 'amountDueXof': amount, 'mobilePaymentDeadlineAt': deadline};

    ApiProblem wave(Object? pending, {String code = 'WAVE_PAYMENT_PENDING'}) => ApiProblem(
      status: 409,
      code: code,
      body: <String, Object?>{'code': code, 'pendingWaveRides': ?pending},
    );

    test('une course : identifiant, montant et échéance (UTC) sont lus', () {
      final List<PendingWaveRide> rides = pendingWaveRidesFromProblem(
        wave(<Object?>[entry(rideA)]),
      );

      expect(rides, hasLength(1));
      expect(rides.single.rideId, rideA);
      expect(rides.single.amountDueXof, 500);
      expect(rides.single.mobilePaymentDeadlineAt, DateTime.utc(2026, 12, 5, 10, 35));
    });

    test('plusieurs courses : toutes sont lues, dans l’ordre reçu', () {
      final List<PendingWaveRide> rides = pendingWaveRidesFromProblem(
        wave(<Object?>[entry(rideA), entry(rideB, amount: 1200, deadline: null)]),
      );

      expect(rides.map((PendingWaveRide r) => r.rideId), <String>[rideA, rideB]);
      expect(rides.last.amountDueXof, 1200);
      expect(rides.last.mobilePaymentDeadlineAt, isNull);
    });

    test('champ absent, vide, mal typé : liste vide, rien ne plante', () {
      expect(pendingWaveRidesFromProblem(wave(null)), isEmpty);
      expect(pendingWaveRidesFromProblem(wave(<Object?>[])), isEmpty);
      expect(pendingWaveRidesFromProblem(wave('texte')), isEmpty);
      expect(pendingWaveRidesFromProblem(wave(<String, Object?>{'rideId': rideA})), isEmpty);
      expect(pendingWaveRidesFromProblem(const ApiProblem(status: 409, code: 'WAVE_PAYMENT_PENDING')), isEmpty);
    });

    test('une entrée illisible : aucune course désignée (le nombre réel est inconnu)', () {
      expect(
        pendingWaveRidesFromProblem(wave(<Object?>[entry(rideA), <String, Object?>{'rideId': rideB}])),
        isEmpty,
      );
      expect(pendingWaveRidesFromProblem(wave(<Object?>[entry('')])), isEmpty);
      expect(pendingWaveRidesFromProblem(wave(<Object?>[entry(rideA, amount: -1)])), isEmpty);
      expect(pendingWaveRidesFromProblem(wave(<Object?>[entry(rideA, amount: '500')])), isEmpty);
      expect(pendingWaveRidesFromProblem(wave(<Object?>['x'])), isEmpty);
    });

    test('échéance illisible : course gardée, sans échéance', () {
      final List<PendingWaveRide> rides = pendingWaveRidesFromProblem(
        wave(<Object?>[entry(rideA, deadline: 'bientôt')]),
      );

      expect(rides.single.mobilePaymentDeadlineAt, isNull);
    });

    test('un autre code de refus ne désigne aucune course', () {
      expect(
        pendingWaveRidesFromProblem(wave(<Object?>[entry(rideA)], code: 'RIDE_IN_PROGRESS')),
        isEmpty,
      );
    });

    test('closeShift : le refus 409 porte la liste', () async {
      transport.enqueueResult = Rejected(wave(<Object?>[entry(rideA)]));

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect((result as CloseRefused).failure, CloseFailure.wavePaymentPending);
      expect(result.pendingWaveRides.single.rideId, rideA);
    });

    test('closeShift : refus sans champ, comportement d’avant (liste vide)', () async {
      transport.enqueueResult = const Rejected(ApiProblem(status: 409, code: 'WAVE_PAYMENT_PENDING'));

      final CloseShiftResult result = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );

      expect((result as CloseRefused).failure, CloseFailure.wavePaymentPending);
      expect(result.pendingWaveRides, isEmpty);
    });

    test('closeShift : 409 NO_OPEN_SHIFT (service déjà fermé), envoi direct ou renvoi de la file', () async {
      transport.enqueueResult = const Rejected(ApiProblem(status: 409, code: 'NO_OPEN_SHIFT'));
      final CloseShiftResult direct = await gateway.closeShift(
        shiftId: shiftId,
        endOdometerKm: 12538,
        occurredAt: at,
      );
      expect((direct as CloseRefused).failure, CloseFailure.shiftAlreadyClosed);

      final Future<CloseShiftResult> replayed = gateway.queuedOutcomes('k2', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(
        OutboxOutcome('k2', const Rejected(ApiProblem(status: 409, code: 'NO_OPEN_SHIFT'))),
      );
      expect(((await replayed) as CloseRefused).failure, CloseFailure.shiftAlreadyClosed);
    });

    test('fermeture rejouée : le refus rejoué porte la liste', () async {
      final Future<CloseShiftResult> first = gateway.queuedOutcomes('k1', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Rejected(wave(<Object?>[entry(rideA)]))));

      final CloseRefused refused = await first as CloseRefused;
      expect(refused.failure, CloseFailure.wavePaymentPending);
      expect(refused.pendingWaveRides.single.rideId, rideA);
    });
  });

  group('closeFailureFromProblem', () {
    CloseFailure of(int status, String? code) => closeFailureFromProblem(ApiProblem(status: status, code: code));

    test('range les codes de closeShift', () {
      expect(of(409, 'RIDE_IN_PROGRESS'), CloseFailure.rideInProgress);
      expect(of(409, 'WAVE_PAYMENT_PENDING'), CloseFailure.wavePaymentPending);
      expect(of(422, 'ODOMETER_INVALID'), CloseFailure.odometerInvalid);
      expect(of(404, 'RESOURCE_NOT_FOUND'), CloseFailure.shiftNotFound);
      expect(of(409, 'NO_OPEN_SHIFT'), CloseFailure.shiftAlreadyClosed);
      expect(of(403, 'TABLET_REVOKED'), CloseFailure.tabletRefused);
      expect(of(403, 'TABLET_IDENTITY_REQUIRED'), CloseFailure.tabletRefused);
      expect(of(403, 'ACCOUNT_DISABLED'), CloseFailure.accountDisabled);
    });

    test('404 sans code, 401 : service introuvable, session ; code inconnu : refus générique', () {
      expect(of(404, null), CloseFailure.shiftNotFound);
      expect(of(401, 'UNAUTHENTICATED'), CloseFailure.sessionRequired);
      expect(of(422, 'VALIDATION_ERROR'), CloseFailure.refused);
      expect(of(409, 'CODE_DU_FUTUR'), CloseFailure.refused);
    });
  });

  group('pendingCloseKey', () {
    test('rend la clé de la fermeture en file, cherchée sur le chemin réel du service', () async {
      transport.pending['closeShift'] = 'cle-fermeture';

      expect(await gateway.pendingCloseKey(shiftId), 'cle-fermeture');
      expect(transport.pendingPaths.single, '/api/v1/driver/shifts/$shiftId/close');
    });

    test('aucune fermeture en file : null', () async {
      transport.pending['autreAction'] = 'cle-autre';

      expect(await gateway.pendingCloseKey(shiftId), isNull);
    });
  });

  group('pendingCloseShiftId', () {
    test('lit l’identifiant du service dans le chemin de la fermeture en file', () async {
      transport.pendingRealPaths['closeShift'] = '/api/v1/driver/shifts/$shiftId/close';

      expect(await gateway.pendingCloseShiftId(), shiftId);
    });

    test('aucune fermeture en file, ou chemin inattendu : null', () async {
      expect(await gateway.pendingCloseShiftId(), isNull);

      transport.pendingRealPaths['closeShift'] = '/api/v1/driver/shifts/current';
      expect(await gateway.pendingCloseShiftId(), isNull);
    });
  });

  group('queuedOutcomes', () {
    test('la réponse de la fermeture (même clé) devient « fermé »', () async {
      final Future<CloseShiftResult> first = gateway.queuedOutcomes('k1', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(200, summaryJson()))));

      expect(await first, isA<ShiftClosed>());
    });

    test('le refus Wave de la fermeture rejouée est retenu', () async {
      final Future<CloseShiftResult> first = gateway.queuedOutcomes('k1', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(
        OutboxOutcome('k1', const Rejected(ApiProblem(status: 409, code: 'WAVE_PAYMENT_PENDING'))),
      );

      expect((await first as CloseRefused).failure, CloseFailure.wavePaymentPending);
    });

    test('la réponse ou le refus d’une autre action (autre clé) est ignoré', () async {
      final Future<List<CloseShiftResult>> got = gateway.queuedOutcomes('k1', shiftId).take(1).toList();
      await pumpEventQueue();
      transport.outcomeController
        ..add(OutboxOutcome('k-encaissement', const Rejected(ApiProblem(status: 422, code: 'X'))))
        ..add(OutboxOutcome('k-fin-course', Sent(ok(200, summaryJson()))))
        ..add(OutboxOutcome('k1', const Rejected(ApiProblem(status: 409, code: 'RIDE_IN_PROGRESS'))));

      final List<CloseShiftResult> received = await got;
      expect((received.single as CloseRefused).failure, CloseFailure.rideInProgress);
    });

    test('réponse rejouée d’un autre service : état inconnu', () async {
      final Map<String, Object?> other = summaryJson();
      (other['shift']! as Map<String, Object?>)['id'] = '99999999-2222-4333-8444-555555555555';
      final Future<CloseShiftResult> first = gateway.queuedOutcomes('k1', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(200, other))));

      expect(await first, isA<CloseUnknown>());
    });

    test('réponse illisible de la fermeture : état inconnu', () async {
      final Future<CloseShiftResult> first = gateway.queuedOutcomes('k1', shiftId).first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(200, <String, Object?>{'x': 1}))));

      expect(await first, isA<CloseUnknown>());
    });
  });

  group('readSummary', () {
    test('lit le récapitulatif sur le chemin réel du service', () async {
      transport.responses['getShiftSummary'] = ok(200, summaryJson());

      final ShiftSummary? summary = await gateway.readSummary(shiftId);

      expect(summary?.closed, isTrue);
      expect(transport.readPaths.single, '/api/v1/shifts/$shiftId/summary');
    });

    test('récapitulatif d’un autre service : null', () async {
      final Map<String, Object?> other = summaryJson();
      (other['shift']! as Map<String, Object?>)['id'] = '99999999-2222-4333-8444-555555555555';
      transport.responses['getShiftSummary'] = ok(200, other);

      expect(await gateway.readSummary(shiftId), isNull);
    });

    test('statut inattendu ou corps illisible : null', () async {
      transport.responses['getShiftSummary'] = ok(204, null);
      expect(await gateway.readSummary(shiftId), isNull);

      transport.responses['getShiftSummary'] = ok(200, <String, Object?>{'x': 1});
      expect(await gateway.readSummary(shiftId), isNull);
    });

    test('la coupure et le refus du cœur remontent à l’appelant', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.timeout);
      expect(gateway.readSummary(shiftId), throwsA(isA<NetworkUnavailable>()));

      transport.getError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      expect(gateway.readSummary(shiftId), throwsA(isA<ApiProblem>()));
    });
  });

  group('ShiftSummary.tryParse', () {
    test('un service ouvert : pas d’heure de fin ni de remise', () {
      final ShiftSummary? summary = ShiftSummary.tryParse(summaryJson(status: 'OPEN', handover: null));

      expect(summary?.closed, isFalse);
      expect(summary?.endedAt, isNull);
      expect(summary?.cashHandoverId, isNull);
    });

    test('refuse un montant négatif ou non entier, une origine absente, un statut inconnu', () {
      expect(ShiftSummary.tryParse(summaryJson(cash: -1)), isNull);
      expect(ShiftSummary.tryParse(summaryJson(cash: '4500')), isNull);
      expect(ShiftSummary.tryParse(summaryJson(cash: 4500.5)), isNull);
      expect(
        ShiftSummary.tryParse(<String, Object?>{...summaryJson(), 'ridesByOrigin': <String, Object?>{}}),
        isNull,
      );
      expect(ShiftSummary.tryParse(summaryJson(status: 'AUTRE')), isNull);
      expect(ShiftSummary.tryParse('texte'), isNull);
    });
  });

  group('formatFcfa', () {
    test('espace insécable entre les milliers et avant l’unité', () {
      expect(formatFcfa(4500), '4\u00a0500\u00a0FCFA');
      expect(formatFcfa(0), '0\u00a0FCFA');
      expect(formatFcfa(1250000), '1\u00a0250\u00a0000\u00a0FCFA');
    });
  });
}
