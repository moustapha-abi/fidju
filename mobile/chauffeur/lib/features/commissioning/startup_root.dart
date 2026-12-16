import 'package:fidju_shared/fidju_shared.dart' show SecureKeyValueStore;
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import '../auth/configuration_error_app.dart';
import '../auth/driver_auth_config.dart';
import '../../core/secure_store.dart';
import 'recette_build.dart';
import 'recette_gate.dart';
import 'tablet_key_source.dart';

/// Racine de l'app selon le plan de démarrage (testable sans `main()`).
///
/// - [StandardStartup] : l'app avec la configuration fixée à la compilation ;
/// - [RecetteStartup] : la porte de mise en service, puis l'app avec l'identifiant verrouillé ;
/// - [InvalidStartup] : `ConfigurationErrorApp`. C'est le cas, hors recette, de l'app sans
///   identifiant de client : l'écran de mise en service n'existe pas dans cette compilation.
///
/// [app] reçoit la configuration et les surcharges de la recette (vides hors recette).
/// [secureStore] et [keySource] ne servent qu'en recette (doublures de test).
Widget chauffeurRoot({
  required StartupPlan plan,
  required Widget Function(DriverAuthConfig config, List<Override> recetteOverrides) app,
  SecureKeyValueStore? secureStore,
  TabletKeySource? keySource,
}) => switch (plan) {
  StandardStartup(:final DriverAuthConfig config) => app(config, const <Override>[]),
  RecetteStartup(:final RecetteBuildConfig config) => RecetteGate(
    buildConfig: config,
    appBuilder: app,
    secureStore: secureStore,
    keySource: keySource,
  ),
  InvalidStartup() => const ConfigurationErrorApp(),
};
