import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/core/live_providers.dart';
import 'package:passager/features/cancel/cancel_route.dart';
import 'package:passager/features/cancel/cancel_screen.dart';
import 'package:passager/features/payment/wave_payment_controller.dart';
import 'package:passager/features/payment/wave_payment_gateway.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/order_models.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/tracking/searching_screen.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';
import 'package:passager/features/share/share_route.dart';
import 'package:passager/features/share/share_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import '../../payment/wave_payment_fakes.dart';
import '../destination/support.dart' show captureFrameKey;
import '../order/support.dart';
import '../price/support.dart';

/// Identifiant du chauffeur de test.
const String driverId = '0192b5a0-2222-7000-8000-000000000002';

/// `DriverSummary` du contrat, tel que le passager le reçoit. [rating] vaut
/// `null` sous le seuil de 5 notes ; il peut être entier (`5`) ou décimal (`4.8`).
Map<String, Object?> driverJson({String firstName = 'Modou', num? rating = 4.8}) =>
    <String, Object?>{
      'id': driverId,
      'firstName': firstName,
      // Valeur visiblement fictive : le suivi ne lit pas ce champ, un test vérifie
      // qu'elle n'apparaît nulle part à l'écran.
      'contactPhoneNumber': '+221000000000',
      'averageRating': rating,
    };

/// `VehicleSummary` du contrat.
Map<String, Object?> vehicleJson({String plate = 'ZG-0000-A', String? fleet = '2'}) =>
    <String, Object?>{
      'id': '0192b5a0-1111-7000-8000-000000000001',
      'plateNumber': plate,
      'fleetNumber': fleet,
    };

/// `Ride` rendu par `getRide` au passager. Une course [anonymized] n'a plus de
/// départ (clé absente), son arrivée vaut `null`.
Map<String, Object?> trackedRideJson({
  String id = rideId,
  String status = 'ACCEPTEE',
  int revision = 2,
  String method = 'WAVE',
  int due = 500,
  String? label = 'Gare routière',
  Map<String, Object?>? driver,
  Map<String, Object?>? vehicle,
  bool anonymized = false,
  Object? cancellation,
}) => <String, Object?>{
  'id': id,
  'origin': 'APP',
  'status': status,
  'version': revision,
  'revision': revision,
  'driver': driver,
  'vehicle': vehicle,
  if (!anonymized)
    'pickup': <String, Object?>{
      'point': <String, Object?>{'lat': 12.58, 'lng': -16.27},
      'label': 'Marché Saint-Maur',
    },
  'dropoff': anonymized
      ? null
      : <String, Object?>{
          'point': <String, Object?>{'lat': 12.59, 'lng': -16.26},
          'label': label,
        },
  'announcedPriceXof': due,
  'discountXof': 0,
  'amountDueXof': due,
  'paymentMethod': method,
  'createdAt': '2026-12-06T10:00:00Z',
  'anonymizedAt': anonymized ? '2027-12-07T00:00:00Z' : null,
  'cancellation': ?cancellation,
};

/// Motif distinctif des tests d'annulation : il ne doit jamais apparaître à l'écran.
const String cancellationReasonProbe = 'MOTIF-SECRET-4711';

/// `RideCancellationInfo` du contrat, vue du passager (`userId` écrit à `null`).
Map<String, Object?> cancellationJson(String role, {String? reason = cancellationReasonProbe}) =>
    <String, Object?>{
      'cancelledBy': <String, Object?>{'userId': null, 'role': role, 'displayName': 'NOM-SECRET'},
      'reason': ?reason,
      'fromStatus': 'ACCEPTEE',
      'cancelledAt': '2026-12-06T10:05:00Z',
    };

/// Faux cœur du suivi : rend les réponses successives de `getRide` (une course,
/// une erreur à lever, ou un `Completer` pour retenir la réponse). Le dernier
/// élément se répète. Sans script, la lecture échoue comme sans réseau.
class TrackingBackend {
  /// Réponses successives de `getRide`.
  final List<Object> rideScript = <Object>[];

  /// Appels `getRide` reçus.
  final List<GotCall> rideCalls = <GotCall>[];

  /// Réponses successives de `listRides` (recherche de la course ouverte à la
  /// reconnexion) : une page, ou une erreur à lever. Le dernier élément se répète.
  /// Sans script, la recherche échoue comme sans réseau.
  final List<Object> listScript = <Object>[];

  /// Appels `listRides` reçus.
  final List<GotCall> listCalls = <GotCall>[];

