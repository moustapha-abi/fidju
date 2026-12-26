import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// « Paiement Wave non reçu » atteint à l'échéance du cœur alors que la relecture est arrêtée
/// par un refus (L1-PAY-02, issue #760) : 403 et 404, à 100 % et à 130 %, téléphone en portrait
/// (360 × 800 dp), données fictives.
///
/// Sans `--dart-define=FIDJU_CAPTURE=true`, rien n'est écrit : le rendu seul est vérifié. Le
/// dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder =
    '../../../../../docs/design/captures/2026-12-24-chauffeur-wave-non-recu-relecture-arretee';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');
  const Duration interval = Duration(seconds: 5);

  Future<void> shoot(WidgetTester tester, String name) async {
    expect(tester.takeException(), isNull);
    if (!capture) return;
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

  for (final (String name, int status, double textScale) in <(String, int, double)>[
    ('01-non-recu-relecture-arretee-403', 403, 1.0),
    ('02-non-recu-relecture-arretee-403-texte-130', 403, 1.3),
    ('03-non-recu-relecture-arretee-404', 404, 1.0),
    ('04-non-recu-relecture-arretee-404-texte-130', 404, 1.3),
  ]) {
    testWidgets('capture $name', (tester) async {
      DateTime now = demoNow;
      final FakeRideGateway gateway = FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));
      await pumpRide(
        tester,
        gateway,
        boundaryKey: boundary,
        settle: false,
        textScale: textScale,
        waveInterval: interval,
        clock: () => now,
      );
      gateway.loadError = ApiProblem(status: status);
      await tester.pump(interval);
      now = demoDeadline;
      await tester.pump(demoDeadline.difference(demoNow));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(frTexts().waveNotReceivedTitle), findsOneWidget);
      expect(find.text(frTexts().rideLoadFailedTitle), findsOneWidget);
      await shoot(tester, name);
    });
  }
}
