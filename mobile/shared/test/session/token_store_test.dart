import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  final DateTime now = DateTime.utc(2026, 11, 22, 10);

  group('FlutterSecureKeyValueStore : réglage Android resetOnError', () {
    test('par défaut : réglage du paquet inchangé (app passager)', () {
      expect(FlutterSecureKeyValueStore().storage.aOptions.resetOnError, isTrue);
    });

    test('resetOnError: false : une panne du Keystore n\'efface rien', () {
      expect(FlutterSecureKeyValueStore(resetOnError: false).storage.aOptions.resetOnError, isFalse);
    });
  });

  test('écrit les jetons et le dernier utilisateur, et les relit', () async {
    final FakeSecureStore secure = FakeSecureStore();
    final SecureTokenStore store = SecureTokenStore(secure);
    final SessionTokens tokens = SessionTokens.fromGrant(grantFor('u1'), now: now);

    await store.write(tokens);

    expect(secure.writes, <String>[SecureTokenStore.tokensKey, SecureTokenStore.lastUserKey]);
    expect((await store.read())?.refreshToken, tokens.refreshToken);
    expect(await store.readLastUserId(), 'u1');
  });

  test('clear efface les jetons et garde le dernier utilisateur', () async {
    final FakeSecureStore secure = FakeSecureStore();
    final SecureTokenStore store = SecureTokenStore(secure);
    await store.write(SessionTokens.fromGrant(grantFor('u1'), now: now));

    await store.clear();

    expect(await store.read(), isNull);
    expect(await store.readLastUserId(), 'u1');
    await store.clearLastUserId();
    expect(await store.readLastUserId(), isNull);
    expect(secure.values, isEmpty);
  });

  test('un contenu illisible vaut une absence de session', () async {
    final FakeSecureStore secure = FakeSecureStore(<String, String>{
      SecureTokenStore.tokensKey: '{pas du json',
    });
    expect(await SecureTokenStore(secure).read(), isNull);
    secure.values[SecureTokenStore.tokensKey] = '{"accessToken":"x"}';
    expect(await SecureTokenStore(secure).read(), isNull);
  });
}
