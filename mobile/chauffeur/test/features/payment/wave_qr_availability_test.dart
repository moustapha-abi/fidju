import 'dart:async';

import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_state.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as ride show FakeRideGateway, demoNow;
import '../service/service_fakes.dart';
import 'cash_fakes.dart' show completedRide;
import 'wave_qr_fakes.dart' show FakeWaveQrGateway;

/// Réglage « paiement Wave par QR fixe » du cœur lu avec le service (ADR 0089, L1-RID-03) :
/// le bouton n'est offert que si le service ouvert le dit actif, jamais d'après un service
/// non lu ou celui d'un chauffeur précédent, et le refus `422 PAYMENT_PROVIDER_NOT_AVAILABLE`
/// fait foi pour la suite du service.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  const WaveQrFailure unavailable = WaveQrFailure.providerNotAvailable;

  FakeShiftGateway shiftsWith({required bool? enabled, String id = demoShiftId}) => FakeShiftGateway(
    context: ServiceContext(openShift: demoShift(waveQrPaymentEnabled: enabled ?? false, id: id)),
  );

  ProviderContainer containerOf(FakeShiftGateway shifts, FakeWaveQrGateway waveQr) => serviceContainer(
    shifts,
    extra: <Override>[
      waveQrGatewayProvider.overrideWithValue(waveQr),
      rideGatewayProvider.overrideWithValue(ride.FakeRideGateway(ride: completedRide())),
      rideClockProvider.overrideWithValue(() => ride.demoNow),
    ],
  );

  /// Lit le service puis laisse finir la lecture.
  Future<void> readService(ProviderContainer c) async {
    c.read(serviceControllerProvider);
    await pumpEventQueue();
  }

  group('valeur du service', () {
    test('service pas encore lu : rien n’est offert', () async {
      final FakeShiftGateway shifts = shiftsWith(enabled: true)..loadGate = Completer<void>();
      final ProviderContainer c = containerOf(shifts, FakeWaveQrGateway());

      await readService(c);

      expect(c.read(serviceControllerProvider).shift, isNull);
      expect(c.read(waveQrOfferedProvider), isFalse);
      shifts.loadGate!.complete();
      await pumpEventQueue();
    });

    test('service lu et réglage actif : offert', () async {
      final ProviderContainer c = containerOf(shiftsWith(enabled: true), FakeWaveQrGateway());

      await readService(c);

      expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
      expect(c.read(waveQrOfferedProvider), isTrue);
    });

    test('service lu et réglage inactif : non offert', () async {
      final ProviderContainer c = containerOf(shiftsWith(enabled: false), FakeWaveQrGateway());

      await readService(c);

      expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
      expect(c.read(waveQrOfferedProvider), isFalse);
    });

    test('service lu sans le champ (valeur par défaut) : non offert', () async {
      final ProviderContainer c = containerOf(shiftsWith(enabled: null), FakeWaveQrGateway());

      await readService(c);

      expect(c.read(waveQrOfferedProvider), isFalse);
    });

    test('hors réseau, service non lu : non offert', () async {
      final FakeShiftGateway shifts = shiftsWith(enabled: true)
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final ProviderContainer c = containerOf(shifts, FakeWaveQrGateway());

      await readService(c);

      expect(c.read(serviceControllerProvider).shift, isNull);
      expect(c.read(waveQrOfferedProvider), isFalse);
    });

    test('la relecture du service suit le réglage du cœur : actif puis inactif', () async {
      final FakeShiftGateway shifts = shiftsWith(enabled: true);
      final ProviderContainer c = containerOf(shifts, FakeWaveQrGateway());
      await readService(c);
      expect(c.read(waveQrOfferedProvider), isTrue);

      shifts.context = ServiceContext(openShift: demoShift(waveQrPaymentEnabled: false));
      await c.read(serviceControllerProvider.notifier).reload();
      await pumpEventQueue();

      expect(c.read(waveQrOfferedProvider), isFalse);
    });
  });

  group('refus du cœur (réglage périmé)', () {
    test('refus direct : le bouton n’est plus offert pour le reste du service', () async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(unavailable, traceId: 't-1');
      final ProviderContainer c = containerOf(shiftsWith(enabled: true), waveQr);
      await readService(c);
      expect(c.read(waveQrOfferedProvider), isTrue);
      await c.read(waveQrControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();

      await c.read(waveQrControllerProvider.notifier).declare();
      await pumpEventQueue();

      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.refused);
      expect(c.read(waveQrControllerProvider).failure, unavailable);
      expect(c.read(waveQrOfferedProvider), isFalse);
      expect(c.read(waveQrRefusedShiftProvider), demoShiftId);
    });

    test('refus reçu après la mise en file, écran quitté : le bouton n’est plus offert', () async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrQueued('k1');
      final ProviderContainer c = containerOf(shiftsWith(enabled: true), waveQr);
      await readService(c);
      await c.read(waveQrControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();
      await c.read(waveQrControllerProvider.notifier).declare();
      await pumpEventQueue();
      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.queued);
      expect(c.read(waveQrOfferedProvider), isTrue);

      // Le chauffeur a touché « Je suis disponible » : l'écran est fermé, la file part ensuite.
      waveQr.emit('k1', const WaveQrRefused(unavailable));
      await pumpEventQueue();

      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.refused);
      expect(c.read(waveQrControllerProvider).failure, unavailable);
      expect(c.read(waveQrOfferedProvider), isFalse);
    });

    test('un autre refus n’éteint pas le bouton', () async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.refused);
      final ProviderContainer c = containerOf(shiftsWith(enabled: true), waveQr);
      await readService(c);
      await c.read(waveQrControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();

      await c.read(waveQrControllerProvider.notifier).declare();
      await pumpEventQueue();

      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.refused);
      expect(c.read(waveQrOfferedProvider), isTrue);
      expect(c.read(waveQrRefusedShiftProvider), isNull);
    });

    test('un nouveau service repart de la valeur du cœur', () async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrRefused(unavailable);
      final FakeShiftGateway shifts = shiftsWith(enabled: true);
      final ProviderContainer c = containerOf(shifts, waveQr);
      await readService(c);
      await c.read(waveQrControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();
      await c.read(waveQrControllerProvider.notifier).declare();
      await pumpEventQueue();
      expect(c.read(waveQrOfferedProvider), isFalse);

      shifts.context = ServiceContext(openShift: demoShift(waveQrPaymentEnabled: true, id: 'autre-service'));
      await c.read(serviceControllerProvider.notifier).reload();
      await pumpEventQueue();

      expect(c.read(serviceControllerProvider).shift!.id, 'autre-service');
      expect(c.read(waveQrOfferedProvider), isTrue);
    });
  });

  group('changement de chauffeur', () {
    for (final (String label, Future<void> Function(ServiceScopeListener) end) in
        <(String, Future<void> Function(ServiceScopeListener))>[
          ('changement de compte', (ServiceScopeListener l) => l.onUserChanged()),
          ('session expirée', (ServiceScopeListener l) => l.onSessionExpired()),
        ]) {
      test('$label : la valeur du chauffeur d’avant n’est jamais offerte au suivant', () async {
        final FakeShiftGateway shifts = shiftsWith(enabled: true);
        final ProviderContainer c = containerOf(shifts, FakeWaveQrGateway());
        await readService(c);
        expect(c.read(waveQrOfferedProvider), isTrue);
        // Le suivant lira un service qui n'est pas lu tout de suite.
        shifts.loadGate = Completer<void>();

        await end(c.read(listenerProvider));
        c.read(serviceControllerProvider);
        await pumpEventQueue();

        expect(c.read(serviceControllerProvider).shift, isNull);
        expect(c.read(waveQrOfferedProvider), isFalse);
        shifts.loadGate!.complete();
        await pumpEventQueue();
      });

      test('$label : le refus du chauffeur d’avant n’est pas porté au suivant', () async {
        final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
          ..answer = (String _, int _) => const WaveQrRefused(unavailable);
        final ProviderContainer c = containerOf(shiftsWith(enabled: true), waveQr);
        await readService(c);
        await c.read(waveQrControllerProvider.notifier).open(completedRide());
        await pumpEventQueue();
        await c.read(waveQrControllerProvider.notifier).declare();
        await pumpEventQueue();
        expect(c.read(waveQrRefusedShiftProvider), demoShiftId);

        await end(c.read(listenerProvider));

        expect(c.read(waveQrRefusedShiftProvider), isNull);
        // Le suivant lit son service : même identifiant, réglage actif, offert.
        await readService(c);
        expect(c.read(waveQrOfferedProvider), isTrue);
      });
    }

    test('réponse tardive du chauffeur d’avant : ni sa valeur ni son service ne sont appliqués', () async {
      final Completer<void> lateGate = Completer<void>();
      final FakeShiftGateway shifts = shiftsWith(enabled: true)
        ..onLoad = (int call) async {
          if (call == 1) await lateGate.future;
        };
      final ProviderContainer c = containerOf(shifts, FakeWaveQrGateway());
      await readService(c);
      expect(c.read(waveQrOfferedProvider), isFalse, reason: 'la première lecture attend');

      // Le chauffeur suivant se connecte et lit son service, inactif.
      shifts.context = ServiceContext(openShift: demoShift(waveQrPaymentEnabled: false, id: 'suivant'));
      await c.read(listenerProvider).onUserChanged();
      await readService(c);
      expect(c.read(serviceControllerProvider).shift!.id, 'suivant');
      expect(c.read(waveQrOfferedProvider), isFalse);

      // La réponse du premier arrive enfin : le service, avec son réglage actif, est ignoré.
      lateGate.complete();
      await pumpEventQueue();

      expect(c.read(serviceControllerProvider).shift!.id, 'suivant');
      expect(c.read(waveQrOfferedProvider), isFalse);
    });
  });
}
