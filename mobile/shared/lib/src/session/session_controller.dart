import 'dart:async' show Zone;


import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../api/access_token_source.dart';
import 'keycloak.dart';
import 'session_state.dart';
import 'session_tokens.dart';
import 'token_store.dart';

/// Stockage des jetons : Keystore Android, Keychain iOS. Remplaçable en test.
final Provider<TokenStore> tokenStoreProvider = Provider<TokenStore>(
  (Ref ref) => SecureTokenStore(FlutterSecureKeyValueStore()),
);

/// Renouvellement des jetons, choisi par chaque app (par exemple
/// [PublicClientTokenRefresher] pour l'app passager). Sans surcharge, un
/// renouvellement échoue en erreur de configuration.
final Provider<TokenRefresher> tokenRefresherProvider = Provider<TokenRefresher>(
  (Ref ref) => throw StateError('Aucun TokenRefresher n\'est configuré pour cette app.'),
);

/// Fin de session auprès de Keycloak. Par défaut aucun appel : l'app branche
/// [KeycloakSessionEnder] ou l'équivalent de son client.
final Provider<SessionEnder> sessionEnderProvider = Provider<SessionEnder>(
  (Ref ref) => const _NoSessionEnder(),
);

/// Écouteurs des changements de portée utilisateur (la file locale, mission 4).
final Provider<List<UserScopeListener>> userScopeListenersProvider =
    Provider<List<UserScopeListener>>((Ref ref) => const <UserScopeListener>[]);

/// Étapes d'une déconnexion volontaire qui ont encore besoin du jeton d'accès (retrait
/// du jeton push, L1-NOT-01). [SessionController.signOut] les exécute **avant**
/// d'effacer les jetons. Au mieux : une erreur ou un dépassement de
/// [sessionClosingTimeout] n'empêche jamais la déconnexion. Elles ne sont pas exécutées
/// quand la session prend fin sans action de l'utilisateur.
final Provider<List<Future<void> Function()>> sessionClosingStepsProvider =
    Provider<List<Future<void> Function()>>((Ref ref) => const <Future<void> Function()>[]);

/// Temps laissé à l'ensemble des étapes de [sessionClosingStepsProvider].
const Duration sessionClosingTimeout = Duration(seconds: 10);

/// Horloge de la session (UTC ou locale : seule la différence compte).
final Provider<DateTime Function()> sessionClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

final Provider<SessionConfig> sessionConfigProvider = Provider<SessionConfig>(
  (Ref ref) => const SessionConfig(),
);

/// Session de l'appareil : états déconnecté, connecté et expiré.
final AsyncNotifierProvider<SessionController, SessionState> sessionControllerProvider =
    AsyncNotifierProvider<SessionController, SessionState>(SessionController.new);

class _NoSessionEnder implements SessionEnder {
  const _NoSessionEnder();

  @override
  Future<void> end(String refreshToken) async {}
}

/// La session a changé (déconnexion, expiration, autre compte) depuis le début
/// d'une requête : elle n'est ni poursuivie ni rejouée sous le jeton d'un autre
/// utilisateur. Ne porte aucune donnée.
class SessionChanged implements Exception {
  const SessionChanged();

  @override
  String toString() => 'SessionChanged';
}

/// Clé de zone sous laquelle [SessionRequestRunner] (voir `session_request_runner.dart`)
/// indique l'époque de session d'une requête ; [SessionAccessTokenSource] la lit
/// pour ne jamais joindre le jeton d'une autre session.
const Object sessionEpochZoneKey = #fidjuSessionEpoch;

/// Session de l'utilisateur : lit le stockage au démarrage, ouvre la session
/// ([signIn], appelée par les missions de connexion), la ferme ([signOut]) et
/// renouvelle les jetons.
///
/// Les jetons ne sortent pas de ce contrôleur et du stockage sécurisé : l'état
/// publié n'en porte aucun, et aucun message d'exception n'en reprend un.
class SessionController extends AsyncNotifier<SessionState> {
  SessionTokens? _tokens;

  /// Incrémenté à chaque ouverture, fermeture ou fin de session : un
  /// renouvellement qui revient après un changement de session est écarté.
  int _epoch = 0;

