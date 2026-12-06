import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'features/auth/driver_login_screen.dart';
import 'features/auth/session_gate.dart';
import 'features/service/service_screen.dart';

/// Adresse de l'écran de connexion (ADR 0055, décision 3).
const String signInLocation = '/connexion';

/// Routeur de l'app chauffeur.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'écran de service (accueil du chauffeur connecté). Les liens profonds du
/// système sont ignorés (`acceptPlatformLinks` reste à faux, voir
/// [createFidjuRouter]). Les gardes de session (`SessionGuard`) protègent toutes les routes sauf la connexion.
///
/// Provider écrit à la main, sans fichier généré.
final Provider<GoRouter> appRouterProvider = Provider<GoRouter>((Ref ref) {
  // Toutes les routes sauf la connexion sont protégées ; l'écran protégé n'est
  // rendu qu'une fois la session ouverte (SessionGate).
  const SessionGuard guard = SessionGuard(
    signInLocation: signInLocation,
    isProtected: _isProtected,
  );
  final GoRouter router = createFidjuRouter(
    ref,
    routes: <RouteBase>[
      GoRoute(path: '/', builder: (context, state) => const SessionGate(child: ServiceScreen())),
      GoRoute(path: signInLocation, builder: (context, state) => const DriverLoginScreen()),
    ],
    guards: <RouteGuard>[guard.call],
    refreshOn: sessionRefresh,
  );
  guard.followSession(ref, router);
  return router;
});

bool _isProtected(String location) => location != signInLocation;
