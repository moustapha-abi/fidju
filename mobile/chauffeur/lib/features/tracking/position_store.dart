import 'package:drift/drift.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'tracking_models.dart';

/// File locale des positions mesurées, en attente d'envoi. Elle survit au
/// redémarrage de l'app ([DriftPositionStore]) ; [InMemoryPositionStore] ne sert
/// qu'aux tests.
///
/// Un seul point par `recordedAt` : un second point à la même heure est ignoré
/// (le cœur dédoublonne sur cette clé). Aucune règle métier ici : la formation des
/// lots est dans `PositionTracker`.
abstract interface class PositionStore {
  /// Enregistre [position] ; rend `false` si un point de même `recordedAt` existe.
  Future<bool> add(StoredPosition position);

  /// Point le plus ancien de [userId], `null` si la file est vide.
  Future<StoredPosition?> oldest(String userId);

  /// Points rattachés au lot [batchKey], du plus ancien au plus récent.
  Future<List<StoredPosition>> keyed(String batchKey);

  /// Au plus [limit] points de [userId] pour [shiftId] sans lot, du plus ancien au plus récent.
  Future<List<StoredPosition>> unkeyedForShift(String userId, String shiftId, {required int limit});

  /// Rattache les points [ids] au lot [batchKey].
  Future<void> assignKey(Iterable<int> ids, String batchKey);

  /// Détache les points [ids] de leur lot : le prochain envoi prend une nouvelle clé.
  Future<void> clearKeys(Iterable<int> ids);

  /// Supprime les points [ids].
  Future<void> remove(Iterable<int> ids);

  /// Supprime les points mesurés avant [cutoff] (âge maximal, ADR 0014, point 7),
  /// tous chauffeurs. Rend le nombre de points supprimés. Les points restants d'un lot
  /// dont au moins un point est supprimé sont détachés : le corps du lot change, il ne
  /// repart jamais sous la même clé d'idempotence.
  Future<int> removeOlderThan(DateTime cutoff);

  /// Supprime les points qui n'appartiennent pas à [userId] (ADR 0014, point 7). Même
  /// détachement des points restants d'un lot entamé que [removeOlderThan].
  Future<int> removeNotOwnedBy(String userId);

  /// Supprime tous les points, tous chauffeurs (positions éteintes à la compilation).
  /// Rend le nombre de points supprimés.
  Future<int> removeAll();

  /// Nombre de points en attente, tous chauffeurs.
  Future<int> count();
}

/// File en mémoire, pour les tests.
class InMemoryPositionStore implements PositionStore {
  final List<StoredPosition> _rows = <StoredPosition>[];
  int _nextId = 1;

  /// Copie des lignes, du plus ancien au plus récent (lecture des tests).
  List<StoredPosition> get rows => List<StoredPosition>.unmodifiable(_sorted());

  List<StoredPosition> _sorted() =>
      List<StoredPosition>.of(_rows)..sort((StoredPosition a, StoredPosition b) => a.recordedAt.compareTo(b.recordedAt));

  @override
  Future<bool> add(StoredPosition position) async {
    final bool exists = _rows.any((StoredPosition row) => row.recordedAt == position.recordedAt);
    if (exists) return false;
    _rows.add(_copy(position, id: _nextId++, batchKey: position.batchKey));
    return true;
  }

  @override
  Future<StoredPosition?> oldest(String userId) async {
    for (final StoredPosition row in _sorted()) {
      if (row.userId == userId) return row;
    }
    return null;
  }

  @override
  Future<List<StoredPosition>> keyed(String batchKey) async =>
      _sorted().where((StoredPosition row) => row.batchKey == batchKey).toList();

  @override
  Future<List<StoredPosition>> unkeyedForShift(String userId, String shiftId, {required int limit}) async =>
      _sorted()
          .where((StoredPosition row) => row.userId == userId && row.shiftId == shiftId && row.batchKey == null)
          .take(limit)
          .toList();

  @override
  Future<void> assignKey(Iterable<int> ids, String batchKey) async => _rewrite(ids, batchKey);

  @override
  Future<void> clearKeys(Iterable<int> ids) async => _rewrite(ids, null);

