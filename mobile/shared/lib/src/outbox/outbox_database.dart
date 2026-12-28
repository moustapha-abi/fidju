import 'package:drift/drift.dart';

part 'outbox_database.g.dart';

/// Actions en attente d'envoi (ADR 0014, point 4).
///
/// Ne contient jamais d'en-tête `Authorization`, de jeton, de mot de passe ni de
/// code SMS : seulement de quoi rejouer la requête sous le jeton de son auteur.
/// L'ordre de création est l'ordre de [id].
@DataClassName('OutboxEntry')
class OutboxActions extends Table {
  IntColumn get id => integer().autoIncrement()();

  /// `Idempotency-Key` (UUID v4), générée une fois et gardée à chaque renvoi.
  TextColumn get idempotencyKey => text().unique()();

  /// Identifiant de l'utilisateur qui a créé l'action : elle n'est renvoyée que
  /// sous son jeton (ADR 0014, point 7).
  TextColumn get userId => text()();

  TextColumn get method => text()();
  TextColumn get path => text()();

  /// Corps JSON, sans secret d'authentification.
  TextColumn get body => text().nullable()();

  /// Heure d'enregistrement (UTC).
  DateTimeColumn get createdAt => dateTime()();

  /// Heure de l'action sur l'appareil, si l'appelant la fournit. Information
  /// seulement : l'appelant la place lui-même dans le corps quand la route
  /// accepte `occurredAt`.
  DateTimeColumn get occurredAt => dateTime().nullable()();

  IntColumn get attempts => integer().withDefault(const Constant(0))();

  /// Dernier code d'erreur : code métier du cœur, `NETWORK` ou statut HTTP.
  TextColumn get lastErrorCode => text().nullable()();

  /// Vrai pour une action d'une session expirée : gardée sans être envoyée ni
  /// affichée, jusqu'à la reconnexion de son auteur ou l'âge maximal.
  BoolColumn get isolated => boolean().withDefault(const Constant(false))();
}

/// Base locale de la file d'actions. L'exécuteur (SQLite natif, chiffré ou non)
/// est fourni par l'app ; les tests utilisent une base en mémoire.
@DriftDatabase(tables: <Type>[OutboxActions])
class OutboxDatabase extends _$OutboxDatabase {
  OutboxDatabase(super.executor);

  @override
  int get schemaVersion => 1;

  /// Tables des actions gardées (ADR 0092), en SQL explicite à côté du schéma drift :
  /// - `outbox_held` : clés des actions mises à l'écart au moins une fois, pour les
  ///   reconnaître encore après la reconnexion de leur auteur ;
  /// - `outbox_held_expired` : total cumulé des actions gardées supprimées à 72 heures,
  ///   sans identifiant de course ni corps, et la part déjà reçue par le cœur ;
  /// - `outbox_held_state` : départ de ces totaux, perdu avec eux.
  ///
  /// Créées à chaque ouverture si elles manquent (base installée avant elles comprise).
  @override
  MigrationStrategy get migration => MigrationStrategy(
    beforeOpen: (OpeningDetails details) async {
      await customStatement('CREATE TABLE IF NOT EXISTS outbox_held (idempotency_key TEXT NOT NULL PRIMARY KEY)');
      await customStatement(
        'CREATE TABLE IF NOT EXISTS outbox_held_expired (user_id TEXT NOT NULL, method TEXT NOT NULL, '
        'route TEXT NOT NULL, total INTEGER NOT NULL, acknowledged INTEGER NOT NULL, '
        'PRIMARY KEY (user_id, method, route))',
      );
      await customStatement(
        'CREATE TABLE IF NOT EXISTS outbox_held_state (id INTEGER NOT NULL PRIMARY KEY, '
        'counters_started_at INTEGER NOT NULL)',
      );
    },
  );
}
