import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../cancel/cancel_fakes.dart' show FakeCancelGateway, demoReason;
import '../offer/offer_fakes.dart' as offer_fakes
    show FakeOfferGateway, FakeTimer, demoNow, demoRideId, offerJson;
import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway;
import '../service/service_fakes.dart' as svc
    show FakeShiftGateway, demoShift, demoVehicle, pumpService;
import 'report_fakes.dart';
import 'report_harness.dart';

/// Course acceptée puis payée ou annulée : celle que l'on signale.
const String _reportedRideId = offer_fakes.demoRideId;

/// Autre course, attribuée par l'opérateur pendant le signalement.
const String _otherRideId = '0192b6f0-8888-7000-8000-000000000008';

/// Intervalle de relecture sans direct, choisi pour le test.
const Duration _interval = Duration(seconds: 5);

/// Accès à la course qui rend la course choisie par son identifiant.
class _RidesById extends FakeRideGateway {
  _RidesById(DriverRide first) : super(ride: first);

  final Map<String, DriverRide> byId = <String, DriverRide>{};

  @override
  Future<DriverRide> loadRide(String rideId) async => byId[rideId] ?? await super.loadRide(rideId);
}

/// Écran de signalement ouvert quand une course est proposée ou attribuée (L1-SAF-02, issue
/// #757) : depuis « Course payée » et depuis « Disponible » après l'annulation, par message
/// direct et, sans direct, par relecture.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeReportGateway reports;
  late offer_fakes.FakeOfferGateway offers;
  late svc.FakeShiftGateway shifts;
  late _RidesById rides;

  setUp(() {
    reports = FakeReportGateway();
    offers = offer_fakes.FakeOfferGateway();
    shifts = svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift()));
  });

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  /// Une relecture sans direct a lieu.
  Future<void> reread(WidgetTester tester) async {
    await tester.pump(_interval);
    await settle(tester);
  }

  /// Ferme l'hôte : plus de minuterie de relecture en attente à la fin du test.
  Future<void> finish(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  OfferController controllerOf(ProviderContainer container) =>
      container.read(offerControllerProvider.notifier);

  /// Le chauffeur accepte la proposition lue par REST, dans l'app sans direct.
  Future<ProviderContainer> accept(WidgetTester tester, DriverRide ride) async {
    rides = _RidesById(ride);
    final FakeCashGateway cash = FakeCashGateway()
      ..answer = (String rideId, int amount) => CashDone(
        CashPayment(
          id: 'pay-1',
          rideId: rideId,
          method: OfferPaymentMethod.cash,
          amountXof: amount,
        ),
      );
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => offer_fakes.FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rides),
        rideClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        waveRefreshIntervalProvider.overrideWithValue(_interval),
        cashGatewayProvider.overrideWithValue(cash),
        waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
        cancelGatewayProvider.overrideWithValue(FakeCancelGateway()),
        ...reportOverrides(reports),
      ],
    );
    await settle(tester);
    final Finder button = find.widgetWithText(TextButton, fr.offerAccept);
    await tester.ensureVisible(button);
    await tester.tap(button);
    await settle(tester);
    offers.current = null;
    return container;
  }

  Future<void> openWithText(WidgetTester tester) async {
    await tester.tap(find.text(fr.reportEntry));
    await settle(tester);
    await tester.enterText(find.byType(TextField), demoReportText);
    await tester.pump();
    expect(find.byType(ReportScreen), findsOneWidget);
  }

  /// « Course payée » en espèces, puis le signalement avec un texte saisi.
  Future<ProviderContainer> reportFromPaid(WidgetTester tester) async {
    final ProviderContainer container = await accept(
      tester,
      demoRide(
        id: _reportedRideId,
        status: RideStatus.completed,
        paymentMethod: OfferPaymentMethod.cash,
        revision: 5,
      ),
    );
    await payInCash(tester);
    await settle(tester);
    expect(find.text(fr.cashPaidTitle), findsOneWidget);
    await openWithText(tester);
    return container;
  }

  /// « Disponible » après l'annulation par le chauffeur, puis le signalement avec un texte.
  Future<ProviderContainer> reportFromCancelled(WidgetTester tester) async {
    final ProviderContainer container = await accept(tester, demoRide(id: _reportedRideId));
    await tester.tap(find.widgetWithText(RideButton, fr.cancelRideButton));
    await settle(tester);
    await tester.enterText(find.byType(TextField), demoReason);
    await tester.pump();
    await tester.tap(find.widgetWithText(RideButton, fr.cancelConfirm));
    await settle(tester);
    expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);
    await openWithText(tester);
    return container;
  }

  /// Le cœur a attribué une autre course : elle est la course en cours du service.
  void assignOther() {
    rides.byId[_otherRideId] = demoRide(id: _otherRideId, revision: 7);
    shifts.context = ServiceContext(
      openShift: Shift(
        id: '11111111-2222-4333-8444-555555555555',
        startedAt: offer_fakes.demoNow,
        vehicle: svc.demoVehicle,
        startOdometerKm: 12486,
        currentRideId: _otherRideId,
      ),
    );
  }

  DispatchOffer secondOffer() => DispatchOffer.tryParse(
    offer_fakes.offerJson(
      extra: <String, Object?>{'id': '0192b6f5-9999-7000-8000-00000000000a'},
    ),
  )!;

  /// L'attribution passe devant : ni signalement, ni encaissement, « Vers le passager ».
  void expectAssignedInFront(WidgetTester tester, ProviderContainer container) {
    expect(find.byType(ReportScreen), findsNothing);
    expect(find.byType(CashPaymentScreen, skipOffstage: false), findsNothing);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    expect(container.read(offerControllerProvider).rideId, _otherRideId);
    expect(container.read(reportControllerProvider).rideId, isNull);
    expect(container.read(reportControllerProvider).text, '');
  }

  void expectOfferInFront(WidgetTester tester, ProviderContainer container) {
    expect(find.byType(ReportScreen), findsNothing);
    expect(find.byType(CashPaymentScreen, skipOffstage: false), findsNothing);
    expect(find.widgetWithText(TextButton, fr.offerAccept), findsOneWidget);
    expect(container.read(offerControllerProvider).phase, OfferPhase.offered);
    expect(container.read(reportControllerProvider).text, '');
  }

  for (final ({String name, bool paid}) origin in <({String name, bool paid})>[
    (name: '« Course payée »', paid: true),
    (name: '« Disponible » après l\'annulation', paid: false),
  ]) {
    Future<ProviderContainer> open(WidgetTester tester) =>
        origin.paid ? reportFromPaid(tester) : reportFromCancelled(tester);

    group('signalement ouvert depuis ${origin.name}', () {
      testWidgets('course attribuée par message direct : elle passe devant', (tester) async {
        final ProviderContainer container = await open(tester);
        assignOther();

        controllerOf(container).onLiveAssigned(_otherRideId, 7);
        await settle(tester);

        expectAssignedInFront(tester, container);
        expect(reports.calls, isEmpty, reason: 'rien n\'est envoyé');
        await finish(tester);
      });

      testWidgets('sans direct, course attribuée connue par la relecture : elle passe devant', (tester) async {
        final ProviderContainer container = await open(tester);
        assignOther();

        await reread(tester);

        expectAssignedInFront(tester, container);
        await finish(tester);
      });

      testWidgets('proposition reçue en direct : elle passe devant', (tester) async {
        final ProviderContainer container = await open(tester);

        controllerOf(container).onLiveOffer(secondOffer(), sentAt: offer_fakes.demoNow);
        await settle(tester);

        expectOfferInFront(tester, container);
        await finish(tester);
      });

      testWidgets('sans direct, proposition connue par la relecture : affichée sans fermer l\'écran à la main', (tester) async {
        final ProviderContainer container = await open(tester);
        offers.current = CurrentOffer(offer: secondOffer());

        await reread(tester);

        expectOfferInFront(tester, container);
        await finish(tester);
      });

      testWidgets('sans rien de neuf (204), l\'écran et le texte restent ; refermé, les relectures cessent', (tester) async {
        final ProviderContainer container = await open(tester);
        final int before = offers.loadCount;

        await reread(tester);
        await reread(tester);

        expect(offers.loadCount, greaterThan(before));
        expect(find.byType(ReportScreen), findsOneWidget);
        expect(container.read(reportControllerProvider).text, demoReportText);

        await tester.tap(find.widgetWithText(RideButton, fr.reportBack));
        await settle(tester);
        final int closed = offers.loadCount;
        await tester.pump(_interval);
        await settle(tester);

        expect(offers.loadCount, closed);
        if (origin.paid) expect(find.text(fr.cashPaidTitle), findsOneWidget);
        await finish(tester);
      });

      testWidgets('course attribuée pendant l\'envoi : réponse attendue, un seul envoi, gardé', (tester) async {
        final ProviderContainer container = await open(tester);
        reports.gate = Completer<void>();
        await tester.tap(find.widgetWithText(RideButton, fr.reportSend));
        await tester.pump();
        assignOther();

        controllerOf(container).onLiveAssigned(_otherRideId, 7);
        await tester.pump();
        await tester.pump();

        expect(find.byType(ReportScreen), findsOneWidget, reason: 'la réponse n\'est pas encore là');

        reports.gate!.complete();
        await settle(tester);

        expectAssignedInFront(tester, container);
        expect(reports.calls, hasLength(1));
        expect(reports.calls.single.rideId, _reportedRideId);
        expect(container.read(reportedRidesProvider), contains(_reportedRideId));
        await finish(tester);
      });
    });
  }

  group('lecture en 503 après une annulation', () {
    testWidgets('écran et texte gardés ; la relecture suivante montre la proposition', (tester) async {
      final ProviderContainer container = await reportFromCancelled(tester);
      offers.loadError = const ApiProblem(status: 503);
      shifts.loadError = const ApiProblem(status: 503);
      final int before = offers.loadCount;

      await reread(tester);

      expect(offers.loadCount, greaterThan(before));
      expect(find.byType(ReportScreen), findsOneWidget);
      expect(container.read(reportControllerProvider).text, demoReportText);
      expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);

      offers
        ..loadError = null
        ..current = CurrentOffer(offer: secondOffer());
      shifts.loadError = null;
      await reread(tester);

      expectOfferInFront(tester, container);
      await finish(tester);
    });

    testWidgets('503 avec délai : à la fin du message, « Actualiser » attend le terme', (tester) async {
      final ProviderContainer container = await reportFromCancelled(tester);
      offers.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 60));
      await reread(tester);
      final int reads = offers.loadCount;

      await tester.tap(find.widgetWithText(RideButton, fr.reportBack));
      await settle(tester);
      await tester.pump(const Duration(seconds: 9));
      await settle(tester);

      expect(container.read(offerControllerProvider).phase, OfferPhase.loadFailed);
      expect(find.text(fr.offerRefresh), findsOneWidget);
      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);
      expect(offers.loadCount, reads, reason: 'pas de lecture avant le terme');
      await finish(tester);
    });
  });
}
