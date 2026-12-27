import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/report/lost_report.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/report/widgets/report_entry.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/day_counters_view.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show loadFonts;
import 'lost_report_harness.dart';
import 'report_fakes.dart';

/// Avis « signalement non envoyé, non confirmé ou refusé » de « Disponible » quand une course a
/// fermé l'écran de saisie (L1-SAF-02, proposition 66 du design).
void main() {
  setUpAll(DakarTime.ensureInitialized);
  // Vraies polices : la police de test, plus large qu'Outfit, ferait défiler à 130 %.
  setUpAll(loadFonts);

  const Key card = ValueKey<String>('avis-signalement-sans-suite');

  /// Signalement écrit, une proposition passe devant, refusée : retour sur « Disponible ».
  Future<LostReportScenario> lostBeforeSending(
    WidgetTester tester, {
    bool paid = false,
    double textScale = 1.0,
  }) async {
    final LostReportScenario s = LostReportScenario(tester);
    await s.start(paid: paid, textScale: textScale);
    await s.openReport();
    await s.write();
    await s.offerArrives();
    await s.declineAndReturn();
    return s;
  }

  /// Envoi retenu, une proposition passe devant, puis le cœur rend [result].
  Future<LostReportScenario> lostWhileSending(
    WidgetTester tester,
    ReportResult? result, {
    double textScale = 1.0,
  }) async {
    final LostReportScenario s = LostReportScenario(tester);
    await s.start(textScale: textScale);
    await s.openReport();
    await s.write();
    s.reports.gate = Completer<void>();
    if (result != null) s.reports.results.add(result);
    await s.send();
    s.offerController.onLiveOffer(
      s.offer('0192b6f5-9999-7000-8000-00000000000a', closingRideId),
    );
    await tester.pump();
    s.reports.gate!.complete();
    s.reports.gate = null;
    await s.settle();
    await s.declineAndReturn();
    return s;
  }

  for (final bool paid in <bool>[false, true]) {
    testWidgets('non envoyé, course ${paid ? 'payée' : 'annulée'} : titre, course, deux boutons', (
      tester,
    ) async {
      final LostReportScenario s = await lostBeforeSending(tester, paid: paid);

      expect(find.byKey(card), findsOneWidget);
      expect(find.text(s.fr.lostReportNotSentTitle), findsOneWidget);
      expect(find.text(s.fr.lostReportNotSentText), findsOneWidget);
      expect(
        find.text(
          paid
              ? s.fr.lostReportRidePaidAt(demoPickup)
              : s.fr.lostReportRideCancelledAt(demoPickup),
        ),
        findsOneWidget,
      );
      expect(s.button(s.fr.lostReportRetake), findsOneWidget);
      expect(s.button(s.fr.lostReportDismiss), findsOneWidget);
      expect(s.button(s.fr.lostReportUnderstood), findsNothing);
      for (final String label in <String>[s.fr.lostReportRetake, s.fr.lostReportDismiss]) {
        expect(tester.getSize(s.button(label)).height, greaterThanOrEqualTo(64));
        // Jamais jaune : « Course hélée » reste le seul geste principal.
        final TextButton button = tester.widget<TextButton>(
          find.descendant(of: s.button(label), matching: find.byType(TextButton)),
        );
        expect(button.style!.backgroundColor!.resolve(<WidgetState>{}), FidjuColors.white);
      }
      expect(find.widgetWithText(ServiceButton, s.fr.hailedButton), findsOneWidget);
      expect(s.reports.calls, isEmpty);
      expect(tester.takeException(), isNull);
      await s.finish();
    });
  }

  testWidgets('écran resserré tant que l’avis est là, rétabli ensuite', (tester) async {
    final LostReportScenario s = await lostBeforeSending(tester);

    expect(find.text(s.fr.serviceAvailableHint), findsNothing);
    expect(find.text(s.fr.serviceAvailableWaiting), findsOneWidget);
    expect(find.byType(DayCountersView), findsOneWidget);

    await s.tapButton(s.fr.lostReportDismiss);

    expect(find.byKey(card), findsNothing);
    expect(find.text(s.fr.serviceAvailableHint), findsOneWidget);
    expect(s.container.read(lostReportProvider), isNull);
    expect(s.reports.calls, isEmpty);
    await s.finish();
  });

  testWidgets('texte à 130 % : compteurs repliés, boutons atteignables', (tester) async {
    final LostReportScenario s = await lostBeforeSending(tester, textScale: 1.3);

    expect(find.byType(DayCountersView), findsNothing);
    expect(tester.takeException(), isNull);
    await s.tapButton(s.fr.lostReportDismiss);
    expect(find.byType(DayCountersView), findsOneWidget);
    await s.finish();
  });

  testWidgets('texte à 130 %, « non confirmé » : « Disponible » seul, rien à faire défiler', (
    tester,
  ) async {
    final LostReportScenario s = await lostWhileSending(
      tester,
      const ReportRetry(offline: false, failure: ReportFailure.serverBusy),
      textScale: 1.3,
    );

    expect(find.text(s.fr.lostReportUnconfirmedTitle), findsOneWidget);
    expect(find.text(s.fr.serviceAvailableTitle), findsOneWidget);
    expect(find.text(s.fr.serviceAvailableWaiting), findsNothing);
    expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    expect(tester.takeException(), isNull);
    await s.finish();
  });

  testWidgets('attend la fin du message de 8 secondes : jamais deux boutons de signalement', (
    tester,
  ) async {
    final LostReportScenario s = LostReportScenario(tester);
    await s.start();
    await s.openReport();
    await s.write();
    // La course attribuée ferme l'écran, puis le chauffeur l'annule : message et porte de
    // cette course, l'avis attend.
    s.offerController.onLiveAssigned(closingRideId, 7);
    await s.settle();
    await s.cancelRide();

    expect(find.byType(ReportCancelledEntry), findsOneWidget);
    expect(find.text(s.fr.reportEntry), findsOneWidget);
    expect(find.byKey(card), findsNothing);
    expect(s.container.read(lostReportProvider), isNotNull);

    await s.endNotice();

    expect(find.text(s.fr.reportEntry), findsNothing);
    expect(find.byKey(card), findsOneWidget);
    await s.finish();
  });

  testWidgets('« Refaire » rouvre la saisie vide ; « Revenir à Disponible » garde l’avis', (
    tester,
  ) async {
    final LostReportScenario s = await lostBeforeSending(tester);

    await s.tapButton(s.fr.lostReportRetake);

    expect(find.byType(ReportScreen), findsOneWidget);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, '');
    expect(s.container.read(reportControllerProvider).rideId, reportedRideId);
    expect(find.text(s.fr.reportBack), findsNothing);

    await tester.tap(find.widgetWithText(RideButton, s.fr.lostReportBack));
    await s.settle();

    expect(find.byType(ReportScreen), findsNothing);
    expect(find.byKey(card), findsOneWidget);
    expect(s.reports.calls, isEmpty);
    await s.finish();
  });

  testWidgets('signalement refait et enregistré : message, puis plus rien', (tester) async {
    final LostReportScenario s = await lostBeforeSending(tester);
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();

    await s.send();

    expect(find.byKey(card), findsNothing);
    expect(find.text(s.fr.reportDone), findsOneWidget);
    expect(s.reports.calls.single.rideId, reportedRideId);

    await s.endNotice();

    expect(find.text(s.fr.reportDone), findsNothing);
    expect(s.container.read(lostReportProvider), isNull);
    await s.finish();
  });

  testWidgets('409 au renvoi : refus lu sur son écran, retour sans avis', (tester) async {
    final LostReportScenario s = await lostBeforeSending(tester);
    s.reports.results.add(const ReportDeclined(ReportDecline.notReportable));
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();
    await s.send();

    expect(find.text(s.fr.reportNotReportableTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(ServiceButton, s.fr.lostReportBack));
    await s.settle();

    expect(find.byType(ReportScreen), findsNothing);
    expect(find.byKey(card), findsNothing);
    await s.finish();
  });

  testWidgets('envoi parti sans réponse : « non confirmé », reprise offerte', (tester) async {
    final LostReportScenario s = await lostWhileSending(
      tester,
      const ReportRetry(offline: false, failure: ReportFailure.serverBusy),
    );

    expect(find.text(s.fr.lostReportUnconfirmedTitle), findsOneWidget);
    expect(find.text(s.fr.lostReportUnconfirmedText), findsOneWidget);
    expect(find.text(s.fr.lostReportNotSentTitle), findsNothing);
    expect(s.button(s.fr.lostReportRetake), findsOneWidget);
    expect(s.button(s.fr.lostReportDismiss), findsOneWidget);
    expect(s.reports.calls, hasLength(1), reason: 'aucun renvoi automatique');
    await s.finish();
  });

  testWidgets('reprise sans réponse puis « Revenir » : l’avis ne dit plus « non envoyé »', (
    tester,
  ) async {
    final LostReportScenario s = await lostBeforeSending(tester);
    s.reports.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();
    await s.send();

    await tester.tap(find.widgetWithText(RideButton, s.fr.lostReportBack));
    await s.settle();

    expect(find.text(s.fr.lostReportUnconfirmedTitle), findsOneWidget);
    expect(find.text(s.fr.lostReportNotSentTitle), findsNothing);
    await s.finish();
  });

  testWidgets('refusé pendant que la course passait : « J’ai compris » seul', (tester) async {
    final LostReportScenario s = await lostWhileSending(
      tester,
      const ReportDeclined(ReportDecline.forbidden),
    );

    expect(find.text(s.fr.lostReportRefusedTitle), findsOneWidget);
    expect(find.text(s.fr.lostReportRefusedText), findsOneWidget);
    expect(s.button(s.fr.lostReportRetake), findsNothing);
    expect(s.button(s.fr.lostReportDismiss), findsNothing);

    await s.tapButton(s.fr.lostReportUnderstood);

    expect(find.byKey(card), findsNothing);
    await s.finish();
  });

  /// Avis « non confirmé » repris, envoi retenu, [arrive] fait passer une course devant, puis
  /// le cœur refuse la reprise.
  Future<LostReportScenario> retakeDeclinedWhileCourseArrives(
    WidgetTester tester,
    ReportDecline decline,
    void Function(LostReportScenario s) arrive,
  ) async {
    final LostReportScenario s = await lostWhileSending(
      tester,
      const ReportRetry(offline: false, failure: ReportFailure.serverBusy),
    );
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();
    s.reports.gate = Completer<void>();
    s.reports.results.add(ReportDeclined(decline));
    await s.send();
    arrive(s);
    await tester.pump();
    s.reports.gate!.complete();
    s.reports.gate = null;
    await s.settle();
    expect(find.byType(ReportScreen), findsNothing);
    return s;
  }

  void expectStillUnconfirmed(LostReportScenario s) {
    expect(find.text(s.fr.lostReportUnconfirmedTitle), findsOneWidget);
    expect(find.text(s.fr.lostReportRefusedTitle), findsNothing);
    expect(s.button(s.fr.lostReportUnderstood), findsOneWidget);
    expect(s.button(s.fr.lostReportRetake), findsNothing);
    expect(s.button(s.fr.lostReportDismiss), findsNothing);
    expect(s.reports.calls, hasLength(2));
  }

  for (final ReportDecline decline in ReportDecline.values) {
    testWidgets('reprise d’un « non confirmé » refusée (${decline.name}) pendant une '
        'proposition : toujours « non confirmé », sans reprise', (tester) async {
      final LostReportScenario s = await retakeDeclinedWhileCourseArrives(
        tester,
        decline,
        (LostReportScenario s) => s.offerController.onLiveOffer(
          s.offer('0192b6f5-aaaa-7000-8000-00000000000b', nextRideId),
        ),
      );

      await s.declineAndReturn();

      expectStillUnconfirmed(s);
      await s.finish();
    });
  }

  testWidgets('reprise d’un « non confirmé » refusée pendant une course attribuée : toujours '
      '« non confirmé »', (tester) async {
    final LostReportScenario s = await retakeDeclinedWhileCourseArrives(
      tester,
      ReportDecline.notReportable,
      (LostReportScenario s) => s.offerController.onLiveAssigned(nextRideId, 9),
    );

    await s.cancelRide();
    await s.endNotice();

    expectStillUnconfirmed(s);
    await s.finish();
  });

  testWidgets('enregistré pendant que la course passait : message seul, pas d’avis', (tester) async {
    final LostReportScenario s = await lostWhileSending(tester, null);

    expect(find.byKey(card), findsNothing);
    expect(find.text(s.fr.reportDone), findsOneWidget);
    await s.endNotice();
    expect(find.text(s.fr.reportDone), findsNothing);
    await s.finish();
  });

  testWidgets('course suivante acceptée : l’avis est retiré', (tester) async {
    final LostReportScenario s = await lostBeforeSending(tester);
    s.offers.acceptResults.add(const OfferAccepted(rideId: nextRideId));
    await s.offerArrives(id: '0192b6f5-aaaa-7000-8000-00000000000b', rideId: nextRideId);
    expect(s.container.read(lostReportProvider), isNotNull, reason: 'proposée, pas acceptée');

    final Finder accept = find.widgetWithText(TextButton, s.fr.offerAccept);
    await tester.ensureVisible(accept);
    await tester.tap(accept);
    await s.settle();

    expect(s.container.read(lostReportProvider), isNull);
    await s.finish();
  });

  testWidgets('accepter la course qui a fermé l’écran ne retire pas l’avis', (tester) async {
    final LostReportScenario s = LostReportScenario(tester);
    await s.start();
    await s.openReport();
    await s.write();
    s.offers.acceptResults.add(const OfferAccepted(rideId: closingRideId));
    await s.offerArrives();

    final Finder accept = find.widgetWithText(TextButton, s.fr.offerAccept);
    await tester.ensureVisible(accept);
    await tester.tap(accept);
    await s.settle();

    expect(s.container.read(offerControllerProvider).rideId, closingRideId);
    expect(s.container.read(lostReportProvider)!.kind, LostReportKind.notSent);
    await s.finish();
  });
}
