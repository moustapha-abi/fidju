import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/return_location.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/price_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/price_route.dart';
import 'package:passager/features/ride/price/price_screen.dart';
import 'package:passager/features/ride/tracking/searching_screen.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import '../destination/support.dart';
import '../price/support.dart';

/// Identifiant de l'estimation demandée avec le jeton (différent de l'anonyme).
const String authEstimateId = '9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d';

/// Identifiant de la course créée.
const String rideId = 'c0ffee00-1111-4222-8333-444455556666';

/// Clés d'idempotence successives que l'app génère en test (UUID v4 valides).
const List<String> testKeys = <String>[
  '11111111-1111-4111-8111-111111111111',
  '22222222-2222-4222-8222-222222222222',
  '33333333-3333-4333-8333-333333333333',
];

/// Réponse `201` de `createPassengerRide`, au format du contrat.
ApiResponse rideResponse({String method = 'WAVE', int due = 500}) => ApiResponse(
  status: 201,
  headers: const <String, String>{},
  json: <String, Object?>{
    'id': rideId,
    'origin': 'APP',
    'status': 'RECHERCHE',
    'version': 1,
    'revision': 1,
    'announcedPriceXof': due,
    'discountXof': 0,
    'amountDueXof': due,
    'paymentMethod': method,
    'createdAt': '2026-12-01T10:00:00Z',
  },
);

/// Course du contrat telle que `listRides` la rend, au [status] donné.
Map<String, Object?> listedRide({
  String status = 'RECHERCHE',
  String method = 'WAVE',
  int due = 500,
  String? label = 'Gare routière',
}) => <String, Object?>{
  'id': rideId,
  'origin': 'APP',
  'status': status,
  'version': 1,
  'revision': 1,
  'announcedPriceXof': due,
  'discountXof': 0,
  'amountDueXof': due,
  'paymentMethod': method,
  'dropoff': <String, Object?>{
    'point': <String, Object?>{'lat': 12.59, 'lng': -16.26},
    'label': label,
  },
  'createdAt': '2026-12-01T10:00:00Z',
};

/// Vrai pour la recherche de la course terminée et pas encore payée.
bool isUnpaidLookup(GotCall call) =>
    call.path == ApiOperation.listRides.path && call.query?['status'] == 'TERMINEE';

/// Réponse suivante d'un script de recherche de course impayée ; vide : page sans
/// course. Un `Completer` retient la réponse.
FutureOr<ApiResponse> answerUnpaidLookup(List<Object> script) {
  if (script.isEmpty) return ridePage(<Map<String, Object?>>[]);
  final Object next = script.length > 1 ? script.removeAt(0) : script.first;
  if (next is Completer<ApiResponse>) return next.future;
  if (next is ApiResponse) return next;
  throw next;
}

/// Réponse `200` de `listRides` : page de courses, de la plus récente à la plus ancienne.
ApiResponse ridePage(List<Map<String, Object?>> items) => ApiResponse(
  status: 200,
  headers: const <String, String>{},
  json: <String, Object?>{'items': items, 'nextCursor': null},
);

/// Faux cœur : rend l'estimation (anonyme ou avec jeton) et rejoue un script de
/// réponses pour `createPassengerRide` (une réponse, une erreur à lever, ou un
/// `Completer` pour retenir la réponse). Sans script, la course est créée.
class OrderBackend {
  OrderBackend({this.price = 500, this.authenticatedPrice});

  /// Prix rendu à l'estimation anonyme.
  final int price;

  /// Prix rendu à l'estimation avec jeton (celui de [price] par défaut).
  final int? authenticatedPrice;

  /// Réduction rendue quand l'estimation porte un code promotionnel.
  int discount = 100;

  /// Refus ou panne de l'estimation qui porte un code (`null` : code accepté).
  Object? promoFailure;

