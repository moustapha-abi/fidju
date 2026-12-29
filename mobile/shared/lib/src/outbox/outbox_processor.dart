import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;

import '../api/api_client.dart';
import '../api/api_problem.dart';
import '../session/keycloak.dart' show TokenRefreshUnavailable;
import '../api/api_operation.dart';
import 'outbox_database.dart';
import 'outbox_store.dart';
import 'outbox_types.dart';

/// Envoie les actions de la file, dans l'ordre de création, une à la fois.
///
/// Règles (ADR 0014, points 4 et 7) :
/// - seules les actions de l'utilisateur courant, non isolées, sont envoyées,
///   et sous son jeton (`ApiClient` joint le jeton de la session courante) ;
/// - 2xx ou 4xx définitive (422 compris) : l'action est supprimée aussitôt et
///   le résultat publié sur [outcomes] ;
/// - 429 d'une opération de `OutboxConfig.finalOnRateLimit` : définitif, comme une 4xx ;
/// - 5xx, autre 429, 409 `IDEMPOTENCY_REQUEST_IN_PROGRESS`, coupure : l'action est
///   gardée et renvoyée avec la même clé, après une attente croissante ; elle
///   retient celles qui la suivent ;
/// - 401 : pause jusqu'à [resume] (nouveau jeton) ;
/// - 403 `ACCOUNT_DISABLED`, `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` : le cœur ne mémorise pas ces
///   refus (ils précèdent la lecture de la clé), donc l'action n'est pas
///   supprimée (ADR 0014, point 7). Elle est gardée à l'écart avec sa clé
///   d'origine, comme à l'expiration d'une session (arbitrage 3) : ni renvoyée,
///   ni montrée, jusqu'à la reconnexion de son auteur (`OutboxRepository.onUserChanged`)
///   ou l'âge maximal. Les actions suivantes du même compte la suivent à l'écart,
///   pour que l'ordre soit conservé ; aucun résultat n'est publié sur [outcomes].
///   Seul le refus de la session courante isole : reçu en retard, après la
///   reconnexion du même compte, il laisse les actions en file (voir `_holdAside`) ;
/// - une action de plus de `OutboxConfig.maxAge` est purgée sans envoi, au
///   début de chaque cycle ;
/// - exception déclarée par l'app (`OutboxConfig.independentOperations`) : une action
///   d'une opération indépendante n'attend PAS les actions créées avant elle, mais toute
///   action ordinaire créée APRÈS elle l'attend, comme dans l'ordre strict (une fin de course
///   ne double jamais une alerte en échec). Les actions créées avant elle partent même si elle
///   reste en file (coupure, 5xx, 429, `Retry-After` propre). Chaque action indépendante est
///   suivie par sa propre attente. Entre deux actions d'un cycle, la file est relue : une action
///   indépendante créée pendant le cycle part avant la suivante, et n'attend que l'appel en cours.
///   Les actions ordinaires gardent entre elles l'ordre strict, jamais modifié : la mise à
///   l'écart (refus d'accès) vise le compte entier et garde l'ordre de création ; une pause
///   après 401, un refus d'accès ou un changement de compte pendant l'envoi d'une action
///   indépendante arrête tout le cycle. Un appel déjà en cours (lent) n'est pas interrompu
///   (`ApiClient.config.requestTimeout` par appel, 15 s par défaut) ; les appels lents d'un même
///   cycle s'additionnent, car aucun délai ne borne le cycle entier.
///
/// N'écrit aucun journal ; aucune exception ne reprend un corps de requête.
class OutboxProcessor {
  OutboxProcessor({
    required this._store,
    required this._client,
    required this._users,
    required this.config,
    DateTime Function()? now,
  }) : _now = now ?? DateTime.now;

  final OutboxStore _store;
  final ApiClient _client;
  final CurrentUserSource _users;
  final OutboxConfig config;
  final DateTime Function() _now;

  final StreamController<OutboxOutcome> _outcomes = StreamController<OutboxOutcome>.broadcast();
  final Map<String, DateTime> _notBefore = <String, DateTime>{};

  /// Clés dont l'attente vient d'un `Retry-After` du cœur : jamais sautée par `retryIndependentNow`.
  final Set<String> _serverDelayed = <String>{};
  final StreamController<String> _kept = StreamController<String>.broadcast();
  Future<void> _tail = Future<void>.value();
  bool _paused = false;

  /// Vrai quand le cycle en cours a mis les actions de l'auteur à l'écart (refus d'accès).
  bool _heldAside = false;

  /// Résultats définitifs (envoyée ou refusée) des actions de la file.
  Stream<OutboxOutcome> get outcomes => _outcomes.stream;

  /// Clé de chaque action qui reste en file à l'issue de son essai (échec, attente pas écoulée).
  /// Sert à rendre la main dès que le sort d'une action est connu.
  Stream<String> get kept => _kept.stream;