  void _rewrite(Iterable<int> ids, String? batchKey) {
    final Set<int> wanted = ids.toSet();
    for (int i = 0; i < _rows.length; i++) {
      final StoredPosition row = _rows[i];
      if (wanted.contains(row.id)) _rows[i] = _copy(row, id: row.id, batchKey: batchKey);
    }
  }

  @override
  Future<void> remove(Iterable<int> ids) async {
    final Set<int> gone = ids.toSet();
    _rows.removeWhere((StoredPosition row) => gone.contains(row.id));
  }

  @override
  Future<int> removeOlderThan(DateTime cutoff) async => _purge((StoredPosition row) => row.recordedAt.isBefore(cutoff));

  @override
  Future<int> removeNotOwnedBy(String userId) async => _purge((StoredPosition row) => row.userId != userId);

  @override
  Future<int> removeAll() async => _purge((StoredPosition row) => true);

  /// Supprime les lignes visées et détache les survivantes des lots entamés.
  int _purge(bool Function(StoredPosition row) doomed) {
    final Set<String> touched = <String>{
      for (final StoredPosition row in _rows)
        if (doomed(row) && row.batchKey != null) row.batchKey!,
    };
    final int before = _rows.length;
    _rows.removeWhere(doomed);
    for (int i = 0; i < _rows.length; i++) {
      final StoredPosition row = _rows[i];
      if (touched.contains(row.batchKey)) _rows[i] = _copy(row, id: row.id, batchKey: null);
    }
    return before - _rows.length;
  }

  @override
  Future<int> count() async => _rows.length;

  StoredPosition _copy(StoredPosition row, {required int? id, required String? batchKey}) => StoredPosition(
    id: id,
    userId: row.userId,
    shiftId: row.shiftId,
    recordedAt: row.recordedAt,
    latitude: row.latitude,
    longitude: row.longitude,
    batchKey: batchKey,
  );
}

/// Base locale des positions. L'exécuteur SQLite est fourni par l'app (comme celui de
/// la file des actions, ouverte par `LocalDatabaseGate`) ; les tests utilisent une base en mémoire ou un
/// fichier temporaire. Écrite sans génération de code : une table, du SQL direct.
class PositionDatabase extends GeneratedDatabase {
  PositionDatabase(super.executor);

  @override
  Iterable<TableInfo<Table, Object?>> get allTables => const <TableInfo<Table, Object?>>[];

  @override
  int get schemaVersion => 1;

  @override
  MigrationStrategy get migration => MigrationStrategy(
    onCreate: (Migrator migrator) async {
      await customStatement(
        'CREATE TABLE IF NOT EXISTS tracking_positions ('
        'id INTEGER PRIMARY KEY AUTOINCREMENT, '
        'user_id TEXT NOT NULL, '
        'shift_id TEXT NOT NULL, '
        'recorded_at_ms INTEGER NOT NULL UNIQUE, '
        'latitude REAL NOT NULL, '
        'longitude REAL NOT NULL, '
        'batch_key TEXT)',
      );
    },
  );
}

/// [PositionStore] sur [PositionDatabase] : la file reste sur le téléphone après un
/// redémarrage de l'app.
class DriftPositionStore implements PositionStore {
  DriftPositionStore(this._db);

  final PositionDatabase _db;

  static const String _columns = 'id, user_id, shift_id, recorded_at_ms, latitude, longitude, batch_key';

  @override
  Future<bool> add(StoredPosition position) async {
    final int changed = await _db.customUpdate(
      'INSERT OR IGNORE INTO tracking_positions '
      '(user_id, shift_id, recorded_at_ms, latitude, longitude, batch_key) VALUES (?, ?, ?, ?, ?, ?)',
      variables: <Variable<Object>>[
        Variable.withString(position.userId),
        Variable.withString(position.shiftId),
        Variable.withInt(position.recordedAt.toUtc().millisecondsSinceEpoch),
        Variable.withReal(position.latitude),
        Variable.withReal(position.longitude),
        Variable<String>(position.batchKey),
      ],
    );
    // Nombre de lignes insérées : 0 quand un point de même heure existe déjà.
    return changed > 0;
  }

