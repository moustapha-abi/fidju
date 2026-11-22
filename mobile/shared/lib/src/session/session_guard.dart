import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show ProviderListenable;
import 'package:go_router/go_router.dart';

import 'session_controller.dart';
import 'session_state.dart';

/// Garde de navigation (un `RouteGuard` par sa méthode [call]) : sans session
/// ouverte, redirige vers [signInLocation].
///
/// **N'agit que sur les routes que l'app désigne** par [isProtected] : elle
/// n'est jamais installée sur toutes les routes d'une app. L'app chauffeur
/// protège toutes ses routes sauf la connexion ; l'app passager n'en désigne
/// aucune avant « Commander » (ADR 0061, point 3 : destination et prix se voient
/// sans compte). Comme toute garde, elle ne sert qu'à l'affichage : l'autorisation
/// reste au cœur.
///
/// - Une session expirée ([SessionExpired]) redirige comme une session absente.
/// - Pendant la lecture du stockage au démarrage (un instant), elle laisse
///   passer : rediriger perdrait la destination demandée. Les gardes sont
///   réévaluées dès que la session est connue (`refreshOn`, voir [sessionRefresh]).
/// - Elle renvoie `null` sur sa propre destination, sans quoi elle boucle.
/// - Aucune donnée personnelle dans l'adresse de redirection.
class SessionGuard {
  const SessionGuard({
    required this.signInLocation,
    required this.isProtected,
  });

  /// Adresse de la connexion (route « /connexion », créée par chaque app).
  final String signInLocation;

  /// Désigne les routes protégées, d'après leur `matchedLocation` (sans paramètre
  /// ni donnée personnelle).
  final bool Function(String location) isProtected;

  /// À passer à `guards` de `createFidjuRouter` : `SessionGuard(…).call`.
  String? call(Ref ref, GoRouterState state) {
    final String location = state.matchedLocation;
    if (location == signInLocation) return null;
    if (!isProtected(location)) return null;
    final AsyncValue<SessionState> session = ref.read(sessionControllerProvider);
    final SessionState? current = session.value;
    // Chargement du stockage en cours : on attend la réévaluation par refreshOn.
    if (current == null) return session.isLoading ? null : signInLocation;
    return current is SessionSignedIn ? null : signInLocation;
  }

  /// À appeler une fois, juste après `createFidjuRouter`, dans le même provider.
  ///
  /// Les gardes ne sont pas réévaluées sur un écran ouvert par `push` : go_router
  /// ne relance la redirection que pour la pile déclarative. Quand la session
  /// est perdue (déconnexion, expiration, révocation), ceci ramène à
  /// [signInLocation] par `go`, qui vide la pile, dès qu'un écran protégé est
  /// affiché, qu'il l'ait été par `go` ou par `push`.
  void followSession(Ref ref, GoRouter router) {
    ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? current = next.value;
      if (current == null || current is SessionSignedIn) return;
      final configuration = router.routerDelegate.currentConfiguration;
      final bool onProtected =
          isProtected(configuration.uri.path) ||
          configuration.matches.any((match) => isProtected(match.matchedLocation));
      if (onProtected) router.go(signInLocation);
    });
  }
}

/// À passer à `refreshOn` de `createFidjuRouter` : relance les gardes dès que
/// la session change (connexion, déconnexion, expiration), y compris quand le
/// passager est sur un écran protégé.
final List<ProviderListenable<Object?>> sessionRefresh = <ProviderListenable<Object?>>[
  sessionControllerProvider,
];