  /// Incrémenté à chaque changement de jetons (voir [tokenVersion]).
  int _tokenVersion = 0;

  Future<SessionTokens?>? _renewing;

  /// File des écritures du stockage : une à la fois, dans l'ordre. Un effacement
  /// demandé pendant une écriture de jetons passe après elle et la défait.
  Future<void> _storeTail = Future<void>.value();

  /// File des transitions de session ([signIn], [signOut], fin de session) : une
  /// à la fois, de bout en bout. Une connexion attend que le nettoyage de la
  /// déconnexion précédente soit terminé : ni purge ni oubli du dernier
  /// utilisateur ne tombent dans la session suivante.
  Future<void> _transitionTail = Future<void>.value();

  /// File des demandes de l'utilisateur ([signIn], [signOut]), dans l'ordre des
  /// appels. Une déconnexion y reste dès son appel, étapes de fermeture comprises :
  /// aucune connexion ne la dépasse. La fin de session sans action de
  /// l'utilisateur n'y passe pas : elle doit pouvoir aboutir pendant ces étapes.
  Future<void> _requestTail = Future<void>.value();

  TokenStore get _store => ref.read(tokenStoreProvider);
  DateTime _now() => ref.read(sessionClockProvider)();

  /// Vrai quand la dernière mise à l'écart des actions (expiration de la session) a
  /// échoué chez un écouteur : elle est refaite avant toute purge due à la connexion
  /// d'un autre compte.
  bool _isolationPending = false;

  /// Version des jetons courants. Une requête la relève avant de partir : si
  /// elle a changé quand le cœur répond `401`, un autre appel a déjà renouvelé
  /// les jetons et il suffit de réessayer.
  int get tokenVersion => _tokenVersion;

  /// Époque de la session : change à chaque ouverture, fermeture ou fin de
  /// session, jamais à un simple renouvellement. Une requête la relève avant de
  /// partir pour ne pas être rejouée sous la session d'un autre utilisateur.
  int get sessionEpoch => _epoch;

  Future<void> _storeOp(Future<void> Function() operation) {
    final Future<void> next = _storeTail.then((_) => operation());
    _storeTail = next.then((_) {}, onError: (Object _) {});
    return next;
  }

  Future<T> _exclusive<T>(Future<T> Function() body) {
    final Future<T> result = _transitionTail.then((_) => body());
    _transitionTail = result.then((_) {}, onError: (Object _) {});
    return result;
  }

  Future<void> _inCallOrder(Future<void> Function() body) {
    final Future<void> result = _requestTail.then((_) => body());
    _requestTail = result.then((_) {}, onError: (Object _) {});
    return result;
  }

  void _requireEpoch(int? expected) {
    if (expected != null && expected != _epoch) throw const SessionChanged();
  }

  @override
  Future<SessionState> build() async {
    final SessionTokens? stored;
    try {
      stored = await _store.read();
    } on Object {
      // Jetons illisibles (clé du Keystore perdue, contenu mal formé) : aucune
      // session ne peut être rétablie, mais ce n'est pas une déconnexion volontaire.
      // Les actions que le chauffeur avait en file sont mises à l'écart comme à
      // l'expiration d'une session : sans cela, la connexion d'un autre chauffeur les
      // purgerait (ADR 0014, point 7 et arbitrage 3). Aucun jeton à effacer ici.
      if (ref.read(userScopeListenersProvider).isNotEmpty) await _notifyExpired();
      return const SessionExpired(SessionEndReason.refreshExpired);
    }
    if (stored == null) {
      // Aucun jeton. Une déconnexion volontaire menée à son terme a oublié le dernier
      // compte (`clearLastUserId`, après la purge). S'il reste un compte connu, la
      // session s'est terminée sans purge : fin d'expiration interrompue (app tuée entre
      // l'effacement des jetons et la mise à l'écart), mise à l'écart en échec (le
      // drapeau n'existe qu'en mémoire) ou déconnexion interrompue. Les actions de ce
      // compte sont mises à l'écart (refaite à chaque démarrage tant que le compte reste
      // connu), jamais laissées à la purge d'un autre chauffeur. Première installation :
      // aucun compte connu, rien à faire. Sans écouteur (app passager), rien ne change.
      if (ref.read(userScopeListenersProvider).isNotEmpty && await _hasKnownUser()) {
        await _notifyExpired();
      }
      return const SessionSignedOut();
    }
    if (stored.isRefreshExpired(_now())) {
      await _clearQuietly();
      await _notifyExpired();
      return const SessionExpired(SessionEndReason.refreshExpired);
    }
    _tokens = stored;
    return _signedIn(stored);
  }