  /// Vrai après un 401, jusqu'à [resume].
  bool get isPaused => _paused;

  /// Reprend l'envoi après un nouveau jeton ou une nouvelle connexion.
  void resume() => _paused = false;

  /// Lance un cycle (les cycles s'enchaînent, jamais en parallèle) et rend les
  /// résultats définitifs obtenus pendant ce cycle. [force] ignore les attentes
  /// croissantes (retour du réseau). [retryIndependentNow] ignore l'attente croissante des
  /// actions indépendantes seulement, jamais un `Retry-After` reçu du cœur.
  Future<List<OutboxOutcome>> process({bool force = false, bool retryIndependentNow = false}) {
    final Completer<List<OutboxOutcome>> done = Completer<List<OutboxOutcome>>();
    _tail = _tail.then((_) async {
      try {
        done.complete(await _cycle(force: force, retryIndependentNow: retryIndependentNow));
      } on Object catch (error, stack) {
        done.completeError(error, stack);
      }
    });
    return done.future;
  }

  /// Purge les actions de plus de [OutboxConfig.maxAge] sans les envoyer.
  Future<int> purgeExpired() {
    final DateTime now = _now().toUtc();
    return _store.purgeCreatedBefore(
      now.subtract(config.maxAge),
      countHeldAt: config.countExpiredHeldActions ? now : null,
    );
  }

  Future<List<OutboxOutcome>> _cycle({required bool force, required bool retryIndependentNow}) async {
    final List<OutboxOutcome> outcomes = <OutboxOutcome>[];
    await purgeExpired();
    if (_paused) return outcomes;
    final String? userId = await _users.currentUserId();
    if (userId == null) return outcomes;

    _heldAside = false;
    // Une attente n'est oubliée que si son action a quitté la base : une action à l'écart ou
    // d'un autre compte garde la sienne pour la reconnexion de son auteur.
    final Set<String> stored = await _store.keys();
    _notBefore.removeWhere((String key, _) => !stored.contains(key));
    _serverDelayed.removeWhere((String key) => !_notBefore.containsKey(key));
    final Set<String> tried = <String>{};
    final Set<String> keptIndependent = <String>{};
    // Indépendantes laissées par leur attente croissante : un seul essai de plus par cycle.
    final Set<String> waitingIndependent = <String>{};
    while (true) {
      // La file est relue à chaque tour : une action indépendante créée pendant le cycle part
      // avant l'action ordinaire suivante.
      final List<OutboxEntry> entries = await _store.pendingFor(userId);
      for (final OutboxEntry entry in entries.where(_isIndependent)) {
        if (!tried.add(entry.idempotencyKey)) continue;
        final _Step step = await _step(entry, userId, force, retryIndependentNow, outcomes);
        if (step == _Step.stop) return outcomes;
        if (step == _Step.done) continue;
        keptIndependent.add(entry.idempotencyKey);
        if (step == _Step.waiting) waitingIndependent.add(entry.idempotencyKey);
        if (step == _Step.kept && (_paused || _heldAside || await _users.currentUserId() != userId)) {
          return outcomes;
        }
      }
      // Première action ordinaire : elle n'attend pas les actions indépendantes créées après
      // elle, mais attend celles créées avant elle qui sont restées en file.
      final int ordinary = entries.indexWhere((OutboxEntry e) => !_isIndependent(e));
      if (ordinary < 0) return outcomes;
      final int blockedBy = entries.indexWhere(
        (OutboxEntry e) => keptIndependent.contains(e.idempotencyKey) && _isIndependent(e),
      );
      // Une action ordinaire due (ou seulement retenue par l'alerte) ne passe pas avant une
      // alerte gardée : l'alerte est tentée d'abord, sans son attente croissante (un
      // `Retry-After` du cœur reste respecté), une seule fois par cycle.
      final DateTime? ordinaryNotBefore = _notBefore[entries[ordinary].idempotencyKey];
      final bool ordinaryDue = force || ordinaryNotBefore == null || !_now().isBefore(ordinaryNotBefore);
      if (ordinaryDue && waitingIndependent.isNotEmpty) {
        final List<OutboxEntry> toRetry = <OutboxEntry>[
          for (final OutboxEntry e in entries)
            if (waitingIndependent.contains(e.idempotencyKey) && !_serverDelayed.contains(e.idempotencyKey)) e,
        ];
        waitingIndependent.clear();
        for (final OutboxEntry entry in toRetry) {
          final _Step step = await _step(entry, userId, force, true, outcomes);
          if (step == _Step.stop) return outcomes;
          if (step == _Step.done) {
            keptIndependent.remove(entry.idempotencyKey);
          } else if (step == _Step.kept && (_paused || _heldAside || await _users.currentUserId() != userId)) {
            return outcomes;
          }
        }
        if (toRetry.isNotEmpty) continue;
      }
      if (blockedBy >= 0 && blockedBy < ordinary) return outcomes;
      final _Step step = await _step(entries[ordinary], userId, force, retryIndependentNow, outcomes);
      if (step != _Step.done) return outcomes;
    }
  }

