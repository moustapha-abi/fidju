import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

/// Adresse de l'écran « Votre session a expiré ».
const String sessionExpiredLocation = '/session-expiree';

/// Adresse de l'écran « Ce téléphone est désactivé ».
const String deviceDisabledLocation = '/telephone-desactive';

/// Écran de fin de session dessiné pour [state], ou `null` : session ouverte,
/// déconnexion volontaire ([SessionSignedOut], aucun écran) ou fin de session sans
/// écran dessiné (compte désactivé, identité du téléphone requise : comportement
/// inchangé, retour à la connexion).
String? sessionEndLocation(SessionState? state) {
  if (state is! SessionExpired) return null;
  return switch (state.reason) {
    SessionEndReason.refreshRejected ||
    SessionEndReason.refreshExpired ||
    SessionEndReason.unauthorized => sessionExpiredLocation,
    SessionEndReason.tabletRevoked => deviceDisabledLocation,
    SessionEndReason.accountDisabled || SessionEndReason.tabletIdentityRequired => null,
  };
}

bool _isEndLocation(String location) =>
    location == sessionExpiredLocation || location == deviceDisabledLocation;

/// Garde de navigation des écrans de fin de session. À placer **avant** la
/// `SessionGuard` de la connexion.
///
/// - Session terminée par un motif qui a son écran : toute adresse mène à cet écran,
///   sauf « Me reconnecter » (la connexion) après une session expirée. Un téléphone
///   désactivé n'ouvre jamais la connexion : l'écran est sans action et rien ne
///   réessaie.
/// - Session ouverte ou autre état : les écrans de fin de session ne sont pas
///   accessibles (retour à l'accueil si la session est ouverte, sinon à la connexion).
/// - Les adresses sont fixes : aucune donnée personnelle dedans.
///
/// **Limite** : l'état `SessionExpired(tabletRevoked)` n'existe qu'en mémoire. Après un
/// redémarrage de l'app, le contrôleur de session ne rend que `SessionSignedOut` ou
/// `SessionExpired(refreshExpired)` : un téléphone révoqué rouvre donc la connexion,
/// jusqu'au premier appel qui reçoit de nouveau `403 TABLET_REVOKED` (l'écran revient
/// alors). La conserver d'un démarrage à l'autre n'est pas décidé.
class SessionEndGuard {
  const SessionEndGuard({required this.signInLocation, required this.isProtected});

  final String signInLocation;

  /// Désigne les routes protégées (les écrans de fin de session n'en font pas partie).
  final bool Function(String location) isProtected;

  /// À passer à `guards` de `createFidjuRouter`.
  String? call(Ref ref, GoRouterState state) {
    final String location = state.matchedLocation;
    final SessionState? session = ref.read(sessionControllerProvider).value;
    final String? target = sessionEndLocation(session);
    if (target != null) {
      if (location == target) return null;
      if (location == signInLocation && target == sessionExpiredLocation) return null;
      return target;
    }
    if (_isEndLocation(location)) {
      return session is SessionSignedIn ? '/' : signInLocation;
    }
    return null;
  }

  /// À appeler une fois, juste après `createFidjuRouter`. Remplace
  /// `SessionGuard.followSession` : quand la session se termine pendant qu'un écran
  /// protégé est affiché (même ouvert par `push`), ramène à l'écran de fin de session
  /// dessiné, sinon à la connexion. Un téléphone révoqué pendant que la connexion est
  /// ouverte mène aussi à son écran.
  void followSession(Ref ref, GoRouter router) {
    ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? current = next.value;
      if (current == null || current is SessionSignedIn) return;
      final String? target = sessionEndLocation(current);
      final configuration = router.routerDelegate.currentConfiguration;
      final bool onProtected =
          isProtected(configuration.uri.path) ||
          configuration.matches.any((match) => isProtected(match.matchedLocation));
      if (onProtected) {
        router.go(target ?? signInLocation);
      } else if (target == deviceDisabledLocation && configuration.uri.path == signInLocation) {
        router.go(target!);
      }
    });
  }
}
