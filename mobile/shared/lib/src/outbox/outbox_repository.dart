import 'dart:async';
import 'dart:convert';

import 'package:drift/drift.dart';

import '../api/api_operation.dart';
import '../api/idempotency_key.dart';
import 'outbox_database.dart';
import 'outbox_pending_action.dart';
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

  /// Opérations en appel direct seulement : la suppression du compte ne part jamais plus tard.
  static const Set<String> directOnlyOperationIds = <String>{'requestMyAccountDeletion'};

  /// Résultats définitifs des actions (envoyée ou refusée).
  Stream<OutboxOutcome> get outcomes => _processor.outcomes;

  /// Nombre d'actions en attente de l'utilisateur courant, isolées exclues.
  Future<int> pendingCount() => _store.pendingCount();

  Stream<int> watchPendingCount() => _store.watchPendingCount();

  /// Actions en attente de l'utilisateur courant, dans l'ordre de création, isolées
  /// et actions d'un autre compte exclues ; vide sans session. Sert à l'écran
  /// « En attente d'envoi » : lecture seule, rien n'est supprimé ni modifié.
  Future<List<OutboxPendingAction>> pendingActions() async {
    final String? userId = await _users.currentUserId();
    if (userId == null) return <OutboxPendingAction>[];
    return (await _store.pendingFor(userId)).map(OutboxPendingAction.fromEntry).toList();
  }

  /// Comme [pendingActions], relu à chaque changement de la file (premier envoi
  /// de la liste aussitôt à l'abonnement).
  ///
  /// Pas de générateur `async*` ici : son `await for` ne s'interrompt qu'au
  /// prochain élément de la file, si bien que l'abandon de l'abonnement (écran
  /// fermé) ne se terminait jamais quand la file ne changeait plus. `asyncMap`
  /// abandonne aussitôt l'abonnement à la base.
  Stream<List<OutboxPendingAction>> watchPendingActions() =>
      _store.watchNotIsolated().asyncMap((List<OutboxEntry> entries) async {
        final String? userId = await _users.currentUserId();
        return userId == null
            ? <OutboxPendingAction>[]
            : entries
                  .where((OutboxEntry e) => e.userId == userId)
                  .map(OutboxPendingAction.fromEntry)
                  .toList();
      });

  /// Clé d'idempotence de la plus ancienne action en attente de [operation]
  /// (même méthode et même chemin) pour l'utilisateur courant, `null` s'il n'y
  /// en a pas ou sans session. Les actions d'un autre compte et les actions
  /// isolées ne sont jamais rendues. Ne donne que la clé, jamais le contenu.
  ///
  /// [path] : chemin concret exact à retrouver (`/api/v1/rides/{id}/arrive` avec
  /// l'identifiant en clair), pour une opération dont le chemin a des paramètres,
  /// comme le même [path] passé à [enqueue]. Sans [path], le chemin du contrat
  /// de [operation] est comparé tel quel.
  Future<String?> pendingKeyFor(ApiOperation operation, {String? path}) async {
    final String? userId = await _users.currentUserId();
    if (userId == null) return null;
    final String target = path ?? operation.path;
    final List<OutboxEntry> entries = await _store.pendingFor(userId);
    for (final OutboxEntry entry in entries) {
      if (entry.method == operation.method && entry.path == target) return entry.idempotencyKey;
    }
    return null;
  }

  /// Comme [pendingKeyFor], pour une opération dont le chemin ne change pas d'une
  /// demande à l'autre et dont la cible est dans le corps JSON (`rideId` de
  /// `recordCashPayment`) : ne rend que la clé de la plus ancienne action en
  /// attente dont le corps décodé satisfait [bodyMatches]. Le corps n'est jamais
  /// rendu à l'appelant : seul le prédicat le voit, et il ne doit ni le garder ni
  /// le journaliser. Un corps absent ou illisible ne correspond jamais. Les actions
  /// d'un autre compte et les actions isolées ne sont jamais examinées.
  Future<String?> pendingKeyForBody(
    ApiOperation operation, {
    String? path,
    required bool Function(Object? body) bodyMatches,
  }) async {
    final String? userId = await _users.currentUserId();
    if (userId == null) return null;
    final String target = path ?? operation.path;
    final List<OutboxEntry> entries = await _store.pendingFor(userId);
    for (final OutboxEntry entry in entries) {
      if (entry.method != operation.method || entry.path != target) continue;
      final String? raw = entry.body;
      if (raw == null) continue;
      final Object? decoded;
      try {
        decoded = jsonDecode(raw);
      } on FormatException {
        continue;
      }
      if (bodyMatches(decoded)) return entry.idempotencyKey;
    }
    return null;
  }

  /// Chemin réel de la plus ancienne action en attente de [operation] (même
  /// méthode) dont le chemin satisfait [matches], pour l'utilisateur courant ;
  /// `null` s'il n'y en a pas ou sans session. Sert à retrouver le paramètre d'un
  /// chemin (`/api/v1/driver/shifts/{id}/close`) quand on ne le connaît pas. Les
  /// actions d'un autre compte et les actions isolées ne sont jamais rendues.
  Future<String?> pendingPathFor(ApiOperation operation, {required bool Function(String path) matches}) async {
    final String? userId = await _users.currentUserId();
    if (userId == null) return null;
    final List<OutboxEntry> entries = await _store.pendingFor(userId);
    for (final OutboxEntry entry in entries) {
      if (entry.method == operation.method && matches(entry.path)) return entry.path;
    }
    return null;
  }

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
    final String key = IdempotencyKey.generate();
    // Le résultat est suivi par clé, quel que soit le cycle qui traite l'action
    // (celui-ci, un autre appel concurrent ou le lanceur).
    final Completer<EnqueueResult> settled = Completer<EnqueueResult>();
    final StreamSubscription<OutboxOutcome> watch = _processor.outcomes.listen((OutboxOutcome outcome) {
      if (outcome.idempotencyKey == key && !settled.isCompleted) settled.complete(outcome.result);
    });
    try {
      // Lecture du compte, purge et insertion forment un bloc que les transitions
      // de session (changement de compte, expiration) ne peuvent pas couper : une
      // action n'est jamais ajoutée après leur nettoyage sans être refusée.
      await _serialized(() async {
        final String? userId = await _users.currentUserId();
        if (userId == null) {
          throw const OutboxRefusedException('aucune session ouverte');
        }
        if (_expiredUsers.contains(userId)) {
          throw const OutboxRefusedException('session expirée');
        }
        // Avant toute nouvelle action, la file d'un autre compte est purgée.
        await _store.purgeNotIsolatedExcept(userId);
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
      });
      return await _send(settled, key, operation, target);
    } finally {
      await watch.cancel();
    }
  }

  /// Utilisateurs dont la session a expiré depuis leur dernière connexion : rien
  /// n'est enregistré pour eux tant qu'ils ne se reconnectent pas.
  final Set<String> _expiredUsers = <String>{};
  Future<void> _tail = Future<void>.value();

  Future<T> _serialized<T>(Future<T> Function() block) {
    final Completer<T> done = Completer<T>();
    _tail = _tail.then((_) async {
      try {
        done.complete(await block());
      } on Object catch (error, stack) {
        done.completeError(error, stack);
      }
    });
    return done.future;
  }

  /// Lance le cycle d'envoi. Pour une opération indépendante (`OutboxConfig.independentOperations`),
  /// la main est rendue dès que le sort de l'action est connu (envoyée, refusée ou gardée) : un
  /// cycle plus long, sur des actions plus anciennes, n'immobilise pas l'écran. Les autres
  /// actions attendent la fin du cycle, comme avant.
  Future<EnqueueResult> _send(
    Completer<EnqueueResult> settled,
    String key,
    ApiOperation operation,
    String target,
  ) async {
    final Future<List<OutboxOutcome>> cycle = _processor.process();
    final bool independent = _processor.config.independentOperations.any(
      (ApiOperation op) => op.method == operation.method && op.path == target,
    );
    if (independent) {
      final Completer<void> known = Completer<void>();
      final StreamSubscription<String> keptWatch = _processor.kept.listen((String k) {
        if (k == key && !known.isCompleted) known.complete();
      });
      unawaited(settled.future.then((_) {
        if (!known.isCompleted) known.complete();
      }));
      try {
        await Future.any(<Future<Object?>>[cycle, known.future]);
      } finally {
        await keptWatch.cancel();
        // Un échec tardif du cycle laissé derrière n'est pas une erreur non gérée.
        cycle.ignore();
      }
    } else {
      await cycle;
    }
    // Laisse arriver l'événement d'un cycle voisin qui aurait traité l'action.
    await Future<void>.delayed(Duration.zero);
    return settled.isCompleted ? settled.future : Queued(idempotencyKey: key);
  }

  /// Lance un cycle d'envoi ([force] : sans attendre les attentes croissantes).
  Future<List<OutboxOutcome>> process({bool force = false}) => _processor.process(force: force);

  /// Relance tout de suite les actions des opérations indépendantes gardées en file, avec leur
  /// clé, sans attendre l'attente croissante ; un `Retry-After` reçu du cœur reste respecté.
  /// Les autres actions ne sont pas touchées par cette demande.
  Future<List<OutboxOutcome>> retryIndependentNow() => _processor.process(retryIndependentNow: true);

  /// Déconnexion volontaire ou connexion de [newUserId] (`null` : déconnexion) :
  /// purge la file du compte précédent avant toute nouvelle action. Les actions
  /// isolées ne sont jamais purgées ici ; celles de [newUserId] redeviennent
  /// envoyables (reconnexion de leur auteur).
  Future<void> onUserChanged(String? newUserId) => _serialized(() async {
    if (newUserId != null) _expiredUsers.remove(newUserId);
    await _store.purgeNotIsolatedExcept(newUserId);
    if (newUserId != null) await _store.release(newUserId);
    _processor.resume();
  });

  /// Expiration de la session de [userId] (renouvellement refusé) : aucune
  /// purge. Ses actions sont isolées : gardées sans être envoyées ni affichées,
  /// jusqu'à sa reconnexion ou l'âge maximal.
  Future<void> onSessionExpired(String userId) => _serialized(() async {
    _expiredUsers.add(userId);
    await _store.isolate(userId);
  });

  /// Effacement du compte [userId] : ses actions sont supprimées, isolées comprises, sans être
  /// remises en état d'envoi et sans reprise de la file. Les autres comptes ne sont pas touchés.
  Future<void> purgeUser(String userId) => _serialized(() => _store.purgeUser(userId));

  /// Comme [onSessionExpired], quand l'app ne sait pas quel compte a expiré : met à
  /// l'écart toutes les actions pas encore isolées. Les comptes sont lus dans le même
  /// bloc que l'isolement : une action en cours d'enregistrement passe avant et est
  /// isolée aussi. À appeler une fois la session fermée : plus rien ne s'ajoute ensuite.
  Future<void> onCurrentSessionExpired() => _serialized(() async {
    final Set<String> users = <String>{
      for (final OutboxEntry entry in await _store.all())
        if (!entry.isolated) entry.userId,
    };
    _expiredUsers.addAll(users);
    for (final String userId in users) {
      await _store.isolate(userId);
    }
  });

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
    if (directOnlyOperationIds.contains(operation.operationId) ||
        normalized == ApiOperation.requestMyAccountDeletion.path) {
      throw const OutboxRefusedException('suppression du compte : jamais mise en file');
    }
  }
}
