import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import '../session/support.dart';

const String _user = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

void main() {
  final DateTime start = DateTime.utc(2026, 12, 7, 10);
  late SessionHarness h;
  late SessionStompAuth auth;

  Future<void> open() async {
    h = SessionHarness(store: storeWithSession(_user, start: start), start: start);
    await h.loaded();
    auth = SessionStompAuth(h.controller);
  }

  tearDown(() => h.dispose());

  test('jeton d\'accès de la session, avec son époque et la version des jetons', () async {
    await open();

    final StompCredentials? credentials = await auth.credentials();

    expect(credentials, isNotNull);
    expect(credentials!.token, fakeJwt(_user));
    expect(credentials.epoch, h.controller.sessionEpoch);
    expect(credentials.tokenVersion, h.controller.tokenVersion);
    expect(credentials.toString(), isNot(contains(credentials.token)));
  });

  test('sans session : pas d\'identifiants', () async {
    h = SessionHarness(start: start);
    await h.loaded();
    auth = SessionStompAuth(h.controller);

    expect(await auth.credentials(), isNull);
  });

  test('renouvellement : nouveaux jetons demandés à Keycloak, session gardée', () async {
    await open();
    h.refresher.grantFor = (int call) => grantFor(_user, marker: 'b');
    final StompCredentials used = (await auth.credentials())!;

    final bool renewed = await auth.renew(used);

    expect(renewed, isTrue);
    expect(h.refresher.received, hasLength(1));
    expect(h.current, isA<SessionSignedIn>());
    expect((await auth.credentials())!.token, fakeJwt(_user, marker: 'b'));
  });

  test('renouvellement refusé par Keycloak : session expirée, faux rendu', () async {
    await open();
    h.refresher.failure = const TokenRefreshRejected();
    final StompCredentials used = (await auth.credentials())!;

    final bool renewed = await auth.renew(used);

    expect(renewed, isFalse);
    expect(h.current, const SessionExpired(SessionEndReason.refreshRejected));
  });

  test('UNAUTHENTICATED après renouvellement : session expirée (401 définitif)', () async {
    await open();
    final StompCredentials used = (await auth.credentials())!;

    await auth.sessionRefused(used);

    expect(h.current, const SessionExpired(SessionEndReason.unauthorized));
  });

  test('ACCOUNT_DISABLED : session expirée « compte désactivé », jetons supprimés', () async {
    await open();
    final StompCredentials used = (await auth.credentials())!;

    await auth.accountDisabled(used);

    expect(h.current, const SessionExpired(SessionEndReason.accountDisabled));
    expect(h.store.values, isNot(contains(SecureTokenStore.tokensKey)));
  });

  test('TABLET_REVOKED et TABLET_IDENTITY_REQUIRED : même fin de session que le 403 REST', () async {
    for (final SessionEndReason reason in <SessionEndReason>[
      SessionEndReason.tabletRevoked,
      SessionEndReason.tabletIdentityRequired,
    ]) {
      await open();
      final StompCredentials used = (await auth.credentials())!;

      await auth.tabletRefused(used, reason);

      expect(h.current, SessionExpired(reason));
      expect(h.store.values, isNot(contains(SecureTokenStore.tokensKey)));
    }
  });

  test('une session changée entre-temps n\'est pas terminée par l\'ancien refus', () async {
    await open();
    final StompCredentials used = (await auth.credentials())!;
    await h.controller.signOut();

    await auth.accountDisabled(used);

    expect(h.current, isA<SessionSignedOut>());

    await auth.tabletRefused(used, SessionEndReason.tabletRevoked);

    expect(h.current, isA<SessionSignedOut>());
  });
}
