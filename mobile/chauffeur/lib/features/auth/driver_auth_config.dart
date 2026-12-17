import 'tablet_client_id.dart';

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

  /// Valeurs fournies à la compilation (`--dart-define`), lues telles quelles.
  static const String buildOrigin = String.fromEnvironment('FIDJU_DRIVER_KEYCLOAK_ORIGIN');
  static const String buildClientId = String.fromEnvironment('FIDJU_DRIVER_CLIENT_ID');
  static const String buildRedirectUri = String.fromEnvironment('FIDJU_DRIVER_REDIRECT_URI');

  /// Lit les valeurs fournies à la compilation. À appeler dans `main()`, avant
  /// `runApp` : une valeur absente ou invalide arrête l'app au démarrage.
  factory DriverAuthConfig.fromEnvironment() =>
      DriverAuthConfig.parse(origin: buildOrigin, clientId: buildClientId, redirectUri: buildRedirectUri);

  /// Valide les trois valeurs.
  ///
  /// - [origin] : origine exacte de Keycloak, en `https`, sans chemin ni paramètre ;
  /// - [clientId] : identifiant du client de cette tablette, de la forme exacte
  ///   `fidju-tablette-<UUID>` (ADR 0087) ;
  /// - [redirectUri] : adresse de retour exacte déclarée sur ce client, sans
  ///   paramètre ni fragment.
  factory DriverAuthConfig.parse({
    required String origin,
    required String clientId,
    required String redirectUri,
  }) {
    final (Uri keycloakOrigin, Uri redirect) = validateOriginAndRedirect(origin: origin, redirectUri: redirectUri);
    // Le message ne reprend pas la valeur : c'est l'identifiant d'un appareil.
    if (!isTabletClientId(clientId)) {
      throw const DriverAuthConfigException(
        'L\'identifiant du client de la tablette doit être de la forme fidju-tablette-<UUID>.',
      );
    }
    return DriverAuthConfig._(keycloakOrigin: keycloakOrigin, clientId: clientId, redirectUri: redirect);
  }

  /// Valide l'origine de Keycloak et l'adresse de retour, sans identifiant de client :
  /// la compilation de recette fige ces deux valeurs, l'identifiant venant de la mise en
  /// service (ADR 0087). Mêmes règles que [DriverAuthConfig.parse].
  static (Uri, Uri) validateOriginAndRedirect({required String origin, required String redirectUri}) {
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
    return (Uri(scheme: 'https', host: originUri.host, port: originUri.hasPort ? originUri.port : null), redirect);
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
