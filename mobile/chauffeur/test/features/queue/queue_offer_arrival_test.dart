import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/queue/queue_controller.dart';
import 'package:chauffeur/features/queue/queue_screen.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart' as offer_fakes show FakeOfferGateway, FakeTimer, demoNow, demoOffer, demoRideId;
import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway, completedRide;
import '../ride/ride_fakes.dart' show FakeRideGateway, demoRide;
import '../service/service_fakes.dart' show FakeShiftGateway, demoShift, pumpService;
import 'queue_fakes.dart';

/// File « En attente d'envoi » ouverte quand une course est proposée ou attribuée : elle se
/// ferme, la course passe devant (L1-DRV-01, L1-DSP-01).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  late offer_fakes.FakeOfferGateway offers;
  late FakeNetworkStatus network;
  late FakeQueueGateway queue;

  setUp(() {
    offers = offer_fakes.FakeOfferGateway()..current = null;
    network = FakeNetworkStatus();
    queue = FakeQueueGateway(<OutboxPendingAction>[completeAction()]);
  });

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  /// Ferme l'hôte : aucune minuterie en attente à la fin du test.
  Future<void> finish(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  Future<ProviderContainer> pumpAvailable(WidgetTester tester, {FakeRideGateway? rides}) async {
    final ProviderContainer container = await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      offers: offers,
      network: network,
      queue: queue,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => offer_fakes.FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway(ride: demoRide())),
        rideClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        waveRefreshIntervalProvider.overrideWithValue(const Duration(hours: 1)),
        cashGatewayProvider.overrideWithValue(FakeCashGateway()..pending = 'k-cash'),
        waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
      ],
    );
    await settle(tester);
    return container;
  }

  Future<void> signal(WidgetTester tester, bool online) async {
    network.online = online;
    network.changes.add(online);
    await settle(tester);
  }

  /// Sans réseau sur « Disponible », puis « Voir » sur le bandeau.
  Future<void> openQueueOffline(WidgetTester tester) async {
    await signal(tester, false);
    await tester.tap(find.text(fr.queueSee));
    await settle(tester);
    expect(find.byType(QueueScreen), findsOneWidget);
  }

  /// La file n'est plus suivie une fois sa route retirée.
  Future<void> expectQueueClosed(WidgetTester tester, ProviderContainer container) async {
    expect(find.byType(QueueScreen, skipOffstage: false), findsNothing);
    final int lines = container.read(queueControllerProvider).lines.length;
    queue.items.add(cashAction(key: 'k-after'));
    queue.publish();
    await settle(tester);
    expect(container.read(queueControllerProvider).lines, hasLength(lines));
  }

  testWidgets('réseau revenu : la proposition lue au cœur ferme la file et se voit', (tester) async {
    final ProviderContainer container = await pumpAvailable(tester);
    await openQueueOffline(tester);
    offers.current = CurrentOffer(offer: offer_fakes.demoOffer());

    await signal(tester, true);

    expect(container.read(offerControllerProvider).phase, OfferPhase.offered);
    expect(find.widgetWithText(TextButton, fr.offerAccept), findsOneWidget);
    await expectQueueClosed(tester, container);
    await finish(tester);
  });

  testWidgets('proposition reçue en direct : la file se ferme et la proposition se voit', (tester) async {
    final ProviderContainer container = await pumpAvailable(tester);
    await openQueueOffline(tester);

    container
        .read(offerControllerProvider.notifier)
        .onLiveOffer(offer_fakes.demoOffer(), sentAt: offer_fakes.demoNow);
    await settle(tester);

    expect(find.widgetWithText(TextButton, fr.offerAccept), findsOneWidget);
    await expectQueueClosed(tester, container);
    await finish(tester);
  });

  testWidgets('course attribuée par l\'opérateur : la file se ferme et la course se voit', (tester) async {
    final ProviderContainer container = await pumpAvailable(tester);
    await openQueueOffline(tester);

    container.read(offerControllerProvider.notifier).onLiveAssigned(offer_fakes.demoRideId, 2);
    await settle(tester);

    expect(find.byType(RideScreen), findsOneWidget);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    await expectQueueClosed(tester, container);
    await finish(tester);
  });

  testWidgets('rien de neuf au retour du réseau : la file reste ouverte', (tester) async {
    await pumpAvailable(tester);
    await openQueueOffline(tester);

    await signal(tester, true);

    expect(find.byType(QueueScreen), findsOneWidget);
    await finish(tester);
  });

  testWidgets('file ouverte depuis la course : la même course ne la ferme pas', (tester) async {
    final ProviderContainer container = await pumpAvailable(tester);
    final OfferController controller = container.read(offerControllerProvider.notifier);
    controller.onLiveAssigned(offer_fakes.demoRideId, 2);
    await settle(tester);
    unawaited(openQueueScreen(tester.element(find.byType(RideScreen)), fromRide: true));
    await settle(tester);

    controller.onLiveAssigned(offer_fakes.demoRideId, 3);
    controller.onLiveOffer(offer_fakes.demoOffer(), sentAt: offer_fakes.demoNow);
    await settle(tester);

    expect(find.byType(QueueScreen), findsOneWidget);
    expect(find.text(fr.queueBackToRide), findsOneWidget);
    await finish(tester);
  });

  testWidgets('file ouverte depuis l\'encaissement du rappel : les deux écrans se ferment', (tester) async {
    queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
    final ProviderContainer container = await pumpAvailable(
      tester,
      rides: FakeRideGateway(ride: completedRide()),
    );
    await tester.tap(find.byKey(const ValueKey<String>('rappel-encaissement-en-file')));
    await settle(tester);
    unawaited(openQueueScreen(tester.element(find.byType(CashPaymentScreen)), fromRide: true));
    await settle(tester);
    expect(find.byType(QueueScreen), findsOneWidget);

    container
        .read(offerControllerProvider.notifier)
        .onLiveOffer(offer_fakes.demoOffer(), sentAt: offer_fakes.demoNow);
    await settle(tester);

    expect(find.byType(CashPaymentScreen, skipOffstage: false), findsNothing);
    expect(find.widgetWithText(TextButton, fr.offerAccept), findsOneWidget);
    await expectQueueClosed(tester, container);
    await finish(tester);
  });
}