  /// Estimations qui portent un code promotionnel.
  List<PostedCall> get promoEstimates => estimates
      .where((PostedCall c) => (c.body! as Map<String, Object?>).containsKey('promoCode'))
      .toList();

  /// Vrai : l'estimation avec jeton est rendue sans identifiant.
  bool omitEstimateId = false;

  /// Erreur à lever à l'estimation avec jeton (`null` : pas d'erreur).
  Object? estimateFailure;

  /// Vrai : l'erreur de [estimateFailure] n'est levée qu'une fois.
  bool estimateFailureOnce = false;

  /// Réponses successives de `createPassengerRide`.
  final List<Object> rideScript = <Object>[];

  /// Appels `createPriceEstimate` reçus.
  final List<PostedCall> estimates = <PostedCall>[];

  /// Appels `createPassengerRide` reçus.
  final List<PostedCall> rides = <PostedCall>[];

  /// Estimations avec jeton.
  List<PostedCall> get authenticatedEstimates =>
      estimates.where((PostedCall c) => c.authenticated).toList();

  /// Estimations sans jeton.
  List<PostedCall> get anonymousEstimates =>
      estimates.where((PostedCall c) => !c.authenticated).toList();

  /// Réponses successives de `listRides` : une page, ou une erreur à lever. Sans
  /// script, `GET /api/v1/rides` est interdit (comme avant), ce qui revient à une
  /// lecture en échec. Le dernier élément se répète.
  final List<Object> listScript = <Object>[];

  /// Appels `listRides` reçus, hors recherche de la course impayée.
  List<GotCall> get listCalls =>
      client.gets.where((GotCall c) => !isUnpaidLookup(c)).toList();

  /// Réponses successives de la recherche de la course impayée
  /// (`status=TERMINEE`) ; par défaut, aucune. La dernière se répète.
  final List<Object> unpaidScript = <Object>[];

  late final FakePriceClient client = FakePriceClient(
    _handle,
    getHandler: (GotCall call) async {
      if (isUnpaidLookup(call)) return answerUnpaidLookup(unpaidScript);
      if (listScript.isEmpty) throw StateError('Appel interdit : GET ${call.path}');
      final Object next = listScript.length > 1 ? listScript.removeAt(0) : listScript.first;
      if (next is Completer<ApiResponse>) return next.future;
      if (next is ApiResponse) return next;
      throw next;
    },
  );

  Future<ApiResponse> _handle(PostedCall call) async {
    if (call.path == ApiOperation.createPassengerRide.path) {
      rides.add(call);
      if (rideScript.isEmpty) return rideResponse();
      final Object next = rideScript.removeAt(0);
      if (next is Completer<ApiResponse>) return next.future;
      if (next is ApiResponse) return next;
      throw next;
    }
    estimates.add(call);
    // Le cœur exige une clé à l'estimation avec jeton, et n'en veut pas à l'anonyme.
    if (call.authenticated && call.idempotencyKey == null) {
      throw ApiProblem(status: 400, code: 'IDEMPOTENCY_KEY_MISSING');
    }
    final Object? failure = estimateFailure;
    if (call.authenticated && failure != null) {
      if (estimateFailureOnce) estimateFailure = null;
      throw failure;
    }
    if (!call.authenticated) return estimateResponse(price: price);
    final String? code = (call.body! as Map<String, Object?>)['promoCode'] as String?;
    final Object? refusal = promoFailure;
    if (code != null && refusal != null) {
      if (refusal is Completer<ApiResponse>) return refusal.future;
      throw refusal;
    }
    final ApiResponse response = estimateResponse(
      price: authenticatedPrice ?? price,
      discount: code == null ? 0 : discount,
      promoCode: code,
      id: authEstimateId,
    );
    if (!omitEstimateId) return response;
    return ApiResponse(
      status: response.status,
      headers: response.headers,
      json: <String, Object?>{...(response.json! as Map<String, Object?>)}..remove('id'),
    );
  }
}

