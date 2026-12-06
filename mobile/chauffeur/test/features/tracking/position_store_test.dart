import 'dart:io';

import 'package:chauffeur/features/tracking/position_store.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';

StoredPosition point(int second, {String user = 'u1', String shift = 's1', String? key}) => StoredPosition(
  userId: user,
  shiftId: shift,
  recordedAt: DateTime.utc(2026, 12, 6, 8).add(Duration(seconds: second)),
  latitude: 12.5 + second / 1000,
  longitude: -16.2,
  batchKey: key,
);

/// Les mêmes règles pour la file en mémoire et pour la base locale.
void storeContract(String name, Future<PositionStore> Function() open) {
  group(name, () {
    late PositionStore store;
    setUp(() async => store = await open());

    test('un seul point par `recordedAt`', () async {
      expect(await store.add(point(0)), isTrue);
      expect(await store.add(point(0)), isFalse);
      expect(await store.add(point(1)), isTrue);
      expect(await store.count(), 2);
    });

    test('le plus ancien point est celui du chauffeur demandé', () async {
      await store.add(point(5));
      await store.add(point(1, user: 'u2'));
      await store.add(point(3));

      final StoredPosition? oldest = await store.oldest('u1');

      expect(oldest?.recordedAt, DateTime.utc(2026, 12, 6, 8, 0, 3));
      expect(await store.oldest('personne'), isNull);
    });

    test('les points d\'un service sans lot sortent du plus ancien au plus récent, dans la limite', () async {
      await store.add(point(4));
      await store.add(point(2));
      await store.add(point(3, shift: 's2'));
      await store.add(point(1));

      final List<StoredPosition> found = await store.unkeyedForShift('u1', 's1', limit: 2);

      expect(found.map((StoredPosition p) => p.recordedAt.second), <int>[1, 2]);
      expect(found.every((StoredPosition p) => p.id != null), isTrue);
    });

    test('un lot garde ses points et sa clé ; détacher rend les points libres', () async {
      await store.add(point(1));
      await store.add(point(2));
      await store.add(point(3));
      final List<StoredPosition> two = await store.unkeyedForShift('u1', 's1', limit: 2);

      await store.assignKey(two.map((StoredPosition p) => p.id!), 'cle-1');

      expect((await store.keyed('cle-1')).map((StoredPosition p) => p.recordedAt.second), <int>[1, 2]);
      expect((await store.oldest('u1'))?.batchKey, 'cle-1');
      expect((await store.unkeyedForShift('u1', 's1', limit: 10)).map((StoredPosition p) => p.recordedAt.second), <int>[3]);

      await store.clearKeys(two.map((StoredPosition p) => p.id!));

      expect(await store.keyed('cle-1'), isEmpty);
      expect(await store.unkeyedForShift('u1', 's1', limit: 10), hasLength(3));
    });

    test('supprimer retire les points', () async {
      await store.add(point(1));
      await store.add(point(2));
      final List<StoredPosition> all = await store.unkeyedForShift('u1', 's1', limit: 10);

      await store.remove(<int>[all.first.id!]);

      expect(await store.count(), 1);
      expect((await store.oldest('u1'))?.recordedAt.second, 2);
    });

    test('la purge d\'âge détache les survivants d\'un lot entamé, pas les autres lots', () async {
      for (int i = 1; i <= 5; i++) {
        await store.add(point(i));
      }
      final List<StoredPosition> all = await store.unkeyedForShift('u1', 's1', limit: 10);
      await store.assignKey(all.take(3).map((StoredPosition p) => p.id!), 'cle-1');
      await store.assignKey(all.skip(3).map((StoredPosition p) => p.id!), 'cle-2');

      final int removed = await store.removeOlderThan(DateTime.utc(2026, 12, 6, 8, 0, 2));

      expect(removed, 1);
      expect(await store.keyed('cle-1'), isEmpty, reason: 'les points 2 et 3 sont détachés');
      expect((await store.keyed('cle-2')).map((StoredPosition p) => p.recordedAt.second), <int>[4, 5]);
      final List<StoredPosition> freed = await store.unkeyedForShift('u1', 's1', limit: 10);
      expect(freed.map((StoredPosition p) => p.recordedAt.second), <int>[2, 3]);
    });

    test('la purge d\'un autre compte détache les survivants d\'un lot entamé', () async {
      await store.add(point(1, user: 'u2'));
      await store.add(point(2));
      await store.add(point(3));
      final List<StoredPosition> mixed = <StoredPosition>[
        for (final String user in <String>['u1', 'u2']) ...await store.unkeyedForShift(user, 's1', limit: 10),
      ];
      await store.assignKey(mixed.map((StoredPosition p) => p.id!), 'cle-1');

      final int removed = await store.removeNotOwnedBy('u1');

      expect(removed, 1);
      expect(await store.keyed('cle-1'), isEmpty);
      expect(await store.unkeyedForShift('u1', 's1', limit: 10), hasLength(2));
    });

    test('la position et l\'heure reviennent telles qu\'enregistrées', () async {
      await store.add(point(7));

      final StoredPosition? read = await store.oldest('u1');

      expect(read?.latitude, closeTo(12.507, 1e-9));
      expect(read?.longitude, closeTo(-16.2, 1e-9));
      expect(read?.recordedAt, DateTime.utc(2026, 12, 6, 8, 0, 7));
      expect(read?.recordedAt.isUtc, isTrue);
      expect(read?.shiftId, 's1');
    });
  });
}

void main() {
  storeContract('file en mémoire', () async => InMemoryPositionStore());
  storeContract('base locale (SQLite en mémoire)', () async {
    final PositionDatabase db = PositionDatabase(NativeDatabase.memory());
    addTearDown(db.close);
    return DriftPositionStore(db);
  });

  test('la base locale garde les points et les clés après un redémarrage', () async {
    final Directory dir = Directory.systemTemp.createTempSync('fidju_positions_');
    addTearDown(() => dir.deleteSync(recursive: true));
    final File file = File('${dir.path}${Platform.pathSeparator}positions.db');

    final PositionDatabase first = PositionDatabase(NativeDatabase(file));
    final DriftPositionStore before = DriftPositionStore(first);
    await before.add(point(1));
    await before.add(point(2));
    final List<StoredPosition> lot = await before.unkeyedForShift('u1', 's1', limit: 2);
    await before.assignKey(lot.map((StoredPosition p) => p.id!), 'cle-1');
    await first.close();

    // L'app est relancée : une nouvelle connexion lit le même fichier.
    final PositionDatabase second = PositionDatabase(NativeDatabase(file));
    addTearDown(second.close);
    final DriftPositionStore after = DriftPositionStore(second);

    expect(await after.count(), 2);
    expect((await after.keyed('cle-1')).map((StoredPosition p) => p.recordedAt.second), <int>[1, 2]);
    expect(await after.add(point(1)), isFalse, reason: 'pas de doublon après redémarrage');
  });
}
