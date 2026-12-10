import 'dart:io';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:passager/data/local/backup_exclusion.dart';
import 'package:passager/data/local/local_databases.dart';

/// Enregistre les chemins dont l'exclusion est demandée.
class _RecordingExclusion implements BackupExclusion {
  _RecordingExclusion({this.failing = false});

  final bool failing;
  final List<String> paths = <String>[];

  @override
  Future<bool> exclude(String path) async {
    paths.add(path);
    if (failing) {
      throw const BackupExclusionException();
    }
    return File(path).existsSync() || Directory(path).existsSync();
  }
}

void main() {
  late Directory temp;
  late Directory directory;

  setUp(() {
    temp = Directory.systemTemp.createTempSync('fidju_passager_db');
    directory = Directory('${temp.path}/$localDatabaseDirectoryName');
  });
  tearDown(() => temp.deleteSync(recursive: true));

  test('ouvre une base SQLite non chiffrée dans le dossier demandé', () async {
    final LocalDatabases databases = await LocalDatabases.open(
      directory: directory,
      backupExclusion: _RecordingExclusion(),
    );
    await databases.outbox.customStatement('CREATE TABLE IF NOT EXISTS probe (v TEXT)');
    await databases.outbox.customStatement("INSERT INTO probe (v) VALUES ('lisible')");
    await databases.close();

    final File file = File('${directory.path}/$outboxDatabaseFileName');
    expect(file.existsSync(), isTrue);
    final List<int> bytes = file.readAsBytesSync();
    // En-tête d'un fichier SQLite en clair ; une base chiffrée n'a pas cet en-tête.
    expect(String.fromCharCodes(bytes.take(15)), 'SQLite format 3');
    expect(String.fromCharCodes(bytes), contains('lisible'));
  });

  test('rouvre la base existante sans clé et retrouve ses données', () async {
    final _RecordingExclusion exclusion = _RecordingExclusion();
    LocalDatabases databases = await LocalDatabases.open(directory: directory, backupExclusion: exclusion);
    await databases.outbox.customStatement('CREATE TABLE IF NOT EXISTS probe (v TEXT)');
    await databases.outbox.customStatement("INSERT INTO probe (v) VALUES ('garde')");
    await databases.close();

    databases = await LocalDatabases.open(directory: directory, backupExclusion: exclusion);
    final rows = await databases.outbox.customSelect('SELECT v FROM probe').get();
    expect(rows.single.read<String>('v'), 'garde');
    await databases.close();
  });

  test('demande l\'exclusion du dossier puis du fichier, une fois créés', () async {
    final _RecordingExclusion exclusion = _RecordingExclusion();
    final LocalDatabases databases = await LocalDatabases.open(directory: directory, backupExclusion: exclusion);
    await databases.close();

    expect(exclusion.paths, <String>[directory.path, '${directory.path}/$outboxDatabaseFileName']);
  });

  test('excludeFromBackup ajoute les fichiers annexes qui existent', () async {
    final _RecordingExclusion exclusion = _RecordingExclusion();
    final LocalDatabases databases = await LocalDatabases.open(directory: directory, backupExclusion: exclusion);
    File('${directory.path}/$outboxDatabaseFileName-wal').writeAsStringSync('');
    File('${directory.path}/$outboxDatabaseFileName-journal').writeAsStringSync('');
    exclusion.paths.clear();

    await databases.excludeFromBackup();
    await databases.close();

    expect(exclusion.paths, <String>[
      directory.path,
      '${directory.path}/$outboxDatabaseFileName',
      '${directory.path}/$outboxDatabaseFileName-wal',
      '${directory.path}/$outboxDatabaseFileName-journal',
    ]);
  });

  test('si l\'exclusion échoue, l\'ouverture échoue et aucune donnée n\'est supprimée', () async {
    await expectLater(
      LocalDatabases.open(directory: directory, backupExclusion: _RecordingExclusion(failing: true)),
      throwsA(isA<BackupExclusionException>()),
    );
    expect(File('${directory.path}/$outboxDatabaseFileName').existsSync(), isTrue);
  });

  test('un chemin introuvable pour la plateforme est refusé', () async {
    final BackupExclusion absent = _AlwaysFalse();

    await expectLater(
      LocalDatabases.open(directory: directory, backupExclusion: absent),
      throwsA(isA<BackupExclusionException>()),
    );
  });

  test('le provider fournit la base de la file des actions', () async {
    final LocalDatabases databases = await LocalDatabases.open(
      directory: directory,
      backupExclusion: _RecordingExclusion(),
    );
    final ProviderContainer container = ProviderContainer(overrides: localDatabasesOverrides(databases));
    addTearDown(container.dispose);

    expect(container.read(localDatabasesProvider), same(databases));
    expect(container.read(outboxDatabaseProvider), same(databases.outbox));
    await databases.close();
  });

  test('sans surcharge, le provider lève : rien n\'est ouvert par défaut', () {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);

    expect(() => container.read(localDatabasesProvider), throwsA(anything));
  });
}

class _AlwaysFalse implements BackupExclusion {
  @override
  Future<bool> exclude(String path) async => false;
}
