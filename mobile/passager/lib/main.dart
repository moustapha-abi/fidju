import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app.dart';
import 'core/api_providers.dart';
import 'core/first_launch.dart';
import 'core/live_providers.dart';

Future<void> main() async {
  // Base des fuseaux et formats français : l'heure de la position du chauffeur du suivi est
  // écrite en heure de Dakar, quel que soit le fuseau du téléphone (ADR 0015).
  await DakarTime.ensureInitialized();
  // Configuration lue avant runApp : https obligatoire hors debug, l'app refuse
  // de démarrer sans adresse valide (FIDJU_API_BASE_URL, FIDJU_KEYCLOAK_ISSUER).
  final ApiConfig api = ApiConfig.fromEnvironment();
  final KeycloakConfig keycloak = KeycloakConfig.fromEnvironment(
    clientId: passengerKeycloakClientId,
  );
  runApp(
    ProviderScope(
      overrides: [
        apiConfigProvider.overrideWithValue(api),
        keycloakConfigProvider.overrideWithValue(keycloak),
        ...passengerSessionAndFirstLaunchOverrides(),
        ...passengerLiveOverrides(),
      ],
      child: const PassagerApp(),
    ),
  );
}
