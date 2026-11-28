/// Fournit le jeton d'accès à joindre aux requêtes (`Authorization: Bearer`).
///
/// Le client d'API ne lit, ne stocke et ne renouvelle aucun jeton : il appelle
/// cette interface à chaque requête. La session et les jetons relèvent d'une
/// autre partie du socle (stockage sécurisé, renouvellement).
abstract interface class AccessTokenSource {
  /// Jeton d'accès courant, ou `null` si aucune session n'est ouverte.
  Future<String?> accessToken();
}
