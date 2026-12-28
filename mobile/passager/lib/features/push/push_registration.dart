import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart' show AppLifecycleListener;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:path_provider/path_provider.dart';

import '../../core/api_providers.dart';
import 'installation_id_store.dart';
import 'push_device_gateway.dart';
import 'push_token_source.dart';

/// Source du jeton push. Inactive par défaut ; `main()` fournit celle de la compilation
/// (`createPushTokenSource`).
final Provider<PushTokenSource> pushTokenSourceProvider = Provider<PushTokenSource>(
  (Ref ref) => const DisabledPushTokenSource(),
);

final Provider<InstallationIdStore> installationIdStoreProvider = Provider<InstallationIdStore>(
  (Ref ref) => FileInstallationIdStore(getApplicationSupportDirectory),
);

/// Attente avant le premier renvoi ; elle double à chaque échec.
final Provider<Duration> pushRetryDelayProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 5),
);

/// Renvois après un échec passager (5 s, 10 s, 20 s, 40 s). Au-delà, l'enregistrement est
/// repris au retour du réseau, au retour au premier plan ou au démarrage suivant.
const int pushMaxRetries = 4;

/// Délai de chaque étape du retrait à la déconnexion.
const Duration pushUnregisterStepTimeout = Duration(seconds: 4);

/// Code du contrat : l'installation est rattachée à un autre compte, avec un autre jeton.
const String _ownedByAnotherAccount = 'PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT';

/// Code du contrat : une requête de même clé est en cours de traitement.
const String _requestInProgress = 'IDEMPOTENCY_REQUEST_IN_PROGRESS';

/// Enregistrement push de l'installation (L1-NOT-01) : `PUT` à chaque ouverture de session
/// et à chaque nouveau jeton, `DELETE` à la déconnexion.
///
/// Rien ne passe par la file locale : le jeton n'est écrit nulle part sur le téléphone, les
/// renvois sont tenus en mémoire et l'enregistrement est refait au démarrage suivant.
///
/// Avec la source inactive, ne fait rien (aucun identifiant créé, aucun appel). Aucun
/// journal : ni jeton, ni identifiant d'installation.
class PushRegistration {
  PushRegistration(this._ref);

  final Ref _ref;

  String? _userId;

  /// Change à chaque changement de session et à la fermeture : un envoi commencé avant est
  /// abandonné.
  int _generation = 0;

  /// Dernier jeton reçu par [PushTokenSource.tokenRefreshes].
  String? _refreshed;

  /// Enregistrement réussi pendant cette session.
  ({String installationId, String token})? _registered;

  /// Envoi en cours ou à renvoyer : la clé d'idempotence reste la même tant que la requête
  /// est la même.
  ({String installationId, String token, String key})? _pending;

  int _retries = 0;
  Timer? _timer;

  /// Le cœur a demandé d'attendre : ni le réseau ni le premier plan n'abrègent l'attente.
  bool _serverWait = false;

  /// Le cœur a refusé définitivement : seuls un nouveau jeton ou une nouvelle session
  /// relancent.
  bool _refused = false;

  /// Envois demandés et pas encore terminés.
  int _queued = 0;

  bool _closing = false;
  Future<void> _tail = Future<void>.value();

  PushTokenSource get _source => _ref.read(pushTokenSourceProvider);

  void onSession(SessionState? session) {
    if (session == null || _source.platform == null) return;
    if (session is! SessionSignedIn) {
      _reset();
      _userId = null;
      _closing = false;
      return;
    }
    // Un renouvellement de jeton d'accès republie la même session, y compris pendant le
    // retrait à la déconnexion : rien à refaire.
    if (session.userId == _userId) return;
    _reset();
    _userId = session.userId;
    _closing = false;
    unawaited(_askNotificationPermission());
    unawaited(_sync());
  }

  void onTokenRefresh(String token) {
    _refreshed = token;
    if (_userId == null || _closing) return;
    // Le même jeton annoncé de nouveau n'abrège pas une attente demandée par le cœur.
    if (_serverWait && _pending?.token == token) return;
    _refused = false;
    _serverWait = false;
    _retries = 0;
    _cancelRetry();
    unawaited(_sync());
  }

  /// Retour du réseau ou retour au premier plan : reprend un enregistrement non abouti.
  void retryNow() {
    if (_userId == null || _closing || _registered != null || _serverWait || _refused) return;
    if (_queued > 0) return;
    _retries = 0;
    _cancelRetry();
    unawaited(_sync());
  }

  /// Déconnexion volontaire, avant l'effacement des jetons de session : retire
  /// l'installation du compte, puis invalide le jeton push. Au mieux : sans réseau, la
  /// déconnexion se poursuit ; le jeton invalidé, ou le prochain enregistrement, défait le
  /// rattachement.
  Future<void> unregister() async {
    if (_source.platform == null || _userId == null) return;
    _closing = true;
    _reset();
    // Un `PUT` déjà parti passe avant le `DELETE`, sans quoi il rattacherait de nouveau.
    await _tail.timeout(pushUnregisterStepTimeout, onTimeout: () {});
    try {
      final String? installationId = await _ref.read(installationIdStoreProvider).read();
      if (installationId != null) {
        final PushDeviceGateway gateway = PushDeviceGateway(_ref.read(apiClientProvider));
        final String key = IdempotencyKey.generate();
        await _ref
            .read(sessionRequestRunnerProvider)
            .run(
              () => gateway.unregister(
                installationId: installationId,
                idempotencyKey: key,
                timeout: pushUnregisterStepTimeout,
              ),
            );
      }
    } on Object {
      // Au mieux.
    }
    try {
      await _source.deleteToken().timeout(pushUnregisterStepTimeout);
    } on Object {
      // Au mieux.
    }
  }

