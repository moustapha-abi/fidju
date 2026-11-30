import 'package:fidju_shared/fidju_shared.dart';

/// Classes d'échec de la connexion, chacune avec son message pour le chauffeur.
/// Aucune ne dit lequel du matricule ou du mot de passe est faux.
enum DriverLoginFailure {
  /// Le chauffeur a quitté la page, ou Keycloak a annulé la demande.
  cancelled,

  /// Pas de réseau : la page n'est pas chargée, rien n'est mis en file.
  noNetwork,

  /// Le serveur d'identité a refusé l'échange du code (code invalide ou expiré).
  refused,

  /// Connexion non sûre : erreur de certificat de la page de connexion.
  insecureConnection,

  /// Panne du serveur ou réponse inutilisable.
  serverError,

  /// Jeton reçu mais non conforme : sans rôle `DRIVER`, autre `azp`, autre `sub`.
  invalidToken,
}

/// Échec de la connexion. Le message est fixe : il ne reprend ni jeton, ni code,
/// ni texte du serveur.
class DriverLoginException implements Exception {
  const DriverLoginException(this.failure);

  final DriverLoginFailure failure;

  @override
  String toString() => 'DriverLoginException(${failure.name})';
}

/// Échange du code d'autorisation contre des jetons, sur le client confidentiel
/// de la tablette (ADR 0040, point 2).
///
/// L'implémentation réelle signe l'assertion JWT avec la clé de l'Android
/// Keystore : elle est hors de cette mission. L'app n'en fournit aucune dans
/// `lib/` ; une app sans implémentation refuse toute connexion.
abstract interface class TabletCodeExchanger {
  /// Lève [DriverLoginException] pour un échec ; [NetworkUnavailable] est aussi
  /// admis pour une coupure.
  Future<SessionGrant> exchange({
    required String code,
    required String codeVerifier,
    required Uri redirectUri,
  });
}
