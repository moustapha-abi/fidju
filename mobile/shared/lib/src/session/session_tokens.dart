import 'dart:convert';

/// Erreur de session. Le message est fixe : il ne reprend jamais un jeton, une
/// revendication ni le texte d'une exception d'origine.
class SessionException implements Exception {
  const SessionException(this.message);

  final String message;

  @override
  String toString() => 'SessionException: $message';
}

/// Identifiant de l'utilisateur (revendication `sub`) d'un jeton JWT, lu sans
/// vérifier la signature : il ne sert qu'à rattacher les actions de l'appareil
/// à un compte, jamais à autoriser quoi que ce soit (l'autorisation reste au
/// cœur). Renvoie `null` si le jeton n'a pas la forme d'un JWT ou n'a pas de `sub`.
String? jwtSubject(String jwt) {
  final List<String> parts = jwt.split('.');
  if (parts.length != 3) return null;
  try {
    final Object? payload = jsonDecode(
      utf8.decode(base64Url.decode(base64Url.normalize(parts[1]))),
    );
    if (payload is! Map<String, Object?>) return null;
    final Object? subject = payload['sub'];
    return subject is String && subject.isNotEmpty ? subject : null;
  } on FormatException {
    return null;
  }
}

/// Jetons reçus d'un échange réussi (code SMS, connexion Keycloak ou
/// renouvellement), avec leurs durées de vie en secondes.
///
/// `toString` ne reprend aucun jeton.
class SessionGrant {
  const SessionGrant({
    required this.accessToken,
    required this.refreshToken,
    required this.expiresIn,
    required this.refreshExpiresIn,
  });

  final String accessToken;
  final String refreshToken;

  /// Durée de vie du jeton d'accès, en secondes.
  final int expiresIn;

  /// Durée de vie du jeton de renouvellement, en secondes.
  final int refreshExpiresIn;

  @override
  String toString() => 'SessionGrant(expiresIn: $expiresIn, refreshExpiresIn: $refreshExpiresIn)';
}

/// Jetons de la session ouverte, avec leurs heures d'expiration (UTC).
///
/// `toString` ne reprend aucun jeton.
class SessionTokens {
  const SessionTokens({
    required this.accessToken,
    required this.refreshToken,
    required this.accessTokenExpiresAt,
    required this.refreshTokenExpiresAt,
    required this.userId,
  });

  /// Jetons de [grant], reçus à l'heure [now]. L'identifiant de l'utilisateur
  /// vient de la revendication `sub` du jeton d'accès ; à défaut, [fallbackUserId]
  /// (renouvellement : l'utilisateur ne change pas). Sans l'un ni l'autre, une
  /// [SessionException] est levée.
  factory SessionTokens.fromGrant(
    SessionGrant grant, {
    required DateTime now,
    String? fallbackUserId,
  }) {
    final String? userId = jwtSubject(grant.accessToken) ?? fallbackUserId;
    if (userId == null || grant.accessToken.isEmpty || grant.refreshToken.isEmpty) {
      throw const SessionException('Jetons reçus inutilisables.');
    }
    final DateTime base = now.toUtc();
    return SessionTokens(
      accessToken: grant.accessToken,
      refreshToken: grant.refreshToken,
      accessTokenExpiresAt: base.add(Duration(seconds: grant.expiresIn)),
      refreshTokenExpiresAt: base.add(Duration(seconds: grant.refreshExpiresIn)),
      userId: userId,
    );
  }

  /// Relit des jetons enregistrés ; `null` si le contenu est incomplet ou illisible.
  static SessionTokens? tryFromJson(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? access = json['accessToken'];
    final Object? refresh = json['refreshToken'];
    final Object? accessExpiry = json['accessTokenExpiresAt'];
    final Object? refreshExpiry = json['refreshTokenExpiresAt'];
    final Object? user = json['userId'];
    if (access is! String || refresh is! String || user is! String) return null;
    if (access.isEmpty || refresh.isEmpty || user.isEmpty) return null;
    if (accessExpiry is! String || refreshExpiry is! String) return null;
    final DateTime? accessAt = DateTime.tryParse(accessExpiry);
    final DateTime? refreshAt = DateTime.tryParse(refreshExpiry);
    if (accessAt == null || refreshAt == null) return null;
    return SessionTokens(
      accessToken: access,
      refreshToken: refresh,
      accessTokenExpiresAt: accessAt.toUtc(),
      refreshTokenExpiresAt: refreshAt.toUtc(),
      userId: user,
    );
  }

  final String accessToken;
  final String refreshToken;
  final DateTime accessTokenExpiresAt;
  final DateTime refreshTokenExpiresAt;

  /// Identifiant de l'utilisateur (revendication `sub`).
  final String userId;

  Map<String, Object?> toJson() => <String, Object?>{
    'accessToken': accessToken,
    'refreshToken': refreshToken,
    'accessTokenExpiresAt': accessTokenExpiresAt.toIso8601String(),
    'refreshTokenExpiresAt': refreshTokenExpiresAt.toIso8601String(),
    'userId': userId,
  };

  /// Vrai si le jeton d'accès expire dans moins de [margin] (ou l'est déjà).
  bool accessExpiresWithin(Duration margin, DateTime now) =>
      !now.toUtc().add(margin).isBefore(accessTokenExpiresAt);

  /// Vrai si le jeton d'accès est déjà expiré.
  bool isAccessExpired(DateTime now) => !now.toUtc().isBefore(accessTokenExpiresAt);

  /// Vrai si le jeton de renouvellement est expiré : plus aucun renouvellement possible.
  bool isRefreshExpired(DateTime now) => !now.toUtc().isBefore(refreshTokenExpiresAt);

  @override
  String toString() => 'SessionTokens(expiresAt: ${accessTokenExpiresAt.toIso8601String()})';
}