  /// Vrai s'il reste un dernier compte connu, ou si le stockage ne permet pas de le
  /// savoir (côté prudent : les actions sont mises à l'écart).
  Future<bool> _hasKnownUser() async {
    try {
      return await _store.readLastUserId() != null;
    } on Object {
      return true;
    }
  }

  SessionSignedIn _signedIn(SessionTokens tokens) =>
      SessionSignedIn(userId: tokens.userId, accessTokenExpiresAt: tokens.accessTokenExpiresAt);

  /// Ouvre la session avec les jetons obtenus par la connexion.
  ///
  /// Si l'utilisateur diffère du dernier connu sur l'appareil, les écouteurs
  /// reçoivent [UserScopeListener.onUserChanged] **avant** l'ouverture ; si ce
  /// nettoyage échoue, la connexion échoue (une [SessionException]) plutôt que de
  /// laisser les actions d'un autre compte sur l'appareil.
  ///
  /// Appelée pendant une déconnexion, elle attend la fin de celle-ci.
  Future<void> signIn(SessionGrant grant) => _inCallOrder(() => _signIn(grant));

  Future<void> _signIn(SessionGrant grant) async {
    await future;
    final SessionTokens tokens = SessionTokens.fromGrant(grant, now: _now());
    await _exclusive(() async {
      final String? last;
      try {
        last = await _store.readLastUserId();
      } on Object {
        throw const SessionException('Stockage sécurisé indisponible.');
      }
      if (last != tokens.userId) {
        // Un autre compte (ou aucun compte connu) : les actions du compte expiré doivent
        // être à l'écart avant que la purge du changement de compte ne passe. Si leur
        // mise à l'écart n'a pas abouti à l'expiration, elle est refaite ici ; si elle
        // échoue encore, la connexion échoue plutôt que de risquer leur suppression.
        if (_isolationPending && !await _notifyExpired()) {
          throw const SessionException('Mise à l\'écart des actions du compte précédent impossible.');
        }
      }
      if (last != null && last != tokens.userId && !await _notifyUserChanged()) {
        throw const SessionException('Nettoyage des données du compte précédent impossible.');
      }
      // L'ancienne session est invalidée avant toute attente : un renouvellement
      // en cours pour elle est écarté et n'écrit plus rien derrière cette connexion.
      _epoch++;
      _tokens = null;
      _tokenVersion++;
      try {
        await _storeOp(() => _store.write(tokens));
      } on Object {
        await _clearQuietly();
        if (state.value is SessionSignedIn) state = const AsyncData<SessionState>(SessionSignedOut());
        throw const SessionException('Stockage sécurisé indisponible.');
      }
      _epoch++;
      _tokens = tokens;
      _tokenVersion++;
      _isolationPending = false;
      state = AsyncData<SessionState>(_signedIn(tokens));
    });
  }

  /// Exécute les étapes qui précèdent l'effacement des jetons. Hors de la file des
  /// transitions : un renouvellement refusé pendant l'une d'elles peut terminer la session
  /// sans se bloquer sur la déconnexion en cours. Une étape n'appelle ni [signIn] ni
  /// [signOut] : ils attendent la fin de la déconnexion.
  Future<void> _runClosingSteps() async {
    if (_tokens == null) return;
    final List<Future<void> Function()> steps = ref.read(sessionClosingStepsProvider);
    if (steps.isEmpty) return;
    Future<void> runAll() async {
      for (final Future<void> Function() step in steps) {
        try {
          await step();
        } on Object {
          // Au mieux : aucune étape n'empêche la déconnexion.
        }
      }
    }

    await runAll().timeout(sessionClosingTimeout, onTimeout: () {});
  }

