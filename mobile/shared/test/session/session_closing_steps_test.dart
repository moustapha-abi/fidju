import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);
  const String user = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

  ({ProviderContainer container, FakeSecureStore store}) newSession(
    List<Future<void> Function()> steps, {
    FakeSecureStore? store,
  }) {
    final FakeSecureStore values = store ?? storeWithSession(user, start: start);
    final ProviderContainer container = ProviderContainer(
      overrides: [
        tokenStoreProvider.overrideWithValue(SecureTokenStore(values)),
        sessionClockProvider.overrideWithValue(() => start),
        sessionClosingStepsProvider.overrideWithValue(steps),
      ],
    );
    addTearDown(container.dispose);
    return (container: container, store: values);
  }

  Future<void> signOut(ProviderContainer container) async {
    await container.read(sessionControllerProvider.future);
    await container.read(sessionControllerProvider.notifier).signOut();
  }

  test('les étapes passent avant l’effacement des jetons, avec le jeton disponible', () async {
    String? tokenSeen;
    bool? storedSeen;
    late final ({ProviderContainer container, FakeSecureStore store}) session;
    session = newSession(<Future<void> Function()>[
      () async {
        tokenSeen = await session.container.read(sessionControllerProvider.notifier).accessToken();
        storedSeen = session.store.values.containsKey(SecureTokenStore.tokensKey);
      },
    ]);

    await signOut(session.container);

    expect(tokenSeen, isNotNull);
    expect(storedSeen, isTrue);
    expect(session.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
  });

  test('une étape en échec n’empêche ni les suivantes ni la déconnexion', () async {
    bool second = false;
    final ({ProviderContainer container, FakeSecureStore store}) session = newSession(
      <Future<void> Function()>[
        () async => throw StateError('échec'),
        () async => second = true,
      ],
    );

    await signOut(session.container);

    expect(second, isTrue);
    expect(session.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
  });

  testWidgets('une étape qui ne répond pas est abandonnée après le délai', (
    WidgetTester tester,
  ) async {
    final ({ProviderContainer container, FakeSecureStore store}) session = newSession(
      <Future<void> Function()>[() => Completer<void>().future],
    );
    bool done = false;
    unawaited(signOut(session.container).then((_) => done = true));
    await tester.pump();
    expect(done, isFalse);

    await tester.pump(sessionClosingTimeout);
    await tester.pump();

    expect(done, isTrue);
    expect(session.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
  });

  const String otherUser = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

  test('une connexion lancée pendant une étape attend la fin de la déconnexion', () async {
    final Completer<void> gate = Completer<void>();
    final SessionHarness h = SessionHarness(
      store: storeWithSession(user, start: start),
      start: start,
      closingSteps: <Future<void> Function()>[() => gate.future],
    );
    addTearDown(h.dispose);
    await h.loaded();

    final Future<void> signingOut = h.controller.signOut();
    bool signedIn = false;
    final Future<void> signingIn = h.controller
        .signIn(grantFor(otherUser, marker: 'b'))
        .then((_) => signedIn = true);
    await Future<void>.delayed(Duration.zero);

    expect(signedIn, isFalse);
    expect((h.current as SessionSignedIn).userId, user, reason: 'l’ancienne session reste ouverte');
    expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-a'));

    gate.complete();
    await signingOut;
    await signingIn;

    expect((h.current as SessionSignedIn).userId, otherUser);
    expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
    expect(h.store.values[SecureTokenStore.lastUserKey], otherUser);
    expect(h.ender.received, <String>['refresh-a'], reason: 'la session neuve n’est pas révoquée');
  });

  test('un refus de renouvellement pendant une étape termine la session sans interblocage', () async {
    final FakeQueue queue = FakeQueue();
    SessionState? seenInStep;
    late final SessionHarness h;
    h = SessionHarness(
      store: storeWithSession(user, start: start),
      listeners: <UserScopeListener>[queue],
      start: start,
      closingSteps: <Future<void> Function()>[
        () async {
          await h.controller.accessToken();
          seenInStep = h.current;
        },
      ],
    );
    addTearDown(h.dispose);
    await h.loaded();
    h.clock.now = start.add(const Duration(seconds: 250));
    h.refresher.failure = const TokenRefreshRejected();

    final Future<void> signingOut = h.controller.signOut();
    final Future<void> signingIn = h.controller.signIn(grantFor(otherUser, marker: 'b'));
    // Bien avant sessionClosingTimeout : un interblocage ferait échouer le test.
    await Future.wait(<Future<void>>[signingOut, signingIn]).timeout(const Duration(seconds: 2));

    expect(seenInStep, const SessionExpired(SessionEndReason.refreshRejected));
    expect(queue.expiredCalls, 1);
    expect((h.current as SessionSignedIn).userId, otherUser);
    expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
  });

  test('une connexion déjà en cours se termine avant les étapes de la déconnexion', () async {
    final List<String?> usersSeen = <String?>[];
    late final SessionHarness h;
    h = SessionHarness(
      start: start,
      closingSteps: <Future<void> Function()>[
        () async => usersSeen.add((h.current as SessionSignedIn).userId),
      ],
    );
    addTearDown(h.dispose);
    await h.loaded();
    final Completer<void> writeGate = Completer<void>();
    h.store.writeGate = writeGate;

    final Future<void> signingIn = h.controller.signIn(grantFor(user));
    final Future<void> signingOut = h.controller.signOut();
    await Future<void>.delayed(Duration.zero);
    expect(usersSeen, isEmpty);

    writeGate.complete();
    await signingIn;
    await signingOut;

    expect(usersSeen, <String?>[user]);
    expect(h.current, isA<SessionSignedOut>());
    expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
  });

  test('sans session, aucune étape', () async {
    int runs = 0;
    final ({ProviderContainer container, FakeSecureStore store}) session = newSession(
      <Future<void> Function()>[() async => runs++],
      store: FakeSecureStore(),
    );
    await signOut(session.container);
    expect(runs, 0);
  });
}
