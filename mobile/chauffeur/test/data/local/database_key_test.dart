import 'dart:async';
import 'dart:math';

import 'package:chauffeur/data/local/database_key.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Stockage sécurisé en mémoire qui garde la trace de chaque écriture.
class FakeSecureStore implements SecureKeyValueStore {
  final Map<String, String> values = <String, String>{};
  final List<String> writtenKeys = <String>[];
  bool failReads = false;
  bool failWrites = false;
  bool dropWrites = false;

  @override
  Future<String?> read(String key) async {
    if (failReads) throw StateError('lecture impossible');
    return values[key];
  }

  @override
  Future<void> write(String key, String value) async {
    if (failWrites) throw StateError('écriture impossible');
    writtenKeys.add(key);
    if (!dropWrites) values[key] = value;
  }

  @override
  Future<void> delete(String key) async {
    values.remove(key);
  }
}

/// Générateur déterministe pour tester la mise en forme de la clé.
class CountingRandom implements Random {
  int calls = 0;

  @override
  int nextInt(int max) => (calls++) % max;

  @override
  bool nextBool() => false;

  @override
  double nextDouble() => 0;
}

void main() {
  group('génération de la clé', () {
    test('32 octets, en 64 caractères hexadécimaux minuscules', () {
      final String key = generateDatabaseKey();

      expect(key, hasLength(64));
      expect(isValidDatabaseKey(key), isTrue);
    });

    test('tirée du générateur : un octet par appel, sur 32 appels', () {
      final CountingRandom random = CountingRandom();

      final String key = generateDatabaseKey(random);

      expect(random.calls, 32);
      expect(key.substring(0, 6), '000102');
    });

    test('deux clés générées sont différentes', () {
      expect(generateDatabaseKey(), isNot(generateDatabaseKey()));
    });

    test('refuse une valeur qui n\'est pas une clé de 32 octets', () {
      expect(isValidDatabaseKey('abcd'), isFalse);
      expect(isValidDatabaseKey('G' * 64), isFalse);
      expect(isValidDatabaseKey('A' * 64), isFalse);
      expect(isValidDatabaseKey("a' OR 1=1 --${'a' * 50}"), isFalse);
    });
  });

  group('DatabaseKeyManager', () {
    test('crée la clé une seule fois, au premier lancement, puis la relit', () async {
      final FakeSecureStore store = FakeSecureStore();

      final String first = await DatabaseKeyManager(store).obtain(encryptedDataExists: false);
      final String second = await DatabaseKeyManager(store).obtain(encryptedDataExists: true);
      final String third = await DatabaseKeyManager(store).obtain(encryptedDataExists: false);

      expect(isValidDatabaseKey(first), isTrue);
      expect(second, first);
      expect(third, first);
      // Une seule écriture, dans le stockage sécurisé, sous un seul nom.
      expect(store.writtenKeys, <String>[databaseKeyStorageName]);
      expect(store.values[databaseKeyStorageName], first);
    });

    test('des bases existent mais la clé a disparu : refus, aucune nouvelle clé', () async {
      final FakeSecureStore store = FakeSecureStore();

      await expectLater(
        DatabaseKeyManager(store).obtain(encryptedDataExists: true),
        throwsA(
          isA<DatabaseKeyException>().having(
            (DatabaseKeyException e) => e.problem,
            'problem',
            DatabaseKeyProblem.missingWithData,
          ),
        ),
      );
      expect(store.writtenKeys, isEmpty);
      expect(store.values, isEmpty);
    });

    test('valeur stockée qui n\'est pas une clé : refus, rien n\'est écrasé', () async {
      final FakeSecureStore store = FakeSecureStore()..values[databaseKeyStorageName] = 'pas-une-cle';

      await expectLater(
        DatabaseKeyManager(store).obtain(encryptedDataExists: false),
        throwsA(
          isA<DatabaseKeyException>().having(
            (DatabaseKeyException e) => e.problem,
            'problem',
            DatabaseKeyProblem.invalid,
          ),
        ),
      );
      expect(store.values[databaseKeyStorageName], 'pas-une-cle');
      expect(store.writtenKeys, isEmpty);
    });

    test('stockage illisible : refus', () async {
      final FakeSecureStore store = FakeSecureStore()..failReads = true;

      await expectLater(
        DatabaseKeyManager(store).obtain(encryptedDataExists: false),
        throwsA(
          isA<DatabaseKeyException>().having(
            (DatabaseKeyException e) => e.problem,
            'problem',
            DatabaseKeyProblem.unreadable,
          ),
        ),
      );
    });

    test('clé qui ne peut pas être conservée : refus, jamais de base ouverte avec elle', () async {
      for (final void Function(FakeSecureStore) breakStore in <void Function(FakeSecureStore)>[
        (FakeSecureStore s) => s.failWrites = true,
        (FakeSecureStore s) => s.dropWrites = true,
      ]) {
        final FakeSecureStore store = FakeSecureStore();
        breakStore(store);

        await expectLater(
          DatabaseKeyManager(store).obtain(encryptedDataExists: false),
          throwsA(
            isA<DatabaseKeyException>().having(
              (DatabaseKeyException e) => e.problem,
              'problem',
              DatabaseKeyProblem.unreadable,
            ),
          ),
        );
      }
    });

    test('ni la clé ni son hexadécimal n\'apparaissent dans les journaux ni dans les erreurs', () async {
      final List<String> printed = <String>[];
      final FakeSecureStore store = FakeSecureStore();
      late String key;

      await runZoned(
        () async {
          key = await DatabaseKeyManager(store).obtain(encryptedDataExists: false);
          await DatabaseKeyManager(store).obtain(encryptedDataExists: true);
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
        ),
      );
      final DatabaseKeyException error = const DatabaseKeyException(DatabaseKeyProblem.invalid);

      expect(printed.join('\n'), isNot(contains(key)));
      expect(error.toString(), isNot(contains(key)));
      expect(error.toString(), isNot(matches(RegExp('[0-9a-f]{32}'))));
    });

    test('forget() supprime la clé du stockage sécurisé', () async {
      final FakeSecureStore store = FakeSecureStore();
      await DatabaseKeyManager(store).obtain(encryptedDataExists: false);

      await DatabaseKeyManager(store).forget();

      expect(store.values, isEmpty);
    });
  });
}
