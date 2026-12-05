import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/return_location.dart';

import '../support/auth_fakes.dart';

void main() {
  test('safeReturnLocation n’accepte qu’un chemin interne, sans paramètre', () {
    expect(safeReturnLocation('/commande'), '/commande');
    expect(safeReturnLocation('/commande?x=1'), '/commande');
    expect(safeReturnLocation(null), '/');
    expect(safeReturnLocation(''), '/');
    expect(safeReturnLocation('commande'), '/');
    expect(safeReturnLocation('//exemple.test/x'), '/');
    expect(safeReturnLocation('https://exemple.test/x'), '/');
    expect(safeReturnLocation(r'/\exemple.test'), '/');
    expect(safeReturnLocation('/connexion'), '/', reason: 'jamais la connexion elle-même');
  });

  Future<(ProviderContainer, GoRouter, ValueNotifier<bool?>)> pump(
    WidgetTester tester,
    AuthHarness h,
  ) async {
    final ValueNotifier<bool?> result = ValueNotifier<bool?>(null);
    addTearDown(result.dispose);
    final GoRouter router = GoRouter(
      routes: <RouteBase>[
        GoRoute(
          path: '/',
          builder: (BuildContext c, GoRouterState s) => Consumer(
            builder: (BuildContext context, WidgetRef ref, Widget? child) => TextButton(
              onPressed: () => result.value = requireSession(context, ref, returnTo: '/commande'),
              child: const Text('Commander'),
            ),
          ),
        ),
        GoRoute(path: loginLocation, builder: (BuildContext c, GoRouterState s) => Text(
          'connexion ${s.uri.queryParameters[loginReturnParameter]}',
        )),
      ],
    );
    addTearDown(router.dispose);
    addTearDown(h.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: h.container,
      child: MaterialApp.router(routerConfig: router),
    ));
    await tester.pumpAndSettle();
    return (h.container, router, result);
  }

  testWidgets('sans session, « Commander » ouvre la connexion avec la route d’origine', (tester) async {
    final AuthHarness h = AuthHarness();
    final (ProviderContainer container, GoRouter router, ValueNotifier<bool?> result) =
        await pump(tester, h);
    await container.read(sessionControllerProvider.future);

    await tester.tap(find.text('Commander'));
    await tester.pumpAndSettle();

    expect(result.value, isFalse);
    expect(find.text('connexion /commande'), findsOneWidget);
    expect(router.state.uri.queryParameters, <String, String>{'retour': '/commande'});
  });

  testWidgets('avec une session, « Commander » passe sans ouvrir la connexion', (tester) async {
    final AuthHarness h = AuthHarness();
    final (ProviderContainer container, GoRouter router, ValueNotifier<bool?> result) =
        await pump(tester, h);
    await container.read(sessionControllerProvider.future);
    await container.read(sessionControllerProvider.notifier).signIn(SessionGrant(
      accessToken: fakeJwt(testUserId),
      refreshToken: 'r',
      expiresIn: 300,
      refreshExpiresIn: 1800,
    ));

    await tester.tap(find.text('Commander'));
    await tester.pumpAndSettle();

    expect(result.value, isTrue);
    expect(find.text('Commander'), findsOneWidget);
    expect(router.state.uri.path, '/');
  });

  testWidgets('une route sans garde reste accessible sans session (ADR 0061, point 3)', (tester) async {
    final AuthHarness h = AuthHarness();
    final (ProviderContainer container, GoRouter router, _) = await pump(tester, h);
    await container.read(sessionControllerProvider.future);

    expect(find.text('Commander'), findsOneWidget);
    expect(router.state.uri.path, '/');
  });
}
