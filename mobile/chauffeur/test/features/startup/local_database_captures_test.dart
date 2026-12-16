import 'package:chauffeur/features/startup/local_database_gate.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;

/// Captures de l'écran d'échec d'ouverture de la base du téléphone (360 × 800 dp, sans
/// bandeau de débogage) : au démarrage, pendant un nouvel essai, après un nouvel essai qui
/// échoue, et le texte à 130 %. Aucune donnée, aucun chemin ni clé n'y figure.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests` de la
/// CI) : sinon elles sont ignorées. Les images ne sont jamais écrites à la main.
const String folder = '../../../../../docs/design/captures/2026-12-16-chauffeur-base-illisible';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

  Future<void> shoot(
    WidgetTester tester,
    String name, {
    bool retrying = false,
    bool failedAgain = false,
    double textScale = 1.0,
  }) async {
    if (textScale != 1.0) {
      tester.platformDispatcher.textScaleFactorTestValue = textScale;
      addTearDown(tester.platformDispatcher.clearAllTestValues);
    }
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
      RepaintBoundary(
        key: boundary,
        child: LocalDatabaseErrorApp(retrying: retrying, failedAgain: failedAgain, onRetry: () {}),
      ),
    );
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    // Pas de pumpAndSettle : l'anneau du bouton en cours d'essai tourne sans fin.
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  testWidgets('capture échec à l\'ouverture', (tester) async {
    await shoot(tester, '01-echec-ouverture');
  }, skip: !capture);

  testWidgets('capture nouvel essai en cours', (tester) async {
    await shoot(tester, '02-nouvel-essai-en-cours', retrying: true);
  }, skip: !capture);

  testWidgets('capture nouvel essai échoué', (tester) async {
    await shoot(tester, '03-nouvel-essai-echoue', failedAgain: true);
  }, skip: !capture);

  testWidgets('capture échec, texte à 130 %', (tester) async {
    await shoot(tester, '04-echec-texte-130', textScale: 1.3);
  }, skip: !capture);

  testWidgets('capture nouvel essai échoué, texte à 130 %', (tester) async {
    await shoot(tester, '05-nouvel-essai-echoue-texte-130', failedAgain: true, textScale: 1.3);
  }, skip: !capture);
}
