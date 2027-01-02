import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../support/capture_fonts.dart';
import '../destination/support.dart';
import '../order/support.dart';
import 'promo_support.dart';
import 'support.dart';

/// Captures du code promotionnel (golden tests, PNG).
///
/// Sans option, le test vérifie seulement que chaque état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/price/promo_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../../docs/design/captures/2026-12-29-passager-code-promo';

/// Amène le bloc du code à l'écran puis capture.
Future<void> _shoot(WidgetTester tester, String name) async {
  final Finder section = find.byKey(const ValueKey<String>('promo-section'));
  if (section.evaluate().isNotEmpty) {
    await Scrollable.ensureVisible(tester.element(section), alignment: 0.5);
  }
  await tester.pump(const Duration(milliseconds: 300));
  expect(tester.takeException(), isNull);
  if (_capture) {
    await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
  }
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('capture : ligne d\'ajout', (WidgetTester tester) async {
    await pumpOrderApp(tester, backend: OrderBackend());
    await _shoot(tester, '01-ligne-code');
  });

  testWidgets('capture : visiteur sans compte, puis après la connexion', (
    WidgetTester tester,
  ) async {
    await pumpOrderApp(tester, backend: OrderBackend(), session: signedOutSession());
    await applyCode(tester, 'BIENVENUE');
    await _shoot(tester, '02-visiteur');
    await tapVisible(tester, find.text('Se connecter'));
    await tester.pumpAndSettle();
    await tester.tap(fakeLoginShown());
    await tester.pumpAndSettle();
    await _shoot(tester, '03-apres-connexion');
  });

  testWidgets('capture : vérification en cours', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend()..promoFailure = Completer<ApiResponse>();
    await pumpOrderApp(tester, backend: backend);
    await typeCode(tester, 'BIENVENUE');
    await tapVisible(tester, find.text('Appliquer'));
    await pumpFrames(tester);
    await _shoot(tester, '04-verification');
  });

  testWidgets('capture : code valide', (WidgetTester tester) async {
    await pumpOrderApp(tester, backend: OrderBackend());
    await applyCode(tester, 'BIENVENUE');
    await _shoot(tester, '05-code-valide');
  });

  final Map<String, Object> failures = <String, Object>{
    '06-non-valable': problem(422, code: 'PROMO_CODE_INVALID'),
    '07-epuise': problem(422, code: 'PROMO_CODE_EXHAUSTED'),
    '08-deja-utilise': problem(422, code: 'PROMO_CODE_PASSENGER_LIMIT_REACHED'),
    '09-sans-reseau': const NetworkUnavailable(NetworkFailure.unreachable),
    '10-pas-de-reponse': const NetworkUnavailable(NetworkFailure.timeout),
    '14-trop-d-essais': problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(minutes: 15)),
  };
  for (final MapEntry<String, Object> failure in failures.entries) {
    testWidgets('capture : ${failure.key}', (WidgetTester tester) async {
      await pumpOrderApp(tester, backend: OrderBackend()..promoFailure = failure.value);
      await applyCode(tester, 'BIENVENUE');
      await _shoot(tester, failure.key);
    });
  }

  testWidgets('capture : refus au moment de commander', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    await pumpOrderApp(tester, backend: backend);
    await applyCode(tester, 'BIENVENUE');
    backend.promoFailure = problem(422, code: 'PROMO_CODE_EXHAUSTED');
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '11-refus-a-la-commande');
  });

  testWidgets('capture : trop de codes essayés au moment de commander', (
    WidgetTester tester,
  ) async {
    final OrderBackend backend = OrderBackend();
    await pumpOrderApp(tester, backend: backend);
    await applyCode(tester, 'BIENVENUE');
    backend.promoFailure = problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(minutes: 15));
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '15-trop-d-essais-a-la-commande');
  });

  for (final (String name, double scale) in <(String, double)>[
    ('12-code-valide-texte-130', 1.3),
    ('13-code-valide-texte-200', 2),
  ]) {
    testWidgets('capture : $name', (WidgetTester tester) async {
      await pumpOrderApp(tester, backend: OrderBackend(), textScale: scale);
      await applyCode(tester, 'BIENVENUE');
      await _shoot(tester, name);
      // Le pied défile avec le contenu : rappel du montant et « Commander ».
      // Sans les vraies polices (CI), le pied est plus loin : la liste est défilée jusqu'à lui.
      final Finder bar = find.byKey(const ValueKey<String>('price-order-bar'));
      await tester.scrollUntilVisible(
        bar,
        100,
        scrollable: find
            .descendant(
              of: find.byKey(const ValueKey<String>('price-list')),
              matching: find.byType(Scrollable),
            )
            .first,
      );
      await Scrollable.ensureVisible(tester.element(bar), alignment: 1);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      if (_capture) {
        await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name-bas.png'));
      }
    });
  }
}
