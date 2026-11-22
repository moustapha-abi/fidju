import 'dart:async';
import 'dart:convert';

import 'package:drift/drift.dart';

import '../api/api_operation.dart';
import '../api/idempotency_key.dart';
import 'outbox_database.dart';
import 'outbox_processor.dart';
import 'outbox_store.dart';
import 'outbox_types.dart';

/// Point d'entrée de la file locale : enregistre une action avec sa clé
/// d'idempotence AVANT l'envoi, tente l'envoi aussitôt, et gère le lien entre
/// les actions et l'utilisateur (ADR 0014, points 4 et 7).
class OutboxRepository {
  OutboxRepository({
    required this._store,
    required this._processor,
    required this._users,
    DateTime Function()? now,
  }) : _now = now ?? DateTime.now;

  final OutboxStore _store;
  final OutboxProcessor _processor;
  final CurrentUserSource _users;
  final DateTime Function() _now;

  /// Chemins jamais mis en file : toute route d'authentification.
  static const String authPathPrefix = '/api/v1/auth/';

  /// Opérations d'authentification jamais mises en file.
  static const Set<String> authOperationIds = <String>{'requestOtp', 'verifyOtp'};

  /// Résultats définitifs des actions (envoyée ou refusée).
  Stream<OutboxOutcome> get outcomes => _processor.outcomes;

  /// Nombre d'actions en attente de l'utilisateur courant, isolées exclues.
  Future<int> pendingCount() => _store.pendingCount();

  Stream<int> watchPendingCount() => _store.watchPendingCount();

  /// Enregistre l'action avec une nouvelle clé d'idempotence, puis tente de
  /// l'envoyer aussitôt. [path] remplace le chemin de [operation] quand celui-ci
  /// a des paramètres (`/api/v1/rides/{id}`).
  ///
  /// Refuse (exception, rien d'écrit) une route d'authentification
  /// (`/api/v1/auth/`, `requestOtp`, `verifyOtp`) et toute lecture.
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  }) async {
    final String target = path ?? operation.path;
    _refuseIfForbidden(operation, target);
    final String? userId = await _users.currentUserId();
    if (userId == null) {
      throw const OutboxRefusedException('aucune session ouverte');
    }
    // Avant toute nouvelle action, la file d'un autre compte est purgée.
    await _store.purgeNotIsolatedExcept(userId);

    final String key = IdempotencyKey.generate();
    // Le résultat est suivi par clé, quel que soit le cycle qui traite l'action
    // (celui-ci, un autre appel concurrent ou le lanceur).
    final Completer<EnqueueResult> settled = Completer<EnqueueResult>();
    final StreamSubscription<OutboxOutcome> watch = _processor.outcomes.listen((OutboxOutcome outcome) {
      if (outcome.idempotencyKey == key && !settled.isCompleted) settled.complete(outcome.result);
    });
    try {
      return await _insertAndSend(key, userId, operation, target, body, occurredAt, settled);
    } finally {
      await watch.cancel();
    }
  }

  Future<EnqueueResult> _insertAndSend(
    String key,
    String userId,
    ApiOperation operation,
    String target,
    Object? body,
    DateTime? occurredAt,
    Completer<EnqueueResult> settled,
  ) async {
    await _store.insert(
      OutboxActionsCompanion.insert(
        idempotencyKey: key,
        userId: userId,
        method: operation.method,
        path: target,
        body: Value<String?>(body == null ? null : jsonEncode(body)),
        createdAt: _now().toUtc(),
        occurredAt: Value<DateTime?>(occurredAt?.toUtc()),
      ),
    );
    await _processor.process();
    // Laisse arriver l'événement d'un cycle voisin qui aurait traité l'action.
    await Future<void>.delayed(Duration.zero);
    return settled.isCompleted ? settled.future : const Queued();
  }

  /// Lance un cycle d'envoi ([force] : sans attendre les attentes croissantes).
  Future<List<OutboxOutcome>> process({bool force = false}) => _processor.process(force: force);

  /// Déconnexion volontaire ou connexion de [newUserId] (`null` : déconnexion) :
  /// purge la file du compte précédent avant toute nouvelle action. Les actions
  /// isolées ne sont jamais purgées ici ; celles de [newUserId] redeviennent
  /// envoyables (reconnexion de leur auteur).
  Future<void> onUserChanged(String? newUserId) async {
    await _store.purgeNotIsolatedExcept(newUserId);
    if (newUserId != null) await _store.release(newUserId);
    _processor.resume();
  }

  /// Expiration de la session de [userId] (renouvellement refusé) : aucune
  /// purge. Ses actions sont isolées : gardées sans être envoyées ni affichées,
  /// jusqu'à sa reconnexion ou l'âge maximal.
  Future<void> onSessionExpired(String userId) => _store.isolate(userId);

  static void _refuseIfForbidden(ApiOperation operation, String path) {
    if (!operation.isModification) {
      throw const OutboxRefusedException('lecture : jamais mise en file');
    }
    // Chemin normalisé (« . », « .. », casse) avant la comparaison.
    final String normalized = (Uri.tryParse(path)?.normalizePath().path ?? path).toLowerCase();
    if (authOperationIds.contains(operation.operationId) ||
        normalized == authPathPrefix.substring(0, authPathPrefix.length - 1) ||
        normalized.startsWith(authPathPrefix)) {
      throw const OutboxRefusedException('route d\'authentification : jamais mise en file');
    }
  }
}
