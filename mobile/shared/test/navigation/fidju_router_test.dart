import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show ProviderListenable;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

/// Session fictive : le socle ne définit aucune garde métier, ce test en pose une.
class _Session extends Notifier<bool> {
  @override
  bool build() => false;

  void signIn() => state = true;
  void signOut() => state = false;
}

final NotifierProvider<_Session, bool> _sessionProvider =
    NotifierProvider<_Session, bool>(_Session.new);

String? _requireSession(Ref ref, GoRouterState state) {
  final bool signedIn = ref.read(_sessionProvider);
  if (!signedIn && state.matchedLocation == '/prive') return '/connexion';
  if (signedIn && state.matchedLocation == '/connexion') return '/prive';
  return null;
}

List<RouteBase> _routes() => <RouteBase>[
  GoRoute(path: '/', builder: (BuildContext c, GoRouterState s) => const Text('accueil')),
  GoRoute(path: '/connexion', builder: (BuildContext c, GoRouterState s) => const Text('connexion')),
  GoRoute(path: '/prive', builder: (BuildContext c, GoRouterState s) => const Text('prive')),
];

final Provider<GoRouter> _routerProvider = Provider<GoRouter>(
  (Ref ref) => createFidjuRouter(
    ref,
    routes: _routes(),
    guards: <RouteGuard>[_requireSession],
    refreshOn: <ProviderListenable<Object?>>[_sessionProvider],
  ),
);

Future<(ProviderContainer, GoRouter)> _pump(WidgetTester tester, [ProviderContainer? given]) async {
  final ProviderContainer container = given ?? ProviderContainer();
  addTearDown(container.dispose);
  final GoRouter router = container.read(_routerProvider);
  await tester.pumpWidget(UncontrolledProviderScope(
    container: container,
    child: MaterialApp.router(routerConfig: router),
  ));
  await tester.pumpAndSettle();
  return (container, router);
}

void main() {
  testWidgets('la route « / » affiche l’accueil', (WidgetTester tester) async {
    await _pump(tester);
    expect(find.text('accueil'), findsOneWidget);
  });

  testWidgets('une garde redirige, puis suit l’état du provider écouté', (WidgetTester tester) async {
    final (ProviderContainer container, GoRouter router) = await _pump(tester);

    router.go('/prive');
    await tester.pumpAndSettle();
    expect(find.text('connexion'), findsOneWidget);
    expect(find.text('prive'), findsNothing);

    container.read(_sessionProvider.notifier).signIn();
    await tester.pumpAndSettle();
    expect(find.text('prive'), findsOneWidget);

    container.read(_sessionProvider.notifier).signOut();
    router.go('/prive');
    await tester.pumpAndSettle();
    expect(find.text('connexion'), findsOneWidget);
  });

  testWidgets('une adresse non déclarée ramène à l’accueil', (WidgetTester tester) async {
    final (ProviderContainer container, GoRouter router) = await _pump(tester);
    router.go('/adresse-inconnue');
    await tester.pumpAndSettle();
    expect(find.text('accueil'), findsOneWidget);
    expect(tester.takeException(), isNull);
    expect(container.read(_sessionProvider), isFalse);
  });

  testWidgets('la première garde qui redirige l’emporte, une garde à null laisse passer', (WidgetTester tester) async {
    final Provider<GoRouter> provider = Provider<GoRouter>(
      (Ref ref) => createFidjuRouter(
        ref,
        routes: _routes(),
        guards: <RouteGuard>[
          (Ref ref, GoRouterState state) => null,
          (Ref ref, GoRouterState state) => state.matchedLocation == '/prive' ? '/connexion' : null,
          (Ref ref, GoRouterState state) => state.matchedLocation == '/prive' ? '/' : null,
        ],
      ),
    );
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    final GoRouter router = container.read(provider);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: container,
      child: MaterialApp.router(routerConfig: router),
    ));
    router.go('/prive');
    await tester.pumpAndSettle();
    expect(find.text('connexion'), findsOneWidget);
  });

  test('l’adresse de démarrage du système est ignorée par défaut (liens profonds fermés)', () {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    final GoRouter router = container.read(_routerProvider);
    expect(router.routeInformationProvider.value.uri.toString(), '/');
  });

  test('le routeur est libéré avec son provider', () {
    final ProviderContainer container = ProviderContainer();
    container.read(_routerProvider);
    expect(container.dispose, returnsNormally);
  });
}
