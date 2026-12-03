import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

class _FakeMarker implements FirstLaunchMarker {
  _FakeMarker({this.present = false});

  bool present;
  bool failRead = false;
  bool failSet = false;

  @override
  Future<bool> isSet() async {
    if (failRead) throw StateError('marqueur illisible');
    return present;
  }

  @override
  Future<void> set() async {
    if (failSet) throw StateError('marqueur non écrit');
    present = true;
  }
}

void main() {
  final DateTime now = DateTime.utc(2026, 11, 22, 10);

  Map<String, String> filledKeychain() => <String, String>{
    SecureTokenStore.tokensKey: '{"x":1}',
    SecureTokenStore.lastUserKey: 'u1',
  };

  test('premier lancement : jetons et dernier utilisateur effacés, puis marqueur posé', () async {
    final FakeSecureStore secure = FakeSecureStore();
    final _FakeMarker marker = _FakeMarker();
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );

    expect(await store.read(), isNull);

    expect(marker.present, isTrue);
    expect(secure.values, isEmpty);
    expect(secure.deletes, <String>[SecureTokenStore.tokensKey, SecureTokenStore.lastUserKey]);
  });

  test('redémarrage : le marqueur est présent, la session est conservée', () async {
    final FakeSecureStore secure = FakeSecureStore();
    final SecureTokenStore inner = SecureTokenStore(secure);
    await inner.write(SessionTokens.fromGrant(grantFor('u1'), now: now));
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: inner,
      marker: _FakeMarker(present: true),
    );

    expect((await store.read())?.userId, 'u1');
    expect(await store.readLastUserId(), 'u1');
    expect(secure.deletes, isEmpty);
  });

  test('réinstallation simulée : marqueur absent, trousseau rempli, session effacée', () async {
    final FakeSecureStore secure = FakeSecureStore(filledKeychain());
    final _FakeMarker marker = _FakeMarker();
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );

    expect(await store.read(), isNull);
    expect(await store.readLastUserId(), isNull);
    expect(marker.present, isTrue);

    // Une session ouverte ensuite survit au redémarrage suivant.
    await store.write(SessionTokens.fromGrant(grantFor('u2'), now: now));
    final FirstLaunchTokenStore restarted = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );
    expect((await restarted.read())?.userId, 'u2');
  });

  test('l’effacement n’a lieu qu’une fois par lancement', () async {
    final FakeSecureStore secure = FakeSecureStore();
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: _FakeMarker(),
    );

    await store.read();
    await store.write(SessionTokens.fromGrant(grantFor('u1'), now: now));
    await store.read();

    expect(secure.deletes, hasLength(2));
    expect(secure.values[SecureTokenStore.lastUserKey], 'u1');
  });

  test('effacement impossible : session non lue, marqueur non posé, nouvel essai ensuite', () async {
    final FakeSecureStore secure = FakeSecureStore(filledKeychain())..failDeletes = true;
    final _FakeMarker marker = _FakeMarker();
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );

    await expectLater(store.read(), throwsA(isA<StateError>()));
    expect(marker.present, isFalse);
    expect(secure.values, isNotEmpty);

    secure.failDeletes = false;
    expect(await store.read(), isNull);
    expect(secure.values, isEmpty);
    expect(marker.present, isTrue);
  });

  test('marqueur illisible : la session n’est pas lue', () async {
    final FakeSecureStore secure = FakeSecureStore(filledKeychain());
    final _FakeMarker marker = _FakeMarker()..failRead = true;
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );

    await expectLater(store.read(), throwsA(isA<StateError>()));
    expect(secure.values, isNotEmpty);
    expect(secure.deletes, isEmpty);
  });

  test('marqueur non écrit : magasin utilisable, effacement refait au lancement suivant', () async {
    final FakeSecureStore secure = FakeSecureStore(filledKeychain());
    final _FakeMarker marker = _FakeMarker()..failSet = true;
    final FirstLaunchTokenStore store = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );

    expect(await store.read(), isNull);
    await store.write(SessionTokens.fromGrant(grantFor('u2'), now: now));
    expect((await store.read())?.userId, 'u2');

    final FirstLaunchTokenStore nextLaunch = FirstLaunchTokenStore(
      inner: SecureTokenStore(secure),
      marker: marker,
    );
    expect(await nextLaunch.read(), isNull);
  });
}
