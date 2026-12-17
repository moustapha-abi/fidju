import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/login_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../support/auth_fakes.dart';
import '../support/capture_fonts.dart';
import '../support/login_pump.dart';

/// Captures de l'écran du numéro ouvert parce que la session a pris fin (L1-ACC-01, partie
/// mobile passager), golden tests au format de référence 360 × 800 dp, à 100 % et à 200 % de
/// texte.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour
/// produire les PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/auth/login_session_ended_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../docs/design/captures/2026-12-17-passager-session-terminee';

/// Tailles de texte captées : 100 % et 200 %.
const List<(String, double)> _scales = <(String, double)>[('100', 1), ('200', 2)];

final AppLocalizations _l10n = lookupAppLocalizations(const Locale('fr'));

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(LoginScreen));
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  // Animations terminées (contour du champ, tache du bouton) avant la capture.
  for (int i = 0; i < 4; i++) {
    await tester.pump(const Duration(milliseconds: 300));
  }
  await expectLater(find.byKey(loginFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  // Vraie police même sans capture : les mesures portent sur la vraie mise en page.
  setUpAll(loadCaptureFonts);

  for (final (String percent, double scale) in _scales) {
    testWidgets('capture : session terminée, écran du numéro avec le bandeau, texte à $percent %', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedExpiredTokens(h);
      await pumpLoginScreen(tester, h, scale: scale);

      expect(find.text(_l10n.loginSessionEndedBanner), findsOneWidget);
      expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
      expect(find.byType(TextField), findsOneWidget);
      // Le bandeau est entièrement dans la fenêtre de 800 dp, même à 200 %.
      final Rect banner = tester.getRect(find.text(_l10n.loginSessionEndedBanner));
      expect(banner.top, greaterThanOrEqualTo(0));
      expect(banner.bottom, lessThanOrEqualTo(800));
      await _shoot(tester, '01-session-terminee-$percent');
    });
  }
}