  @override
  Future<StoredPosition?> oldest(String userId) async {
    final List<QueryRow> rows = await _db
        .customSelect(
          'SELECT $_columns FROM tracking_positions WHERE user_id = ? ORDER BY recorded_at_ms ASC LIMIT 1',
          variables: <Variable<Object>>[Variable.withString(userId)],
        )
        .get();
    return rows.isEmpty ? null : _read(rows.first);
  }

  @override
  Future<List<StoredPosition>> keyed(String batchKey) async {
    final List<QueryRow> rows = await _db
        .customSelect(
          'SELECT $_columns FROM tracking_positions WHERE batch_key = ? ORDER BY recorded_at_ms ASC',
          variables: <Variable<Object>>[Variable.withString(batchKey)],
        )
        .get();
    return rows.map(_read).toList();
  }

  @override
  Future<List<StoredPosition>> unkeyedForShift(String userId, String shiftId, {required int limit}) async {
    final List<QueryRow> rows = await _db
        .customSelect(
          'SELECT $_columns FROM tracking_positions '
          'WHERE user_id = ? AND shift_id = ? AND batch_key IS NULL ORDER BY recorded_at_ms ASC LIMIT ?',
          variables: <Variable<Object>>[
            Variable.withString(userId),
            Variable.withString(shiftId),
            Variable.withInt(limit),
          ],
        )
        .get();
    return rows.map(_read).toList();
  }

  @override
  Future<void> assignKey(Iterable<int> ids, String batchKey) async {
    for (final int id in ids) {
      await _db.customStatement('UPDATE tracking_positions SET batch_key = ? WHERE id = ?', <Object?>[batchKey, id]);
    }
  }

  @override
  Future<void> clearKeys(Iterable<int> ids) async {
    for (final int id in ids) {
      await _db.customStatement('UPDATE tracking_positions SET batch_key = NULL WHERE id = ?', <Object?>[id]);
    }
  }

  @override
  Future<void> remove(Iterable<int> ids) async {
    for (final int id in ids) {
      await _db.customStatement('DELETE FROM tracking_positions WHERE id = ?', <Object?>[id]);
    }
  }

  @override
  Future<int> removeOlderThan(DateTime cutoff) =>
      _purge('recorded_at_ms < ?', <Variable<Object>>[Variable.withInt(cutoff.toUtc().millisecondsSinceEpoch)]);

  @override
  Future<int> removeNotOwnedBy(String userId) =>
      _purge('user_id <> ?', <Variable<Object>>[Variable.withString(userId)]);

  @override
  Future<int> removeAll() => _purge('1 = 1', const <Variable<Object>>[]);

  /// Détache les points qui survivent d'un lot entamé, puis supprime les points visés par
  /// [condition] ; le tout dans une transaction.
  Future<int> _purge(String condition, List<Variable<Object>> variables) => _db.transaction(() async {
    await _db.customUpdate(
      'UPDATE tracking_positions SET batch_key = NULL WHERE batch_key IS NOT NULL AND batch_key IN '
      '(SELECT batch_key FROM tracking_positions WHERE batch_key IS NOT NULL AND $condition)',
      variables: variables,
    );
    return _db.customUpdate('DELETE FROM tracking_positions WHERE $condition', variables: variables);
  });

  @override
  Future<int> count() async {
    final List<QueryRow> rows = await _db.customSelect('SELECT COUNT(*) AS n FROM tracking_positions').get();
    return rows.first.read<int>('n');
  }

  StoredPosition _read(QueryRow row) => StoredPosition(
    id: row.read<int>('id'),
    userId: row.read<String>('user_id'),
    shiftId: row.read<String>('shift_id'),
    recordedAt: DateTime.fromMillisecondsSinceEpoch(row.read<int>('recorded_at_ms'), isUtc: true),
    latitude: row.read<double>('latitude'),
    longitude: row.read<double>('longitude'),
    batchKey: row.readNullable<String>('batch_key'),
  );
}

/// Base locale des positions : l'app la fournit avec la base de la file des actions
/// (`localDatabasesOverrides`). Tant qu'elle manque, la lecture lève et le suivi reste à l'arrêt.
final Provider<PositionStore> positionStoreProvider = Provider<PositionStore>(
  (Ref ref) => throw UnimplementedError('positionStoreProvider doit être fourni par l\'app'),
);
