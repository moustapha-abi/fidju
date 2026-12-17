import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/login_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../support/auth_fakes.dart';
import '../support/capture_fonts.dart';

/// Captures des refus et pannes après un code correct (L1-ACC-01, partie mobile passager),
/// golden tests au format de référence 360 × 800 dp, à 100 % et à 200 % de texte. Le
/// numéro est fictif (`770000000`) et masqué par l'écran.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour
/// produire les PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/auth/login_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../docs/design/captures/2026-12-17-passager-connexion-refus';
const ValueKey<String> _frameKey = ValueKey<String>('capture');

/// Tailles de texte captées : 100 % et 200 %.
const List<(String, double)> _scales = <(String, double)>[('100', 1), ('200', 2)];

final AppLocalizations _l10n = lookupAppLocalizations(const Locale('fr'));

/// Monte l'écran de connexion à 360 × 800, texte à [scale], puis amène le passager à
/// l'écran du code et reçoit [failure] à la vérification d'un code correct.
Future<AuthHarness> _open(
  WidgetTester tester, {
  required double scale,
  required Object failure,
  DateTime? now,
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  final AuthHarness h = AuthHarness(start: now);
  addTearDown(h.dispose);
  final GoRouter router = GoRouter(
    initialLocation: '/connexion',
    routes: <RouteBase>[
      GoRoute(path: '/', builder: (BuildContext c, GoRouterState s) => const Text('accueil')),
      GoRoute(path: '/connexion', builder: (BuildContext c, GoRouterState s) => const LoginScreen()),
    ],
  );
  addTearDown(router.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: h.container,
      child: RepaintBoundary(
        key: _frameKey,
        child: MaterialApp.router(
          debugShowCheckedModeBanner: false,
          theme: FidjuTheme.light(),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          routerConfig: router,
          builder: (BuildContext context, Widget? child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)),
            child: child!,
          ),
        ),
      ),
    ),
  );
  await tester.pump();
  await h.controller.submitPhone('77 000 00 00');
  h.api.verifyFailure = failure;
  await h.controller.verify('123456');
  h.api.verifyFailure = null;
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 50));
  return h;
}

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
  await expectLater(find.byKey(_frameKey), matchesGoldenFile('$_folder/$name.png'));
}

/// Fait défiler l'écran jusqu'en bas (à 200 % le bouton principal passe sous le cadre) et
/// vérifie que le libellé de [primary] est alors entier dans la fenêtre de 800 dp.
Future<void> _scrollToBottom(WidgetTester tester, String primary) async {
  final ScrollableState scrollable = tester.state(
    find.descendant(of: find.byType(SingleChildScrollView), matching: find.byType(Scrollable)).first,
  );
  scrollable.position.jumpTo(scrollable.position.maxScrollExtent);
  await tester.pump();
  final Rect rect = tester.getRect(find.text(primary));
  expect(rect.top, greaterThanOrEqualTo(0));
  expect(rect.bottom, lessThanOrEqualTo(800));
}

void main() {
  // Vraie police même sans capture : les mesures portent sur la vraie mise en page.
  setUpAll(loadCaptureFonts);

  for (final (String percent, double scale) in _scales) {
    testWidgets('capture : refus sans cause, texte à $percent %', (WidgetTester tester) async {
      await _open(tester, scale: scale, failure: problem(403, 'FORBIDDEN'));
      expect(find.text(_l10n.loginErrorAccountRefused), findsOneWidget);
      expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
      expect(find.text(_l10n.loginSubmit), findsNothing);
      expect(find.text(_l10n.loginResend), findsNothing);
      await _shoot(tester, '01-refus-sans-cause-$percent');
      if (scale == 2) {
        await _scrollToBottom(tester, _l10n.loginChangeNumber);
        await _shoot(tester, '01-refus-sans-cause-$percent-bas');
      }
    });

    testWidgets('capture : compte désactivé, texte à $percent %', (WidgetTester tester) async {
      await _open(tester, scale: scale, failure: problem(403, 'ACCOUNT_DISABLED'));
      expect(find.text(_l10n.loginErrorAccountDisabled), findsOneWidget);
      expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
      expect(find.text(_l10n.loginSubmit), findsNothing);
      await _shoot(tester, '02-compte-desactive-$percent');
      if (scale == 2) {
        await _scrollToBottom(tester, _l10n.loginChangeNumber);
        await _shoot(tester, '02-compte-desactive-$percent-bas');
      }
    });

    testWidgets('capture : service indisponible, nouveau code à demander, texte à $percent %', (
      WidgetTester tester,
    ) async {
      // Heure de renvoi (10 h 01) déjà passée : le bouton est actif.
      await _open(
        tester,
        scale: scale,
        failure: problem(502, 'IDENTITY_PROVIDER_ERROR'),
        now: DateTime.utc(2026, 11, 22, 10, 2),
      );
      expect(find.text(_l10n.loginErrorVerifyUnavailable), findsOneWidget);
      expect(find.text(_l10n.loginAskNewCode), findsOneWidget);
      expect(find.text(_l10n.loginSubmit), findsNothing);
      await _shoot(tester, '03-service-indisponible-nouveau-code-$percent');
      if (scale == 2) {
        await _scrollToBottom(tester, _l10n.loginAskNewCode);
        await _shoot(tester, '03-service-indisponible-nouveau-code-$percent-bas');
      }
    });

    testWidgets('capture : service indisponible, délai de renvoi en cours, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await _open(tester, scale: scale, failure: problem(502, 'IDENTITY_PROVIDER_ERROR'));
      expect(find.text(_l10n.loginErrorVerifyUnavailable), findsOneWidget);
      expect(find.text(_l10n.loginResendIn(_l10n.durationMinutes(1))), findsOneWidget);
      expect(find.text(_l10n.loginSubmit), findsNothing);
      await _shoot(tester, '04-service-indisponible-delai-$percent');
      if (scale == 2) {
        await _scrollToBottom(tester, _l10n.loginAskNewCode);
        await _shoot(tester, '04-service-indisponible-delai-$percent-bas');
      }
    });
  }
}
