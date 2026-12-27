import 'dart:async';

import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'lost_report_harness.dart';

/// Captures de la proposition 66 (téléphone 360 × 800 dp, police Outfit), lancées seulement
/// avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests` du workflow
/// `mobile-outillage.yml`).
const String folder =
    '../../../../../docs/design/captures/2026-12-27-chauffeur-signalement-non-envoye-app';

void main() {
  setUpAll(() async {
    DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

  Future<void> shoot(LostReportScenario s, String name) async {
    final WidgetTester tester = s.tester;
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

  /// Signalement écrit, course proposée puis refusée. [result] : l'envoi est retenu jusqu'à
  /// l'arrivée de la course, puis le cœur rend [result].
  Future<LostReportScenario> lost(
    WidgetTester tester, {
    bool paid = false,
    double textScale = 1.0,
    ReportResult? result,
  }) async {
    final LostReportScenario s = LostReportScenario(tester);
    await s.start(paid: paid, textScale: textScale, boundaryKey: boundary);
    await s.openReport();
    await s.write();
    if (result != null) {
      s.reports.gate = Completer<void>();
      s.reports.results.add(result);
      await s.send();
    }
    s.offerController.onLiveOffer(s.offer('0192b6f5-9999-7000-8000-00000000000a', closingRideId));
    await tester.pump();
    if (result != null) {
      s.reports.gate!.complete();
      s.reports.gate = null;
    }
    await s.settle();
    await s.declineAndReturn();
    return s;
  }

  const ReportResult unconfirmed = ReportRetry(offline: false, failure: ReportFailure.serverBusy);
  const ReportResult refused = ReportDeclined(ReportDecline.forbidden);

  for (final (String name, bool paid, double scale, ReportResult? result)
      in <(String, bool, double, ReportResult?)>[
        ('01-non-envoye-course-annulee', false, 1.0, null),
        ('02-non-envoye-course-payee', true, 1.0, null),
        ('03-non-confirme', false, 1.0, unconfirmed),
        ('04-refuse', false, 1.0, refused),
        ('08-non-envoye-texte-130', false, 1.3, null),
        ('09-non-confirme-texte-130', false, 1.3, unconfirmed),
        ('10-refuse-texte-130', false, 1.3, refused),
      ]) {
    testWidgets('capture $name', (tester) async {
      final LostReportScenario s = await lost(tester, paid: paid, textScale: scale, result: result);
      await shoot(s, name);
      await s.finish();
    }, skip: !capture);
  }

  testWidgets('capture saisie rouverte, vide', (tester) async {
    final LostReportScenario s = await lost(tester);
    await s.tapButton(s.fr.lostReportRetake);
    await shoot(s, '05-refaire-saisie-vide');
    await s.finish();
  }, skip: !capture);

  testWidgets('capture signalement refait et enregistré', (tester) async {
    final LostReportScenario s = await lost(tester);
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();
    await s.send();
    await shoot(s, '06-refaire-enregistre');
    await s.finish();
  }, skip: !capture);

  testWidgets('capture refus 409 au renvoi', (tester) async {
    final LostReportScenario s = await lost(tester);
    s.reports.results.add(const ReportDeclined(ReportDecline.notReportable));
    await s.tapButton(s.fr.lostReportRetake);
    await s.write();
    await s.send();
    await shoot(s, '07-refaire-refus-409');
    await s.finish();
  }, skip: !capture);
}
