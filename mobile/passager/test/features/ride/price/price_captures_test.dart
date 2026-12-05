import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';

import '../destination/support.dart';
import 'support.dart';

/// Captures de l'écran « Prix et paiement » (golden tests, PNG).
///
/// Sans option, le test vérifie seulement que chaque état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/price/price_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const double _tallHeight = 980;
const String _folder = '../../../../../../docs/design/captures/2026-11-30-mobile-prix-paiement';

Future<void> _loadFonts() async {
  final FontLoader outfit = FontLoader(FidjuTypography.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    outfit.addFont(rootBundle.load('packages/fidju_shared/fonts/Outfit-$weight.ttf'));
  }
  await outfit.load();
  final FontLoader icons = FontLoader('MaterialIcons');
  icons.addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
  await icons.load();
}

Future<void> _shoot(
  WidgetTester tester,
  String name, {
  required FakePriceClient client,
  bool settle = true,
  double height = 844,
  Future<void> Function(WidgetTester tester)? before,
}) async {
  await pumpPrice(tester, client: client, settle: settle, height: height);
  if (before != null) await before(tester);
  expect(tester.takeException(), isNull);
  if (_capture) {
    await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
  }
}

void main() {
  setUpAll(() async {
    if (_capture) await _loadFonts();
  });

  testWidgets('capture : prix affiché, aucun mode choisi', (WidgetTester tester) async {
    // Plus haut qu'un téléphone courant : les trois modes de paiement tiennent à l'image.
    await _shoot(tester, '01-prix', client: pricingAt(500), height: _tallHeight);
  });

  testWidgets('capture : prix affiché, Wave choisi', (WidgetTester tester) async {
    await _shoot(
      tester,
      '02-prix-wave',
      client: pricingAt(500),
      height: _tallHeight,
      before: (WidgetTester t) async {
        await tapVisible(t, find.byKey(const ValueKey<String>('payment-wave')));
        await t.pumpAndSettle();
      },
    );
  });

  testWidgets('capture : calcul du prix en cours', (WidgetTester tester) async {
    final Completer<ApiResponse> pending = Completer<ApiResponse>();
    await _shoot(
      tester,
      '03-chargement',
      client: FakePriceClient((PostedCall call) => pending.future),
      settle: false,
    );
  });

  testWidgets('capture : sans réseau', (WidgetTester tester) async {
    await _shoot(
      tester,
      '04-sans-reseau',
      client: failingWith(const NetworkUnavailable(NetworkFailure.unreachable)),
    );
  });

  testWidgets('capture : erreur du serveur', (WidgetTester tester) async {
    await _shoot(tester, '05-erreur', client: failingWith(problem(503)));
  });

  testWidgets('capture : trajet hors zone', (WidgetTester tester) async {
    await _shoot(
      tester,
      '06-hors-zone',
      client: failingWith(problem(422, code: 'OUTSIDE_SERVICE_AREA')),
    );
  });

  testWidgets('capture : limite de demandes dépassée', (WidgetTester tester) async {
    await _shoot(
      tester,
      '07-limite-de-debit',
      client: failingWith(
        problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(seconds: 30)),
      ),
    );
  });
}
