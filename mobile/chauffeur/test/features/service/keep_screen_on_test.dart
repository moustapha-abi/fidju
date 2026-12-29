import 'dart:io';

import 'package:chauffeur/features/queue/queue_gateway.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/keep_screen_on.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/service_to_settle_store.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../queue/queue_fakes.dart' show FakeQueueGateway;
import 'service_fakes.dart';

/// L1-TRK-01 : l'écran reste allumé pendant le service, et seulement pendant lui.
/// Contrôleurs réels de session (fictive), de service et de fermeture ; canal simulé.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(DakarTime.ensureInitialized);

  const MethodChannel channel = MethodChannel('sn.fidju.chauffeur/keep_screen_on');
  late List<Object?> sent;

  setUp(() {
    sent = <Object?>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (
      MethodCall call,
    ) async {
      expect(call.method, 'setKeepScreenOn');
      sent.add(call.arguments);
      return null;
    });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  Future<(ProviderContainer, AuthHarness)> start(
    WidgetTester tester, {
    bool signedIn = true,
    required FakeShiftGateway gateway,
  }) async {
    final AuthHarness harness = AuthHarness(session: signedIn ? signedInState() : null, shiftGateway: gateway);
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        ...harness.overrides,
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        driverSignOutProvider.overrideWithValue(FakeSignOut().call),
        // Service fermé ailleurs : solde sans file ni stockage réels.
        queueGatewayProvider.overrideWithValue(FakeQueueGateway()),
        serviceToSettleStoreProvider.overrideWithValue(SettleTrace().store),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const KeepScreenOnHost(child: SizedBox.shrink()),
      ),
    );
    await tester.pumpAndSettle();
    return (container, harness);
  }

  FakeShiftGateway openShiftGateway() => FakeShiftGateway(context: ServiceContext(openShift: demoShift()));

  Future<void> openShift(WidgetTester tester, ProviderContainer container) async {
    final ServiceController service = container.read(serviceControllerProvider.notifier);
    service.startOpening();
    for (final ChecklistPoint point in ChecklistPoint.values) {
      service.togglePoint(point);
    }
    service.confirmChecklist();
    for (final String digit in '12486'.split('')) {
      service.typeDigit(digit);
    }
    await service.validateOdometer();
    await tester.pumpAndSettle();
  }

  testWidgets('hors service, rien n’est demandé ; à l’ouverture du service, l’écran reste allumé', (
    WidgetTester tester,
  ) async {
    final (ProviderContainer container, _) = await start(tester, gateway: FakeShiftGateway());
    expect(sent, isEmpty);

    await openShift(tester, container);

    expect(container.read(serviceControllerProvider).phase, ServicePhase.available);
    expect(sent, <Object?>[true]);
  });

  testWidgets('ouverture seulement enregistrée sur le téléphone : rien n’est demandé', (WidgetTester tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
    final (ProviderContainer container, _) = await start(tester, gateway: gateway);

    await openShift(tester, container);

    expect(container.read(serviceControllerProvider).phase, ServicePhase.queued);
    expect(sent, isEmpty);
  });

  testWidgets('app redémarrée avec un service déjà ouvert : l’écran reste allumé', (WidgetTester tester) async {
    await start(tester, gateway: openShiftGateway());

    expect(sent, <Object?>[true]);
  });

  testWidgets('fermeture du service acceptée par le cœur : l’écran peut s’éteindre', (WidgetTester tester) async {
    final (ProviderContainer container, _) = await start(tester, gateway: openShiftGateway());

    final CloseController close = container.read(closeControllerProvider.notifier);
    close.start(demoShift());
    for (final String digit in '12490'.split('')) {
      close.typeDigit(digit);
    }
    await close.validateOdometer();
    await tester.pumpAndSettle();

    expect(container.read(closeControllerProvider).phase, ClosePhase.closed);
    expect(sent, <Object?>[true, false]);
  });

  testWidgets('service fermé ailleurs, appris par une lecture : l’écran peut s’éteindre', (
    WidgetTester tester,
  ) async {
    final FakeShiftGateway gateway = openShiftGateway();
    final (ProviderContainer container, _) = await start(tester, gateway: gateway);

    gateway.context = const ServiceContext();
    await container.read(serviceControllerProvider.notifier).recheckOpenShift();
    await tester.pumpAndSettle();

    expect(sent, <Object?>[true, false]);
  });

  testWidgets('déconnexion pendant un service : l’écran peut s’éteindre', (WidgetTester tester) async {
    final (_, AuthHarness harness) = await start(tester, gateway: openShiftGateway());

    harness.session.leave();
    await tester.pumpAndSettle();

    expect(sent, <Object?>[true, false]);
  });

  testWidgets('session expirée pendant un service : l’écran peut s’éteindre', (WidgetTester tester) async {
    final (_, AuthHarness harness) = await start(tester, gateway: openShiftGateway());

    harness.session.endWith(SessionEndReason.refreshRejected);
    await tester.pumpAndSettle();

    expect(sent, <Object?>[true, false]);
  });

  testWidgets('sans session : l’état du service n’est pas lu et rien n’est demandé', (WidgetTester tester) async {
    final FakeShiftGateway gateway = openShiftGateway();

    await start(tester, signedIn: false, gateway: gateway);

    expect(gateway.loadCount, 0);
    expect(sent, isEmpty);
  });

  testWidgets('destruction de l’app pendant un service : la demande est retirée', (WidgetTester tester) async {
    await start(tester, gateway: openShiftGateway());

    await tester.pumpWidget(const SizedBox.shrink());

    expect(sent, <Object?>[true, false]);
  });

  test('hors Android, le canal absent ne fait rien échouer', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);

    await const MethodChannelKeepScreenOn().setKeepScreenOn(on: true);
  });

  test('`main.dart` place l’hôte et `MainActivity` pose et retire le drapeau sur le même canal', () {
    expect(File('lib/main.dart').readAsStringSync(), contains('KeepScreenOnHost('));
    final String activity = File(
      'android/app/src/main/kotlin/sn/fidju/chauffeur/MainActivity.kt',
    ).readAsStringSync();
    expect(activity, contains('"sn.fidju.chauffeur/keep_screen_on"'));
    expect(activity, contains('call.method == "setKeepScreenOn"'));
    expect(activity, contains('addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)'));
    expect(activity, contains('clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)'));
  });
}
