import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de la confirmation de « Me déconnecter » quand des actions gardées sur le téléphone
/// n'ont pas encore été envoyées (360 × 800 dp, données fictives) : plusieurs actions, une
/// action, nombre illisible, texte à 130 %.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests` de la CI).
const String folder = '../../../../../docs/design/captures/2026-12-16-chauffeur-deconnexion-actions-en-attente';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Future<void> shoot(
    WidgetTester tester,
    String name,
    Future<int> Function() pending, {
    double textScale = 1.0,
  }) async {
    await pumpService(
      tester,
      FakeShiftGateway()..loadError = StateError('illisible'),
      boundaryKey: boundary,
      textScale: textScale,
      extra: <Override>[pendingActionCountProvider.overrideWithValue(pending)],
    );
    await tester.tap(find.widgetWithText(ServiceButton, fr.serviceSignOut));
    await tester.pumpAndSettle();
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

  testWidgets('capture trois actions en attente', (tester) async {
    await shoot(tester, '01-trois-actions', () async => 3);
  }, skip: !capture);

  testWidgets('capture une action en attente', (tester) async {
    await shoot(tester, '02-une-action', () async => 1);
  }, skip: !capture);

  testWidgets('capture nombre illisible', (tester) async {
    await shoot(tester, '03-nombre-illisible', () async => throw StateError('illisible'));
  }, skip: !capture);

  testWidgets('capture trois actions, texte à 130 %', (tester) async {
    await shoot(tester, '04-trois-actions-texte-130', () async => 3, textScale: 1.3);
  }, skip: !capture);
}
