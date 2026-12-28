import 'dart:async';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../core/secure_store.dart';
import '../../data/local/local_databases.dart';
import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';

/// Ouvre les bases chiffrées. Remplaçable en test.
typedef LocalDatabasesOpener = Future<LocalDatabases> Function();

/// Ouverture réelle : dossier de l'app, clé de l'Android Keystore (créée au premier
/// lancement seulement). Voir [LocalDatabases.open] : rien n'est effacé ni ouvert en clair.
Future<LocalDatabases> openLocalDatabases({SecureKeyValueStore? keyStore, Directory? directory}) async =>
    LocalDatabases.open(
      directory: directory ?? await LocalDatabases.defaultDirectory(),
      keyStore: keyStore ?? createChauffeurSecureStore(),
    );

/// Première ouverture, avant `runApp` : `null` si elle échoue, quelle que soit l'erreur
/// (clé absente, Keystore illisible, base illisible, dossier inaccessible). L'erreur n'est ni
/// gardée ni journalisée : elle pourrait citer un chemin.
Future<LocalDatabases?> tryOpenLocalDatabases(LocalDatabasesOpener open) async {
  try {
    return await open();
  } on Object {
    return null;
  }
}

/// Construit l'app une fois les bases ouvertes.
typedef LocalDatabasesBuilder = Widget Function(BuildContext context, LocalDatabases databases);

/// Porte de l'app : tant que les bases ne sont pas ouvertes, l'écran d'échec
/// ([LocalDatabaseErrorApp]) prend toute la place, avec « Réessayer ».
///
/// [opened] est le résultat de la première ouverture, faite avant `runApp`. « Réessayer »
/// ouvre de nouveau sans redémarrer l'app, une seule ouverture à la fois (un deuxième
/// toucher pendant l'ouverture est sans effet). Rien n'est jamais effacé ici : ni bases, ni
/// clé (`LocalDatabases.reset` n'est pas appelé), et aucun mode sans file n'existe.
///
/// Les bases ouvertes sont fermées quand la porte quitte l'arbre.
class LocalDatabaseGate extends StatefulWidget {
  const LocalDatabaseGate({super.key, required this.open, required this.opened, required this.builder});

  final LocalDatabasesOpener open;
  final LocalDatabases? opened;
  final LocalDatabasesBuilder builder;

  @override
  State<LocalDatabaseGate> createState() => _LocalDatabaseGateState();
}

class _LocalDatabaseGateState extends State<LocalDatabaseGate> {
  LocalDatabases? _databases;
  Widget? _app;
  bool _opening = false;
  bool _failedAgain = false;

  @override
  void initState() {
    super.initState();
    _databases = widget.opened;
  }

  @override
  void dispose() {
    final LocalDatabases? databases = _databases;
    _databases = null;
    if (databases != null) unawaited(_closeQuietly(databases));
    super.dispose();
  }

  Future<void> _retry() async {
    if (_opening || _databases != null) return;
    setState(() {
      _opening = true;
    });
    LocalDatabases? opened;
    try {
      opened = await widget.open();
    } on Object {
      opened = null;
    }
    if (!mounted) {
      if (opened != null) await _closeQuietly(opened);
      return;
    }
    setState(() {
      _opening = false;
      _databases = opened;
      _failedAgain = opened == null;
    });
  }

  @override
  Widget build(BuildContext context) {
    final LocalDatabases? databases = _databases;
    if (databases == null) {
      return LocalDatabaseErrorApp(retrying: _opening, failedAgain: _failedAgain, onRetry: _retry);
    }
    // Construite une fois : les surcharges du `ProviderScope` ne changent pas en route.
    return _app ??= widget.builder(context, databases);
  }
}

Future<void> _closeQuietly(LocalDatabases databases) async {
  try {
    await databases.close();
  } on Object {
    // Rien à faire de plus : l'app s'arrête.
  }
}

/// Écran plein de l'échec d'ouverture des bases : ce qui se passe, ce que le chauffeur fait
/// (« Réessayer », puis prévenir le gestionnaire de flotte) et ce qu'il ne fait pas
/// (effacer les données de l'application). Il ne dit pas que rien n'est perdu : on ne le sait pas.
/// Aucun chemin, aucune clé, aucun code d'erreur n'y figure.
class LocalDatabaseErrorApp extends StatelessWidget {
  const LocalDatabaseErrorApp({
    super.key,
    required this.retrying,
    required this.failedAgain,
    required this.onRetry,
  });

  /// Nouvelle ouverture en cours : le bouton est inactif.
  final bool retrying;

  /// Au moins une nouvelle ouverture a déjà échoué.
  final bool failedAgain;

  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) => MaterialApp(
    debugShowCheckedModeBanner: false,
    onGenerateTitle: (BuildContext context) => AppLocalizations.of(context).appTitle,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: Builder(
      builder: (BuildContext context) {
        final AppLocalizations l10n = AppLocalizations.of(context);
        return ServiceScaffold(
          body: ServiceNotice(
            icon: Icons.error_outline,
            iconColor: FidjuColors.red,
            title: l10n.localDatabaseErrorTitle,
            // Pendant un nouvel essai, le texte de base : « Toujours impossible » ne reste pas
            // affiché pendant que l'app réessaie. Le résultat est annoncé quand il arrive.
            text: failedAgain && !retrying ? l10n.localDatabaseErrorAgainText : l10n.localDatabaseErrorText,
            announceText: true,
            extra: l10n.localDatabaseErrorAdvice,
          ),
          actions: <Widget>[
            ServiceButton(
              label: retrying ? l10n.localDatabaseRetrying : l10n.localDatabaseRetry,
              icon: Icons.refresh,
              busy: retrying,
              onPressed: retrying ? null : onRetry,
            ),
          ],
        );
      },
    ),
  );
}