  /// Déconnexion volontaire. Les étapes de [sessionClosingStepsProvider] passent
  /// d'abord, sous la session encore ouverte. Puis, dans l'ordre : les jetons sont effacés de
  /// l'appareil, puis la fin de session est demandée à Keycloak (au mieux, jamais
  /// mise en file), puis les écouteurs sont prévenus d'un changement d'utilisateur.
  /// Une connexion lancée pendant ce temps, dès les étapes de fermeture, attend la
  /// fin de la déconnexion.
  ///
  /// Lève une [SessionException] (message fixe) si l'effacement du stockage
  /// échoue, après avoir terminé les autres étapes.
  Future<void> signOut() => _inCallOrder(_signOut);

  Future<void> _signOut() async {
    await future;
    await _runClosingSteps();
    await _exclusive(() async {
      final SessionTokens? previous = _tokens;
      _epoch++;
      _tokens = null;
      _tokenVersion++;
      bool cleared = true;
      try {
        await _storeOp(_store.clear);
      } on Object {
        cleared = false;
      }
      state = const AsyncData<SessionState>(SessionSignedOut());
      if (previous != null) {
        try {
          await ref.read(sessionEnderProvider).end(previous.refreshToken);
        } on Object {
          // Au mieux : les jetons sont déjà effacés de l'appareil.
        }
      }
      if (await _notifyUserChanged()) {
        try {
          await _storeOp(_store.clearLastUserId);
        } on Object {
          // Sans effet : le prochain changement de compte purgera de nouveau.
        }
      }
      if (!cleared) throw const SessionException('Effacement des jetons impossible.');
    });
  }

  /// Termine la session sans action de l'utilisateur (refus du cœur : compte
  /// désactivé, tablette révoquée, `401` après renouvellement). Les jetons sont
  /// effacés tout de suite ; la file locale garde ses actions.
  ///
  /// [epoch] est l'époque de la session visée (par défaut la session courante) :
  /// sans effet si la session a changé depuis (voir [sessionEpoch]).
  Future<void> endBecause(SessionEndReason reason, {int? epoch}) => _end(reason, epoch ?? _epoch);

  /// Jeton d'accès à joindre à la requête, renouvelé d'abord s'il expire dans
  /// moins de [SessionConfig.refreshMargin]. `null` sans session.
  ///
  /// Si le renouvellement échoue passagèrement (réseau, serveur), le jeton
  /// actuel est renvoyé tant qu'il n'est pas expiré ; sinon l'erreur remonte
  /// (par exemple [NetworkUnavailable]), sans terminer la session.
  ///
  /// Avec [expectedEpoch] (époque de la requête, voir [sessionEpoch]), lève
  /// [SessionChanged] si la session n'est plus la même : le jeton d'un autre
  /// utilisateur n'est jamais renvoyé.
  Future<String?> accessToken({int? expectedEpoch}) async {
    await future;
    _requireEpoch(expectedEpoch);
    final SessionTokens? tokens = _tokens;
    if (tokens == null) return null;
    if (!tokens.accessExpiresWithin(ref.read(sessionConfigProvider).refreshMargin, _now())) {
      return tokens.accessToken;
    }
    try {
      final SessionTokens? renewed = await _renew();
      _requireEpoch(expectedEpoch);
      return renewed?.accessToken;
    } on SessionChanged {
      rethrow;
    } on Object {
      _requireEpoch(expectedEpoch);
      final SessionTokens? current = _tokens;
      if (current != null && !current.isAccessExpired(_now())) return current.accessToken;
      rethrow;
    }
  }

  /// Après un `401` : renouvelle les jetons, une fois et un seul à la fois.
  /// Renvoie vrai si la requête vaut d'être renvoyée (jetons renouvelés, par cet
  /// appel ou un autre depuis [version]) ; faux si la session est finie ou
  /// absente, **ou si elle n'est plus la session [epoch] de la requête**
  /// (déconnexion, autre compte) : une action n'est jamais rejouée sous le jeton
  /// d'un autre utilisateur. Une panne passagère remonte.
  Future<bool> renewAfterUnauthorized({required int epoch, required int version}) async {
    await future;
    if (_tokens == null || _epoch != epoch) return false;
    if (_tokenVersion != version) return true;
    final SessionTokens? renewed = await _renew();
    return renewed != null && _epoch == epoch;
  }