  bool _isIndependent(OutboxEntry entry) => config.independentOperations.any(
    (ApiOperation op) => op.method == entry.method && op.path == entry.path,
  );

  bool _isFinalOnRateLimit(OutboxEntry entry) => config.finalOnRateLimit.any(
    (ApiOperation op) => op.method == entry.method && _matchesPath(op.path, entry.path),
  );

  /// Vrai si [path] est le chemin [template], chaque `{paramètre}` valant un segment non vide.
  static bool _matchesPath(String template, String path) {
    final String pattern = template
        .split('/')
        .map((String s) => s.startsWith('{') && s.endsWith('}') ? '[^/]+' : RegExp.escape(s))
        .join('/');
    return RegExp('^$pattern\$').hasMatch(path);
  }

  /// Traite une action du cycle : attente, compte, âge maximal, envoi.
  Future<_Step> _step(
    OutboxEntry entry,
    String userId,
    bool force,
    bool retryIndependentNow,
    List<OutboxOutcome> outcomes,
  ) async {
    final DateTime? notBefore = _notBefore[entry.idempotencyKey];
    final bool skipBackoff =
        retryIndependentNow && _isIndependent(entry) && !_serverDelayed.contains(entry.idempotencyKey);
    if (!force && !skipBackoff && notBefore != null && _now().isBefore(notBefore)) {
      _kept.add(entry.idempotencyKey);
      return _Step.waiting;
    }
    // Le compte a pu changer pendant le cycle : jamais sous le jeton d'un autre.
    if (await _users.currentUserId() != userId) return _Step.stop;
    // Les envois précédents ont pu faire passer l'action au-delà de l'âge maximal : elle est
    // supprimée, jamais envoyée (la clé a pu expirer côté serveur, ADR 0014, point 7).
    if (entry.createdAt.toUtc().isBefore(_now().toUtc().subtract(config.maxAge))) {
      _notBefore.remove(entry.idempotencyKey);
      await _store.expire(entry, countHeldAt: config.countExpiredHeldActions ? _now().toUtc() : null);
      return _Step.done;
    }
    final OutboxOutcome? outcome = await _attempt(entry);
    if (outcome == null) {
      _kept.add(entry.idempotencyKey);
      return _Step.kept;
    }
    outcomes.add(outcome);
    return _Step.done;
  }

  /// Envoie [entry]. Rend le résultat définitif, ou `null` si l'action reste
  /// en file (et que le cycle doit s'arrêter).
  Future<OutboxOutcome?> _attempt(OutboxEntry entry) async {
    final Object? body;
    try {
      body = entry.body == null ? null : jsonDecode(entry.body!);
    } on FormatException {
      // Ligne illisible : ne retient pas les actions suivantes.
      const ApiProblem corrupted = ApiProblem(status: 400, code: 'OUTBOX_CORRUPTED');
      await _finish(entry, const Rejected(corrupted));
      return OutboxOutcome(entry.idempotencyKey, const Rejected(corrupted));
    }
    // Repère de la session d'envoi, relevé au même instant que `runAs`.
    final Object? sessionMark = _users.currentSessionMark();
    try {
      // Sous la session de l'auteur seulement : jamais sous le jeton d'un autre.
      final ApiResponse response = await _users.runAs(entry.userId, () => _send(entry, body));
      await _finish(entry, Sent(response));
      return OutboxOutcome(entry.idempotencyKey, Sent(response));
    } on ApiProblem catch (problem) {
      if (problem.isAccessRefusal) {
        await _holdAside(entry, problem.code ?? '${problem.status}', sessionMark);
        return null;
      }
      switch (problem.kind) {
        case ApiErrorKind.retryNow:
          await _keep(entry, problem.code ?? '${problem.status}', _backoff(entry.attempts + 1));
          return null;
        case ApiErrorKind.retryAfter:
          if (problem.status == 429 && _isFinalOnRateLimit(entry)) {
            await _finish(entry, Rejected(problem));
            return OutboxOutcome(entry.idempotencyKey, Rejected(problem));
          }
          await _keep(
            entry,
            problem.code ?? '${problem.status}',
            problem.retryAfter ?? config.defaultRetryAfter,
            fromServer: true,
          );
          return null;
        case ApiErrorKind.authRequired:
          // Le refus ne concerne que la session de l'auteur : si le compte a
          // changé depuis, la file du nouveau compte n'est pas mise en pause.
          if (await _users.currentUserId() == entry.userId) _paused = true;
          await _keep(entry, problem.code ?? '${problem.status}', Duration.zero);
          return null;
        case ApiErrorKind.userFixable:
        case ApiErrorKind.definitive:
        case ApiErrorKind.unknown:
          await _finish(entry, Rejected(problem));
          return OutboxOutcome(entry.idempotencyKey, Rejected(problem));
      }
    } on NetworkUnavailable {
      await _keep(entry, 'NETWORK', _backoff(entry.attempts + 1));
      return null;
    } on TokenRefreshUnavailable {
      // Renouvellement du jeton momentanément impossible (Keycloak 503) : ce
      // n'est pas un refus de session. Action conservée, attente croissante.
      await _keep(entry, 'TOKEN_REFRESH_UNAVAILABLE', _backoff(entry.attempts + 1));
      return null;
    } on OutboxUserChanged {
      // Rien n'est parti : l'action reste en file, intacte, et le cycle s'arrête.
      return null;
    }
  }

