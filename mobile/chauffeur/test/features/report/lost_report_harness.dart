import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_host.dart' show offerNoticeDuration;
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/report/widgets/lost_report_card.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart' show NetworkStatus;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../cancel/cancel_fakes.dart' show FakeCancelGateway, demoReason;
import '../offer/offer_fakes.dart' as offer_fakes
    show FakeOfferGateway, FakeTimer, demoNow, demoRideId, offerJson;
import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'report_fakes.dart';
import 'report_harness.dart';

/// Course signalée.
const String reportedRideId = offer_fakes.demoRideId;

/// Course qui passe devant l'écran de saisie.
const String closingRideId = '0192b6f0-8888-7000-8000-000000000008';

/// Course suivante, après celle qui a fermé l'écran.
const String nextRideId = '0192b6f0-9999-7000-8000-000000000009';

class _RidesById extends FakeRideGateway {
  _RidesById(DriverRide first) : super(ride: first);

  final Map<String, DriverRide> byId = <String, DriverRide>{
    closingRideId: demoRide(id: closingRideId, revision: 7),
    nextRideId: demoRide(id: nextRideId, revision: 9),
  };

  @override
  Future<DriverRide> loadRide(String rideId) async => byId[rideId] ?? await super.loadRide(rideId);
}

/// Parcours joué sur l'app : course signalée, écran de saisie, course qui passe devant, retour
/// sur « Disponible ».
class LostReportScenario {
  LostReportScenario(this.tester);

  final WidgetTester tester;
  final AppLocalizations fr = frTexts();
  final FakeReportGateway reports = FakeReportGateway();
  final offer_fakes.FakeOfferGateway offers = offer_fakes.FakeOfferGateway();
  final svc.FakeShiftGateway shifts = svc.FakeShiftGateway(
    context: ServiceContext(openShift: svc.demoShift()),
  );
  late final ProviderContainer container;

  OfferController get offerController => container.read(offerControllerProvider.notifier);

  Future<void> settle() async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  /// Fin du message de 8 secondes de « Disponible ».
  Future<void> endNotice() async {
    await tester.pump(offerNoticeDuration + const Duration(seconds: 1));
    await settle();
  }

  Future<void> tapText(String label) async {
    final Finder finder = find.text(label);
    await tester.ensureVisible(finder);
    await tester.tap(finder);
    await settle();
  }

  /// La course [reportedRideId] acceptée, puis payée en espèces ou annulée par le chauffeur.
  Future<void> start({
    bool paid = false,
    double textScale = 1.0,
    Key? boundaryKey,
    NetworkStatus? network,
  }) async {
    final _RidesById rides = _RidesById(
      demoRide(
        id: reportedRideId,
        status: paid ? RideStatus.completed : RideStatus.accepted,
        paymentMethod: paid ? OfferPaymentMethod.cash : OfferPaymentMethod.wave,
        revision: 5,
      ),
    );
    final FakeCashGateway cash = FakeCashGateway()
      ..answer = (String rideId, int amount) => CashDone(
        CashPayment(id: 'pay-1', rideId: rideId, method: OfferPaymentMethod.cash, amountXof: amount),
      );
    container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      textScale: textScale,
      boundaryKey: boundaryKey,
      network: network,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => offer_fakes.FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rides),
        rideClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        waveRefreshIntervalProvider.overrideWithValue(const Duration(hours: 1)),
        cashGatewayProvider.overrideWithValue(cash),
        waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
        cancelGatewayProvider.overrideWithValue(FakeCancelGateway()),
        ...reportOverrides(reports),
      ],
    );
    await settle();
    final Finder accept = find.widgetWithText(TextButton, fr.offerAccept);
    await tester.ensureVisible(accept);
    await tester.tap(accept);
    await settle();
    offers.current = null;
    if (paid) {
      await payInCash(tester);
      await settle();
    } else {
      await cancelRide();
    }
  }

  /// Annulation par le chauffeur de la course à l'écran.
  Future<void> cancelRide() async {
    await tester.tap(find.widgetWithText(RideButton, fr.cancelRideButton));
    await settle();
    await tester.enterText(find.byType(TextField), demoReason);
    await tester.pump();
    await tester.tap(find.widgetWithText(RideButton, fr.cancelConfirm));
    await settle();
  }

  Future<void> write() async {
    await tester.enterText(find.byType(TextField), demoReportText);
    await tester.pump();
  }

  Future<void> openReport() async {
    await tapText(fr.reportEntry);
    expect(find.byType(ReportScreen), findsOneWidget);
  }

  /// Envoie le texte saisi ; sans attendre la réponse si le faux cœur la retient.
  Future<void> send() async {
    await tester.tap(find.widgetWithText(RideButton, fr.reportSend));
    if (reports.gate == null) {
      await settle();
    } else {
      await tester.pump();
    }
  }

  DispatchOffer offer(String id, String rideId) => DispatchOffer.tryParse(
    offer_fakes.offerJson(extra: <String, Object?>{'id': id, 'rideId': rideId}),
  )!;

  /// Une proposition passe devant l'écran de saisie.
  Future<void> offerArrives({
    String id = '0192b6f5-9999-7000-8000-00000000000a',
    String rideId = closingRideId,
  }) async {
    offerController.onLiveOffer(offer(id, rideId), sentAt: offer_fakes.demoNow);
    await settle();
  }

  /// La proposition est refusée, puis son message de 8 secondes s'efface.
  Future<void> declineAndReturn() async {
    await tapText(fr.offerDecline);
    await endNotice();
  }

  /// Bouton de l'avis.
  Finder button(String label) => find.widgetWithText(LostReportButton, label);

  Future<void> tapButton(String label) async {
    await tester.ensureVisible(button(label));
    await tester.tap(button(label));
    await settle();
  }

  /// Ferme l'hôte : aucune minuterie en attente à la fin du test.
  Future<void> finish() => tester.pumpWidget(const SizedBox());
}
