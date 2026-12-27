import 'dart:io';

import 'package:drift/drift.dart' show QueryRow, Value;
import 'package:drift/native.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

const String _user = 'chauffeur-a';
final DateTime _created = DateTime.utc(2026, 12, 20, 8);
final DateTime _later = _created.add(const Duration(hours: 73));
final DateTime _cutoff = _later.subtract(const Duration(hours: 72));

OutboxActionsCompanion _action(String key, {bool isolated = false}) => OutboxActionsCompanion.insert(
  idempotencyKey: key,
  userId: _user,
  method: 'POST',
  path: '/api/v1/payments/cash',
  createdAt: _created,
  isolated: Value<bool>(isolated),
);

Future<List<String>> _heldKeys(OutboxDatabase db) async => <String>[
  for (final QueryRow row in await db.customSelect('SELECT idempotency_key FROM outbox_held ORDER BY 1').get())
    row.read<String>('idempotency_key'),
];

Future<int> _rows(OutboxDatabase db, String table) async =>
    (await db.customSelect('SELECT COUNT(*) AS n FROM $table').getSingle()).read<int>('n');

void main() {
  group('base installée avant les tables des actions gardées', () {
    late Directory tmp;
    late OutboxDatabase database;
    late OutboxStore store;

    setUp(() async {
      tmp = Directory.systemTemp.createTempSync('fidju_held_test_');
      final File file = File('${tmp.path}/outbox.db');
      final OutboxDatabase before = OutboxDatabase(NativeDatabase(file));
      await OutboxStore(before).insert(_action('k1', isolated: true));
      await OutboxStore(before).insert(_action('k2', isolated: true));
      for (final String table in <String>['outbox_held', 'outbox_held_expired', 'outbox_held_state']) {
        await before.customStatement('DROP TABLE $table');
      }
      await before.close();
      database = OutboxDatabase(NativeDatabase(file));
      store = OutboxStore(database);
    });

    tearDown(() async {
      await database.close();
      tmp.deleteSync(recursive: true);
    });

    test('tables créées à l\'ouverture, actions intactes', () async {
      final List<OutboxEntry> entries = await store.all();
      expect(entries.map((OutboxEntry e) => e.idempotencyKey), <String>['k1', 'k2']);
      expect(entries.every((OutboxEntry e) => e.isolated), isTrue);
      expect(await _rows(database, 'outbox_held'), 0);
      expect(await _rows(database, 'outbox_held_expired'), 0);
      expect(await _rows(database, 'outbox_held_state'), 0);
    });

    test('action isolée avant la mise à jour : comptée à 72 heures', () async {
      expect(await store.purgeCreatedBefore(_cutoff, countHeldAt: _later), 2);
      expect((await store.heldSnapshot(now: _later)).expired.single.total, 2);
    });

    test('action isolée avant la mise à jour : marquée à release, puis comptée', () async {
      await store.release(_user);
      expect(await _heldKeys(database), <String>['k1', 'k2']);
      expect((await store.heldSnapshot(now: _created)).actions, hasLength(2));
      await store.purgeCreatedBefore(_cutoff, countHeldAt: _later);
      expect((await store.heldSnapshot(now: _later)).expired.single.total, 2);
    });
  });

  group('file en mémoire', () {
    late OutboxDatabase database;
    late OutboxStore store;

    setUp(() {
      database = OutboxDatabase(NativeDatabase.memory());
      store = OutboxStore(database);
    });
    tearDown(() => database.close());

    Future<void> failUpdates() => database.customStatement(
      "CREATE TRIGGER fail_update BEFORE UPDATE ON outbox_actions BEGIN SELECT RAISE(ABORT, 'refus'); END",
    );

    test('isolate est une transaction : sans mise à l\'écart, aucune marque', () async {
      await store.insert(_action('k1'));
      await failUpdates();
      await expectLater(store.isolate(_user), throwsA(anything));
      expect(await _heldKeys(database), isEmpty);
      expect((await store.all()).single.isolated, isFalse);
    });

    test('release est une transaction : sans libération, aucune marque', () async {
      await store.insert(_action('k1', isolated: true));
      await failUpdates();
      await expectLater(store.release(_user), throwsA(anything));
      expect(await _heldKeys(database), isEmpty);
      expect((await store.all()).single.isolated, isTrue);
    });

    test('sans comptage : rien n\'est compté et les marques orphelines sont supprimées', () async {
      await store.insert(_action('k1'));
      await store.insert(_action('k2'));
      await store.isolate(_user);
      // Réponse du cœur à k2 : sa marque reste jusqu'à la purge suivante.
      await store.delete('k2');
      expect(await _heldKeys(database), <String>['k1', 'k2']);
      // Rien d'assez ancien : seule la marque orpheline part.
      expect(await store.purgeCreatedBefore(_created), 0);
      expect(await _heldKeys(database), <String>['k1']);
      expect(await store.purgeCreatedBefore(_cutoff), 1);
      expect(await _heldKeys(database), isEmpty);
      expect(await _rows(database, 'outbox_held_expired'), 0);
      expect(await _rows(database, 'outbox_held_state'), 0);
    });

    test('départ des totaux posé à la première purge comptée, avant tout signalement', () async {
      await store.insert(_action('k1', isolated: true));
      await store.purgeCreatedBefore(_cutoff, countHeldAt: _later);
      final HeldSnapshot snapshot = await store.heldSnapshot(now: _later.add(const Duration(days: 1)));
      expect(snapshot.countersStartedAt, _later);
    });

    test('départ des totaux posé par expire', () async {
      await store.insert(_action('k1', isolated: true));
      await store.expire((await store.all()).single, countHeldAt: _later);
      final HeldSnapshot snapshot = await store.heldSnapshot(now: _later.add(const Duration(days: 1)));
      expect(snapshot.countersStartedAt, _later);
      expect(snapshot.expired.single.total, 1);
    });
  });
}
