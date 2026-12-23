import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'api_shift_gateway_test.dart' show FakeTransport, ok, shiftJson;

/// `Shift.waveQrPaymentEnabled` (contrat 3.26.0, ADR 0089, L1-RID-03) : lu avec le service
/// ouvert par `getCurrentShift` et `openShift`. Absent, `null` ou `false` : inactif.
void main() {
  Map<String, Object?> withFlag(Object? value, {bool present = true}) => <String, Object?>{
    ...shiftJson(),
    if (present) 'waveQrPaymentEnabled': value,
  };

  group('modèle', () {
    test('champ absent : inactif (cœur plus ancien que 3.26.0)', () {
      expect(Shift.tryParse(withFlag(null, present: false))!.waveQrPaymentEnabled, isFalse);
    });

    test('null : inactif', () {
      expect(Shift.tryParse(withFlag(null))!.waveQrPaymentEnabled, isFalse);
    });

    test('false : inactif', () {
      expect(Shift.tryParse(withFlag(false))!.waveQrPaymentEnabled, isFalse);
    });

    test('true : actif', () {
      expect(Shift.tryParse(withFlag(true))!.waveQrPaymentEnabled, isTrue);
    });

    test('une valeur qui n’est pas le booléen true n’active rien', () {
      for (final Object value in <Object>['true', 'TRUE', 1, 'oui', <Object?>[true]]) {
        expect(Shift.tryParse(withFlag(value))!.waveQrPaymentEnabled, isFalse, reason: '$value');
      }
    });

    test('le service reste lu quand le réglage est illisible', () {
      expect(Shift.tryParse(withFlag('?')), isNotNull);
    });

    test('un `Shift` bâti à la main est inactif par défaut', () {
      final Shift shift = Shift(
        id: 'x',
        startedAt: DateTime.utc(2026, 12, 5),
        vehicle: const VehicleInfo(plateNumber: 'DEMO'),
        startOdometerKm: 1,
      );
      expect(shift.waveQrPaymentEnabled, isFalse);
    });
  });

  group('passerelle', () {
    late FakeTransport transport;
    late ApiShiftGateway gateway;
    final DateTime at = DateTime.utc(2026, 12, 5, 7, 4);

    setUp(() {
      transport = FakeTransport();
      gateway = ApiShiftGateway(transport);
    });

    test('getCurrentShift : la valeur du cœur est rendue avec le service', () async {
      transport.responses['getCurrentShift'] = ok(200, withFlag(true));
      expect((await gateway.loadContext()).openShift!.waveQrPaymentEnabled, isTrue);

      transport.responses['getCurrentShift'] = ok(200, withFlag(false));
      expect((await gateway.loadContext()).openShift!.waveQrPaymentEnabled, isFalse);

      transport.responses['getCurrentShift'] = ok(200, withFlag(null, present: false));
      expect((await gateway.loadContext()).openShift!.waveQrPaymentEnabled, isFalse);
    });

    test('openShift : la valeur de la réponse 201 est rendue avec le service', () async {
      transport.enqueueResult = Sent(ok(201, withFlag(true)));
      final OpenShiftResult opened = await gateway.openShift(startOdometerKm: 12486, occurredAt: at);
      expect((opened as ShiftOpened).shift.waveQrPaymentEnabled, isTrue);

      transport.enqueueResult = Sent(ok(201, withFlag(false)));
      final OpenShiftResult closed = await gateway.openShift(startOdometerKm: 12486, occurredAt: at);
      expect((closed as ShiftOpened).shift.waveQrPaymentEnabled, isFalse);
    });

    test('openShift rendu plus tard par la file : la valeur de la réponse est rendue', () async {
      final Future<OpenShiftResult> first = gateway.queuedOutcomes('k1').first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(201, withFlag(true)))));
      expect(((await first) as ShiftOpened).shift.waveQrPaymentEnabled, isTrue);
    });

    test('service non lu (hors réseau) : aucun service, donc rien d’actif', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.unreachable);
      await expectLater(gateway.loadContext(), throwsA(isA<NetworkUnavailable>()));
    });
  });
}
