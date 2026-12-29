import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/price/price_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/price_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import '../destination/support.dart';

/// Départ de test : un point de Ziguinchor.
const GeoPoint pickupPoint = GeoPoint(lat: 12.581, lng: -16.271);

/// Destination de test : le repère « Gare routière ».
Landmark get gare => sampleLandmarks.firstWhere((Landmark l) => l.id == 'gare');

/// Un appel `POST` reçu par le faux client.
class PostedCall {
  PostedCall(this.path, this.body, this.idempotencyKey, this.authenticated);
  final String path;
  final Object? body;
  final String? idempotencyKey;
  final bool authenticated;
}

/// Un appel `GET` reçu par le faux client.
class GotCall {
  GotCall(this.path, this.query);
  final String path;
  final Map<String, String>? query;
}

/// Faux client d'API : enregistre les `POST` et échoue sur tout autre appel, sauf
/// les `GET` si [getHandler] est donné.
class FakePriceClient extends ApiClient {
  FakePriceClient(this.handler, {this.getHandler})
    : super(config: ApiConfig(baseUrl: Uri.parse('https://api.test'), debug: false));

  final Future<ApiResponse> Function(PostedCall call) handler;
  final Future<ApiResponse> Function(GotCall call)? getHandler;
  final List<PostedCall> calls = <PostedCall>[];

  /// Appels `GET` reçus.
  final List<GotCall> gets = <GotCall>[];

  @override
  Future<ApiResponse> post(
    String path, {
    Object? body,
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) {
    final PostedCall call = PostedCall(path, body, idempotencyKey, authenticated);
    calls.add(call);
    return handler(call);
  }

  @override
  Future<ApiResponse> get(
    String path, {
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) {
    final Future<ApiResponse> Function(GotCall call)? handler = getHandler;
    if (handler == null) throw StateError('Appel interdit : GET $path');
    final GotCall call = GotCall(path, query);
    gets.add(call);
    return handler(call);
  }
}

/// Identifiant de l'estimation rendue par défaut.
const String estimateId = '5f1d9f4e-6a39-4a54-9a5c-6a2f7e1c0b11';

/// Réponse `201` de `createPriceEstimate`, au format du contrat.
ApiResponse estimateResponse({
  int price = 500,
  int discount = 0,
  int? due,
  String id = estimateId,
  String? promoCode,
}) => ApiResponse(
  status: 201,
  headers: const <String, String>{},
  json: <String, Object?>{
    'id': id,
    'priceXof': price,
    'currency': 'XOF',
    'fareId': '0f1e2d3c-4b5a-4968-8776-655443322110',
    'promoCode': promoCode,
    'discountXof': discount,
    'amountDueXof': due ?? price - discount,
    'pickup': pickupPoint.toJson(),
    'dropoff': gare.point.toJson(),
    'distanceMeters': 1800,
    'durationSeconds': 420,
    'route': null,
    'expiresAt': '2026-11-30T10:15:00Z',
  },
);

/// Faux client qui rend toujours le même prix.
FakePriceClient pricingAt(int price) =>
    FakePriceClient((PostedCall call) async => estimateResponse(price: price));

/// Faux client qui échoue de la même façon à chaque appel.
FakePriceClient failingWith(Object error) =>
    FakePriceClient((PostedCall call) async => throw error);

/// Erreur du cœur au format Problem Details.
ApiProblem problem(int status, {String? code, Duration? retryAfter}) =>
    ApiProblem(status: status, code: code, retryAfter: retryAfter);

/// Surcharge du client d'estimation.
List<Override> priceOverrides(FakePriceClient client) => <Override>[
  priceApiProvider.overrideWithValue(PriceApi(client)),
];

/// Donne au conteneur un départ placé sur la carte et la destination [gare].
void chooseTrip(ProviderContainer container) {
  container.read(departureProvider.notifier).mapCameraSettled(pickupPoint, byUser: true);
  container.read(destinationSelectionProvider.notifier).select(gare);
}

/// Fait défiler l'écran jusqu'à [finder] (les trois modes de paiement dépassent
/// la hauteur utile d'un téléphone), puis le touche.
Future<void> tapVisible(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pumpAndSettle();
  await tester.tap(finder);
}

/// Monte l'écran du prix dans l'application de test, au thème de la charte.
/// [withTrip] faux : ni départ ni destination (écran ouvert sans trajet).
Future<ProviderContainer> pumpPrice(
  WidgetTester tester, {
  required FakePriceClient client,
  bool withTrip = true,
  double textScale = 1,
  bool settle = true,
  double height = 844,
}) async {
  usePhoneSurface(tester, height: height);
  // Le ProviderScope possède le conteneur : il le libère quand l'arbre est démonté.
  await tester.pumpWidget(
    ProviderScope(
      overrides: <Override>[
        ...priceOverrides(client),
        // Session lue au premier appui sur « Commander » : faux stockage, sans trousseau.
        tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
      ],
      child: MaterialApp(
        theme: FidjuTheme.light(),
        locale: const Locale('fr'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        builder: (BuildContext context, Widget? child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: child!,
        ),
        home: const RepaintBoundary(key: captureFrameKey, child: PriceScreen()),
      ),
    ),
  );
  final ProviderContainer container = ProviderScope.containerOf(
    tester.element(find.byType(PriceScreen)),
    listen: false,
  );
  if (withTrip) chooseTrip(container);
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump();
  }
  return container;
}
