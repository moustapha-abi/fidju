import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'features/auth/driver_login_screen.dart';
import 'features/commissioning/commissioning_controller.dart';
import 'features/commissioning/commissioning_screens.dart';
import 'features/commissioning/recette_door.dart';
import 'features/auth/session_gate.dart';
import 'features/session/session_end_guard.dart';
import 'features/session/session_end_screens.dart';
import 'features/service/service_screen.dart';

/// Adresse de l'écran de connexion (ADR 0055, décision 3).
const String signInLocation = '/connexion';

/// Routeur de l'app chauffeur.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'écran de service (accueil du chauffeur connecté). Les liens profonds du
/// système sont ignorés (`acceptPlatformLinks` reste à faux, voir
/// [createFidjuRouter]). Les gardes de session (`SessionGuard`) protègent toutes
/// les routes sauf la connexion et les écrans de fin de session ; `SessionEndGuard`
/// mène à « Session expirée » ou « Téléphone désactivé » selon le motif.
///
/// Provider écrit à la main, sans fichier généré.
final Provider<GoRouter> appRouterProvider = Provider<GoRouter>((Ref ref) {
  // Toutes les routes sauf la connexion sont protégées ; l'écran protégé n'est
  // rendu qu'une fois la session ouverte (SessionGate).
  // Écran de la clé du téléphone : déclaré en recette seulement (ADR 0087).
  final bool recette = ref.watch(recetteModeProvider);
  const SessionGuard guard = SessionGuard(
    signInLocation: signInLocation,
    isProtected: _isProtected,
  );
  // Écrans de fin de session : devant la garde de connexion.
  const SessionEndGuard endGuard = SessionEndGuard(
    signInLocation: signInLocation,
    isProtected: _isProtected,
  );
  final GoRouter router = createFidjuRouter(
    ref,
    routes: <RouteBase>[
      GoRoute(path: '/', builder: (context, state) => const SessionGate(child: ServiceScreen())),
      GoRoute(path: signInLocation, builder: (context, state) => const DriverLoginScreen()),
      GoRoute(
        path: sessionExpiredLocation,
        builder: (context, state) => const SessionExpiredScreen(signInLocation: signInLocation),
      ),
      GoRoute(path: deviceDisabledLocation, builder: (context, state) => const DeviceDisabledScreen()),
      if (recette)
        GoRoute(
          path: commissioningKeyLocation,
          builder: (context, state) => CommissioningKeyScreen(
            onContinue: () {
              if (context.canPop()) {
                context.pop();
              } else {
                context.go(signInLocation);
              }
            },
          ),
        ),
    ],
    guards: <RouteGuard>[endGuard.call, guard.call],
    refreshOn: sessionRefresh,
  );
  endGuard.followSession(ref, router);
  return router;
});

/// Protégées : toutes les routes sauf la connexion et les écrans de fin de session.
bool _isProtected(String location) =>
    location != signInLocation &&
    location != sessionExpiredLocation &&
    location != deviceDisabledLocation &&
    location != commissioningKeyLocation;
