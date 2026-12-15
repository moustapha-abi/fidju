import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_screen.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, completedRide, pumpCash;
import '../payment/wave_qr_fakes.dart' show FakeWaveQrGateway, pumpWaveQr, waveQrContainer;
import '../ride/ride_captures_test.dart' show loadFonts;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'report_fakes.dart';
import 'report_harness.dart';

/// Portes d'entrée « Signaler le passager » (L1-SAF-02, proposition 58 du design) : sur
/// « Course payée » (espèces et Wave par le QR), et sur « Disponible » après l'annulation par
/// le chauffeur. Aucune autre : ni « Course terminée », ni course hélée, ni encaissement en
/// file, ni fin de service.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeReportGateway reports;

  setUpAll(loadFonts);

  setUp(() => reports = FakeReportGateway());

  Finder button(String label) => find.widgetWithText(RideButton, label);

  String xof(int amount) => fr.offerAmountValue(formatXof(amount));

  bool isActive(WidgetTester tester, String label) =>
      tester.widget<RideButton>(button(label)).onPressed != null;

  Finder field() => find.byType(TextField);

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 48}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  group('« Course payée », depuis l\'écran de la course', () {
    for (final double scale in <double>[1.0, 1.3]) {
      testWidgets('espèces, texte à ${(scale * 100).round()} % : la porte est sous « Je suis disponible », les deux sont visibles', (tester) async {
        await pumpPaidFromRide(tester, reports, textScale: scale);

        await payInCash(tester);

        expect(find.byType(CashPaymentScreen), findsOneWidget);
        expect(find.text(fr.cashPaidTitle), findsOneWidget);
        expect(button(fr.reportEntry), findsOneWidget);
        expectVisibleWithoutScrolling(tester, button(fr.cashAvailable), minHeight: 72);
        expectVisibleWithoutScrolling(tester, button(fr.reportEntry), minHeight: 64);
        // Sous le geste principal, qui reste jaune et actif ; la porte est secondaire.
        expect(
          tester.getTopLeft(button(fr.reportEntry)).dy,
          greaterThan(tester.getBottomLeft(button(fr.cashAvailable)).dy),
        );
        expect(tester.widget<RideButton>(button(fr.cashAvailable)).secondary, isFalse);
        expect(tester.widget<RideButton>(button(fr.reportEntry)).secondary, isTrue);
        expect(isActive(tester, fr.cashAvailable), isTrue);
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('Wave par le QR : la porte est aussi offerte sur « Course payée »', (tester) async {
      await pumpPaidFromRide(tester, reports);

      await payByWaveQr(tester);

      expect(find.byType(WaveQrScreen), findsOneWidget);
      expect(button(fr.reportEntry), findsOneWidget);
      expect(
        tester.getTopLeft(button(fr.reportEntry)).dy,
        greaterThan(tester.getBottomLeft(button(fr.cashAvailable)).dy),
      );
      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable), minHeight: 72);
      expectVisibleWithoutScrolling(tester, button(fr.reportEntry), minHeight: 64);
    });

    testWidgets('course hélée : aucune porte, ni en espèces ni par Wave (aucun passager de l\'app)', (tester) async {
      await pumpPaidFromRide(tester, reports, hailed: true);
      await payInCash(tester);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();
    });

    testWidgets('course hélée payée par Wave : aucune porte', (tester) async {
      await pumpPaidFromRide(tester, reports, hailed: true);

      await payByWaveQr(tester);

      expect(find.byType(WaveQrScreen), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
    });

    testWidgets('« Course terminée » (avant paiement) : aucune porte', (tester) async {
      await pumpPaidFromRide(tester, reports);

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);

      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();
      expect(find.text(fr.cashTitle), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
    });

    testWidgets('encaissement seulement en file (« Payée · en file ») : aucune porte', (tester) async {
      final FakeCashGateway cash = FakeCashGateway()
        ..answer = (String _, int _) => const CashQueued('k1');
      await pumpPaidFromRide(tester, reports, cash: cash);

      await payInCash(tester);

      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
    });

    testWidgets('la porte n\'ouvre que l\'écran de saisie : rien n\'est envoyé, rien n\'est noté', (tester) async {
      final ProviderContainer container = await pumpPaidFromRide(tester, reports);
      await payInCash(tester);

      await tester.tap(button(fr.reportEntry));
      await tester.pumpAndSettle();

      expect(find.byType(ReportScreen), findsOneWidget);
      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
      expect(reports.calls, isEmpty);
      expect(container.read(reportedRidesProvider), isEmpty);
      expect(container.read(reportControllerProvider).origin, ReportOrigin.paid);
      expect(container.read(reportControllerProvider).rideId, demoRideId);
    });

    testWidgets('« Revenir à la course » : retour sur « Course payée », la porte est toujours là', (tester) async {
      await pumpPaidFromRide(tester, reports);
      await payInCash(tester);
      await tester.tap(button(fr.reportEntry));
      await tester.pumpAndSettle();
      await tester.enterText(field(), demoReportText);
      await tester.pump();

      await tester.tap(button(fr.reportBack));
      await tester.pumpAndSettle();

      expect(find.byType(ReportScreen), findsNothing);
      expect(button(fr.reportEntry), findsOneWidget);
      expect(reports.calls, isEmpty);
    });

    testWidgets('signalement enregistré : la porte disparaît et laisse un message, « Je suis disponible » reste actif', (tester) async {
      int available = 0;
      final ProviderContainer container = await pumpPaidFromRide(tester, reports, onAvailable: () => available++);
      await payInCash(tester);
      await tester.tap(button(fr.reportEntry));
      await tester.pumpAndSettle();
      await tester.enterText(field(), demoReportText);
      await tester.pump();

      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      await tester.pump();

      expect(reports.calls.single.rideId, demoRideId);
      expect(reports.calls.single.description, demoReportText);
      expect(find.byType(ReportScreen), findsNothing);
      expect(find.text(fr.reportDone), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
      expect(container.read(reportedRidesProvider), contains(demoRideId));
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(isActive(tester, fr.cashAvailable), isTrue);

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();
      expect(available, 1);
    });

    testWidgets('refus 409 : « Revenir à la course » rend « Course payée », la porte reste offerte', (tester) async {
      reports.results.add(const ReportDeclined(ReportDecline.notReportable));
      await pumpPaidFromRide(tester, reports);
      await payInCash(tester);
      await tester.tap(button(fr.reportEntry));
      await tester.pumpAndSettle();
      await tester.enterText(field(), demoReportText);
      await tester.pump();

      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      expect(find.text(fr.reportNotReportableTitle), findsOneWidget);
      await tester.tap(find.text(fr.reportBack));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(button(fr.reportEntry), findsOneWidget);
      expect(find.text(fr.reportDone), findsNothing);
    });

    testWidgets('sans réseau, la porte reste active : c\'est l\'écran de saisie qui explique', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      await pumpPaidFromRide(tester, reports, network: network);
      await payInCash(tester);

      network.online = false;
      network.changes.add(false);
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pumpAndSettle();
      expect(isActive(tester, fr.reportEntry), isTrue);
      await tester.tap(button(fr.reportEntry));
      await tester.pumpAndSettle();
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pumpAndSettle();
      await tester.enterText(field(), demoReportText);
      await tester.pump();

      expect(find.text(fr.reportOfflineReason), findsOneWidget);
      expect(isActive(tester, fr.reportSend), isFalse);
      expect(reports.calls, isEmpty);
    });
  });

  group('« Course payée », écrans seuls', () {
    testWidgets('encaissement ouvert hors de la course (fin de service, rappel en file) : aucune porte', (tester) async {
      await pumpCash(tester, FakeCashGateway(), extra: reportOverrides(reports));
      await tester.tap(button(fr.cashConfirm(xof(500))));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
    });

    testWidgets('Wave par le QR ouvert sans autorisation de signaler : aucune porte', (tester) async {
      await pumpWaveQr(tester, FakeWaveQrGateway(), extra: reportOverrides(reports));
      await tester.tap(button(fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(button(fr.cashAvailable), findsOneWidget);
      expect(find.text(fr.reportEntry), findsNothing);
    });
  });

  group('« Disponible » après l\'annulation par le chauffeur', () {
    Finder door() => find.widgetWithText(TextButton, fr.reportEntry);

    testWidgets('la porte est sous le message « Course annulée… », au-dessus de « Course hélée »', (tester) async {
      final ProviderContainer container = await pumpAfterCancellation(tester, reports);

      expect(find.text(fr.cancelDone), findsOneWidget);
      expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);
      expect(container.read(offerControllerProvider).rideId, isNotNull);
      expect(door(), findsOneWidget);
      final Rect notice = tester.getRect(find.text(fr.cancelDone));
      final Rect entry = tester.getRect(door());
      final Rect hailed = tester.getRect(find.text(fr.hailedButton));
      expect(entry.top, greaterThan(notice.bottom));
      expect(entry.bottom, lessThan(hailed.top));
      expect(entry.height, greaterThanOrEqualTo(48));
      expect(entry.width, greaterThan(280), reason: 'pleine largeur du panneau');
      // « Course hélée » garde son geste clé de 96 dp.
      expect(find.text(fr.hailedButton), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('la porte ouvre l\'écran de saisie « Annulée » ; envoyé : message « Signalement enregistré », plus de porte', (tester) async {
      final ProviderContainer container = await pumpAfterCancellation(tester, reports);
      final String? rideId = container.read(offerControllerProvider).rideId;

      await tester.tap(door());
      await tester.pumpAndSettle();
      expect(find.byType(ReportScreen), findsOneWidget);
      expect(find.text(fr.reportStatusCancelled), findsOneWidget);
      expect(find.text(fr.rideStatusPaid), findsNothing);
      expect(container.read(reportControllerProvider).origin, ReportOrigin.cancelled);
      await tester.enterText(field(), demoReportText);
      await tester.pump();
      await tester.tap(button(fr.reportSend));
      await tester.pumpAndSettle();
      await tester.pump();

      expect(reports.calls.single.rideId, rideId);
      expect(reports.calls.single.description, demoReportText);
      expect(find.byType(ReportScreen), findsNothing);
      expect(find.text(fr.reportDone), findsOneWidget);
      expect(find.text(fr.cancelDone), findsNothing);
      expect(door(), findsNothing);
      expect(container.read(reportedRidesProvider), contains(rideId));
      expect(find.text(fr.hailedButton), findsOneWidget);
    });

    testWidgets('texte à 130 % : la porte et « Course hélée » restent affichées, sans débordement', (tester) async {
      await pumpAfterCancellation(tester, reports, textScale: 1.3);

      expect(door(), findsOneWidget);
      expect(find.text(fr.hailedButton), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('le message attend pendant la saisie, puis repart : la porte ne disparaît pas sous les doigts', (tester) async {
      final ProviderContainer container = await pumpAfterCancellation(tester, reports);
      await tester.tap(door());
      await tester.pumpAndSettle();

      // Plus que le délai du message (8 s) : l'écran de saisie reste ouvert, rien n'est perdu.
      await tester.pump(const Duration(seconds: 9));
      expect(find.byType(ReportScreen), findsOneWidget);
      expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);

      await tester.tap(button(fr.reportBack));
      await tester.pumpAndSettle();
      await tester.pump();
      expect(find.text(fr.cancelDone), findsOneWidget, reason: 'le délai repart à la fermeture');
      expect(door(), findsOneWidget);

      await tester.pump(const Duration(seconds: 9));
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pumpAndSettle();
      expect(find.text(fr.cancelDone), findsNothing);
      expect(door(), findsNothing);
    });

    testWidgets('sans course annulée connue, ou pour un autre message de fin : aucune porte', (tester) async {
      final ProviderContainer container = await pumpAfterCancellation(tester, reports);
      expect(door(), findsOneWidget);

      container.read(offerControllerProvider.notifier).rideCancelled();
      await tester.pumpAndSettle();

      expect(find.text(fr.cancelDone), findsOneWidget);
      expect(door(), findsNothing);
    });

    testWidgets('la porte n\'existe pas sur Disponible sans message', (tester) async {
      await svc.pumpService(
        tester,
        svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
        extra: reportOverrides(reports),
      );

      expect(find.text(fr.reportEntry), findsNothing);
    });
  });
}
