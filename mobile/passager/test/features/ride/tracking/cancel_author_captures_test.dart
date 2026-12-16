import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/capture_fonts.dart';
import '../destination/support.dart' show captureFrameKey;
import 'support.dart';

/// Captures de la course annulée par le chauffeur ou l'opérateur, vue du passager
/// (L1-RID-04, issue #652, partie 2 ; proposition 59 du design), au format de référence
/// 360 × 800 dp.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour
/// produire les PNG de `docs/design/captures/` :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/tracking/cancel_author_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder =
    '../../../../../../docs/design/captures/2026-12-16-passager-annulation-auteur';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('capture : annulée par le chauffeur', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(status: 'ANNULEE', cancellation: cancellationJson('DRIVER')),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
    await _shoot(tester, '01-annulee-par-le-chauffeur');
  });

  testWidgets("capture : annulée par l'opérateur", (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(status: 'ANNULEE', cancellation: cancellationJson('OPERATOR')),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingCancelledByOperator), findsOneWidget);
    await _shoot(tester, '02-annulee-par-l-operateur');
  });

  testWidgets('capture : annulée par le chauffeur, texte à 130 %', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(status: 'ANNULEE', cancellation: cancellationJson('DRIVER')),
      );
    await pumpTracking(tester, backend: backend, textScale: 1.3);
    expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
    await _shoot(tester, '03-annulee-par-le-chauffeur-texte-130');
  });
}
