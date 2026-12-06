import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';

/// `Payment` tel que le rend `recordCashPayment` (201).
Map<String, Object?> paymentJson({
  String status = 'SUCCEEDED',
  String method = 'CASH',
  Object? amount = 500,
}) => <String, Object?>{
  'id': '0b6f6a39-7d2a-4d57-9c8e-1a5d3a7c2f10',
  'rideId': demoRideId,
  'method': method,
  'status': status,
  'revision': 1,
  'amountXof': amount,
  'refundedAmountXof': 0,
  'createdAt': '2026-12-06T10:25:00Z',
};

ApiResponse created(Object? json, {bool replayed = false}) =>
    ApiResponse(status: 201, headers: const <String, String>{}, json: json, replayed: replayed);

/// Faux transport : enregistre les appels et rend ce que le test a posé.
class FakeCashTransport implements CashTransport {
  final List<({Object? body, DateTime occurredAt})> enqueued = <({Object? body, DateTime occurredAt})>[];
  EnqueueResult enqueueResult = Sent(created(paymentJson()));
  Object? enqueueError;
  final StreamController<OutboxOutcome> outcomeController = StreamController<OutboxOutcome>.broadcast();

  /// Encaissements en attente de la file, par course.
  final Map<String, String> pendingKeys = <String, String>{};
  final List<String> pendingAsked = <String>[];

  @override
  Future<EnqueueResult> enqueue({required Object? body, required DateTime occurredAt}) async {
    enqueued.add((body: body, occurredAt: occurredAt));
    if (enqueueError != null) throw enqueueError!;
    return enqueueResult;
  }

  @override
  Stream<OutboxOutcome> get outcomes => outcomeController.stream;

  @override
  Future<String?> pendingKeyForRide(String rideId) async {
    pendingAsked.add(rideId);
    return pendingKeys[rideId];
  }
}

