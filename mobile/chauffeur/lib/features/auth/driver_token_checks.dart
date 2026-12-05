import 'dart:convert';

import 'driver_login_failure.dart';

/// Revendications utiles d'un jeton d'accès, lues sans vérifier la signature
/// (le cœur garde ses propres contrôles, ADR 0040 points 3 et 5).
class DriverTokenClaims {
  const DriverTokenClaims({required this.subject, required this.authorizedParty, required this.roles});

  final String? subject;
  final String? authorizedParty;
  final Set<String> roles;

  /// `null` si [jwt] n'a pas la forme d'un JWT lisible.
  static DriverTokenClaims? tryDecode(String jwt) {
    final List<String> parts = jwt.split('.');
    if (parts.length != 3) return null;
    try {
      final Object? payload = jsonDecode(utf8.decode(base64Url.decode(base64Url.normalize(parts[1]))));
      if (payload is! Map<String, Object?>) return null;
      final Object? realm = payload['realm_access'];
      final Object? roles = realm is Map<String, Object?> ? realm['roles'] : null;
      final Object? sub = payload['sub'];
      final Object? azp = payload['azp'];
      return DriverTokenClaims(
        subject: sub is String && sub.isNotEmpty ? sub : null,
        authorizedParty: azp is String && azp.isNotEmpty ? azp : null,
        roles: <String>{if (roles is List<Object?>) for (final Object? r in roles) if (r is String) r},
      );
    } on FormatException {
      return null;
    }
  }
}

/// Contrôles de l'app après l'échange du code (ADR 0055, règle 4 j) : rôle
/// `DRIVER`, `azp` égal à l'identifiant du client de cette tablette et, au
/// déverrouillage, `sub` égal à celui de la session ouverte.
///
/// Lève [DriverLoginException] (`invalidToken`) sinon. Aucun message ne reprend
/// le jeton ni ses revendications.
void verifyDriverToken(String accessToken, {required String clientId, String? expectedSubject}) {
  final DriverTokenClaims? claims = DriverTokenClaims.tryDecode(accessToken);
  if (claims == null ||
      !claims.roles.contains('DRIVER') ||
      claims.authorizedParty != clientId ||
      claims.subject == null ||
      (expectedSubject != null && claims.subject != expectedSubject)) {
    throw const DriverLoginException(DriverLoginFailure.invalidToken);
  }
}
