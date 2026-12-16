import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import '../../l10n/generated/app_localizations.dart';
import '../auth/configuration_error_app.dart';
import '../auth/driver_auth_config.dart';
import '../../core/secure_store.dart';
import 'commissioning_controller.dart';
import 'commissioning_screens.dart';
import 'commissioning_store.dart';
import 'recette_build.dart';
import 'recette_overrides.dart';
import 'tablet_key_source.dart';

/// Porte de la compilation de recette (ADR 0087) : tant que le téléphone n'est pas mis en
/// service, ou que sa clé a été remplacée et que le technicien ne l'a pas vu, elle montre les
/// écrans de mise en service ; ensuite elle construit l'app avec l'identifiant verrouillé.
///
/// Placée **au-dessus** du `ProviderScope` de l'app : la mise en service n'utilise pas Riverpod,
/// l'app n'a qu'un seul niveau de surcharges. Jamais créée hors recette : seule la racine d'un
/// plan `RecetteStartup` la construit.
class RecetteGate extends StatefulWidget {
  const RecetteGate({
    super.key,
    required this.buildConfig,
    required this.appBuilder,
    this.secureStore,
    this.keySource,
  });

  /// Origine de Keycloak et adresse de retour figées à la compilation.
  final RecetteBuildConfig buildConfig;

  /// L'app, construite une fois l'identifiant connu, avec les surcharges de la recette à
  /// ajouter à celles de l'app (mode recette, contrôle de la clé après la connexion).
  final Widget Function(DriverAuthConfig config, List<Override> recetteOverrides) appBuilder;

  /// Stockage sécurisé et clé du téléphone : ceux du système, remplacés dans les tests.
  final SecureKeyValueStore? secureStore;
  final TabletKeySource? keySource;

  @override
  State<RecetteGate> createState() => _RecetteGateState();
}

class _RecetteGateState extends State<RecetteGate> {
  late final CommissioningController _controller;

  @override
  void initState() {
    super.initState();
    _controller = CommissioningController(
      store: CommissioningStore(widget.secureStore ?? createChauffeurSecureStore()),
      keys: widget.keySource ?? const KeystoreTabletKeySource(),
      buildConfig: widget.buildConfig,
    );
    _controller.start();
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: _controller,
    builder: (BuildContext context, Widget? child) {
      final CommissioningState state = _controller.state;
      switch (state.phase) {
        case CommissioningPhase.ready:
          return widget.appBuilder(state.config!, recetteAppOverrides(_controller));
        case CommissioningPhase.unreadable:
          // Enregistrement illisible : jamais réécrit ; l'app ne démarre pas, sans valeur affichée.
          return const ConfigurationErrorApp();
        case CommissioningPhase.checking:
        case CommissioningPhase.entry:
        case CommissioningPhase.preparing:
        case CommissioningPhase.keyFailure:
        case CommissioningPhase.keyCreated:
        case CommissioningPhase.keyReplaced:
          return MaterialApp(
            // Une clé par étape : chaque écran repart d'un navigateur neuf, sans route résiduelle.
            key: ValueKey<CommissioningPhase>(state.phase),
            debugShowCheckedModeBanner: false,
            onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: _screenFor(state),
          );
      }
    },
  );

  Widget _screenFor(CommissioningState state) {
    switch (state.phase) {
      case CommissioningPhase.entry:
        return CommissioningEntryScreen(controller: _controller);
      case CommissioningPhase.preparing:
        return CommissioningPreparingScreen(clientId: state.clientId!);
      case CommissioningPhase.keyFailure:
        return CommissioningFailureScreen(controller: _controller);
      case CommissioningPhase.keyCreated:
      case CommissioningPhase.keyReplaced:
        return CommissioningKeyDetails(
          mode: state.phase == CommissioningPhase.keyCreated
              ? CommissioningKeyMode.created
              : CommissioningKeyMode.replaced,
          clientId: state.clientId!,
          publicKey: state.key!,
          onContinue: _controller.continueToLogin,
        );
      case CommissioningPhase.checking:
      case CommissioningPhase.ready:
      case CommissioningPhase.unreadable:
        // Attente neutre pendant la lecture : aucun contenu, aucune valeur.
        return const Scaffold(backgroundColor: FidjuColors.black, body: SizedBox.expand());
    }
  }
}
