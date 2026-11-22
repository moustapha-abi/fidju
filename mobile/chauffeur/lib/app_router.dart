import 'package:fidju_shared/fidju_shared.dart';
import 'package:go_router/go_router.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';

import 'home/home_screen.dart';

part 'app_router.g.dart';

/// Routeur de l'app chauffeur.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session sont ajoutées par la partie « session et jetons » du socle.
@Riverpod(keepAlive: true)
GoRouter appRouter(Ref ref) => createFidjuRouter(
  ref,
  routes: <RouteBase>[
    GoRoute(
      path: '/',
      builder: (context, state) => const HomeScreen(),
    ),
  ],
);
