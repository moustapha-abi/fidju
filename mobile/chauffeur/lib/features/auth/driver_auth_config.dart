/// Configuration invalide : le message est fixe, il ne reprend aucune valeur.
class DriverAuthConfigException implements Exception {
  const DriverAuthConfigException(this.message);

  final String message;

  @override
  String toString() => 'DriverAuthConfigException: $message';
}

/// Connexion du chauffeur sur le client de cette tablette (ADR 0040 et 0055).
///
/// Les valeurs viennent de `--dart-define` en attendant la configuration gérée
/// de la MDM : aucune valeur de production dans le code ni dans les tests.
class DriverAuthConfig {
  const DriverAuthConfig._({
    required this.keycloakOrigin,
    required this.clientId,
    required this.redirectUri,
  });

  /// Chemin du royaume sous lequel toute navigation du document principal doit rester.
  static const String realmPath = '/auth/realms/fidju/';

  /// Chemin des ressources du thème (feuilles de style, police, images).
  static const String resourcesPath = '/auth/resources/';

  static const String _originDefine = String.fromEnvironment('FIDJU_DRIVER_KEYCLOAK_ORIGIN');
  static const String _clientDefine = String.fromEnvironment('FIDJU_DRIVER_CLIENT_ID');
  static const String _redirectDefine = String.fromEnvironment('FIDJU_DRIVER_REDIRECT_URI');

  /// Lit les valeurs fournies à la compilation. À appeler dans `main()`, avant
  /// `runApp` : une valeur absente ou invalide arrête l'app au démarrage.
  factory DriverAuthConfig.fromEnvironment() =>
      DriverAuthConfig.parse(origin: _originDefine, clientId: _clientDefine, redirectUri: _redirectDefine);

  /// Valide les trois valeurs.
  ///
  /// - [origin] : origine exacte de Keycloak, en `https`, sans chemin ni paramètre ;
  /// - [clientId] : identifiant du client de cette tablette ;
  /// - [redirectUri] : adresse de retour exacte déclarée sur ce client, sans
  ///   paramètre ni fragment.
  factory DriverAuthConfig.parse({
    required String origin,
    required String clientId,
    required String redirectUri,
  }) {
    final Uri? originUri = Uri.tryParse(origin);
    if (originUri == null ||
        originUri.scheme != 'https' ||
        originUri.host.isEmpty ||
        originUri.userInfo.isNotEmpty ||
        originUri.hasQuery ||
        originUri.hasFragment ||
        (originUri.path.isNotEmpty && originUri.path != '/')) {
      throw const DriverAuthConfigException(
        'L\'origine de Keycloak doit être une adresse https sans chemin ni paramètre.',
      );
    }
    if (clientId.trim().isEmpty) {
      throw const DriverAuthConfigException('L\'identifiant du client de la tablette est absent.');
    }
    final Uri? redirect = Uri.tryParse(redirectUri);
    if (redirect == null ||
        redirect.scheme.isEmpty ||
        redirect.scheme == 'http' ||
        redirect.scheme == 'https' ||
        redirect.hasQuery ||
        redirect.hasFragment ||
        redirect.userInfo.isNotEmpty) {
      throw const DriverAuthConfigException(
        'L\'adresse de retour doit être exacte, sans paramètre ni fragment, et d\'un schéma privé de l\'app (jamais http ni https).',
      );
    }
    return DriverAuthConfig._(
      keycloakOrigin: Uri(scheme: 'https', host: originUri.host, port: originUri.hasPort ? originUri.port : null),
      clientId: clientId.trim(),
      redirectUri: redirect,
    );
  }

  /// Origine exacte de Keycloak (schéma, hôte, port).
  final Uri keycloakOrigin;

  /// Identifiant du client de cette tablette.
  final String clientId;

  /// Adresse de retour exacte : interceptée par l'app, jamais chargée.
  final Uri redirectUri;

  /// Point d'entrée de la demande d'autorisation.
  Uri get authorizationEndpoint =>
      keycloakOrigin.replace(path: '${realmPath}protocol/openid-connect/auth');

  @override
  String toString() => 'DriverAuthConfig()';
}
