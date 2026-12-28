import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Jeton JWT non signé, pour tester la lecture de `sub`.
String fakeJwt(String subject, {String marker = 'a'}) {
  String part(Map<String, Object?> json) =>
      base64Url.encode(utf8.encode(jsonEncode(json))).replaceAll('=', '');
  return '${part(<String, Object?>{'alg': 'none'})}.'
      '${part(<String, Object?>{'sub': subject, 'jti': marker})}.signature-$marker';
}

/// Stockage sécurisé en mémoire qui garde la trace de ses écritures.
class FakeSecureStore implements SecureKeyValueStore {
  FakeSecureStore([Map<String, String>? initial]) : values = <String, String>{...?initial};

  final Map<String, String> values;
  final List<String> writes = <String>[];
  final List<String> deletes = <String>[];
  bool failReads = false;
  bool failWrites = false;
  bool failDeletes = false;

  /// Retient les lectures tant qu'il n'est pas terminé (session en cours de lecture).
  Completer<void>? readGate;

  /// Retient les écritures tant qu'il n'est pas terminé.
  Completer<void>? writeGate;

  /// Appelé à chaque suppression (pour vérifier l'ordre des étapes).
  void Function(String key)? onDelete;

  @override
  Future<String?> read(String key) async {
    await readGate?.future;
    if (failReads) throw StateError('lecture impossible');
    return values[key];
  }

  @override
  Future<void> write(String key, String value) async {
    await writeGate?.future;
    if (failWrites) throw StateError('écriture impossible');
    writes.add(key);
    values[key] = value;
  }

  @override
  Future<void> delete(String key) async {
    if (failDeletes) throw StateError('suppression impossible');
    deletes.add(key);
    onDelete?.call(key);
    values.remove(key);
  }
}

class FakeRefresher implements TokenRefresher {
  final List<String> received = <String>[];
  Completer<SessionGrant>? gate;
  Object? failure;
  SessionGrant Function(int call)? grantFor;

  @override
  Future<SessionGrant> refresh(String refreshToken) async {
    received.add(refreshToken);
    final Completer<SessionGrant>? pending = gate;
    if (pending != null) return pending.future;
    final Object? error = failure;
    if (error != null) throw error;
    return grantFor!(received.length);
  }
}

class FakeEnder implements SessionEnder {
  final List<String> received = <String>[];
  Object? failure;
  void Function()? onEnd;

  /// Retient l'appel tant qu'il n'est pas terminé (Keycloak qui tarde).
  Completer<void>? gate;

  @override
  Future<void> end(String refreshToken) async {
    onEnd?.call();
    await gate?.future;
    received.add(refreshToken);
    final Object? error = failure;
    if (error != null) throw error;
  }
}

/// Faux de la file locale : actions ordinaires et actions isolées.
class FakeQueue implements UserScopeListener {
  List<String> ordinary = <String>['a1', 'a2'];
  List<String> isolated = <String>[];
  int userChangedCalls = 0;
  int expiredCalls = 0;
  Object? failure;
  void Function()? onChanged;

  @override
  Future<void> onUserChanged() async {
    onChanged?.call();
    userChangedCalls++;
    final Object? error = failure;
    if (error != null) throw error;
    ordinary = <String>[];
  }

  @override
  Future<void> onSessionExpired() async {
    expiredCalls++;
    isolated = <String>[...isolated, ...ordinary];
    ordinary = <String>[];
  }
}

class Clock {
  Clock(this.now);
  DateTime now;
  DateTime call() => now;
}

SessionGrant grantFor(
  String subject, {
  String marker = 'a',
  int expiresIn = 300,
  int refreshExpiresIn = 1800,
}) => SessionGrant(
  accessToken: fakeJwt(subject, marker: marker),
  refreshToken: 'refresh-$marker',
  expiresIn: expiresIn,
  refreshExpiresIn: refreshExpiresIn,
);

/// Environnement de test : session, faux et horloge.
class SessionHarness {
  SessionHarness({
    FakeSecureStore? store,
    List<UserScopeListener>? listeners,
    DateTime? start,
    List<Future<void> Function()> closingSteps = const <Future<void> Function()>[],
  }) : store = store ?? FakeSecureStore(),
       clock = Clock(start ?? DateTime.utc(2026, 11, 22, 10)),
       listeners = listeners ?? <UserScopeListener>[] {
    container = ProviderContainer(
      overrides: [
        tokenStoreProvider.overrideWithValue(SecureTokenStore(this.store)),
        tokenRefresherProvider.overrideWithValue(refresher),
        sessionEnderProvider.overrideWithValue(ender),
        userScopeListenersProvider.overrideWithValue(this.listeners),
        sessionClockProvider.overrideWithValue(clock.call),
        sessionClosingStepsProvider.overrideWithValue(closingSteps),
      ],
    );
  }

  final FakeSecureStore store;
  final Clock clock;
  final List<UserScopeListener> listeners;
  final FakeRefresher refresher = FakeRefresher();
  final FakeEnder ender = FakeEnder();
  late final ProviderContainer container;

  SessionController get controller => container.read(sessionControllerProvider.notifier);

  Future<SessionState> loaded() => container.read(sessionControllerProvider.future);

  SessionState? get current => container.read(sessionControllerProvider).value;

  void dispose() => container.dispose();
}

/// Stockage prérempli avec une session ouverte à [start].
FakeSecureStore storeWithSession(
  String subject, {
  required DateTime start,
  String marker = 'a',
  int expiresIn = 300,
  int refreshExpiresIn = 1800,
}) {
  final FakeSecureStore store = FakeSecureStore();
  final SessionTokens tokens = SessionTokens.fromGrant(
    grantFor(subject, marker: marker, expiresIn: expiresIn, refreshExpiresIn: refreshExpiresIn),
    now: start,
  );
  store.values[SecureTokenStore.tokensKey] = jsonEncode(tokens.toJson());
  store.values[SecureTokenStore.lastUserKey] = subject;
  return store;
}
