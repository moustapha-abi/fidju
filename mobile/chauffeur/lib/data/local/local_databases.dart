import 'dart:io';

import 'package:drift/drift.dart' show GeneratedDatabase;
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../../features/tracking/position_store.dart';
import 'database_key.dart';
import 'encrypted_database.dart';

/// Sous-dossier du dossier de fichiers de l'app qui contient les bases. Les règles de
/// sauvegarde Android excluent ce dossier (mobile/scripts/appliquer-reglages-plateforme.sh).
const String localDatabaseDirectoryName = 'fidju_db';

/// Fichiers des deux bases : elles ont chacune leur version de schéma, donc chacune son
/// fichier ; elles partagent la même clé.
const String outboxDatabaseFileName = 'fidju_outbox.db';
const String positionsDatabaseFileName = 'fidju_positions.db';

/// Bases locales chiffrées du téléphone chauffeur : file des actions et file des positions
/// (ADR 0014, point 7).
class LocalDatabases {
  LocalDatabases._(this.outbox, this.positions);

  final OutboxDatabase outbox;
  final PositionDatabase positions;

  /// Dossier des bases dans le dossier de fichiers de l'app (hors sauvegarde Android).
  static Future<Directory> defaultDirectory() async {
    final Directory support = await getApplicationSupportDirectory();
    return Directory(p.join(support.path, localDatabaseDirectoryName));
  }

  static File _outboxFile(Directory directory) => File(p.join(directory.path, outboxDatabaseFileName));
  static File _positionsFile(Directory directory) => File(p.join(directory.path, positionsDatabaseFileName));

  /// Ouvre les deux bases chiffrées de [directory] avec la clé de [keyStore] (créée au
  /// premier lancement seulement). Lève [DatabaseKeyException] si la clé manque alors que
  /// des bases existent ou si elle est illisible, et [EncryptedDatabaseException] si la
  /// bibliothèque ne chiffre pas ou si la clé ne convient pas : dans tous les cas, rien
  /// n'est ouvert en clair et aucune donnée n'est supprimée ni écrasée.
  static Future<LocalDatabases> open({
    required Directory directory,
    required SecureKeyValueStore keyStore,
    DatabaseKeyManager? keyManager,
  }) async {
    await directory.create(recursive: true);
    final File outboxFile = _outboxFile(directory);
    final File positionsFile = _positionsFile(directory);
    final bool dataExists = outboxFile.existsSync() || positionsFile.existsSync();
    final String key = await (keyManager ?? DatabaseKeyManager(keyStore)).obtain(encryptedDataExists: dataExists);
    // La construction est paresseuse : le fichier s'ouvre à la première requête.
    final OutboxDatabase outbox = OutboxDatabase(openEncryptedExecutor(outboxFile, key));
    final PositionDatabase positions = PositionDatabase(openEncryptedExecutor(positionsFile, key));
    try {
      // Ouverture immédiate : une clé qui ne convient pas échoue ici, pas plus tard.
      await outbox.customSelect('SELECT 1').get();
      await positions.customSelect('SELECT 1').get();
    } on Object catch (error, stack) {
      await _closeQuietly(outbox);
      await _closeQuietly(positions);
      // Toujours l'erreur d'origine (clé, chiffrement), jamais son enveloppe drift.
      Error.throwWithStackTrace(unwrapOpenError(error), stack);
    }
    return LocalDatabases._(outbox, positions);
  }

  /// Ferme une base dont l'ouverture a échoué, sans masquer l'erreur d'origine.
  static Future<void> _closeQuietly(GeneratedDatabase database) async {
    try {
      await database.close();
    } on Object {
      // L'erreur d'ouverture est celle qui compte.
    }
  }

  bool _closed = false;

  /// Vrai une fois [close] appelée.
  bool get isClosed => _closed;

  /// Ferme les deux bases. Sans effet si elles sont déjà fermées.
  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    await outbox.close();
    await positions.close();
  }

  /// Remise à zéro volontaire : supprime les bases et la clé. Les actions et positions
  /// pas encore envoyées sont perdues ; l'app ne l'appelle qu'après une décision
  /// explicite (jamais en cas d'erreur d'ouverture).
  static Future<void> reset({required Directory directory, required SecureKeyValueStore keyStore}) async {
    for (final File file in <File>[_outboxFile(directory), _positionsFile(directory)]) {
      for (final String suffix in <String>['', '-wal', '-shm', '-journal']) {
        final File target = File('${file.path}$suffix');
        if (target.existsSync()) {
          await target.delete();
        }
      }
    }
    await DatabaseKeyManager(keyStore).forget();
  }
}

/// Bases locales ouvertes. L'app les ouvre avant `runApp` (`LocalDatabases.open`) et les
/// fournit par [localDatabasesOverrides] ; tant qu'elles ne le sont pas, la lecture lève.
final Provider<LocalDatabases> localDatabasesProvider = Provider<LocalDatabases>(
  (Ref ref) => throw UnimplementedError('localDatabasesProvider doit être fourni par l\'app'),
);

/// Remplacements de providers à passer au `ProviderScope` : la base de la file des
/// actions (`outboxDatabaseProvider`) et celle des positions
/// (`positionStoreProvider`) viennent des bases chiffrées de [databases].
List<Override> localDatabasesOverrides(LocalDatabases databases) => <Override>[
  localDatabasesProvider.overrideWithValue(databases),
  outboxDatabaseProvider.overrideWith((Ref ref) => ref.watch(localDatabasesProvider).outbox),
  positionStoreProvider.overrideWith((Ref ref) => DriftPositionStore(ref.watch(localDatabasesProvider).positions)),
];
