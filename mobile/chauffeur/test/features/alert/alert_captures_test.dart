import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/widgets/alert_button.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'alert_fakes.dart';

/// Captures du bouton « Alerte » et des écrans de l'alerte du chauffeur (téléphone en
/// portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. La carte de la maquette n'existe pas encore : l'écran « Alerte envoyée »
/// montre le panneau noir sans carte, et sans « Appeler l'opérateur » (aucun numéro n'est servi à l'app).
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-alerte';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder danger(String label) => find.widgetWithText(AlertDangerButton, label);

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

  testWidgets('capture course en course avec le bouton Alerte', (tester) async {
    await pumpAlert(tester, FakeAlertGateway(), open: false, boundaryKey: boundary);
    await shoot(tester, '01-en-course-bouton-alerte');
  }, skip: !capture);

  testWidgets('capture confirmation', (tester) async {
    await pumpAlert(tester, FakeAlertGateway(), boundaryKey: boundary);
    await shoot(tester, '02-confirmation');
  }, skip: !capture);

  testWidgets('capture confirmation sans reseau', (tester) async {
    await pumpAlert(
      tester,
      FakeAlertGateway(),
      network: FakeNetworkStatus()..online = false,
      boundaryKey: boundary,
    );
    await shoot(tester, '03-confirmation-sans-reseau');
  }, skip: !capture);

  testWidgets('capture envoi en cours', (tester) async {
    final FakeAlertGateway gateway = FakeAlertGateway()..gate = Completer<void>();
    await pumpAlert(tester, gateway, boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '04-envoi-en-cours');
    gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture alerte envoyee', (tester) async {
    await pumpAlert(tester, FakeAlertGateway(), boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '05-alerte-envoyee');
  }, skip: !capture);

  testWidgets('capture erreur course non active', (tester) async {
    final FakeAlertGateway gateway = FakeAlertGateway()
      ..answer = (() => const AlertRefused(AlertFailure.notActive));
    await pumpAlert(tester, gateway, boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '06-erreur-course-non-active');
  }, skip: !capture);

  testWidgets('capture erreur envoi non confirme', (tester) async {
    final FakeAlertGateway gateway = FakeAlertGateway()
      ..answer = (() => const AlertUnconfirmed());
    await pumpAlert(tester, gateway, boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '07-erreur-envoi-non-confirme');
  }, skip: !capture);

  testWidgets('capture confirmation course helee', (tester) async {
    await pumpHailedAlert(tester, FakeAlertGateway(), boundaryKey: boundary);
    await shoot(tester, '11-confirmation-course-helee');
  }, skip: !capture);

  testWidgets('capture confirmation texte 130', (tester) async {
    await pumpAlert(tester, FakeAlertGateway(), textScale: 1.3, boundaryKey: boundary);
    await shoot(tester, '08-confirmation-texte-130');
  }, skip: !capture);

  testWidgets('capture alerte envoyee texte 130', (tester) async {
    await pumpAlert(tester, FakeAlertGateway(), textScale: 1.3, boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '09-alerte-envoyee-texte-130');
  }, skip: !capture);

  testWidgets('capture en course texte 130', (tester) async {
    await pumpAlert(
      tester,
      FakeAlertGateway(),
      rides: FakeRideGateway(ride: demoRide(status: RideStatus.inProgress, revision: 4)),
      open: false,
      textScale: 1.3,
      boundaryKey: boundary,
    );
    await shoot(tester, '10-en-course-texte-130');
  }, skip: !capture);
}
