import '../session/session_controller.dart';
import '../session/session_state.dart';

/// Jeton présenté dans `CONNECT`, avec la session et la version des jetons dont
/// il vient (pour un renouvellement sans doublon).
class StompCredentials {
  /// Crée des identifiants.
  const StompCredentials({
    required this.token,
    required this.epoch,
    required this.tokenVersion,
  });

  /// Jeton d'accès Keycloak. Jamais écrit dans un journal ni dans un message d'erreur.
  final String token;

  /// Époque de la session (voir `SessionController.sessionEpoch`).
  final int epoch;

  /// Version des jetons (voir `SessionController.tokenVersion`).
  final int tokenVersion;

  @override
  String toString() => 'StompCredentials(epoch: $epoch)';
}

/// Ce que le client STOMP demande à la session de l'application.
abstract interface class StompAuth {
  /// Jeton d'accès à présenter, renouvelé s'il va expirer. `null` sans session.
  /// Une panne passagère (réseau) est levée : le client réessaie plus tard.
  Future<StompCredentials?> credentials();

  /// Renouvelle le jeton auprès de Keycloak, même s'il n'a pas expiré
  /// (`TOKEN_EXPIRED`, section 1 du contrat). Vrai : le client se reconnecte.
  /// Faux : la session est terminée (l'implémentation l'a fermée), pas de
  /// reconnexion. Une panne passagère est levée.
  Future<bool> renew(StompCredentials used);

  /// Le serveur refuse encore le jeton renouvelé (`UNAUTHENTICATED`) : la
  /// session est terminée, l'utilisateur doit se reconnecter.
  Future<void> sessionRefused(StompCredentials used);

  /// Le serveur refuse le compte (`ACCOUNT_DISABLED`) : jetons supprimés,
  /// aucune reconnexion.
  Future<void> accountDisabled(StompCredentials used);

  /// Le serveur refuse le téléphone (`TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED`) :
  /// [reason] est le motif de fin de session que le `403` REST de même code donne
  /// (`SessionEndReason.tabletRevoked` ou `tabletIdentityRequired`). Jetons supprimés,
  /// aucune reconnexion.
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason);
}

/// [StompAuth] adossé à la session de l'app (`SessionController`) : le
/// renouvellement et les fins de session sont ceux de l'API REST.
class SessionStompAuth implements StompAuth {
  /// Crée l'adaptateur sur la session [_session].
  SessionStompAuth(this._session);

  final SessionController _session;

  @override
  Future<StompCredentials?> credentials() async {
    final int epoch = _session.sessionEpoch;
    final String? token = await _session.accessToken(expectedEpoch: epoch);
    if (token == null) return null;
    // La version est lue après le jeton : si la lecture l'a renouvelé, la
    // version est celle du jeton renvoyé.
    return StompCredentials(token: token, epoch: epoch, tokenVersion: _session.tokenVersion);
  }

  @override
  Future<bool> renew(StompCredentials used) async {
    final bool renewed = await _session.renewAfterUnauthorized(
      epoch: used.epoch,
      version: used.tokenVersion,
    );
    // Faux sans que la session soit déjà close (cas rare) : elle l'est ici.
    if (!renewed) await _endIfCurrent(SessionEndReason.unauthorized, used.epoch);
    return renewed;
  }

  @override
  Future<void> sessionRefused(StompCredentials used) =>
      _endIfCurrent(SessionEndReason.unauthorized, used.epoch);

  @override
  Future<void> accountDisabled(StompCredentials used) =>
      _endIfCurrent(SessionEndReason.accountDisabled, used.epoch);

  @override
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason) =>
      _endIfCurrent(reason, used.epoch);

  /// Termine la session seulement si c'est encore celle du `CONNECT` refusé :
  /// le refus concerne ce compte, pas un compte connecté depuis.
  Future<void> _endIfCurrent(SessionEndReason reason, int epoch) async {
    if (_session.sessionEpoch == epoch) await _session.endBecause(reason, epoch: epoch);
  }
}
