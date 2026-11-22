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

  /// Désigne les routes protégées, d'après `state.matchedLocation`.
  final bool Function(GoRouterState state) isProtected;

  /// À passer à `guards` de `createFidjuRouter` : `SessionGuard(…).call`.
  String? call(Ref ref, GoRouterState state) {
    final String location = state.matchedLocation;
    if (location == signInLocation) return null;
    if (!isProtected(state)) return null;
    final AsyncValue<SessionState> session = ref.read(sessionControllerProvider);
    final SessionState? current = session.value;
    // Chargement du stockage en cours : on attend la réévaluation par refreshOn.
    if (current == null) return session.isLoading ? null : signInLocation;
    return current is SessionSignedIn ? null : signInLocation;
  }
}

/// À passer à `refreshOn` de `createFidjuRouter` : relance les gardes dès que
/// la session change (connexion, déconnexion, expiration), y compris quand le
/// passager est sur un écran protégé.
final List<ProviderListenable<Object?>> sessionRefresh = <ProviderListenable<Object?>>[
  sessionControllerProvider,
];
