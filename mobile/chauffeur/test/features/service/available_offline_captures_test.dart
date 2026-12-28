import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'day_counters_fakes.dart';
import 'service_fakes.dart';

/// Captures de « Disponible » avec et sans réseau (téléphone 360 × 800 dp, police Outfit,
/// données fictives), lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action
/// `captures-tests` du workflow `mobile-outillage.yml`). La carte de la maquette n'existe
/// pas encore : le bandeau est posé au-dessus du panneau noir.
const String folder = '../../../../../docs/design/captures/2026-12-27-chauffeur-disponible-hors-reseau';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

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

  for (final (String name, bool online, double scale) in <(String, bool, double)>[
    ('01-disponible-avec-reseau', true, 1.0),
    ('02-disponible-sans-reseau', false, 1.0),
    ('03-disponible-avec-reseau-texte-130', true, 1.3),
    ('04-disponible-sans-reseau-texte-130', false, 1.3),
  ]) {
    testWidgets('capture $name', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
        close: FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000),
        network: FakeNetworkStatus()..online = online,
        boundaryKey: boundary,
        textScale: scale,
      );
      await shoot(tester, name);
    }, skip: !capture);
  }
}
