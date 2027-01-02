import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/return_location.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_sms_sender.dart';
import 'package:passager/features/ride/destination/destination_screen.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';
import 'package:passager/features/rides/my_rides_gateway.dart';
import 'package:passager/features/rides/my_rides_models.dart';
import 'package:passager/features/rides/my_rides_route.dart';
import 'package:passager/features/rides/my_rides_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../receipt/receipt_fakes.dart' show FakeReceiptGateway, FakeReceiptSmsSender;
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/order/support.dart' show FakeSession, pumpFrames, signedInSession;

/// Faux accès au cœur : le test décide de chaque réponse et on retient les curseurs demandés.
class FakeMyRidesGateway implements MyRidesGateway {
  /// Réponse selon le curseur ; par défaut, une page vide.
  MyRidesResult Function(String? cursor)? answer;

  /// Si posé, [fetch] attend ce signal.
  Completer<void>? gate;

  /// Curseurs demandés (`null` : première page).
  final List<String?> asked = <String?>[];

  @override
  Future<MyRidesResult> fetch({String? cursor}) async {
    asked.add(cursor);
    // La réponse est figée au départ de la demande.
    final MyRidesResult result = answer?.call(cursor) ?? const MyRidesPage(<MyRide>[]);
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    return result;
  }
}

/// Course du contrat telle que `listRides` la rend au passager, toute fictive.
Map<String, Object?> myRideJson({
  String id = 'r-1',
  String status = 'PAYEE',
  String createdAt = '2026-10-23T10:32:00Z',
  String? pickup = 'Boucotte, près de la pharmacie',
  String? dropoff = 'Marché Saint-Maur',
  int? finalPrice = 500,
  int refunded = 0,
  String? cancelledBy,
  bool anonymized = false,
}) => <String, Object?>{
  'id': id,
  'origin': 'APP',
  'status': status,
  'version': 1,
  'revision': 1,
  'announcedPriceXof': 500,
  'discountXof': 0,
  'amountDueXof': 500,
  'finalPriceXof': status == 'PAYEE' ? finalPrice : null,
  'refundedAmountXof': refunded,
  'paymentMethod': 'WAVE',
  if (!anonymized)
    'pickup': <String, Object?>{
      'point': <String, Object?>{'lat': 12.58, 'lng': -16.27},
      'label': pickup,
    },
  'dropoff': anonymized
      ? null
      : <String, Object?>{
          'point': <String, Object?>{'lat': 12.59, 'lng': -16.26},
          'label': dropoff,
        },
  if (cancelledBy != null)
    'cancellation': <String, Object?>{
      'cancelledBy': <String, Object?>{'role': cancelledBy},
      'cancelledAt': createdAt,
    },
  'createdAt': createdAt,
  'anonymizedAt': anonymized ? '2026-08-12T00:00:00Z' : null,
};

MyRide myRide({
  String id = 'r-1',
  String status = 'PAYEE',
  String createdAt = '2026-10-23T10:32:00Z',
  String? pickup = 'Boucotte, près de la pharmacie',
  String? dropoff = 'Marché Saint-Maur',
  int? finalPrice = 500,
  int refunded = 0,
  String? cancelledBy,
  bool anonymized = false,
}) => MyRide.fromJson(
  myRideJson(
    id: id,
    status: status,
    createdAt: createdAt,
    pickup: pickup,
    dropoff: dropoff,
    finalPrice: finalPrice,
    refunded: refunded,
    cancelledBy: cancelledBy,
    anonymized: anonymized,
  ),
);

const Key backKey = ValueKey<String>('my-rides-back');
const Key retryKey = ValueKey<String>('my-rides-retry');
const Key moreKey = ValueKey<String>('my-rides-more');
const Key signInKey = ValueKey<String>('my-rides-sign-in');
const Key orderKey = ValueKey<String>('my-rides-order');

Finder card(String id) => find.byKey(ValueKey<String>('my-ride-$id'));

Finder inCard(String id, String text) => find.descendant(of: card(id), matching: find.text(text));

Finder byName(String name) => find.byKey(ValueKey<String>(name));

/// Écran « Mes courses » dans un routeur réduit : accueil, liste, et des écrans factices pour
/// la commande, le suivi et la connexion. Cadre de 360 × 800 dp.
Future<ProviderContainer> pumpMyRides(
  WidgetTester tester, {
  required FakeMyRidesGateway gateway,
  FakeSession? session,
  FakeNetworkStatus? network,
  FakeReceiptGateway? receipts,
  double textScale = 1,
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
      myRidesGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      receiptGatewayProvider.overrideWithValue(receipts ?? FakeReceiptGateway()),
      receiptSmsSenderProvider.overrideWithValue(FakeReceiptSmsSender()),
    ],
  );
  addTearDown(container.dispose);
  Widget page(String label) => Scaffold(body: Center(child: Text(label)));
  final GoRouter router = GoRouter(
    initialLocation: myRidesRoutePath,
    routes: <RouteBase>[
      GoRoute(path: '/', builder: (_, _) => page('accueil')),
      GoRoute(path: myRidesRoutePath, builder: (_, _) => const MyRidesScreen()),
      GoRoute(path: destinationRoutePath, builder: (_, _) => page('commande')),
      GoRoute(path: trackingRoutePath, builder: (_, _) => page('suivi')),
      GoRoute(
        path: loginLocation,
        builder: (_, GoRouterState state) =>
            page('connexion ${state.uri.queryParameters[loginReturnParameter]}'),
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
  await tester.pump(const Duration(milliseconds: 400));
  return container;
}
