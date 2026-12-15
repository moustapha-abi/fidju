import 'dart:async';

import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'report_fakes.dart';
import 'report_harness.dart';

/// Captures de l'écran « Signaler un passager » dans l'app (téléphone en portrait, 360 × 800 dp,
/// sans bandeau de débogage, données fictives) : les deux portes (« Course payée » et
/// « Disponible » après l'annulation), la saisie vide et remplie, l'envoi en cours, l'état
/// enregistré, le refus en gabarit de formulaire, le hors réseau, la réponse non confirmée,
/// le texte à 130 % et à 200 %.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests` de la
/// CI) : sinon elles sont ignorées. Les images ne sont jamais écrites à la main. Le texte
/// saisi est fictif.
const String folder = '../../../../../docs/design/captures/2026-12-15-chauffeur-signaler-passager-app';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  Future<void> write(WidgetTester tester) async {
    await tester.enterText(find.byType(TextField), demoReportText);
    await tester.pump();
  }

  Future<void> send(WidgetTester tester) async {
    await tester.tap(button(fr.reportSend));
    await tester.pumpAndSettle();
  }

  testWidgets('capture course payée avec la porte', (tester) async {
    final FakeReportGateway reports = FakeReportGateway();
    await pumpPaidFromRide(tester, reports, boundaryKey: boundary);
    await payInCash(tester);
    await shoot(tester, '01-course-payee-porte');
  }, skip: !capture);

  testWidgets('capture disponible après annulation avec la porte', (tester) async {
    final FakeReportGateway reports = FakeReportGateway();
    await pumpAfterCancellation(tester, reports, boundaryKey: boundary);
    await shoot(tester, '02-disponible-apres-annulation-porte');
  }, skip: !capture);

  testWidgets('capture saisie vide', (tester) async {
    await pumpReport(tester, FakeReportGateway(), boundaryKey: boundary);
    await shoot(tester, '03-saisie-vide-bouton-inactif');
  }, skip: !capture);

  testWidgets('capture saisie remplie, course payée', (tester) async {
    await pumpReport(tester, FakeReportGateway(), boundaryKey: boundary);
    await write(tester);
    await shoot(tester, '04-saisie-remplie-course-payee');
  }, skip: !capture);

  testWidgets('capture saisie remplie, course annulée', (tester) async {
    await pumpReport(
      tester,
      FakeReportGateway(),
      origin: ReportOrigin.cancelled,
      boundaryKey: boundary,
    );
    await write(tester);
    await shoot(tester, '05-saisie-remplie-course-annulee');
  }, skip: !capture);

  testWidgets('capture envoi en cours', (tester) async {
    final FakeReportGateway reports = FakeReportGateway()..gate = Completer<void>();
    await pumpReport(tester, reports, boundaryKey: boundary);
    await write(tester);
    await tester.tap(button(fr.reportSend));
    await tester.pump();
    await shoot(tester, '06-envoi-en-cours');
  }, skip: !capture);

  testWidgets('capture enregistré, depuis course payée', (tester) async {
    final FakeReportGateway reports = FakeReportGateway();
    await pumpPaidFromRide(tester, reports, boundaryKey: boundary);
    await payInCash(tester);
    await tester.tap(find.text(fr.reportEntry));
    await tester.pumpAndSettle();
    await write(tester);
    await send(tester);
    await shoot(tester, '07-enregistre-course-payee');
  }, skip: !capture);

  testWidgets('capture enregistré, depuis disponible', (tester) async {
    final FakeReportGateway reports = FakeReportGateway();
    await pumpAfterCancellation(tester, reports, boundaryKey: boundary);
    await tester.tap(find.text(fr.reportEntry));
    await tester.pumpAndSettle();
    await write(tester);
    await send(tester);
    await shoot(tester, '08-enregistre-disponible');
  }, skip: !capture);

  for (final ({String name, ReportDecline decline}) c in <({String name, ReportDecline decline})>[
    (name: '09-refus-409-signalement-impossible', decline: ReportDecline.notReportable),
    (name: '10-refus-403-signalement-refuse', decline: ReportDecline.forbidden),
    (name: '11-refus-404-course-introuvable', decline: ReportDecline.notFound),
  ]) {
    testWidgets('capture ${c.name}', (tester) async {
      final FakeReportGateway reports = FakeReportGateway()
        ..results.add(ReportDeclined(c.decline, traceId: 'DEMO-TRACE-0042'));
      await pumpReport(tester, reports, boundaryKey: boundary);
      await write(tester);
      await send(tester);
      await shoot(tester, c.name);
    }, skip: !capture);
  }

  testWidgets('capture sans réseau', (tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
    await pumpReport(tester, FakeReportGateway(), network: network, boundaryKey: boundary);
    await write(tester);
    await shoot(tester, '12-sans-reseau-bouton-inactif');
  }, skip: !capture);

  testWidgets('capture réponse non confirmée', (tester) async {
    final FakeReportGateway reports = FakeReportGateway()
      ..results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
    await pumpReport(tester, reports, boundaryKey: boundary);
    await write(tester);
    await send(tester);
    await shoot(tester, '13-reponse-non-confirmee');
  }, skip: !capture);

  testWidgets('capture saisie remplie à 130 %', (tester) async {
    await pumpReport(tester, FakeReportGateway(), textScale: 1.3, boundaryKey: boundary);
    await write(tester);
    await shoot(tester, '14-saisie-remplie-texte-130');
  }, skip: !capture);

  testWidgets('capture saisie remplie à 200 %', (tester) async {
    await pumpReport(tester, FakeReportGateway(), textScale: 2.0, boundaryKey: boundary);
    await write(tester);
    await shoot(tester, '15-saisie-remplie-texte-200');
  }, skip: !capture);

  testWidgets('capture saisie remplie à 200 % avec le clavier', (tester) async {
    await pumpReport(
      tester,
      FakeReportGateway(),
      textScale: 2.0,
      keyboard: 300,
      boundaryKey: boundary,
    );
    await write(tester);
    await shoot(tester, '16-saisie-remplie-texte-200-clavier');
  }, skip: !capture);

  testWidgets('capture disponible avec la porte à 130 %', (tester) async {
    await pumpAfterCancellation(tester, FakeReportGateway(), textScale: 1.3, boundaryKey: boundary);
    await shoot(tester, '17-disponible-porte-texte-130');
  }, skip: !capture);

  testWidgets('capture saisie remplie à 130 % avec le clavier', (tester) async {
    await pumpReport(
      tester,
      FakeReportGateway(),
      textScale: 1.3,
      keyboard: 300,
      boundaryKey: boundary,
    );
    await write(tester);
    await shoot(tester, '18-saisie-remplie-texte-130-clavier');
  }, skip: !capture);
}
