import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/rides/my_rides_controller.dart';
import 'package:passager/features/rides/my_rides_gateway.dart';
import 'package:passager/features/rides/my_rides_models.dart';

import '../../support/capture_fonts.dart';
import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../receipt/receipt_fakes.dart' show FakeReceiptGateway, sampleReceipt;
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/order/support.dart' show FakeSession, pumpFrames;
import 'my_rides_fakes.dart';

/// Captures de « Mes courses » (L1-PAY-04, proposition 79), golden tests à 360 × 800 dp.
/// Données toutes fictives.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire
/// les PNG (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/rides/my_rides_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2027-01-02-passager-mes-courses-app';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      tester.element(find.byKey(captureFrameKey)),
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

final List<MyRide> _history = <MyRide>[
  myRide(id: 'p', finalPrice: 400),
  myRide(
    id: 'r',
    refunded: 500,
    createdAt: '2026-10-22T09:40:00Z',
    pickup: 'Gare routière',
    dropoff: 'Boucotte, près de la pharmacie',
  ),
  myRide(
    id: 'a',
    status: 'ANNULEE',
    cancelledBy: 'DRIVER',
    createdAt: '2026-10-21T18:05:00Z',
    pickup: 'Gare routière',
    dropoff: 'Hôpital régional',
  ),
  myRide(id: 'e', anonymized: true, createdAt: '2025-08-12T17:20:00Z'),
];

void main() {
  late FakeMyRidesGateway gateway;

  setUpAll(() async {
    await DakarTime.ensureInitialized();
    await loadCaptureFonts();
  });
  setUp(() {
    gateway = FakeMyRidesGateway()
      ..answer = (_) => MyRidesPage(_history, nextCursor: 'c1');
  });

  for (final (String file, double scale) in <(String, double)>[
    ('01-liste', 1),
    ('02-liste-texte-130', 1.3),
  ]) {
    testWidgets('capture : $file', (WidgetTester tester) async {
      await pumpMyRides(tester, gateway: gateway, textScale: scale);
      await _shoot(tester, file);
    });

    // Le bas de la liste n'est capturé qu'avec le texte agrandi : à 100 %, tout tient.
    if (scale > 1) {
      testWidgets('capture : $file, bas', (WidgetTester tester) async {
        await pumpMyRides(tester, gateway: gateway, textScale: scale);
        await tester.ensureVisible(find.byKey(moreKey));
        await pumpFrames(tester);
        await _shoot(tester, '$file-bas');
      });
    }
  }

  for (final (String file, String status) in <(String, String)>[
    ('03-course-en-cours', 'ACCEPTEE'),
    ('04-course-non-payee', 'TERMINEE'),
  ]) {
    testWidgets('capture : $file', (WidgetTester tester) async {
      gateway.answer = (_) => MyRidesPage(<MyRide>[
        myRide(id: 'o', status: status, createdAt: '2026-10-23T11:02:00Z'),
        ..._history,
      ]);
      await pumpMyRides(tester, gateway: gateway);
      await _shoot(tester, file);
    });
  }

  testWidgets('capture : liste vide', (WidgetTester tester) async {
    gateway.answer = (_) => const MyRidesPage(<MyRide>[]);
    await pumpMyRides(tester, gateway: gateway);
    await _shoot(tester, '05-aucune-course');
  });

  testWidgets('capture : sans compte', (WidgetTester tester) async {
    await pumpMyRides(tester, gateway: gateway, session: FakeSession(const SessionSignedOut()));
    await _shoot(tester, '06-sans-compte');
  });

  testWidgets('capture : sans réseau, liste gardée', (WidgetTester tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus();
    await pumpMyRides(tester, gateway: gateway, network: network);
    network.changes.add(false);
    await pumpFrames(tester);
    await _shoot(tester, '07-hors-ligne-liste-gardee');
  });

  testWidgets('capture : sans réseau, rien de chargé', (WidgetTester tester) async {
    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.offline);
    await pumpMyRides(tester, gateway: gateway);
    await _shoot(tester, '08-hors-ligne-rien-de-charge');
  });

  testWidgets('capture : reçu d\'une course remboursée, ouvert depuis la liste', (
    WidgetTester tester,
  ) async {
    final FakeReceiptGateway receipts = FakeReceiptGateway()
      ..answer = () => ReceiptLoaded(
        sampleReceipt(
          pickup: 'Gare routière',
          dropoff: 'Boucotte, près de la pharmacie',
          paidAt: '2026-10-22T09:58:00Z',
          refunds: <Map<String, Object?>>[
            <String, Object?>{'amountXof': 500, 'refundedAt': '2026-10-22T12:00:00Z'},
          ],
        ),
      );
    await pumpMyRides(tester, gateway: gateway, receipts: receipts);
    await tester.tap(card('r'));
    await pumpFrames(tester);
    await tester.pump(const Duration(milliseconds: 500));
    await _shoot(tester, '09-recu-course-remboursee');
  });

  testWidgets('capture : chargement', (WidgetTester tester) async {
    gateway.gate = Completer<void>();
    await pumpMyRides(tester, gateway: gateway);
    expect(byName('my-rides-loading'), findsOneWidget);
    await _shoot(tester, '10-chargement');
  });

  testWidgets('capture : erreur du serveur', (WidgetTester tester) async {
    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    await pumpMyRides(tester, gateway: gateway);
    expect(byName('my-rides-error'), findsOneWidget);
    await _shoot(tester, '11-erreur-serveur');
  });

  testWidgets('capture : actualisation en échec', (WidgetTester tester) async {
    final ProviderContainer container = await pumpMyRides(tester, gateway: gateway);
    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    unawaited(container.read(myRidesProvider.notifier).load());
    await pumpFrames(tester);
    expect(byName('my-rides-stale'), findsOneWidget);
    await _shoot(tester, '12-actualisation-en-echec');
  });

  testWidgets('capture : sans réseau, bouton « plus anciennes » inactif', (
    WidgetTester tester,
  ) async {
    final FakeNetworkStatus network = FakeNetworkStatus();
    await pumpMyRides(tester, gateway: gateway, network: network);
    network.changes.add(false);
    await pumpFrames(tester);
    await tester.ensureVisible(find.byKey(moreKey));
    await pumpFrames(tester);
    await _shoot(tester, '13-hors-ligne-plus-anciennes-inactif');
  });
}
