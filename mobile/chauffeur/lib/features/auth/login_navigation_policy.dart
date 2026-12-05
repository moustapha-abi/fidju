import 'driver_auth_config.dart';

/// Décision de l'app pour une navigation du document principal de la vue web.
enum MainFrameDecision {
  /// Navigation admise : origine exacte de Keycloak, sous le chemin du royaume.
  allow,

  /// Adresse de retour : interceptée par l'app, jamais chargée.
  returnAddress,

  /// Tout le reste : refusé, aucune activité externe lancée.
  deny,
}

/// Liste blanche de la vue web de connexion (ADR 0055, décision 3, règles c et d).
class LoginNavigationPolicy {
  const LoginNavigationPolicy(this.config);

  final DriverAuthConfig config;

  /// Navigation du document principal. Les nouvelles fenêtres et les cadres
  /// intégrés ne passent pas par ici : ils sont refusés (`isMainFrame` faux).
  MainFrameDecision decideMainFrame(Uri url) {
    if (isReturnAddress(url)) return MainFrameDecision.returnAddress;
    if (_sameOrigin(url) && _pathUnder(url, DriverAuthConfig.realmPath)) return MainFrameDecision.allow;
    return MainFrameDecision.deny;
  }

  /// Sous-ressource (feuille de style, police, image du thème) : même origine,
  /// sous `/auth/realms/fidju/` ou `/auth/resources/`.
  ///
  /// `webview_flutter` n'expose pas le filtrage des sous-ressources : cette règle
  /// est appliquée côté serveur par l'en-tête `Content-Security-Policy` du royaume
  /// (issue #294). Elle est testée ici pour fixer la liste blanche attendue.
  bool allowsSubresource(Uri url) =>
      _sameOrigin(url) &&
      (_pathUnder(url, DriverAuthConfig.realmPath) || _pathUnder(url, DriverAuthConfig.resourcesPath));

  /// Vrai si [url] est l'adresse de retour exacte, paramètres exclus.
  bool isReturnAddress(Uri url) {
    final Uri expected = config.redirectUri;
    return url.scheme.toLowerCase() == expected.scheme.toLowerCase() &&
        url.host.toLowerCase() == expected.host.toLowerCase() &&
        url.hasPort == expected.hasPort &&
        (!url.hasPort || url.port == expected.port) &&
        url.userInfo.isEmpty &&
        url.path == expected.path;
  }

  bool _sameOrigin(Uri url) {
    final Uri origin = config.keycloakOrigin;
    return url.scheme == 'https' &&
        url.host.toLowerCase() == origin.host.toLowerCase() &&
        url.port == origin.port &&
        url.userInfo.isEmpty;
  }

  bool _pathUnder(Uri url, String prefix) {
    final String raw = url.path.toLowerCase();
    // Aucun détour par des points ou des barres codés.
    if (raw.contains('%2e') || raw.contains('%2f') || raw.contains('%5c') || raw.contains('\\')) {
      return false;
    }
    return url.normalizePath().path.startsWith(prefix);
  }
}
