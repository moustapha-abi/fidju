import 'package:chauffeur/features/service/service_screen.dart' show pendingActionCountProvider;
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'service_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de « Connecté : Prénom N. » (issue #837), 360 × 800 dp, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests` du
/// workflow `mobile-outillage.yml`). Référence :
/// `docs/design/captures/2026-12-28-chauffeur-connecte/`.
const String folder = '../../../../../docs/design/captures/2026-12-29-chauffeur-connecte-app';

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

  for (final double scale in <double>[1.0, 1.3]) {
    final String suffix = scale == 1.0 ? '' : '-texte-130';

    Future<void> pumpHome(WidgetTester tester) => pumpService(
      tester,
      FakeShiftGateway(),
      planning: FakePlanningGateway(shifts: demoPlanning()),
      driver: FakeConnectedDriverGateway(label: 'Modou\u00a0D.'),
      boundaryKey: boundary,
      textScale: scale,
      // File locale vide : la confirmation nominale, sans avertissement d'actions en attente.
      extra: <Override>[pendingActionCountProvider.overrideWithValue(() async => 0)],
    );

    testWidgets('capture accueil ($scale)', (tester) async {
      await pumpHome(tester);
      await shoot(tester, '01-accueil$suffix');
    }, skip: !capture);

    testWidgets('capture confirmation ($scale)', (tester) async {
      await pumpHome(tester);
      await tester.tap(find.widgetWithText(ServiceButton, frTexts().servicePlanningNotMe));
      await tester.pumpAndSettle();
      await shoot(tester, '02-confirmation$suffix');
    }, skip: !capture);
  }
}
