import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/data/local/database_key.dart';
import 'package:chauffeur/data/local/encrypted_database.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/tracking/position_store.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:path/path.dart' as p;
import 'package:sqlite3/sqlite3.dart' as sqlite;

import 'database_key_test.dart' show FakeSecureStore;

const String _plainMarker = 'marqueur-lisible-en-clair-4242';

OutboxActionsCompanion _action(String key) => OutboxActionsCompanion.insert(
  idempotencyKey: key,
  userId: 'chauffeur-1',
  method: 'POST',
  path: '/api/v1/test/$_plainMarker',
  createdAt: DateTime.utc(2026, 12, 9, 8),
);

/// Octets du fichier lus comme du latin-1 : permet de chercher un texte sans le décoder.
String _rawText(File file) => latin1.decode(file.readAsBytesSync());

void main() {
  late Directory tmp;

  setUp(() => tmp = Directory.systemTemp.createTempSync('fidju_db_test_'));
  tearDown(() {
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  final String keyA = generateDatabaseKey();
  final String keyB = generateDatabaseKey();

  group('base chiffrée', () {
    test('le fichier ne contient ni l\'en-tête SQLite, ni les données, ni la clé', () async {
      final File file = File(p.join(tmp.path, 'a.db'));
      final OutboxDatabase db = OutboxDatabase(openEncryptedExecutor(file, keyA));
      await OutboxStore(db).insert(_action('k1'));
      await db.close();

      final String raw = _rawText(file);

      expect(raw, isNot(startsWith('SQLite format 3')));
      expect(raw, isNot(contains(_plainMarker)));
      expect(raw, isNot(contains('outbox_actions')));
      expect(raw, isNot(contains(keyA)));
    });

    test('relue avec la bonne clé', () async {
      final File file = File(p.join(tmp.path, 'a.db'));
      final OutboxDatabase first = OutboxDatabase(openEncryptedExecutor(file, keyA));
      await OutboxStore(first).insert(_action('k1'));
      await first.close();

      final OutboxDatabase second = OutboxDatabase(openEncryptedExecutor(file, keyA));
      final List<OutboxEntry> entries = await OutboxStore(second).pendingFor('chauffeur-1');
      await second.close();

      expect(entries.map((OutboxEntry e) => e.idempotencyKey), <String>['k1']);
    });

    test('illisible avec une autre clé', () async {
      final File file = File(p.join(tmp.path, 'a.db'));
      final OutboxDatabase first = OutboxDatabase(openEncryptedExecutor(file, keyA));
      await OutboxStore(first).insert(_action('k1'));
      await first.close();

      final OutboxDatabase wrong = OutboxDatabase(openEncryptedExecutor(file, keyB));

      Object? caught;
      try {
        await wrong.customSelect('SELECT 1').get();
      } on Object catch (error) {
        caught = error;
      }
      _expectUnreadable(unwrapOpenError(caught!), keyB);
      // La base n'a pas été écrasée : la bonne clé la relit toujours.
      final OutboxDatabase again = OutboxDatabase(openEncryptedExecutor(file, keyA));
      expect((await OutboxStore(again).pendingFor('chauffeur-1')).length, 1);
      await again.close();
    });

    test('configureEncryption refuse une mauvaise clé avec une erreur sans clé', () async {
      final File file = File(p.join(tmp.path, 'a.db'));
      final OutboxDatabase first = OutboxDatabase(openEncryptedExecutor(file, keyA));
      await OutboxStore(first).insert(_action('k1'));
      await first.close();

      final sqlite.Database raw = sqlite.sqlite3.open(file.path);

      expect(
        () => configureEncryption(raw, keyB),
        throwsA(
          isA<EncryptedDatabaseException>()
              .having((EncryptedDatabaseException e) => e.problem, 'problem', EncryptedDatabaseProblem.unreadable)
              .having((EncryptedDatabaseException e) => e.toString(), 'message', isNot(contains(keyB))),
        ),
      );
    });

    test('bibliothèque sans chiffrement : refus et connexion fermée', () {
      final _PlainSqliteFake raw = _PlainSqliteFake();

      expect(
        () => configureEncryption(raw, keyA),
        throwsA(
          isA<EncryptedDatabaseException>().having(
            (EncryptedDatabaseException e) => e.problem,
            'problem',
            EncryptedDatabaseProblem.cipherUnavailable,
          ),
        ),
      );
      expect(raw.closed, isTrue);
      expect(raw.executed, isEmpty);
    });

    test('configureEncryption refuse une clé mal formée', () {
      final sqlite.Database raw = sqlite.sqlite3.openInMemory();

      expect(() => configureEncryption(raw, "x'; DROP TABLE a; --"), throwsArgumentError);
    });
  });

  group('LocalDatabases', () {
    test('premier lancement : crée la clé, les deux bases chiffrées, et les relit au lancement suivant', () async {
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));

      final LocalDatabases first = await LocalDatabases.open(directory: dir, keyStore: store);
      await OutboxStore(first.outbox).insert(_action('k1'));
      await DriftPositionStore(first.positions).add(
        StoredPosition(
          userId: 'chauffeur-1',
          shiftId: 's1',
          recordedAt: DateTime.utc(2026, 12, 9, 8),
          latitude: 12.55,
          longitude: -16.27,
        ),
      );
      await first.close();

      final String? key = store.values[databaseKeyStorageName];
      expect(key, isNotNull);
      expect(store.writtenKeys, <String>[databaseKeyStorageName]);
      for (final String name in <String>[outboxDatabaseFileName, positionsDatabaseFileName]) {
        final File file = File(p.join(dir.path, name));
        expect(file.existsSync(), isTrue);
        expect(_rawText(file), isNot(startsWith('SQLite format 3')));
        expect(_rawText(file), isNot(contains(key!)));
      }

      final LocalDatabases second = await LocalDatabases.open(directory: dir, keyStore: store);
      expect((await OutboxStore(second.outbox).pendingFor('chauffeur-1')).length, 1);
      expect(await DriftPositionStore(second.positions).count(), 1);
      await second.close();
      // La clé n'a pas été retirée au deuxième lancement.
      expect(store.writtenKeys, hasLength(1));
    });

    test('bases présentes mais clé absente : refus, rien n\'est supprimé ni écrasé', () async {
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases first = await LocalDatabases.open(directory: dir, keyStore: store);
      await OutboxStore(first.outbox).insert(_action('k1'));
      await first.close();
      final int size = File(p.join(dir.path, outboxDatabaseFileName)).lengthSync();
      store.values.clear();
      store.writtenKeys.clear();

      await expectLater(
        LocalDatabases.open(directory: dir, keyStore: store),
        throwsA(
          isA<DatabaseKeyException>().having(
            (DatabaseKeyException e) => e.problem,
            'problem',
            DatabaseKeyProblem.missingWithData,
          ),
        ),
      );

      expect(store.writtenKeys, isEmpty);
      expect(File(p.join(dir.path, outboxDatabaseFileName)).lengthSync(), size);
    });

    test('clé stockée qui ne convient pas aux bases : refus, bases intactes', () async {
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases first = await LocalDatabases.open(directory: dir, keyStore: store);
      await OutboxStore(first.outbox).insert(_action('k1'));
      await first.close();
      final String goodKey = store.values[databaseKeyStorageName]!;
      store.values[databaseKeyStorageName] = keyB;

      Object? caught;
      try {
        await LocalDatabases.open(directory: dir, keyStore: store);
      } on Object catch (error) {
        caught = error;
      }
      // Pas d'enveloppe drift : l'erreur d'origine arrive telle quelle.
      _expectUnreadable(caught!, keyB);

      store.values[databaseKeyStorageName] = goodKey;
      final LocalDatabases again = await LocalDatabases.open(directory: dir, keyStore: store);
      expect((await OutboxStore(again.outbox).pendingFor('chauffeur-1')).length, 1);
      await again.close();
    });

    test('reset supprime les bases et la clé : le lancement suivant repart à neuf', () async {
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases first = await LocalDatabases.open(directory: dir, keyStore: store);
      await first.close();

      await LocalDatabases.reset(directory: dir, keyStore: store);

      expect(File(p.join(dir.path, outboxDatabaseFileName)).existsSync(), isFalse);
      expect(File(p.join(dir.path, positionsDatabaseFileName)).existsSync(), isFalse);
      expect(store.values, isEmpty);
      final LocalDatabases fresh = await LocalDatabases.open(directory: dir, keyStore: store);
      await fresh.close();
    });

    test('la clé n\'est pas écrite dans les journaux à l\'ouverture', () async {
      final List<String> printed = <String>[];
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));

      final LocalDatabases dbs = await _openCapturingPrints(dir, store, printed);
      await dbs.close();

      expect(printed.join('\n'), isNot(contains(store.values[databaseKeyStorageName]!)));
    });
  });

  group('providers', () {
    test('la file des actions et celle des positions lisent et écrivent sur les bases chiffrées', () async {
      final FakeSecureStore store = FakeSecureStore();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final LocalDatabases dbs = await LocalDatabases.open(directory: dir, keyStore: store);
      final ProviderContainer container = ProviderContainer(overrides: localDatabasesOverrides(dbs));
      addTearDown(container.dispose);

      final OutboxStore outbox = container.read(outboxStoreProvider);
      await outbox.insert(_action('k1'));
      await outbox.insert(_action('k2'));
      final PositionStore positions = container.read(positionStoreProvider);
      final bool added = await positions.add(
        StoredPosition(
          userId: 'chauffeur-1',
          shiftId: 's1',
          recordedAt: DateTime.utc(2026, 12, 9, 8),
          latitude: 12.55,
          longitude: -16.27,
        ),
      );

      expect((await outbox.pendingFor('chauffeur-1')).map((OutboxEntry e) => e.idempotencyKey), <String>['k1', 'k2']);
      expect(added, isTrue);
      expect((await positions.oldest('chauffeur-1'))?.latitude, 12.55);
      await dbs.close();
    });

    test('sans les bases fournies, le provider lève plutôt que d\'ouvrir en clair', () {
      final ProviderContainer container = ProviderContainer();
      addTearDown(container.dispose);

      expect(() => container.read(localDatabasesProvider), throwsA(anything));
    });
  });
}

Future<LocalDatabases> _openCapturingPrints(Directory dir, FakeSecureStore store, List<String> printed) {
  return Zone.current
      .fork(
        specification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
        ),
      )
      .run(() => LocalDatabases.open(directory: dir, keyStore: store));
}

void _expectUnreadable(Object error, String key) {
  expect(error, isA<EncryptedDatabaseException>());
  final EncryptedDatabaseException e = error as EncryptedDatabaseException;
  expect(e.problem, EncryptedDatabaseProblem.unreadable);
  expect(e.toString(), isNot(contains(key)));
}

/// Connexion d'une bibliothèque SQLite sans chiffrement : `PRAGMA cipher` ne rend aucune ligne.
class _PlainSqliteFake implements sqlite.Database {
  bool closed = false;
  final List<String> executed = <String>[];

  @override
  sqlite.ResultSet select(String sql, [List<Object?> parameters = const <Object?>[]]) =>
      sqlite.ResultSet(<String>[], null, <List<Object?>>[]);

  @override
  void execute(String sql, [List<Object?> parameters = const <Object?>[]]) => executed.add(sql);

  @override
  void close() => closed = true;

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}
