import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

import 'support.dart';

const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

/// Une route libre (« /destination »), une route protégée (« /commande »), la
/// connexion : comme l'app passager et l'app chauffeur.
List<RouteBase> _routes() => <RouteBase>[
  GoRoute(path: '/', builder: (BuildContext c, GoRouterState s) => const Text('accueil')),
  GoRoute(path: '/destination', builder: (BuildContext c, GoRouterState s) => const Text('destination')),
  GoRoute(path: '/commande', builder: (BuildContext c, GoRouterState s) => const Text('commande')),
  GoRoute(path: '/connexion', builder: (BuildContext c, GoRouterState s) => const Text('connexion')),
];

final Provider<GoRouter> _routerProvider = Provider<GoRouter>((Ref ref) {
  const SessionGuard guard = SessionGuard(
    signInLocation: '/connexion',
    isProtected: _isProtected,
  );
  final GoRouter router = createFidjuRouter(
    ref,
    routes: _routes(),
    guards: <RouteGuard>[guard.call],
    refreshOn: sessionRefresh,
  );
  guard.followSession(ref, router);
  return router;
});

bool _isProtected(String location) => location == '/commande';

Future<(SessionHarness, GoRouter)> _pump(WidgetTester tester, SessionHarness h) async {
  addTearDown(h.dispose);
  final GoRouter router = h.container.read(_routerProvider);
  await tester.pumpWidget(UncontrolledProviderScope(
    container: h.container,
    child: MaterialApp.router(routerConfig: router),
  ));
  await tester.pumpAndSettle();
  return (h, router);
}

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);

  testWidgets('une route non désignée reste accessible sans session', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(tester, SessionHarness(start: start));
    await h.loaded();

    router.go('/destination');
    await tester.pumpAndSettle();

    expect(find.text('destination'), findsOneWidget);
    expect(find.text('connexion'), findsNothing);
  });

  testWidgets('une route désignée redirige vers la connexion sans session', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(tester, SessionHarness(start: start));
    await h.loaded();

    router.go('/commande');
    await tester.pumpAndSettle();

    expect(find.text('connexion'), findsOneWidget);
    expect(find.text('commande'), findsNothing);
    expect(router.state.uri.toString(), '/connexion', reason: 'aucune donnée dans l’adresse');
  });

  testWidgets('la connexion elle-même ne boucle pas', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(tester, SessionHarness(start: start));
    await h.loaded();

    router.go('/connexion');
    await tester.pumpAndSettle();

    expect(find.text('connexion'), findsOneWidget);
  });

  testWidgets('avec une session ouverte, la route désignée s’affiche', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(
      tester,
      SessionHarness(store: storeWithSession(_userA, start: start), start: start),
    );
    await h.loaded();

    router.go('/commande');
    await tester.pumpAndSettle();

    expect(find.text('commande'), findsOneWidget);
  });

  testWidgets('pendant la lecture du stockage la destination est gardée, puis la garde tranche', (WidgetTester tester) async {
    final SessionHarness signedOut = SessionHarness(start: start);
    final Completer<void> gate = Completer<void>();
    signedOut.store.readGate = gate;
    final (SessionHarness h, GoRouter router) = await _pump(tester, signedOut);

    router.go('/commande');
    await tester.pump();
    expect(find.text('commande'), findsOneWidget, reason: 'session pas encore connue : on attend');

    gate.complete();
    await tester.pumpAndSettle();

    expect(find.text('connexion'), findsOneWidget);
    expect(find.text('commande'), findsNothing);
    await h.loaded();
  });

  testWidgets('déconnexion pendant un écran protégé : bascule seule vers la connexion', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(
      tester,
      SessionHarness(store: storeWithSession(_userA, start: start), start: start),
    );
    await h.loaded();
    router.go('/commande');
    await tester.pumpAndSettle();
    expect(find.text('commande'), findsOneWidget);

    await h.controller.signOut();
    await tester.pumpAndSettle();

    expect(find.text('connexion'), findsOneWidget);
    expect(find.text('commande'), findsNothing);
  });

  testWidgets('même contrôle après un push : l’écran protégé est quitté à la déconnexion', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(
      tester,
      SessionHarness(store: storeWithSession(_userA, start: start), start: start),
    );
    await h.loaded();
    router.go('/destination');
    await tester.pumpAndSettle();
    router.push('/commande');
    await tester.pumpAndSettle();
    expect(find.text('commande'), findsOneWidget);

    await h.controller.signOut();
    await tester.pumpAndSettle();

    final String seen = <String>[
      for (final String label in <String>['accueil', 'destination', 'commande', 'connexion'])
        if (find.text(label).evaluate().isNotEmpty) label,
    ].join(',');
    expect(
      find.text('connexion'),
      findsOneWidget,
      reason: 'adresse=${router.state.uri} ecrans=$seen '
          'pile=${router.routerDelegate.currentConfiguration.matches.length}',
    );
    expect(find.text('commande'), findsNothing);
  });

  testWidgets('session expirée : même redirection', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(
      tester,
      SessionHarness(store: storeWithSession(_userA, start: start), start: start),
    );
    await h.loaded();
    router.go('/commande');
    await tester.pumpAndSettle();

    await h.controller.endBecause(SessionEndReason.refreshRejected);
    await tester.pumpAndSettle();

    expect(find.text('connexion'), findsOneWidget);
  });

  testWidgets('après la connexion, la route désignée s’ouvre', (WidgetTester tester) async {
    final (SessionHarness h, GoRouter router) = await _pump(tester, SessionHarness(start: start));
    await h.loaded();
    router.go('/commande');
    await tester.pumpAndSettle();
    expect(find.text('connexion'), findsOneWidget);

    await h.controller.signIn(grantFor(_userA));
    router.go('/commande');
    await tester.pumpAndSettle();

    expect(find.text('commande'), findsOneWidget);
  });
}
