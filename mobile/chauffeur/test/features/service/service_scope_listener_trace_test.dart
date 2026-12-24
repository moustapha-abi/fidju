import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart' show offerResumeRideIdProvider;
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_to_settle_store.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart' show driverJwt;
import '../commissioning/commissioning_fakes.dart' show MemorySecureStore;

/// Trace du service à solder et vrai `SessionController` : expiration au démarrage (aucun interblocage) et
/// stockage lent à la déconnexion (la remise à zéro des contrôleurs n'attend pas le stockage).

class _GatedStore extends MemorySecureStore {
  /// Si posé, la suppression de la trace attend ce signal.
  Completer<void>? deleteGate;

  @override
  Future<void> delete(String key) async {
    final Completer<void>? gate = deleteGate;
    if (gate != null && key == SecureServiceToSettleStore.key) await gate.future;
    await super.delete(key);
  }
}

class _Tokens implements TokenStore {
  _Tokens({this.unreadable = false});

  final bool unreadable;
  SessionTokens? tokens;
  String? last;

  @override
  Future<SessionTokens?> read() async {
    if (unreadable) throw const TokenStoreUnreadable();
    return tokens;
  }

  @override
  Future<void> write(SessionTokens value) async {
    tokens = value;
    last = value.userId;
  }

  @override
  Future<void> clear() async => tokens = null;

  @override
  Future<String?> readLastUserId() async => last;

  @override
  Future<void> clearLastUserId() async => last = null;
}

class _NoEnd implements SessionEnder {
  @override
  Future<void> end(String refreshToken) async {}
}

void main() {
  ProviderContainer build(_Tokens tokens, MemorySecureStore secure) {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        tokenStoreProvider.overrideWithValue(tokens),
        sessionEnderProvider.overrideWithValue(_NoEnd()),
        userScopeListenersProvider.overrideWith((Ref ref) => <UserScopeListener>[ServiceScopeListener(ref)]),
        serviceToSettleStoreProvider.overrideWith(
          (Ref ref) => SecureServiceToSettleStore(secure, () async {
            final SessionState? session = await ref.read(sessionControllerProvider.future);
            return session is SessionSignedIn ? session.userId : null;
          }),
        ),
      ],
    );
    addTearDown(c.dispose);
    return c;
  }

  test('expiration pendant la construction de la session : pas d\'interblocage, la trace est effacée', () async {
    final MemorySecureStore secure = MemorySecureStore()
      ..values[SecureServiceToSettleStore.key] = '{"user":"chauffeur-1","shift":"s-1"}';
    final ProviderContainer c = build(_Tokens(unreadable: true), secure);

    // Une lecture de la trace déjà en file attend la fin de la construction de la session.
    final Future<String?> pendingRead = c.read(serviceToSettleStoreProvider).read();
    final SessionState session = await c.read(sessionControllerProvider.future).timeout(const Duration(seconds: 5));
    await pendingRead.timeout(const Duration(seconds: 5));
    await pumpEventQueue();

    expect(session, isA<SessionExpired>());
    expect(secure.values.containsKey(SecureServiceToSettleStore.key), isFalse);
  });

  test('stockage lent à la déconnexion : les contrôleurs sont remis à zéro sans l\'attendre, puis la trace part', () async {
    final _GatedStore secure = _GatedStore();
    final ProviderContainer c = build(_Tokens(), secure);
    await c.read(sessionControllerProvider.future);
    await c
        .read(sessionControllerProvider.notifier)
        .signIn(SessionGrant(accessToken: driverJwt(marker: 'a'), refreshToken: 'r-1', expiresIn: 300, refreshExpiresIn: 1800));
    await c.read(serviceToSettleStoreProvider).write('s-1');
    expect(secure.values[SecureServiceToSettleStore.key], contains('s-1'));
    c.read(offerResumeRideIdProvider.notifier).set('ride-1');
    secure.deleteGate = Completer<void>();

    final Future<void> signingOut = c.read(sessionControllerProvider.notifier).signOut();
    await pumpEventQueue();

    expect(c.read(offerResumeRideIdProvider), isNull, reason: 'remise à zéro immédiate, stockage encore en attente');
    expect(secure.values.containsKey(SecureServiceToSettleStore.key), isTrue);

    secure.deleteGate!.complete();
    await signingOut;

    expect(secure.values.containsKey(SecureServiceToSettleStore.key), isFalse);
  });
}
