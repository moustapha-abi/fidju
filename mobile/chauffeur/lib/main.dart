import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app.dart';
import 'features/auth/auth_providers.dart';
import 'features/auth/configuration_error_app.dart';
import 'features/auth/driver_auth_config.dart';
import 'features/tracking/tracking_providers.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Le téléphone est fixé au tricycle, en portrait (ADR 0056). Le mode kiosque
  // relève d'une autre story du lot 1.
  await SystemChrome.setPreferredOrientations(const <DeviceOrientation>[
    DeviceOrientation.portraitUp,
  ]);
  await DakarTime.ensureInitialized();
  // Lue avant runApp : une valeur absente ou invalide empêche toute connexion.
  final DriverAuthConfig authConfig;
  try {
    authConfig = DriverAuthConfig.fromEnvironment();
  } on DriverAuthConfigException {
    // Pas de connexion possible : un écran explicite plutôt qu'une fermeture en boucle.
    runApp(const ConfigurationErrorApp());
    return;
  }
  runApp(
    ProviderScope(
      overrides: [
        driverAuthConfigProvider.overrideWithValue(authConfig),
        userScopeListenersProvider.overrideWith(
          (Ref ref) => ref.watch(chauffeurUserScopeListeners),
        ),
      ],
      // Suivi des positions pendant le service (L1-TRK-01) : sans paramètres fournis par
      // l'app (mission 6), il reste à l'arrêt.
      child: const TrackingHost(child: ChauffeurApp()),
    ),
  );
}
