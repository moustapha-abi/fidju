import 'package:fidju_shared/fidju_shared.dart';
import 'package:go_router/go_router.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';

import 'features/auth/login_screen.dart';
import 'features/auth/return_location.dart';
import 'home/home_screen.dart';

part 'app_router.g.dart';

/// Routeur de l'app passager.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session ne protègent aucune route avant « Commander » (ADR 0061, point 3) :
/// la connexion (`/connexion`) s'ouvre par `requireSession`.
@Riverpod(keepAlive: true)
GoRouter appRouter(Ref ref) => createFidjuRouter(
  ref,
  routes: <RouteBase>[
    GoRoute(
      path: '/',
      builder: (context, state) => const HomeScreen(),
    ),
    GoRoute(
      path: loginLocation,
      builder: (context, state) =>
          LoginScreen(returnTo: state.uri.queryParameters[loginReturnParameter]),
    ),
  ],
);
