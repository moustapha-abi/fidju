/// Pourquoi une session s'est terminée sans que l'utilisateur l'ait demandé.
enum SessionEndReason {
  /// Le serveur d'identité a refusé le jeton de renouvellement.
  refreshRejected,

  /// Le jeton de renouvellement est arrivé à échéance, ou les jetons enregistrés
  /// sont illisibles au démarrage (aucun renouvellement possible dans les deux cas).
  refreshExpired,

  /// Le cœur a refusé le jeton renouvelé (`401`).
  unauthorized,

  /// Compte désactivé (`403 ACCOUNT_DISABLED`).
  accountDisabled,

  /// Tablette révoquée (`403 TABLET_REVOKED`).
  tabletRevoked,

  /// Appareil non reconnu comme tablette de la flotte (`403 TABLET_IDENTITY_REQUIRED`).
  tabletIdentityRequired,
}

/// État de la session. Ne porte aucun jeton.
sealed class SessionState {
  const SessionState();
}

/// Aucune session : démarrage sans jetons, ou déconnexion volontaire.
final class SessionSignedOut extends SessionState {
  const SessionSignedOut();

  @override
  bool operator ==(Object other) => other is SessionSignedOut;

  @override
  int get hashCode => (SessionSignedOut).hashCode;
}

/// Session ouverte pour [userId]. [accessTokenExpiresAt] est l'heure d'expiration
/// (UTC) du jeton d'accès courant.
final class SessionSignedIn extends SessionState {
  const SessionSignedIn({required this.userId, required this.accessTokenExpiresAt});

  final String userId;
  final DateTime accessTokenExpiresAt;

  @override
  bool operator ==(Object other) =>
      other is SessionSignedIn &&
      other.userId == userId &&
      other.accessTokenExpiresAt == accessTokenExpiresAt;

  @override
  int get hashCode => Object.hash(userId, accessTokenExpiresAt);

  @override
  String toString() => 'SessionSignedIn(expiresAt: ${accessTokenExpiresAt.toIso8601String()})';
}

/// Session terminée sans action de l'utilisateur (renouvellement refusé, compte
/// désactivé, tablette révoquée, jetons illisibles au démarrage…). Distincte de la déconnexion volontaire : les
/// jetons sont effacés, mais la file locale garde les actions du compte
/// (ADR 0014, arbitrage 3). La reconnexion est demandée.
final class SessionExpired extends SessionState {
  const SessionExpired(this.reason);

  final SessionEndReason reason;

  @override
  bool operator ==(Object other) => other is SessionExpired && other.reason == reason;

  @override
  int get hashCode => reason.hashCode;
}

/// Réglages de la session.
class SessionConfig {
  const SessionConfig({this.refreshMargin = const Duration(seconds: 60)});

  /// Délai avant l'expiration du jeton d'accès à partir duquel il est renouvelé
  /// avant d'être joint à une requête.
  final Duration refreshMargin;
}

/// Écouteur des changements de portée utilisateur de l'appareil. La file locale
/// (mission 4) l'implémente.
abstract interface class UserScopeListener {
  /// Déconnexion volontaire, ou connexion d'un autre compte : les actions
  /// ordinaires du compte précédent sont purgées. Les actions isolées (session
  /// expirée) ne le sont jamais ici.
  Future<void> onUserChanged();

  /// Session expirée (ou jetons illisibles au démarrage) : rien n'est purgé ; les
  /// actions du compte sont isolées jusqu'à sa reconnexion ou leur échéance.
  Future<void> onSessionExpired();
}