void main() {
  late FakeCashTransport transport;
  late ApiCashGateway gateway;

  setUp(() {
    transport = FakeCashTransport();
    gateway = ApiCashGateway(transport);
  });

  Future<CashResult> record({int amount = 500}) =>
      gateway.record(demoRideId, amountXof: amount, occurredAt: demoNow);

  group('contrat', () {
    test('recordCashPayment est déclarée avec le chemin du contrat, clé d’idempotence jointe', () {
      expect(ApiOperation.declared, contains(ApiOperation.recordCashPayment));
      expect(ApiOperation.recordCashPayment.operationId, 'recordCashPayment');
      expect(ApiOperation.recordCashPayment.method, 'POST');
      expect(ApiOperation.recordCashPayment.path, '/api/v1/payments/cash');
      expect(ApiOperation.recordCashPayment.isModification, isTrue);
    });

    test('le corps porte la course, le montant dû exact et l’heure du téléphone, jamais de motif', () async {
      await record(amount: 700);

      expect(transport.enqueued, hasLength(1));
      expect(transport.enqueued.single.body, <String, Object>{
        'rideId': demoRideId,
        'amountXof': 700,
        'occurredAt': '2026-12-05T10:25:00.000Z',
      });
      expect(transport.enqueued.single.occurredAt, demoNow);
      expect(
        (transport.enqueued.single.body! as Map<String, Object>).containsKey('discrepancyReason'),
        isFalse,
      );
    });
  });

  group('record', () {
    test('201 : paiement réussi, mode et montant du cœur', () async {
      final CashResult result = await record();

      expect(result, isA<CashDone>());
      final CashPayment payment = (result as CashDone).payment;
      expect(payment.method, OfferPaymentMethod.cash);
      expect(payment.amountXof, 500);
      expect(payment.rideId, demoRideId);
    });

    test('réponse mémorisée rejouée (Idempotent-Replayed) : succès, sans doublon', () async {
      transport.enqueueResult = Sent(created(paymentJson(), replayed: true));

      expect(await record(), isA<CashDone>());
      expect(transport.enqueued, hasLength(1));
    });

    test('201 sans paiement lisible ou non réussi : état inconnu, rien d’affirmé', () async {
      for (final Object? json in <Object?>[
        null,
        'texte',
        <String, Object?>{'id': 'x'},
        paymentJson(status: 'PENDING'),
        paymentJson(amount: '500'),
        paymentJson(amount: -1),
      ]) {
        transport.enqueueResult = Sent(created(json));
        expect(await record(), isA<CashUnknown>(), reason: '$json');
      }
    });

    test('paiement d’une autre course : état inconnu, rien d’affirmé', () async {
      transport.enqueueResult = Sent(created(<String, Object?>{...paymentJson(), 'rideId': 'autre-course'}));

      expect(await record(), isA<CashUnknown>());
    });

    test('mode inconnu de cette version : paiement réussi, mode non affirmé', () async {
      transport.enqueueResult = Sent(created(paymentJson(method: 'CHEQUE')));

      final CashResult result = await record();

      expect((result as CashDone).payment.method, isNull);
    });

    test('sans réseau : mise en file, clé rendue, jamais « payée »', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k1');

      final CashResult result = await record();

      expect(result, isA<CashQueued>());
      expect((result as CashQueued).idempotencyKey, 'k1');
    });

    test('aucune session : refusé sans rien enregistrer', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      final CashResult result = await record();

      expect((result as CashRefused).failure, CashFailure.sessionRequired);
    });

    test('refus du cœur : code rangé pour l’interface, référence de trace gardée', () async {
      const Map<String, CashFailure> codes = <String, CashFailure>{
        'PAYMENT_ALREADY_COMPLETED': CashFailure.alreadyCompleted,
        'CASH_HANDOVER_ALREADY_VALIDATED': CashFailure.handoverValidated,
        'CASH_DISCREPANCY_REASON_REQUIRED': CashFailure.amountChanged,
        'RESOURCE_NOT_FOUND': CashFailure.notFound,
        'FORBIDDEN': CashFailure.forbidden,
        'TABLET_REVOKED': CashFailure.forbidden,
        'UNAUTHENTICATED': CashFailure.sessionRequired,
        'CODE_INCONNU': CashFailure.refused,
      };
      for (final MapEntry<String, CashFailure> entry in codes.entries) {
        transport.enqueueResult = Rejected(ApiProblem(status: 409, code: entry.key, traceId: 'T-1'));

        final CashResult result = await record();

        expect((result as CashRefused).failure, entry.value, reason: entry.key);
        expect(result.traceId, 'T-1');
      }
    });

    test('sans code : le statut HTTP range le refus', () async {
      for (final (int, CashFailure) row in <(int, CashFailure)>[
        (401, CashFailure.sessionRequired),
        (403, CashFailure.forbidden),
        (404, CashFailure.notFound),
        (422, CashFailure.refused),
      ]) {
        transport.enqueueResult = Rejected(ApiProblem(status: row.$1));

        expect(((await record()) as CashRefused).failure, row.$2, reason: '${row.$1}');
      }
    });
  });

  group('file locale', () {
    test('encaissement en attente : la clé est celle de la course demandée', () async {
      transport.pendingKeys[demoRideId] = 'k7';

      expect(await gateway.pendingKey(demoRideId), 'k7');
      expect(await gateway.pendingKey('autre-course'), isNull);
      expect(transport.pendingAsked, <String>[demoRideId, 'autre-course']);
    });

    test('résultat tardif : seule la clé suivie compte, succès, rejeu et refus', () async {
      final List<CashResult> seen = <CashResult>[];
      final StreamSubscription<CashResult> watch = gateway.queuedOutcomes('k1', rideId: demoRideId).listen(seen.add);
      addTearDown(watch.cancel);

      transport.outcomeController
        ..add(OutboxOutcome('autre', Sent(created(paymentJson()))))
        ..add(OutboxOutcome('k1', Sent(created(paymentJson(amount: 700), replayed: true))))
        ..add(
          OutboxOutcome(
            'k1',
            const Rejected(ApiProblem(status: 409, code: 'CASH_HANDOVER_ALREADY_VALIDATED', traceId: 'T-2')),
          ),
        )
        ..add(OutboxOutcome('k1', Sent(created('illisible'))));
      await Future<void>.delayed(Duration.zero);

      expect(seen, hasLength(3));
      expect((seen[0] as CashDone).payment.amountXof, 700);
      expect((seen[1] as CashRefused).failure, CashFailure.handoverValidated);
      expect((seen[1] as CashRefused).traceId, 'T-2');
      expect(seen[2], isA<CashUnknown>());
    });
  });
}
