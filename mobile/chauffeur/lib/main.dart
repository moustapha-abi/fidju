import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app.dart';
import 'features/auth/auth_providers.dart';
import 'features/auth/driver_auth_config.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Le téléphone est fixé au tricycle, en portrait (ADR 0056). Le mode kiosque
  // relève d'une autre story du lot 1.
  await SystemChrome.setPreferredOrientations(const <DeviceOrientation>[
    DeviceOrientation.portraitUp,
  ]);
  await DakarTime.ensureInitialized();
  // Lue avant runApp : une valeur absente ou invalide arrête l'app au démarrage.
  final DriverAuthConfig authConfig = DriverAuthConfig.fromEnvironment();
  runApp(
    ProviderScope(
      overrides: [
        driverAuthConfigProvider.overrideWithValue(authConfig),
        userScopeListenersProvider.overrideWith(
          (Ref ref) => ref.watch(chauffeurUserScopeListeners),
        ),
      ],
      child: const ChauffeurApp(),
    ),
  );
}
