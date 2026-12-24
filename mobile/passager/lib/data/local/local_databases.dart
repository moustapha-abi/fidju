import 'dart:io';

import 'package:drift/native.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import 'backup_exclusion.dart';

/// Sous-dossier du dossier de support de l'app qui contient la base. Les règles de
/// sauvegarde Android excluent tout le dossier de fichiers ; côté iOS, le dossier et le
/// fichier sont marqués « exclus de la sauvegarde » à l'ouverture.
const String localDatabaseDirectoryName = 'fidju_db';

/// Fichier de la file des actions (`OutboxDatabase` de `fidju_shared`).
const String outboxDatabaseFileName = 'fidju_outbox.db';

/// Fichiers annexes que SQLite peut créer à côté de la base.
const List<String> databaseSidecarSuffixes = <String>['-wal', '-shm', '-journal'];

/// Base locale de l'app passager (ADR 0014, point 7) : la file des actions, dans un
/// fichier SQLite NON chiffré au pilote. Le jeton de session reste dans le Keystore ou le
/// Keychain (`flutter_secure_storage`), jamais dans cette base ; la file ne garde ni
/// `Authorization`, ni jeton, ni code SMS.
class LocalDatabases {
  LocalDatabases._(this.outbox, this._directory, this._exclusion);

  final OutboxDatabase outbox;
  final Directory _directory;
  final BackupExclusion _exclusion;

  /// Dossier de la base dans le dossier de support de l'app.
  static Future<Directory> defaultDirectory() async {
    final Directory support = await getApplicationSupportDirectory();
    return Directory(p.join(support.path, localDatabaseDirectoryName));
  }

  static File _outboxFile(Directory directory) => File(p.join(directory.path, outboxDatabaseFileName));

  /// Ouvre la base de [directory] (créée au premier lancement) puis l'exclut des
  /// sauvegardes. Si l'exclusion échoue, la base est refermée et
  /// [BackupExclusionException] est levée : rien ne reste ouvert sans l'exclusion.
  /// Aucune donnée n'est supprimée.
  static Future<LocalDatabases> open({required Directory directory, BackupExclusion? backupExclusion}) async {
    final BackupExclusion exclusion = backupExclusion ?? PlatformBackupExclusion();
    await directory.create(recursive: true);
    final OutboxDatabase outbox = OutboxDatabase(NativeDatabase(_outboxFile(directory)));
    final LocalDatabases databases = LocalDatabases._(outbox, directory, exclusion);
    try {
      // Ouverture immédiate : le fichier existe avant de demander son exclusion.
      await outbox.customSelect('SELECT 1').get();
      await databases.excludeFromBackup();
    } on Object {
      await _closeQuietly(outbox);
      rethrow;
    }
    return databases;
  }

  /// Marque le dossier, le fichier de base et ceux de ses fichiers annexes qui existent
  /// comme exclus de la sauvegarde (iOS). Les fichiers annexes créés plus tard par SQLite
  /// vivent dans le dossier exclu ; cette méthode peut être rappelée pour les marquer.
  Future<void> excludeFromBackup() async {
    final File file = _outboxFile(_directory);
    if (!await _exclusion.exclude(_directory.path) || !await _exclusion.exclude(file.path)) {
      throw const BackupExclusionException();
    }
    for (final String suffix in databaseSidecarSuffixes) {
      final String sidecar = '${file.path}$suffix';
      if (File(sidecar).existsSync()) {
        await _exclusion.exclude(sidecar);
      }
    }
  }

  /// Ferme une base dont l'ouverture a échoué, sans masquer l'erreur d'origine.
  static Future<void> _closeQuietly(OutboxDatabase database) async {
    try {
      await database.close();
    } on Object {
      // L'erreur d'ouverture est celle qui compte.
    }
  }

  Future<void> close() => outbox.close();
}

/// Ouvre la base du dossier de l'app (`LocalDatabases.open`). Remplaçable en test.
typedef LocalDatabasesOpener = Future<LocalDatabases> Function();

/// Ouverture réelle, dans le dossier de support de l'app.
Future<LocalDatabases> openLocalDatabases() async =>
    LocalDatabases.open(directory: await LocalDatabases.defaultDirectory());

/// Ouverture au démarrage : `null` si elle échoue, quelle que soit l'erreur (dossier
/// inaccessible, base illisible, exclusion de sauvegarde refusée). L'app démarre alors sans
/// file locale. L'erreur n'est ni gardée ni journalisée (elle pourrait citer un chemin) et
/// rien n'est effacé.
Future<LocalDatabases?> tryOpenLocalDatabases([LocalDatabasesOpener open = openLocalDatabases]) async {
  try {
    return await open();
  } on Object {
    return null;
  }
}

/// Base locale ouverte. `main()` l'ouvre avant `runApp` ([tryOpenLocalDatabases]) et la
/// fournit par [localDatabasesOverrides] ; tant qu'elle ne l'est pas, la lecture lève.
final Provider<LocalDatabases> localDatabasesProvider = Provider<LocalDatabases>(
  (Ref ref) => throw UnimplementedError('localDatabasesProvider doit être fourni par l\'app'),
);

/// Remplacements de providers à passer au `ProviderScope` : `outboxDatabaseProvider`
/// vient de la base ouverte de [databases].
List<Override> localDatabasesOverrides(LocalDatabases databases) => <Override>[
  localDatabasesProvider.overrideWithValue(databases),
  outboxDatabaseProvider.overrideWith((Ref ref) => ref.watch(localDatabasesProvider).outbox),
];
