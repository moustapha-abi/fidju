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
  });

  /// Adresse de développement : l'hôte de l'ordinateur vu depuis un émulateur
  /// Android (cœur lancé en local sur le port 8080). Utilisée seulement si
  /// `FIDJU_API_BASE_URL` n'est pas définie.
  static const String developmentEmulatorBaseUrl = 'http://10.0.2.2:8080';

  static const String _fromEnvironment = String.fromEnvironment('FIDJU_API_BASE_URL');

  /// Lit `FIDJU_API_BASE_URL`, avec repli sur [developmentEmulatorBaseUrl].
  factory ApiConfig.fromEnvironment({Duration requestTimeout = const Duration(seconds: 15)}) =>
      ApiConfig(
        baseUrl: Uri.parse(
          _fromEnvironment.isEmpty ? developmentEmulatorBaseUrl : _fromEnvironment,
        ),
        requestTimeout: requestTimeout,
      );

  /// Adresse du cœur, sans barre oblique finale ni chemin d'opération.
  final Uri baseUrl;

  /// Délai maximal d'une requête, de l'envoi à la réponse complète.
  final Duration requestTimeout;

  /// Langue des réponses. Français seul (ADR 0057) : la valeur `wo` du contrat
  /// est réservée et n'est jamais envoyée par les apps.
  final String acceptLanguage;
}