  Future<SessionTokens?> _renew() {
    return _renewing ??= _doRenew().whenComplete(() => _renewing = null);
  }

  Future<SessionTokens?> _doRenew() async {
    final SessionTokens? tokens = _tokens;
    if (tokens == null) return null;
    final int epoch = _epoch;
    if (tokens.isRefreshExpired(_now())) {
      await _end(SessionEndReason.refreshExpired, epoch);
      return null;
    }
    final SessionGrant grant;
    try {
      grant = await ref.read(tokenRefresherProvider).refresh(tokens.refreshToken);
    } on TokenRefreshRejected {
      await _end(SessionEndReason.refreshRejected, epoch);
      return null;
    }
    // Déconnexion, expiration ou reconnexion pendant l'appel : résultat écarté.
    if (epoch != _epoch) return null;
    final SessionTokens renewed = SessionTokens.fromGrant(
      grant,
      now: _now(),
      fallbackUserId: tokens.userId,
    );
    if (renewed.userId != tokens.userId) {
      await _end(SessionEndReason.refreshRejected, epoch);
      return null;
    }
    // Le nouveau jeton de renouvellement remplace l'ancien (rotation). Écriture
    // d'abord, dans la file du stockage ; la session n'est publiée qu'ensuite, et
    // seulement si elle n'a pas changé pendant l'attente (déconnexion,
    // expiration, autre compte). Un effacement demandé entre-temps passe après
    // cette écriture et la défait.
    try {
      await _storeOp(() => _store.write(renewed));
    } on Object {
      // La copie en mémoire reste valable pour cette exécution.
    }
    if (epoch != _epoch) return null;
    _tokens = renewed;
    _tokenVersion++;
    state = AsyncData<SessionState>(_signedIn(renewed));
    return renewed;
  }

  Future<void> _end(SessionEndReason reason, int epoch) {
    return _exclusive(() async {
      // Revérifiée dans la file : une connexion ou une déconnexion a pu passer avant.
      if (epoch != _epoch) return;
      _epoch++;
      _tokens = null;
      _tokenVersion++;
      await _clearQuietly();
      state = AsyncData<SessionState>(SessionExpired(reason));
      await _notifyExpired();
    });
  }

  Future<void> _clearQuietly() async {
    try {
      await _storeOp(_store.clear);
    } on Object {
      // Effacement au mieux ; la mémoire est déjà vidée.
    }
  }

  Future<bool> _notifyUserChanged() async {
    bool ok = true;
    for (final UserScopeListener listener in ref.read(userScopeListenersProvider)) {
      try {
        await listener.onUserChanged();
      } on Object {
        ok = false;
      }
    }
    return ok;
  }

  /// Prévient les écouteurs de l'expiration. Rend faux si l'un d'eux a échoué : les
  /// autres sont prévenus quand même, et la mise à l'écart sera refaite à la connexion
  /// d'un autre compte (voir [_isolationPending]).
  Future<bool> _notifyExpired() async {
    bool ok = true;
    for (final UserScopeListener listener in ref.read(userScopeListenersProvider)) {
      try {
        await listener.onSessionExpired();
      } on Object {
        // Un écouteur en défaut n'empêche ni les autres ni la reconnexion.
        ok = false;
      }
    }
    _isolationPending = !ok;
    return ok;
  }
}

/// [AccessTokenSource] du client d'API, adossé à la session.
class SessionAccessTokenSource implements AccessTokenSource {
  SessionAccessTokenSource(this._session);

  final SessionController _session;

  @override
  Future<String?> accessToken() {
    final Object? epoch = Zone.current[sessionEpochZoneKey];
    return _session.accessToken(expectedEpoch: epoch is int ? epoch : null);
  }
}

/// Source du jeton d'accès pour `ApiClient`.
final Provider<AccessTokenSource> sessionAccessTokenSourceProvider = Provider<AccessTokenSource>(
  (Ref ref) => SessionAccessTokenSource(ref.read(sessionControllerProvider.notifier)),
);
