import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/login_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'auth_fakes.dart';

/// Cadre de capture de l'écran de connexion.
const ValueKey<String> loginFrameKey = ValueKey<String>('capture');

/// Jetons dont le jeton de renouvellement est échu : au démarrage, la session est terminée
/// (`SessionExpired(refreshExpired)`).
void seedExpiredTokens(AuthHarness h) {
  h.store.tokens = SessionTokens(
    accessToken: fakeJwt(testUserId),
    refreshToken: 'renouvellement-fictif',
    accessTokenExpiresAt: h.now.subtract(const Duration(days: 31)),
    refreshTokenExpiresAt: h.now.subtract(const Duration(days: 1)),
    userId: testUserId,
  );
  h.store.lastUser = testUserId;
}

/// Jetons valables : session ouverte au démarrage.
void seedValidTokens(AuthHarness h) {
  h.store.tokens = SessionTokens(
    accessToken: fakeJwt(testUserId),
    refreshToken: 'renouvellement-fictif',
    accessTokenExpiresAt: h.now.add(const Duration(minutes: 4)),
    refreshTokenExpiresAt: h.now.add(const Duration(days: 20)),
    userId: testUserId,
  );
  h.store.lastUser = testUserId;
}

/// Monte l'écran de connexion à 360 × 800, texte à [scale], sur la session de [h] lue d'abord.
Future<GoRouter> pumpLoginScreen(WidgetTester tester, AuthHarness h, {double scale = 1}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  addTearDown(h.dispose);
  // La session est lue avant l'écran, comme au démarrage de l'app.
  await h.session();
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
        key: loginFrameKey,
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
  await tester.pump(const Duration(milliseconds: 50));
  return router;
}
