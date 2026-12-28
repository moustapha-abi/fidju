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