  void dispose() {
    _generation++;
    _cancelRetry();
  }

  /// Seul endroit qui demande l'autorisation des notifications : juste après l'ouverture
  /// d'une session. Le moment n'est fixé par aucune maquette ; il se déplace d'ici.
  Future<void> _askNotificationPermission() async {
    try {
      await _source.requestPermission();
    } on Object {
      // Sans autorisation, l'enregistrement se fait quand même.
    }
  }

  void _reset() {
    _generation++;
    _cancelRetry();
    _retries = 0;
    _serverWait = false;
    _refused = false;
    _registered = null;
    _pending = null;
    _refreshed = null;
  }

  void _cancelRetry() {
    _timer?.cancel();
    _timer = null;
  }

  /// Un envoi à la fois.
  Future<void> _sync() {
    final int generation = _generation;
    _queued++;
    return _tail = _tail.then((_) => _register(generation)).whenComplete(() => _queued--);
  }

  bool _stale(int generation) => generation != _generation || _userId == null || _closing;

  Future<void> _register(int generation, {bool renewed = false}) async {
    if (_stale(generation)) return;
    try {
      final PushPlatform platform = _source.platform!;
      final String? token = _refreshed ?? await _source.token();
      if (_stale(generation)) return;
      if (token == null || token.isEmpty) {
        _scheduleRetry(generation);
        return;
      }
      final String installationId = await _ref.read(installationIdStoreProvider).readOrCreate();
      if (_stale(generation)) return;
      if (_registered == (installationId: installationId, token: token)) return;
      var pending = _pending;
      if (pending == null || pending.installationId != installationId || pending.token != token) {
        pending = (installationId: installationId, token: token, key: IdempotencyKey.generate());
        _pending = pending;
        _retries = 0;
      }
      final String key = pending.key;
      final PushDeviceGateway gateway = PushDeviceGateway(_ref.read(apiClientProvider));
      await _ref
          .read(sessionRequestRunnerProvider)
          .run(
            () => gateway.register(
              installationId: installationId,
              platform: platform,
              pushToken: token,
              idempotencyKey: key,
            ),
          );
      if (_stale(generation)) return;
      _registered = (installationId: installationId, token: token);
      _pending = null;
      _serverWait = false;
      _retries = 0;
      _cancelRetry();
    } on ApiProblem catch (problem) {
      if (_stale(generation)) return;
      if (problem.code == _ownedByAnotherAccount) {
        // Le contrat demande un nouvel identifiant et une nouvelle clé. Une seule fois.
        _pending = null;
        if (renewed) {
          _refused = true;
          return;
        }
        try {
          await _ref.read(installationIdStoreProvider).renew();
        } on Object {
          _scheduleRetry(generation);
          return;
        }
        await _register(generation, renewed: true);
      } else if (problem.code == _requestInProgress ||
          problem.status == 429 ||
          problem.status >= 500) {
        _scheduleRetry(generation, serverWait: problem.retryAfter);
      } else {
        // Refus définitif : le même envoi serait refusé de nouveau.
        _pending = null;
        _refused = true;
      }
    } on Object {
      // Coupure, stockage ou Firebase indisponible.
      if (!_stale(generation)) _scheduleRetry(generation);
    }
  }

  void _scheduleRetry(int generation, {Duration? serverWait}) {
    _cancelRetry();
    _serverWait = serverWait != null;
    if (_retries >= pushMaxRetries) {
      _serverWait = false;
      return;
    }
    Duration wait = _ref.read(pushRetryDelayProvider) * (1 << _retries);
    if (serverWait != null && serverWait > wait) wait = serverWait;
    _retries++;
    _timer = Timer(wait, () {
      _serverWait = false;
      if (generation == _generation) unawaited(_sync());
    });
  }
}

/// Enregistrement push, à lire une fois à la racine de l'app : suit la session, les
/// nouveaux jetons, le retour du réseau et le retour au premier plan.
final Provider<PushRegistration> pushRegistrationProvider = Provider<PushRegistration>((Ref ref) {
  final PushRegistration registration = PushRegistration(ref);
  ref.onDispose(registration.dispose);
  final PushTokenSource source = ref.watch(pushTokenSourceProvider);
  if (source.platform == null) return registration;
  final StreamSubscription<String> refreshes = source.tokenRefreshes.listen(
    registration.onTokenRefresh,
    onError: (Object _) {},
  );
  final StreamSubscription<bool> network = ref.watch(networkStatusProvider).onlineChanges.listen((
    bool online,
  ) {
    if (online) registration.retryNow();
  }, onError: (Object _) {});
  final AppLifecycleListener lifecycle = AppLifecycleListener(onResume: registration.retryNow);
  ref.onDispose(() {
    unawaited(refreshes.cancel());
    unawaited(network.cancel());
    lifecycle.dispose();
  });
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) => registration.onSession(next.value), fireImmediately: true);
  return registration;
});

/// Surcharges de `main()` : source du jeton et retrait à la déconnexion.
List<Override> pushOverrides(PushTokenSource source) => <Override>[
  pushTokenSourceProvider.overrideWithValue(source),
  sessionClosingStepsProvider.overrideWith(
    (Ref ref) => <Future<void> Function()>[
      () => ref.read(pushRegistrationProvider).unregister(),
    ],
  ),
];