/// Session de test : l'état est donné, et le test peut le changer.
class FakeSession extends SessionController {
  FakeSession(this.initial);

  final SessionState initial;

  @override
  Future<SessionState> build() async => initial;

  /// Le renouvellement des jetons après un `401` réussit-il ?
  bool renewalSucceeds = true;

  /// Époque de session simulée : un test l'incrémente pour simuler un changement de session.
  int epoch = 0;

  /// Nombre de renouvellements demandés par l'enveloppe de renvoi.
  int renewals = 0;

  /// Raisons des fins de session demandées par l'enveloppe de renvoi.
  final List<SessionEndReason> ended = <SessionEndReason>[];

  /// Vrai : [endBecause] change l'état de session en [SessionExpired], comme le vrai contrôleur.
  bool endsSession = false;

  @override
  int get sessionEpoch => epoch;

  @override
  int get tokenVersion => 0;

  @override
  Future<bool> renewAfterUnauthorized({required int epoch, required int version}) async {
    renewals++;
    return renewalSucceeds;
  }

  @override
  Future<void> endBecause(SessionEndReason reason, {int? epoch}) async {
    ended.add(reason);
    if (endsSession) state = AsyncData<SessionState>(SessionExpired(reason));
  }

  /// Ferme la session (déconnexion ou fin de session).
  void closeSession() {
    state = const AsyncData<SessionState>(SessionSignedOut());
  }

  int _openings = 0;

  /// Ouvre une session (comme la connexion le ferait) : de nouveaux jetons, donc
  /// une nouvelle échéance, même si une session était déjà ouverte.
  void openSession({String userId = 'u-1'}) {
    _openings++;
    state = AsyncData<SessionState>(
      SessionSignedIn(
        userId: userId,
        accessTokenExpiresAt: DateTime.utc(2026, 12, 1, 12).add(Duration(minutes: _openings)),
      ),
    );
  }
}

/// Clés de l'estimation avec jeton (distinctes de celles des courses).
const List<String> testEstimateKeys = <String>[
  'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
];

/// Surcharges communes : faux cœur, session simulée avec le vrai
/// [SessionRequestRunner], générateurs de clés qui notent leurs clés.
List<Override> orderOverrides(
  OrderBackend backend,
  FakeSession session,
  List<String> generated,
  List<String> estimateGenerated,
) {
  final SessionRequestRunner runner = SessionRequestRunner(session);
  return <Override>[
    priceApiProvider.overrideWithValue(PriceApi(backend.client)),
    orderPriceApiProvider.overrideWithValue(PriceApi(backend.client, runner: runner)),
    rideApiProvider.overrideWithValue(RideApi(backend.client, runner: runner)),
    orderKeyGeneratorProvider.overrideWithValue(() {
      final String key = testKeys[generated.length];
      generated.add(key);
      return key;
    }),
    estimateKeyGeneratorProvider.overrideWithValue(() {
      final String key = testEstimateKeys[estimateGenerated.length];
      estimateGenerated.add(key);
      return key;
    }),
    sessionControllerProvider.overrideWith(() => session),
    tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
  ];
}

/// Un montage de l'app de test : routeur réduit au parcours, session simulée.
class OrderHarness {
  OrderHarness({
    required this.container,
    required this.session,
    required this.router,
    required this.backend,
    required this.generatedKeys,
    required this.loginReturns,
    required this.estimateGenerated,
  });

  final ProviderContainer container;
  final FakeSession session;
  final GoRouter router;
  final OrderBackend backend;

  /// Clés produites par le générateur, dans l'ordre.
  final List<String> generatedKeys;

  /// Routes de retour reçues par la connexion factice, à chaque ouverture.
  final List<String?> loginReturns;

  /// Clés produites pour l'estimation avec jeton, dans l'ordre.
  final List<String> estimateGenerated;

  /// Adresse courante du routeur.
  String get location => router.routerDelegate.currentConfiguration.uri.toString();
}

