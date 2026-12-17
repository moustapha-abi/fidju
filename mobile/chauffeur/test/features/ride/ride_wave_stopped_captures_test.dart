import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// Captures du paiement Wave dont la relecture est arrêtée par un refus du cœur (téléphone en
/// portrait, 360 × 800 dp, données fictives) : attente arrêtée à 100 % et à 130 %, et un état
/// refusé arrêté.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le
/// dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-17-chauffeur-wave-relecture-arretee';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');
  const Duration interval = Duration(seconds: 5);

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

  Future<void> stopped(WidgetTester tester, DriverRide ride, {double textScale = 1.0}) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: ride);
    await pumpRide(
      tester,
      gateway,
      boundaryKey: boundary,
      settle: false,
      textScale: textScale,
      waveInterval: interval,
    );
    gateway.loadError = const ApiProblem(status: 404);
    await tester.pump(interval);
    await tester.pump(const Duration(milliseconds: 100));
  }

  testWidgets('capture attente Wave, relecture arretee', (tester) async {
    await stopped(tester, waveCompleted(deadline: demoDeadline));
    await shoot(tester, '01-attente-relecture-arretee');
  }, skip: !capture);

  testWidgets('capture attente Wave, relecture arretee, texte a 130 %', (tester) async {
    await stopped(tester, waveCompleted(deadline: demoDeadline), textScale: 1.3);
    await shoot(tester, '02-attente-relecture-arretee-texte-130');
  }, skip: !capture);

  testWidgets('capture paiement Wave refuse, relecture arretee', (tester) async {
    await stopped(
      tester,
      waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      ),
    );
    await shoot(tester, '03-refuse-relecture-arretee');
  }, skip: !capture);
}
