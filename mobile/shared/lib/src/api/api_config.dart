import 'package:flutter/foundation.dart' show kDebugMode;

/// Erreur de configuration du client d'API : adresse absente ou non sécurisée
/// hors mode debug. Le message ne reprend pas l'adresse fournie.
class ApiConfigException implements Exception {
  const ApiConfigException(this.message);

  final String message;

  @override
  String toString() => 'ApiConfigException: $message';
}

/// Configuration du client d'API.
///
/// L'adresse de base vient de `--dart-define=FIDJU_API_BASE_URL=<adresse>` au
/// lancement ou à la compilation. Le code ne contient aucune adresse de
/// recette ni de production.
class ApiConfig {
  const ApiConfig({
    required this.baseUrl,
    this.requestTimeout = const Duration(seconds: 15),
    this.acceptLanguage = 'fr',
    this.debug = kDebugMode,
  });

  /// Adresse de développement : l'hôte de l'ordinateur vu depuis un émulateur
  /// Android (cœur lancé en local sur le port 8080). Utilisée seulement en mode
  /// debug, si `FIDJU_API_BASE_URL` n'est pas définie.
  static const String developmentEmulatorBaseUrl = 'http://10.0.2.2:8080';

  static const String _fromEnvironment = String.fromEnvironment('FIDJU_API_BASE_URL');

  /// Hôtes locaux vers lesquels le mode debug admet `http` (cœur lancé en local).
  static const Set<String> localHosts = <String>{'10.0.2.2', 'localhost', '127.0.0.1'};

  /// Lit `FIDJU_API_BASE_URL`.
  ///
  /// En mode debug, une adresse absente se replie sur [developmentEmulatorBaseUrl].
  /// Hors mode debug, une adresse absente ou qui n'est pas en `https` est
  /// refusée au démarrage par une [ApiConfigException] : aucun repli, aucun
  /// envoi de jeton en clair. [debug] et [baseUrl] sont injectables pour les tests.
  factory ApiConfig.fromEnvironment({
    Duration requestTimeout = const Duration(seconds: 15),
    bool debug = kDebugMode,
    String baseUrl = _fromEnvironment,
  }) {
    if (baseUrl.isEmpty) {
      if (!debug) {
        throw const ApiConfigException(
          'FIDJU_API_BASE_URL est absente : une version de publication exige une adresse https.',
        );
      }
      return ApiConfig(
        baseUrl: Uri.parse(developmentEmulatorBaseUrl),
        requestTimeout: requestTimeout,
        debug: debug,
      );
    }
    final Uri? uri = Uri.tryParse(baseUrl);
    if (uri == null || !uri.hasAuthority || uri.host.isEmpty) {
      throw const ApiConfigException('FIDJU_API_BASE_URL n\'est pas une adresse valide.');
    }
    final ApiConfig config = ApiConfig(baseUrl: uri, requestTimeout: requestTimeout, debug: debug);
    if (!config.allowsCredentials) {
      throw const ApiConfigException(
        'FIDJU_API_BASE_URL doit être en https (http est admis seulement en mode debug vers un hôte local).',
      );
    }
    return config;
  }

  /// Vrai si l'adresse permet d'envoyer un jeton : `https`, ou, en mode debug
  /// seulement, `http` vers un hôte de [localHosts].
  bool get allowsCredentials =>
      baseUrl.scheme == 'https' ||
      (debug && baseUrl.scheme == 'http' && localHosts.contains(baseUrl.host));

  /// Mode debug : seul à admettre `http` vers un hôte local.
  final bool debug;

  /// Adresse du cœur, sans barre oblique finale ni chemin d'opération.
  final Uri baseUrl;

  /// Délai maximal d'une requête, de l'envoi à la réponse complète.
  final Duration requestTimeout;

  /// Langue des réponses. Français seul (ADR 0057) : la valeur `wo` du contrat
  /// est réservée et n'est jamais envoyée par les apps.
  final String acceptLanguage;
}
