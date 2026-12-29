import 'package:drift/drift.dart';

import 'outbox_database.dart';
import 'outbox_held.dart';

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

  /// Toutes les lignes, isolées comprises (diagnostic et tests).
  Future<List<OutboxEntry>> all() =>
      (_db.select(_table)..orderBy(<OrderingTerm Function($OutboxActionsTable)>[
            ($OutboxActionsTable t) => OrderingTerm.asc(t.id),
          ]))
          .get();

  Future<void> delete(String idempotencyKey) =>
      (_db.delete(_table)..where(($OutboxActionsTable t) => t.idempotencyKey.equals(idempotencyKey))).go();

  /// Supprime toutes les actions de [userId], isolées comprises, puis les marques `outbox_held`
  /// sans action.
  Future<void> purgeUser(String userId) async {
    await (_db.delete(_table)..where(($OutboxActionsTable t) => t.userId.equals(userId))).go();
    await _deleteOrphanHeldKeys();
  }

  /// Supprime, isolées comprises, les actions créées avant [cutoff], puis les marques
  /// `outbox_held` sans action. Avec [countHeldAt] (heure de la suppression), les actions
  /// supprimées qui ont été gardées s'ajoutent d'abord aux totaux, dans la même
  /// transaction ; `null` : rien n'est compté, et aucune transaction n'est ouverte (elle
  /// allongerait chaque cycle de la file pour rien).
  Future<int> purgeCreatedBefore(DateTime cutoff, {DateTime? countHeldAt}) {
    Future<int> purge() async {
      final int deleted = await (_db.delete(
        _table,
      )..where(($OutboxActionsTable t) => t.createdAt.isSmallerThanValue(cutoff))).go();
      await _deleteOrphanHeldKeys();
      return deleted;
    }

    if (countHeldAt == null) return purge();
    return _db.transaction(() async {
      await _startHeldCounters(countHeldAt);
      final Set<String> held = await _heldKeys();
      final List<OutboxEntry> old = await (_db.select(
        _table,
      )..where(($OutboxActionsTable t) => t.createdAt.isSmallerThanValue(cutoff))).get();
      for (final OutboxEntry entry in old) {
        if (entry.isolated || held.contains(entry.idempotencyKey)) await _countExpired(entry);
      }
      return purge();
    });
  }

  /// Supprime l'action [entry], trop ancienne pour être envoyée. Avec [countHeldAt] (heure
  /// de la suppression), elle s'ajoute aux totaux si elle a été gardée.
  Future<void> expire(OutboxEntry entry, {DateTime? countHeldAt}) {
    if (countHeldAt == null) return delete(entry.idempotencyKey);
    return _db.transaction(() async {
      await _startHeldCounters(countHeldAt);
      final bool held = (await _heldKeys()).contains(entry.idempotencyKey);
      final int deleted = await (_db.delete(
        _table,
      )..where(($OutboxActionsTable t) => t.idempotencyKey.equals(entry.idempotencyKey))).go();
      // Comptée seulement si c'est bien cet appel qui l'a supprimée : jamais deux fois.
      if (deleted == 1 && (held || entry.isolated)) await _countExpired(entry);
    });
  }

  Future<void> _deleteOrphanHeldKeys() => _db.customStatement(
    'DELETE FROM outbox_held WHERE idempotency_key NOT IN (SELECT idempotency_key FROM outbox_actions)',
  );

  /// Pose le départ des totaux s'il n'y en a pas : au plus tard à la première suppression
  /// comptée, pour qu'il ne soit jamais postérieur à une suppression qu'il couvre.
  Future<void> _startHeldCounters(DateTime now) => _db.customStatement(
    'INSERT OR IGNORE INTO outbox_held_state (id, counters_started_at) VALUES (1, ?)',
    <Object?>[now.toUtc().millisecondsSinceEpoch],
  );

  Future<Set<String>> _heldKeys() async => <String>{
    for (final QueryRow row in await _db.customSelect('SELECT idempotency_key FROM outbox_held').get())
      row.read<String>('idempotency_key'),
  };

  static final RegExp _uuid = RegExp('[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}');

  Future<void> _countExpired(OutboxEntry entry) => _db.customStatement(
    'INSERT INTO outbox_held_expired (user_id, method, route, total, acknowledged) VALUES (?, ?, ?, 1, 0) '
    'ON CONFLICT (user_id, method, route) DO UPDATE SET total = total + 1',
    <Object?>[entry.userId, entry.method, entry.path.replaceAll(_uuid, '{id}')],
  );

  /// Ce que le téléphone garde pour des chauffeurs déconnectés, lu d'un seul bloc : les
  /// actions à l'écart, celles qui l'ont été et attendent encore la réponse du cœur, et les
  /// totaux des suppressions. [now] devient le départ des totaux s'il n'y en a pas encore.
  /// Ne lit aucun corps de requête.
  Future<HeldSnapshot> heldSnapshot({required DateTime now}) => _db.transaction(() async {
    await _startHeldCounters(now);
    final QueryRow state = await _db
        .customSelect('SELECT counters_started_at FROM outbox_held_state WHERE id = 1')
        .getSingle();
    final List<QueryRow> actions = await _db
        .customSelect(
          'SELECT user_id, method, path, created_at FROM outbox_actions WHERE isolated = 1 '
          'OR idempotency_key IN (SELECT idempotency_key FROM outbox_held) ORDER BY id',
        )
        .get();
    final List<QueryRow> expired = await _db
        .customSelect(
          'SELECT user_id, method, route, total, acknowledged FROM outbox_held_expired '
          'ORDER BY user_id, method, route',
        )
        .get();
    return HeldSnapshot(
      countersStartedAt: DateTime.fromMillisecondsSinceEpoch(state.read<int>('counters_started_at'), isUtc: true),
      actions: <HeldAction>[
        for (final QueryRow row in actions)
          HeldAction(
            userId: row.read<String>('user_id'),
            method: row.read<String>('method'),
            path: row.read<String>('path'),
            createdAt: row.read<DateTime>('created_at').toUtc(),
          ),
      ],
      expired: <HeldExpiredCount>[
        for (final QueryRow row in expired)
          HeldExpiredCount(
            userId: row.read<String>('user_id'),
            method: row.read<String>('method'),
            route: row.read<String>('route'),
            total: row.read<int>('total'),
            acknowledged: row.read<int>('acknowledged'),
          ),
      ],
    );
  });

  /// Retient que le cœur a reçu les totaux [sent] (leur `total` au moment de l'envoi). Les
  /// totaux eux-mêmes ne sont jamais remis à zéro.
  Future<void> acknowledgeHeldExpired(List<HeldExpiredCount> sent) => _db.transaction(() async {
    for (final HeldExpiredCount count in sent) {
      await _db.customStatement(
        'UPDATE outbox_held_expired SET acknowledged = MAX(acknowledged, ?) '
        'WHERE user_id = ? AND method = ? AND route = ?',
        <Object?>[count.total, count.userId, count.method, count.route],
      );
    }
  });

  /// Supprime les actions non isolées qui n'appartiennent pas à [userId]
  /// (toutes si [userId] est `null`). Les actions isolées ne sont jamais touchées.
  Future<int> purgeNotIsolatedExcept(String? userId) =>
      (_db.delete(_table)..where(($OutboxActionsTable t) {
            final Expression<bool> notIsolated = t.isolated.equals(false);
            return userId == null ? notIsolated : notIsolated & t.userId.equals(userId).not();
          }))
          .go();

  /// Met à l'écart les actions non isolées de [userId] et les marque comme gardées.
  Future<int> isolate(String userId) => _db.transaction(() async {
    await _db.customStatement(
      'INSERT OR IGNORE INTO outbox_held (idempotency_key) '
      'SELECT idempotency_key FROM outbox_actions WHERE user_id = ? AND isolated = 0',
      <Object?>[userId],
    );
    return (_db.update(_table)..where(($OutboxActionsTable t) => t.userId.equals(userId) & t.isolated.equals(false)))
        .write(const OutboxActionsCompanion(isolated: Value<bool>(true)));
  });

  /// Rend envoyables les actions isolées de [userId] (reconnexion de leur auteur).
  Future<int> release(String userId) => _db.transaction(() async {
    // Action isolée avant l'existence de `outbox_held` : marquée ici, pour rester signalée.
    await _db.customStatement(
      'INSERT OR IGNORE INTO outbox_held (idempotency_key) '
      'SELECT idempotency_key FROM outbox_actions WHERE user_id = ? AND isolated = 1',
      <Object?>[userId],
    );
    return (_db.update(_table)..where(($OutboxActionsTable t) => t.userId.equals(userId) & t.isolated.equals(true)))
        .write(const OutboxActionsCompanion(isolated: Value<bool>(false)));
  });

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