  Future<void> _finish(OutboxEntry entry, EnqueueResult result) async {
    _notBefore.remove(entry.idempotencyKey);
    _serverDelayed.remove(entry.idempotencyKey);
    await _store.delete(entry.idempotencyKey);
    _outcomes.add(OutboxOutcome(entry.idempotencyKey, result));
  }

  /// Met à l'écart les actions de l'auteur de [entry] après un refus du compte ou
  /// du téléphone : aucune n'est supprimée ni renvoyée. Mises à l'écart par la
  /// même voie que l'expiration de la session, elles ne repartent qu'à la
  /// reconnexion de leur auteur. Aucune attente croissante : rien ne reprend
  /// avant cette reconnexion, donc aucune boucle, même après un redémarrage.
  ///
  /// Le refus ne concerne que la session qui l'a reçu ([sessionMark]). Reçu en
  /// retard, après une déconnexion puis une reconnexion du même compte, il ne
  /// touche pas la nouvelle session : l'action reste en file avec sa clé, non
  /// isolée, et repart sous la nouvelle session au cycle suivant. La session
  /// déjà terminée par ce refus, ou un autre compte connecté, n'empêchent pas
  /// la mise à l'écart. Le contrôle est refait après l'écriture : une connexion
  /// arrivée pendant l'écriture libère aussitôt ce qui vient d'être isolé.
  Future<void> _holdAside(OutboxEntry entry, String errorCode, Object? sessionMark) async {
    _notBefore.remove(entry.idempotencyKey);
    if (!_users.refusalStillApplies(entry.userId, sessionMark)) {
      await _store.recordAttempt(entry, errorCode);
      return;
    }
    _heldAside = true;
    await _store.isolate(entry.userId);
    await _store.recordAttempt(entry, errorCode);
    if (!_users.refusalStillApplies(entry.userId, sessionMark)) await _store.release(entry.userId);
  }

  Future<void> _keep(OutboxEntry entry, String errorCode, Duration wait, {bool fromServer = false}) async {
    _notBefore[entry.idempotencyKey] = _now().add(wait);
    if (fromServer) {
      _serverDelayed.add(entry.idempotencyKey);
    } else {
      _serverDelayed.remove(entry.idempotencyKey);
    }
    await _store.recordAttempt(entry, errorCode);
  }

  /// Attente croissante : base, doublée à chaque échec, plafonnée.
  Duration _backoff(int attempts) {
    final int factor = 1 << math.min(attempts - 1, 20);
    final Duration wait = config.baseBackoff * factor;
    return wait > config.maxBackoff ? config.maxBackoff : wait;
  }

  Future<ApiResponse> _send(OutboxEntry entry, Object? body) {
    final String key = entry.idempotencyKey;
    switch (entry.method) {
      case 'POST':
        return _client.post(entry.path, body: body, idempotencyKey: key);
      case 'PUT':
        return _client.put(entry.path, body: body, idempotencyKey: key);
      case 'PATCH':
        return _client.patch(entry.path, body: body, idempotencyKey: key);
      case 'DELETE':
        return _client.delete(entry.path, idempotencyKey: key);
    }
    // Méthode inconnue : jamais enregistrée par OutboxRepository.enqueue.
    return Future<ApiResponse>.error(
      const ApiProblem(status: 400, code: 'OUTBOX_UNSUPPORTED_METHOD'),
    );
  }

  /// Libère le flux de résultats.
  Future<void> dispose() async {
    await _kept.close();
    await _outcomes.close();
  }
}

/// Issue du traitement d'une action dans un cycle.
enum _Step {
  /// Envoyée, refusée ou purgée : la suivante peut partir.
  done,

  /// Attente croissante pas écoulée.
  waiting,

  /// Gardée en file après un échec.
  kept,

  /// Le compte a changé : plus rien ne part dans ce cycle.
  stop,
}
