import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import 'app.dart';
import 'core/app_overrides.dart';
import 'core/outbox_wiring.dart';
import 'data/local/local_databases.dart';
import 'features/alert/alert_host.dart';
import 'features/auth/configuration_error_app.dart';
import 'features/auth/driver_auth_config.dart';
import 'features/commissioning/recette_build.dart';
import 'features/commissioning/startup_root.dart';
import 'features/service/keep_screen_on.dart';
import 'features/startup/local_database_gate.dart';
import 'features/tracking/driver_position_config.dart';
import 'features/tracking/tracking_providers.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Le téléphone est fixé au tricycle, en portrait (ADR 0056). Le mode kiosque
  // relève d'une autre story du lot 1.
  await SystemChrome.setPreferredOrientations(const <DeviceOrientation>[
    DeviceOrientation.portraitUp,
  ]);
  await DakarTime.ensureInitialized();
  // Lues avant runApp : une valeur absente ou invalide empêche toute connexion.
  final StartupPlan plan = planStartup(
    recetteEnabled: RecetteBuild.enabled,
    origin: DriverAuthConfig.buildOrigin,
    clientId: DriverAuthConfig.buildClientId,
    redirectUri: DriverAuthConfig.buildRedirectUri,
  );
  // Même traitement pour l'adresse du cœur (https exigé hors debug).
  final ApiConfig apiConfig;
  try {
    apiConfig = ApiConfig.fromEnvironment();
  } on ApiConfigException {
    runApp(const ConfigurationErrorApp());
    return;
  }
  if (plan is InvalidStartup) {
    // Pas de connexion possible : un écran explicite plutôt qu'une fermeture en boucle.
    runApp(const ConfigurationErrorApp());
    return;
  }
  // Positions : éteintes sans le réglage de compilation, ou s'il est illisible, nul ou négatif.
  final DriverPositionConfig positionConfig = DriverPositionConfig.fromEnvironment();
  // Bases chiffrées ouvertes avant `runApp` : la file locale est fournie à tous les écrans.
  // Si l'ouverture échoue, la porte affiche l'écran d'échec et propose de réessayer ; rien
  // n'est effacé, ouvert en clair ni contourné.
  final LocalDatabases? firstOpening = await tryOpenLocalDatabases(openLocalDatabases);
  Widget app(DriverAuthConfig authConfig, List<Override> recetteOverrides) => LocalDatabaseGate(
    open: openLocalDatabases,
    opened: firstOpening,
    builder: (BuildContext context, LocalDatabases opened) => ProviderScope(
      overrides: chauffeurAppOverrides(
        authConfig: authConfig,
        apiConfig: apiConfig,
        databases: opened,
        positionConfig: positionConfig,
        // Vides hors recette ; en recette : mode recette et contrôle de la clé (ADR 0087).
        extraOverrides: recetteOverrides,
      ),
      // La file locale se relance au démarrage, au retour du réseau et à la connexion.
      // L'écran reste allumé pendant le service (`KeepScreenOnHost`).
      // Suivi des positions (L1-TRK-01) : sans le réglage de compilation, le suivi reste à
      // l'arrêt (aucune position mesurée ni envoyée, aucune autorisation demandée).
      child: const KeepScreenOnHost(
        child: TrackingHost(child: AlertHost(child: OutboxHost(child: ChauffeurApp()))),
      ),
    ),
  );
  runApp(chauffeurRoot(plan: plan, app: app));
}
