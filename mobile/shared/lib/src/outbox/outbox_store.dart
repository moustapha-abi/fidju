import 'package:drift/drift.dart';

import 'outbox_database.dart';

/// Accès aux lignes de la file. Aucune règle métier : voir `OutboxRepository`
/// et `OutboxProcessor`.
class OutboxStore {
  OutboxStore(this._db);

  final OutboxDatabase _db;

  $OutboxActionsTable get _table => _db.outboxActions;

  Future<void> insert(OutboxActionsCompanion action) => _db.into(_table).insert(action);

  /// Actions de [userId] non isolées, dans l'ordre de création.
  Future<List<OutboxEntry>> pendingFor(String userId) =>
      (_db.select(_table)
            ..where(($OutboxActionsTable t) => t.userId.equals(userId) & t.isolated.equals(false))
            ..orderBy(<OrderingTerm Function($OutboxActionsTable)>[
              ($OutboxActionsTable t) => OrderingTerm.asc(t.id),
            ]))
          .get();

  /// Actions non isolées, dans l'ordre de création, relues à chaque changement de
  /// la table (tous comptes : le filtre par compte est fait par `OutboxRepository`).
  Stream<List<OutboxEntry>> watchNotIsolated() =>
      (_db.select(_table)
            ..where(($OutboxActionsTable t) => t.isolated.equals(false))
            ..orderBy(<OrderingTerm Function($OutboxActionsTable)>[
              ($OutboxActionsTable t) => OrderingTerm.asc(t.id),
            ]))
          .watch();

  /// Clés de toutes les actions, isolées et autres comptes compris ; ne lit que cette colonne.
  Future<Set<String>> keys() async {
    final JoinedSelectStatement<$OutboxActionsTable, OutboxEntry> query = _db.selectOnly(_table)
      ..addColumns(<Expression<Object>>[_table.idempotencyKey]);
    return <String>{for (final TypedResult row in await query.get()) row.read(_table.idempotencyKey)!};
  }

  /// Toutes les lignes, isolées comprises (mise à l'écart, diagnostic et tests).
  Future<List<OutboxEntry>> all() =>
      (_db.select(_table)..orderBy(<OrderingTerm Function($OutboxActionsTable)>[
            ($OutboxActionsTable t) => OrderingTerm.asc(t.id),
          ]))
          .get();

  Future<void> delete(String idempotencyKey) =>
      (_db.delete(_table)..where(($OutboxActionsTable t) => t.idempotencyKey.equals(idempotencyKey))).go();

  /// Supprime, isolées comprises, les actions créées avant [cutoff].
  Future<int> purgeCreatedBefore(DateTime cutoff) =>
      (_db.delete(_table)..where(($OutboxActionsTable t) => t.createdAt.isSmallerThanValue(cutoff))).go();

  /// Supprime les actions non isolées qui n'appartiennent pas à [userId]
  /// (toutes si [userId] est `null`). Les actions isolées ne sont jamais touchées.
  Future<int> purgeNotIsolatedExcept(String? userId) =>
      (_db.delete(_table)..where(($OutboxActionsTable t) {
            final Expression<bool> notIsolated = t.isolated.equals(false);
            return userId == null ? notIsolated : notIsolated & t.userId.equals(userId).not();
          }))
          .go();

  /// Met à l'écart les actions non isolées de [userId].
  Future<int> isolate(String userId) =>
      (_db.update(_table)..where(($OutboxActionsTable t) => t.userId.equals(userId) & t.isolated.equals(false)))
          .write(const OutboxActionsCompanion(isolated: Value<bool>(true)));

  /// Rend envoyables les actions isolées de [userId] (reconnexion de leur auteur).
  Future<int> release(String userId) =>
      (_db.update(_table)..where(($OutboxActionsTable t) => t.userId.equals(userId) & t.isolated.equals(true)))
          .write(const OutboxActionsCompanion(isolated: Value<bool>(false)));

  Future<void> recordAttempt(OutboxEntry entry, String errorCode) =>
      (_db.update(_table)..where(($OutboxActionsTable t) => t.idempotencyKey.equals(entry.idempotencyKey))).write(
        OutboxActionsCompanion(
          attempts: Value<int>(entry.attempts + 1),
          lastErrorCode: Value<String?>(errorCode),
        ),
      );

  Future<int> pendingCount() async {
    final Expression<int> count = countAll();
    final JoinedSelectStatement<$OutboxActionsTable, OutboxEntry> query = _db.selectOnly(_table)
      ..addColumns(<Expression<Object>>[count])
      ..where(_table.isolated.equals(false));
    return (await query.getSingle()).read(count)!;
  }

  /// Nombre d'actions en attente (non isolées), mis à jour à chaque changement.
  Stream<int> watchPendingCount() {
    final Expression<int> count = countAll();
    final JoinedSelectStatement<$OutboxActionsTable, OutboxEntry> query = _db.selectOnly(_table)
      ..addColumns(<Expression<Object>>[count])
      ..where(_table.isolated.equals(false));
    return query.map((TypedResult row) => row.read(count)!).watchSingle();
  }
}
