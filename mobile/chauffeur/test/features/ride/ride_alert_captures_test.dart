import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../alert/alert_fakes.dart' show FakeAlertGateway;
import '../hailed/hailed_fakes.dart';
import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// Captures du bouton « Alerte » pendant que « Terminer la course » attend en file ou
/// que son issue est incertaine, et de la confirmation de l'alerte d'une course hélée
/// (L1-SAF-01 ; téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données
/// fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore : les captures
/// montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-10-chauffeur-alerte-fin-en-file';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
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

  FakeRideGateway inProgressGateway() => FakeRideGateway(
    ride: demoRide(
      status: RideStatus.inProgress,
      revision: 4,
      dropoffLabel: 'Marché Saint-Maur',
      amountDueXof: 500,
    ),
  );

  FakeRideGateway queuedGateway() =>
      inProgressGateway()..answer = ((RideAction _) => const RideActionQueued('k3'));

  FakeRideGateway uncertainGateway() => inProgressGateway()..performError = StateError('panne');

  testWidgets('capture fin de course en file avec Alerte', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    expect(find.text(fr.rideRefresh), findsOneWidget);
    expect(find.text(fr.alertButton), findsOneWidget);
    await shoot(tester, '01-fin-de-course-en-file-alerte');
  }, skip: !capture);

  testWidgets('capture fin de course incertaine avec Alerte', (tester) async {
    await pumpRide(tester, uncertainGateway(), boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    expect(find.text(fr.rideRefresh), findsOneWidget);
    expect(find.text(fr.alertButton), findsOneWidget);
    await shoot(tester, '02-fin-de-course-incertaine-alerte');
  }, skip: !capture);

  testWidgets('capture fin de course en file avec Alerte texte a 130 %', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary, textScale: 1.3);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '03-fin-de-course-en-file-alerte-texte-130');
  }, skip: !capture);

  testWidgets('capture fin de course incertaine avec Alerte texte a 130 %', (tester) async {
    await pumpRide(tester, uncertainGateway(), boundaryKey: boundary, textScale: 1.3);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '04-fin-de-course-incertaine-alerte-texte-130');
  }, skip: !capture);

  testWidgets('capture confirmation de l alerte course helee ligne Vous', (tester) async {
    final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())..performError = StateError('panne');
    await pumpHailed(
      tester,
      FakeHailedGateway(),
      rides: rides,
      alerts: FakeAlertGateway(),
      boundaryKey: boundary,
    );
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await tester.tap(find.text(fr.alertButton));
    await tester.pumpAndSettle();
    expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
    await shoot(tester, '05-confirmation-alerte-course-helee-vous');
  }, skip: !capture);
}
