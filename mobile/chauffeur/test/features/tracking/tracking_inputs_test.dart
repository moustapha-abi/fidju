import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/position_tracker.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../hailed/hailed_fakes.dart' show FakeHailedGateway, hailedRide;
import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import '../service/service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  /// Conteneur de l'app : session, service (ouvert ou non) et course fictifs.
  Future<ProviderContainer> app({
    required bool signedIn,
    required bool shiftOpen,
    FakeShiftGateway? gateway,
  }) async {
    final AuthHarness harness = AuthHarness(
      session: signedIn ? signedInState() : null,
      shiftGateway: gateway ?? FakeShiftGateway(context: ServiceContext(openShift: shiftOpen ? demoShift() : null)),
    );
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        ...harness.overrides,
        // Course et course hélée lues par le suivi : ni cœur ni réseau réels.
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        rideGatewayProvider.overrideWithValue(FakeRideGateway()),
        hailedGatewayProvider.overrideWithValue(FakeHailedGateway()),
        driverSignOutProvider.overrideWithValue(FakeSignOut().call),
      ],
    );
    addTearDown(c.dispose);
    await c.read(sessionControllerProvider.future);
    c.read(trackingInputsProvider);
    await pumpEventQueue();
    return c;
  }

  test('sans session, aucun chauffeur ni service : l\'état du service n\'est pas lu', () async {
    final ProviderContainer c = await app(signedIn: false, shiftOpen: true);

    final TrackingInputs inputs = c.read(trackingInputsProvider);

    expect(inputs.userId, isNull);
    expect(inputs.shiftId, isNull);
    expect(inputs.onRide, isFalse);
  });

  test('connecté mais sans service ouvert : aucun service', () async {
    final ProviderContainer c = await app(signedIn: true, shiftOpen: false);

    final TrackingInputs inputs = c.read(trackingInputsProvider);

    expect(inputs.userId, 'chauffeur-1');
    expect(inputs.shiftId, isNull);
  });

  test('service ouvert par le cœur : son identifiant est celui envoyé avec les points', () async {
    final ProviderContainer c = await app(signedIn: true, shiftOpen: true);
    c.read(serviceControllerProvider);
    await pumpEventQueue();

    final TrackingInputs inputs = c.read(trackingInputsProvider);

    expect(inputs.userId, 'chauffeur-1');
    expect(inputs.shiftId, demoShift().id);
    expect(inputs.onRide, isFalse);
  });

  test('course `EN_COURSE` pendant le service : cadence en course', () async {
    final ProviderContainer c = await app(signedIn: true, shiftOpen: true);
    c.read(serviceControllerProvider);
    await pumpEventQueue();

    c.read(rideControllerProvider.notifier).begin(hailedRide());

    expect(c.read(trackingInputsProvider).onRide, isTrue);
  });

  test('course sans service ouvert : jamais de cadence en course ni de service', () async {
    final ProviderContainer c = await app(signedIn: true, shiftOpen: false);

    c.read(rideControllerProvider.notifier).begin(hailedRide());

    expect(c.read(trackingInputsProvider).shiftId, isNull);
    expect(c.read(trackingInputsProvider).onRide, isFalse);
  });

  test('ouverture seulement enregistrée sur le téléphone : pas de service ouvert, pas de course', () async {
    final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
    final ProviderContainer c = await app(signedIn: true, shiftOpen: false, gateway: gateway);
    final ServiceController service = c.read(serviceControllerProvider.notifier);
    service.startOpening();
    for (final ChecklistPoint point in ChecklistPoint.values) {
      service.togglePoint(point);
    }
    service.confirmChecklist();
    for (final String d in '12486'.split('')) {
      service.typeDigit(d);
    }
    await service.validateOdometer();
    expect(c.read(serviceControllerProvider).phase, ServicePhase.queued);

    c.read(rideControllerProvider.notifier).begin(hailedRide());

    expect(c.read(trackingInputsProvider).shiftId, isNull);
    expect(c.read(trackingInputsProvider).onRide, isFalse);
  });

  test('fermeture acceptée par le cœur : plus de service ouvert, plus de cadence en course', () async {
    final ProviderContainer c = await app(signedIn: true, shiftOpen: true);
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    c.read(rideControllerProvider.notifier).begin(hailedRide());
    expect(c.read(trackingInputsProvider).onRide, isTrue);

    final CloseController close = c.read(closeControllerProvider.notifier);
    close.start(demoShift());
    for (final String d in '12490'.split('')) {
      close.typeDigit(d);
    }
    await close.validateOdometer();
    expect(c.read(closeControllerProvider).phase, ClosePhase.closed);

    expect(c.read(trackingInputsProvider).shiftId, isNull);
    expect(c.read(trackingInputsProvider).onRide, isFalse);
  });
}
