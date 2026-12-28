import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app.dart';
import 'core/api_providers.dart';
import 'core/first_launch.dart';
import 'core/live_providers.dart';
import 'core/outbox_wiring.dart';
import 'data/local/local_databases.dart';
import 'features/alert/alert_host.dart';
import 'features/push/firebase_push_token_source.dart';
import 'features/push/push_registration.dart';
import 'features/push/push_token_source.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Base des fuseaux et formats français : l'heure de la position du chauffeur du suivi est
  // écrite en heure de Dakar, quel que soit le fuseau du téléphone (ADR 0015).
  await DakarTime.ensureInitialized();
  // Configuration lue avant runApp : https obligatoire hors debug, l'app refuse
  // de démarrer sans adresse valide (FIDJU_API_BASE_URL, FIDJU_KEYCLOAK_ISSUER).
  final ApiConfig api = ApiConfig.fromEnvironment();
  final KeycloakConfig keycloak = KeycloakConfig.fromEnvironment(
    clientId: passengerKeycloakClientId,
  );
  // Base locale ouverte avant runApp (ADR 0014, point 7). Si elle ne s'ouvre pas, l'app démarre
  // quand même, sans file : l'alerte garde son envoi direct. Rien n'est effacé ni journalisé.
  final LocalDatabases? databases = await tryOpenLocalDatabases();
  // Jeton push (L1-NOT-01) : source inactive sans les valeurs Firebase de la compilation.
  final PushTokenSource push = await createPushTokenSource();
  runApp(
    ProviderScope(
      overrides: [
        apiConfigProvider.overrideWithValue(api),
        keycloakConfigProvider.overrideWithValue(keycloak),
        ...passengerSessionAndFirstLaunchOverrides(),
        ...passengerLiveOverrides(),
        ...passengerOutboxOverrides(databases),
        ...pushOverrides(push),
      ],
      // La file se relance au démarrage, au retour du réseau et à la connexion ; le suivi de
      // l'alerte gardée la précède. Sans base ouverte, ni l'un ni l'autre.
      child: databases == null
          ? const PassagerApp()
          : const AlertHost(child: OutboxHost(child: PassagerApp())),
    ),
  );
}
