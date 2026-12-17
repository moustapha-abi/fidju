import '../auth/driver_auth_config.dart';

/// Interrupteur de compilation de l'écran de mise en service (ADR 0087).
///
/// Faux par défaut : l'écran, la porte « Identifiant et clé » et la route de l'écran
/// de la clé n'existent que dans une compilation lancée avec
/// `--dart-define=FIDJU_RECETTE_MISE_EN_SERVICE=true` (APK de recette, job
/// `apk-recette`). Aucune compilation des chauffeurs ne passe ce réglage.
abstract final class RecetteBuild {
  static const bool enabled = bool.fromEnvironment('FIDJU_RECETTE_MISE_EN_SERVICE');
}

/// Valeurs figées à la compilation d'une compilation de recette : l'origine de
/// Keycloak et l'adresse de retour. Elles ne se saisissent jamais sur le téléphone
/// (ADR 0087, garantie « adresses figées »). L'identifiant du client vient de la mise
/// en service : [withClientId].
class RecetteBuildConfig {
  const RecetteBuildConfig._(this._origin, this._redirectUri);

  final Uri _origin;
  final Uri _redirectUri;

  /// Valide les deux valeurs (mêmes règles que [DriverAuthConfig.parse]).
  factory RecetteBuildConfig.parse({required String origin, required String redirectUri}) {
    final (Uri validOrigin, Uri validRedirect) = DriverAuthConfig.validateOriginAndRedirect(
      origin: origin,
      redirectUri: redirectUri,
    );
    return RecetteBuildConfig._(validOrigin, validRedirect);
  }

  /// Configuration de connexion du téléphone mis en service. [DriverAuthConfigException]
  /// si [clientId] n'est pas de la forme `fidju-tablette-<UUID>`.
  DriverAuthConfig withClientId(String clientId) => DriverAuthConfig.parse(
    origin: _origin.toString(),
    clientId: clientId,
    redirectUri: _redirectUri.toString(),
  );

  @override
  String toString() => 'RecetteBuildConfig()';
}

/// Façon de démarrer, décidée avant `runApp`.
sealed class StartupPlan {
  const StartupPlan();
}

/// Démarrage habituel : les trois valeurs sont fixées à la compilation.
class StandardStartup extends StartupPlan {
  const StandardStartup(this.config);
  final DriverAuthConfig config;
}

/// Compilation de recette : l'identifiant du client vient de la mise en service.
class RecetteStartup extends StartupPlan {
  const RecetteStartup(this.config);
  final RecetteBuildConfig config;
}

/// Configuration absente ou invalide : l'app affiche `ConfigurationErrorApp`.
class InvalidStartup extends StartupPlan {
  const InvalidStartup();
}

/// Choisit le démarrage d'après les valeurs de compilation.
///
/// - Hors recette ([recetteEnabled] faux) : comme avant, les trois valeurs sont
///   exigées ; sans identifiant de client, le plan est [InvalidStartup]. L'écran de
///   mise en service n'est jamais proposé.
/// - En recette : origine et adresse de retour valides, et **aucun identifiant fixé à la
///   compilation** (une valeur d'appareil n'a rien à faire dans l'APK, ADR 0087) ;
///   sinon [InvalidStartup].
StartupPlan planStartup({
  required bool recetteEnabled,
  required String origin,
  required String clientId,
  required String redirectUri,
}) {
  try {
    if (!recetteEnabled) {
      return StandardStartup(DriverAuthConfig.parse(origin: origin, clientId: clientId, redirectUri: redirectUri));
    }
    if (clientId.isNotEmpty) return const InvalidStartup();
    return RecetteStartup(RecetteBuildConfig.parse(origin: origin, redirectUri: redirectUri));
  } on DriverAuthConfigException {
    return const InvalidStartup();
  }
}
