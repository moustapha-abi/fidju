import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/widgets/alert_button.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart' show ProviderContainer;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'alert_fakes.dart';

/// Captures de l'alerte du chauffeur sans réseau : gardée dans la file locale, « en attente
/// d'envoi », puis lue sur la course une fois partie ou refusée (L1-SAF-01, partie chauffeur 2).
/// Téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le
/// dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`. Pas de
/// carte (elle n'est pas livrée) ni de « Appeler l'opérateur » (aucun numéro n'est servi à l'app).
const String folder = '../../../../../docs/design/captures/2026-12-17-chauffeur-alerte-hors-reseau';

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

  FakeAlertGateway queuing() => FakeAlertGateway()..answer = (() => const AlertQueued('cle-1'));

  /// Alerte envoyée sans réseau, puis retour à la course.
  ///
  /// La course ne sait pas le réseau par elle-même : « Hors réseau » n'y apparaît que quand sa
  /// propre lecture échoue, comme sur le téléphone. [rideOffline] la fait échouer, d'où les deux
  /// bandeaux empilés (alerte au-dessus de « Hors réseau »).
  Future<FakeAlertGateway> queuedThenBack(
    WidgetTester tester, {
    double textScale = 1.0,
    bool rideOffline = false,
    FakeAlertGateway? using,
  }) async {
    final FakeAlertGateway gateway = using ?? queuing();
    final FakeRideGateway rides = FakeRideGateway(ride: demoRide(status: RideStatus.inProgress, revision: 4));
    final ProviderContainer container = await pumpAlert(
      tester,
      gateway,
      rides: rides,
      network: FakeNetworkStatus()..online = false,
      boundaryKey: boundary,
      textScale: textScale,
    );
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
    await tester.pumpAndSettle();
    if (rideOffline) {
      rides.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();
      expect(find.text(fr.rideOfflineBanner), findsOneWidget, reason: '« Hors réseau » doit se voir');
    }
    return gateway;
  }

  testWidgets('capture confirmation sans reseau, envoi actif', (tester) async {
    await pumpAlert(
      tester,
      queuing(),
      network: FakeNetworkStatus()..online = false,
      boundaryKey: boundary,
    );
    await shoot(tester, '01-confirmation-sans-reseau-envoi-actif');
  }, skip: !capture);

  testWidgets('capture alerte en attente d\'envoi', (tester) async {
    await pumpAlert(
      tester,
      queuing(),
      network: FakeNetworkStatus()..online = false,
      boundaryKey: boundary,
    );
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '02-alerte-en-attente-d-envoi');
  }, skip: !capture);

  testWidgets('capture en course, alerte en attente', (tester) async {
    await queuedThenBack(tester, rideOffline: true);
    await shoot(tester, '03-en-course-hors-reseau-alerte-en-attente');
  }, skip: !capture);

  testWidgets('capture en course, alerte partie plus tard', (tester) async {
    final FakeAlertGateway gateway = await queuedThenBack(tester);
    gateway.finish('cle-1', const AlertSent());
    await tester.pumpAndSettle();
    await shoot(tester, '04-en-course-alerte-envoyee-plus-tard');
  }, skip: !capture);

  testWidgets('capture en course, alerte refusee', (tester) async {
    final FakeAlertGateway gateway = await queuedThenBack(tester);
    gateway.finish('cle-1', const AlertRefused(AlertFailure.notActive));
    await tester.pumpAndSettle();
    await shoot(tester, '05-en-course-alerte-refusee');
  }, skip: !capture);

  testWidgets('capture alerte en attente d\'envoi, texte a 130 %', (tester) async {
    await pumpAlert(
      tester,
      queuing(),
      network: FakeNetworkStatus()..online = false,
      boundaryKey: boundary,
      textScale: 1.3,
    );
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '06-alerte-en-attente-d-envoi-texte-130');
  }, skip: !capture);

  testWidgets('capture en course, alerte en attente, texte a 130 %', (tester) async {
    await queuedThenBack(tester, textScale: 1.3, rideOffline: true);
    await shoot(tester, '07-en-course-hors-reseau-alerte-en-attente-texte-130');
  }, skip: !capture);

  testWidgets('capture en course, envoi non confirme', (tester) async {
    await pumpAlert(
      tester,
      FakeAlertGateway()..answer = (() => const AlertUnconfirmed()),
      boundaryKey: boundary,
    );
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
    await tester.pumpAndSettle();
    await shoot(tester, '08-en-course-envoi-non-confirme');
  }, skip: !capture);

  testWidgets('capture alerte en attente avec reseau', (tester) async {
    await pumpAlert(tester, queuing(), boundaryKey: boundary);
    await tester.tap(danger(fr.alertSend));
    await tester.pumpAndSettle();
    await shoot(tester, '09-alerte-en-attente-avec-reseau');
  }, skip: !capture);

  testWidgets('capture en course, hors reseau, alerte en attente, texte a 130 % (bas de page)', (tester) async {
    await queuedThenBack(tester, textScale: 1.3, rideOffline: true);
    await tester.drag(find.byType(Scrollable).first, const Offset(0, -400));
    await tester.pumpAndSettle();
    await shoot(tester, '10-en-course-hors-reseau-alerte-en-attente-texte-130-defile');
  }, skip: !capture);
}