  /// Réponses successives de la recherche de la course impayée
  /// (`status=TERMINEE`) ; par défaut, aucune. La dernière se répète.
  final List<Object> unpaidScript = <Object>[];

  /// Recherches de la course impayée reçues.
  final List<GotCall> unpaidCalls = <GotCall>[];

  late final FakePriceClient client = FakePriceClient(
    (PostedCall call) async => throw StateError('POST interdit : ${call.path}'),
    getHandler: (GotCall call) async {
      if (isUnpaidLookup(call)) {
        unpaidCalls.add(call);
        return answerUnpaidLookup(unpaidScript);
      }
      if (call.path == ApiOperation.listRides.path) {
        listCalls.add(call);
        if (listScript.isEmpty) throw const NetworkUnavailable(NetworkFailure.unreachable);
        final Object next = listScript.length > 1 ? listScript.removeAt(0) : listScript.first;
        if (next is ApiResponse) return next;
        throw next;
      }
      if (!call.path.startsWith('/api/v1/rides/')) {
        throw StateError('Appel interdit : GET ${call.path}');
      }
      rideCalls.add(call);
      if (rideScript.isEmpty) throw const NetworkUnavailable(NetworkFailure.unreachable);
      final Object next = rideScript.length > 1 ? rideScript.removeAt(0) : rideScript.first;
      if (next is Completer<ApiResponse>) return next.future;
      if (next is Map<String, Object?>) {
        return ApiResponse(status: 200, headers: const <String, String>{}, json: next);
      }
      throw next;
    },
  );
}

/// Commande déjà passée : le suivi part d'une course `RECHERCHE`, comme après
/// « Commander ».
class SeededOrder extends OrderController {
  SeededOrder(this.ride);

  final PlacedRide ride;

  @override
  OrderState build() {
    super.build();
    return OrderState(phase: OrderPhase.placed, ride: ride);
  }
}

/// Course commandée, avant la première relecture.
const PlacedRide placedRide = PlacedRide(
  id: rideId,
  status: 'RECHERCHE',
  amountDueXof: 500,
  paymentMethod: PassengerPaymentMethod.wave,
  destinationName: 'Gare routière',
);

/// Écran de suivi monté dans un routeur réduit (accueil, suivi), cadre 360 × 800.
Future<ProviderContainer> pumpTracking(
  WidgetTester tester, {
  required TrackingBackend backend,
  PlacedRide seed = placedRide,
  double textScale = 1,
  StompClient Function(FakeSession session)? live,
  List<Override> overrides = const <Override>[],
  WavePaymentGateway? payments,
  Future<bool> Function(Uri)? openCheckout,
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  final FakeSession session = FakeSession(signedInSession())..endsSession = true;
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      rideApiProvider.overrideWithValue(
        RideApi(backend.client, runner: SessionRequestRunner(session)),
      ),
      orderProvider.overrideWith(() => SeededOrder(seed)),
      sessionControllerProvider.overrideWith(() => session),
      wavePaymentGatewayProvider.overrideWithValue(payments ?? FakeWavePaymentGateway()),
      checkoutOpenerProvider.overrideWithValue(openCheckout ?? (Uri uri) async => true),
      tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
      if (live != null) rideLiveClientProvider.overrideWithValue(live(session)),
      ...overrides,
    ],
  );
  addTearDown(container.dispose);
  final GoRouter router = GoRouter(
    initialLocation: trackingRoutePath,
    routes: <RouteBase>[
      GoRoute(
        path: '/',
        builder: (BuildContext context, GoRouterState state) =>
            const Scaffold(body: Text('accueil')),
      ),
      GoRoute(
        path: trackingRoutePath,
        builder: (BuildContext context, GoRouterState state) => const SearchingScreen(),
      ),
      GoRoute(
        path: cancelRoutePath,
        builder: (BuildContext context, GoRouterState state) => const CancelScreen(),
      ),
      GoRoute(
        path: shareRoutePath,
        builder: (BuildContext context, GoRouterState state) => const ShareScreen(),
      ),
    ],
  );
  addTearDown(router.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: container,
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
  await pumpFrames(tester);
  return container;
}

/// Laisse passer [duration] (un tour de relecture), puis les images qui suivent.
Future<void> elapse(WidgetTester tester, Duration duration) async {
  await tester.pump(duration);
  await pumpFrames(tester);
}

/// Un tour de relecture du suivi.
const Duration pollInterval = Duration(seconds: 5);
