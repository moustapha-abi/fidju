import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'api_cash_gateway_test.dart' show created, paymentJson;

/// Faux transport : enregistre les appels et rend ce que le test a posé.
class FakeWaveQrTransport implements WaveQrTransport {
  final List<({String path, Object? body, DateTime occurredAt})> enqueued =
      <({String path, Object? body, DateTime occurredAt})>[];
  EnqueueResult enqueueResult = Sent(created(paymentJson(method: 'WAVE')));
  Object? enqueueError;
  final StreamController<OutboxOutcome> outcomeController = StreamController<OutboxOutcome>.broadcast();

  /// Déclarations en attente de la file, par chemin.
  final Map<String, String> pendingKeys = <String, String>{};
  final List<String> pendingAsked = <String>[];

  @override
  Future<EnqueueResult> enqueue({
    required String path,
    required Object? body,
    required DateTime occurredAt,
  }) async {
    enqueued.add((path: path, body: body, occurredAt: occurredAt));
    if (enqueueError != null) throw enqueueError!;
    return enqueueResult;
  }

  @override
  Stream<OutboxOutcome> get outcomes => outcomeController.stream;

  @override
  Future<String?> pendingKey(String path) async {
    pendingAsked.add(path);
    return pendingKeys[path];
  }
}

/// Déclaration « payé par Wave » (`declareWaveQrPayment`, contrat 3.21.0, issue #562).
void main() {
  late FakeWaveQrTransport transport;
  late ApiWaveQrGateway gateway;

  setUp(() {
    transport = FakeWaveQrTransport();
    gateway = ApiWaveQrGateway(transport);
  });

  Future<WaveQrResult> declare({int amount = 500}) =>
      gateway.declare(demoRideId, amountXof: amount, occurredAt: demoNow);

  final String path = '/api/v1/rides/$demoRideId/payments/wave-qr';

  group('contrat', () {
    test('declareWaveQrPayment est déclarée avec le chemin du contrat, clé d’idempotence jointe', () {
      expect(ApiOperation.declared, contains(ApiOperation.declareWaveQrPayment));
      expect(ApiOperation.declareWaveQrPayment.operationId, 'declareWaveQrPayment');
      expect(ApiOperation.declareWaveQrPayment.method, 'POST');
      expect(ApiOperation.declareWaveQrPayment.path, '/api/v1/rides/{rideId}/payments/wave-qr');
      expect(ApiOperation.declareWaveQrPayment.isModification, isTrue);
    });

    test('le corps porte le montant dû entier et l’heure du téléphone, jamais de référence', () async {
      await declare(amount: 700);

      expect(transport.enqueued, hasLength(1));
      expect(transport.enqueued.single.path, path);
      expect(transport.enqueued.single.body, <String, Object>{
        'amountXof': 700,
        'occurredAt': '2026-12-05T10:25:00.000Z',
      });
      expect(transport.enqueued.single.occurredAt, demoNow);
    });

    test('l’identifiant de course est encodé dans le chemin', () async {
      await gateway.declare('a/b c', amountXof: 500, occurredAt: demoNow);

      expect(transport.enqueued.single.path, '/api/v1/rides/a%2Fb%20c/payments/wave-qr');
    });
  });

  group('declare', () {
    test('201 : paiement réussi, mode Wave et montant du cœur', () async {
      final WaveQrResult result = await declare();

      expect(result, isA<WaveQrDone>());
      final CashPayment payment = (result as WaveQrDone).payment;
      expect(payment.method, OfferPaymentMethod.wave);
      expect(payment.amountXof, 500);
      expect(payment.rideId, demoRideId);
    });

    test('réponse mémorisée rejouée (Idempotent-Replayed) : succès, sans doublon', () async {
      transport.enqueueResult = Sent(created(paymentJson(method: 'WAVE'), replayed: true));

      expect(await declare(), isA<WaveQrDone>());
      expect(transport.enqueued, hasLength(1));
    });

    test('réponse sans paiement réussi lisible : état inconnu, rien d’affirmé', () async {
      for (final Object? json in <Object?>[
        null,
        <String, Object?>{'id': 'x'},
        paymentJson(method: 'WAVE', status: 'PENDING'),
        <String, Object?>{...paymentJson(method: 'WAVE'), 'rideId': 'autre-course'},
      ]) {
        transport.enqueueResult = Sent(created(json));
        expect(await declare(), isA<WaveQrUnknown>(), reason: '$json');
      }
    });

    test('sans réseau : mise en file, clé rendue, jamais confirmée', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k1');

      final WaveQrResult result = await declare();

      expect(result, isA<WaveQrQueued>());
      expect((result as WaveQrQueued).idempotencyKey, 'k1');
    });

    test('aucune session : refusé sans rien enregistrer', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      expect(((await declare()) as WaveQrRefused).failure, WaveQrFailure.sessionRequired);
    });

    test('refus du cœur : code rangé pour l’interface, référence de trace gardée', () async {
      const Map<String, (int, WaveQrFailure)> codes = <String, (int, WaveQrFailure)>{
        'PAYMENT_ALREADY_COMPLETED': (409, WaveQrFailure.alreadyCompleted),
        'PAYMENT_NOT_ALLOWED_IN_STATUS': (409, WaveQrFailure.notAllowedInStatus),
        'PAYMENT_AMOUNT_MISMATCH': (422, WaveQrFailure.amountMismatch),
        'RESOURCE_NOT_FOUND': (404, WaveQrFailure.notFound),
        'FORBIDDEN': (403, WaveQrFailure.forbidden),
        'TABLET_REVOKED': (403, WaveQrFailure.forbidden),
        'UNAUTHENTICATED': (401, WaveQrFailure.sessionRequired),
        'CODE_INCONNU': (422, WaveQrFailure.refused),
      };
      for (final MapEntry<String, (int, WaveQrFailure)> entry in codes.entries) {
        transport.enqueueResult = Rejected(
          ApiProblem(status: entry.value.$1, code: entry.key, traceId: 'T-1'),
        );

        final WaveQrResult result = await declare();

        expect((result as WaveQrRefused).failure, entry.value.$2, reason: entry.key);
        expect(result.traceId, 'T-1');
      }
    });

    test('422 PAYMENT_PROVIDER_NOT_AVAILABLE (réglage inactif, ADR 0089) : refus propre, trace gardée', () async {
      transport.enqueueResult = const Rejected(
        ApiProblem(status: 422, code: 'PAYMENT_PROVIDER_NOT_AVAILABLE', traceId: 'T-3'),
      );

      final WaveQrRefused refused = (await declare()) as WaveQrRefused;

      expect(refused.failure, WaveQrFailure.providerNotAvailable);
      expect(refused.traceId, 'T-3');
    });

    test('sans code : le statut HTTP range le refus', () async {
      for (final (int, WaveQrFailure) row in <(int, WaveQrFailure)>[
        (401, WaveQrFailure.sessionRequired),
        (403, WaveQrFailure.forbidden),
        (404, WaveQrFailure.notFound),
        (422, WaveQrFailure.refused),
      ]) {
        transport.enqueueResult = Rejected(ApiProblem(status: row.$1));

        expect(((await declare()) as WaveQrRefused).failure, row.$2, reason: '${row.$1}');
      }
    });
  });

  group('file locale', () {
    test('déclaration en attente : la clé est celle du chemin de la course demandée', () async {
      transport.pendingKeys[path] = 'k7';

      expect(await gateway.pendingKey(demoRideId), 'k7');
      expect(await gateway.pendingKey('autre-course'), isNull);
      expect(transport.pendingAsked, <String>[path, '/api/v1/rides/autre-course/payments/wave-qr']);
    });

    test('résultat tardif : seule la clé suivie compte, succès, rejeu et refus', () async {
      final List<WaveQrResult> seen = <WaveQrResult>[];
      final StreamSubscription<WaveQrResult> watch = gateway
          .queuedOutcomes('k1', rideId: demoRideId)
          .listen(seen.add);
      addTearDown(watch.cancel);

      transport.outcomeController
        ..add(OutboxOutcome('autre', Sent(created(paymentJson(method: 'WAVE')))))
        ..add(OutboxOutcome('k1', Sent(created(paymentJson(method: 'WAVE', amount: 700), replayed: true))))
        ..add(
          OutboxOutcome(
            'k1',
            const Rejected(ApiProblem(status: 422, code: 'PAYMENT_AMOUNT_MISMATCH', traceId: 'T-2')),
          ),
        )
        ..add(OutboxOutcome('k1', Sent(created('illisible'))));
      await Future<void>.delayed(Duration.zero);

      expect(seen, hasLength(3));
      expect((seen[0] as WaveQrDone).payment.amountXof, 700);
      expect((seen[1] as WaveQrRefused).failure, WaveQrFailure.amountMismatch);
      expect((seen[1] as WaveQrRefused).traceId, 'T-2');
      expect(seen[2], isA<WaveQrUnknown>());
    });

    test('refus 422 PAYMENT_PROVIDER_NOT_AVAILABLE rendu par la file : même refus propre', () async {
      final List<WaveQrResult> seen = <WaveQrResult>[];
      final StreamSubscription<WaveQrResult> watch = gateway
          .queuedOutcomes('k1', rideId: demoRideId)
          .listen(seen.add);
      addTearDown(watch.cancel);
      transport.outcomeController.add(
        OutboxOutcome(
          'k1',
          const Rejected(ApiProblem(status: 422, code: 'PAYMENT_PROVIDER_NOT_AVAILABLE', traceId: 'T-4')),
        ),
      );
      await Future<void>.delayed(Duration.zero);

      expect(seen, hasLength(1));
      expect((seen.single as WaveQrRefused).failure, WaveQrFailure.providerNotAvailable);
      expect((seen.single as WaveQrRefused).traceId, 'T-4');
    });
  });
}