/// Texte du bouton de la connexion factice : sa présence dit que la connexion est ouverte.
const String fakeLoginLabel = 'Connexion de test';

/// La connexion factice est affichée.
Finder fakeLoginShown() => find.text(fakeLoginLabel);

SessionState signedOutSession() => const SessionSignedOut();

SessionState signedInSession() =>
    SessionSignedIn(userId: 'u-1', accessTokenExpiresAt: DateTime.utc(2026, 12, 1, 12));

/// Monte le parcours : prix, connexion factice, suivi. Le trajet est choisi
/// (départ sur la carte, destination « Gare routière »), avec [method] déjà
/// choisi si donné.
Future<OrderHarness> pumpOrderApp(
  WidgetTester tester, {
  required OrderBackend backend,
  SessionState? session,
  PassengerPaymentMethod? method = PassengerPaymentMethod.wave,
  double textScale = 1,
  double height = 844,
}) async {
  usePhoneSurface(tester, height: height);
  final FakeSession fakeSession = FakeSession(session ?? signedInSession());
  final List<String> generated = <String>[];
  final List<String?> loginReturns = <String?>[];
  final List<String> estimateGenerated = <String>[];
  final GoRouter router = GoRouter(
    initialLocation: priceRoutePath,
    routes: <RouteBase>[
      GoRoute(
        path: '/',
        builder: (BuildContext context, GoRouterState state) =>
            const Scaffold(body: Text('accueil')),
      ),
      GoRoute(path: priceRoutePath, builder: (_, _) => const PriceScreen()),
      GoRoute(path: trackingRoutePath, builder: (_, _) => const SearchingScreen()),
      GoRoute(
        path: loginLocation,
        builder: (BuildContext context, GoRouterState state) {
          final String? returnTo = state.uri.queryParameters[loginReturnParameter];
          loginReturns.add(returnTo);
          return _FakeLogin(session: fakeSession, returnTo: returnTo);
        },
      ),
    ],
  );
  addTearDown(router.dispose);
  await tester.pumpWidget(
    ProviderScope(
      overrides: <Override>[
        ...orderOverrides(backend, fakeSession, generated, estimateGenerated),
      ],
      child: MaterialApp.router(
        theme: FidjuTheme.light(),
        locale: const Locale('fr'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        routerConfig: router,
        builder: (BuildContext context, Widget? child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: RepaintBoundary(key: captureFrameKey, child: child!),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final ProviderContainer container = ProviderScope.containerOf(
    tester.element(find.byType(PriceScreen)),
    listen: false,
  );
  chooseTrip(container);
  if (method != null) container.read(paymentChoiceProvider.notifier).choose(method);
  await tester.pumpAndSettle();
  return OrderHarness(
    container: container,
    session: fakeSession,
    router: router,
    backend: backend,
    generatedKeys: generated,
    loginReturns: loginReturns,
    estimateGenerated: estimateGenerated,
  );
}

/// Connexion factice : un bouton qui ouvre la session puis revient à la route
/// d'origine, comme `LoginScreen` (`context.go(safeReturnLocation(...))`).
class _FakeLogin extends StatelessWidget {
  const _FakeLogin({required this.session, required this.returnTo});

  final FakeSession session;
  final String? returnTo;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () {
          session.openSession();
          context.go(safeReturnLocation(returnTo));
        },
        child: const Text(fakeLoginLabel),
      ),
    ),
  );
}

/// Touche le bouton de la barre de commande, quel que soit son libellé.
Future<void> tapOrder(WidgetTester tester) async {
  await tester.tap(find.descendant(
    of: find.byKey(const ValueKey<String>('order-button')),
    matching: find.byType(TextButton),
  ));
}

/// Laisse passer les appels simulés et les animations, sans attendre la fin du
/// cercle de chargement (il tourne sans fin).
Future<void> pumpFrames(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 400));
  await tester.pump(const Duration(milliseconds: 400));
}
