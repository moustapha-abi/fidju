import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/rides/my_rides_gateway.dart';
import 'package:passager/features/rides/my_rides_models.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../receipt/receipt_fakes.dart' show FakeReceiptGateway;
import '../ride/order/support.dart' show FakeSession, pumpFrames, signedInSession;
import 'my_rides_fakes.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

Future<void> tapIt(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pump();
  await tester.tap(finder);
  await pumpFrames(tester);
  await tester.pump(const Duration(milliseconds: 500));
}

void main() {
  late FakeMyRidesGateway gateway;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() => gateway = FakeMyRidesGateway());

  void answers(List<MyRide> rides, {String? nextCursor}) =>
      gateway.answer = (_) => MyRidesPage(rides, nextCursor: nextCursor);

  testWidgets('date à Dakar, lieux, statut et montant d\'une course payée', (
    WidgetTester tester,
  ) async {
    answers(<MyRide>[myRide()]);
    await pumpMyRides(tester, gateway: gateway);

    expect(inCard('r-1', '23/10/2026 · 10:32'), findsOneWidget);
    expect(inCard('r-1', 'Boucotte, près de la pharmacie'), findsOneWidget);
    expect(inCard('r-1', 'Marché Saint-Maur'), findsOneWidget);
    expect(inCard('r-1', fr.myRidesStatusPaid), findsOneWidget);
    expect(inCard('r-1', fr.priceAmount('500')), findsOneWidget);
    expect(inCard('r-1', fr.myRidesSeeReceipt), findsOneWidget);
    expect(tester.getSize(card('r-1')).height, greaterThanOrEqualTo(48));
    expect(tester.takeException(), isNull);
  });

  testWidgets('le lecteur d\'écran entend « Départ » et « Arrivée »', (WidgetTester tester) async {
    final SemanticsHandle semantics = tester.ensureSemantics();
    answers(<MyRide>[myRide(pickup: null)]);
    await pumpMyRides(tester, gateway: gateway);

    final String label = tester.getSemantics(card('r-1')).label;
    expect(label, contains(fr.myRidesPickup(fr.myRidesPointOnMap)));
    expect(label, contains(fr.myRidesDropoff('Marché Saint-Maur')));
    semantics.dispose();
  });

  testWidgets('remboursée, annulée, anonymisée et statut inconnu', (WidgetTester tester) async {
    answers(<MyRide>[
      myRide(id: 'r', refunded: 500),
      myRide(id: 'a', status: 'ANNULEE', cancelledBy: 'PASSENGER'),
      myRide(id: 'e', anonymized: true),
      myRide(id: 'u', status: 'AUTRE'),
    ]);
    await pumpMyRides(tester, gateway: gateway);

    expect(inCard('r', fr.myRidesStatusRefunded), findsOneWidget);
    expect(inCard('r', fr.priceAmount('500')), findsOneWidget);
    expect(inCard('r', fr.myRidesSeeReceipt), findsOneWidget);
    expect(inCard('a', fr.myRidesStatusCancelled), findsOneWidget);
    expect(inCard('a', fr.myRidesCancelledByYou), findsOneWidget);
    expect(inCard('a', fr.myRidesSeeReceipt), findsNothing);
    expect(inCard('a', fr.priceAmount('500')), findsNothing);
    expect(inCard('e', fr.myRidesPlacesErased), findsOneWidget);
    expect(inCard('e', fr.myRidesSeeReceipt), findsOneWidget);
    expect(inCard('u', fr.myRidesStatusUnknown), findsOneWidget);
    expect(inCard('u', fr.myRidesSeeRide), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('une course payée ouvre son reçu, « Retour » revient à la liste', (
    WidgetTester tester,
  ) async {
    final FakeReceiptGateway receipts = FakeReceiptGateway();
    answers(<MyRide>[myRide()]);
    await pumpMyRides(tester, gateway: gateway, receipts: receipts);

    await tapIt(tester, card('r-1'));

    expect(receipts.asked, <String>['r-1']);
    expect(find.text(fr.receiptTitle), findsOneWidget);

    await tapIt(tester, byName('receipt-back'));
    expect(card('r-1'), findsOneWidget);
  });

  for (final String status in <String>['ACCEPTEE', 'TERMINEE']) {
    testWidgets('course $status : la carte ouvre l\'écran existant', (WidgetTester tester) async {
      answers(<MyRide>[myRide(status: status)]);
      final ProviderContainer container = await pumpMyRides(tester, gateway: gateway);
      expect(
        inCard('r-1', status == 'TERMINEE' ? fr.unpaidRidePay : fr.myRidesSeeRide),
        findsOneWidget,
      );
      if (status == 'TERMINEE') {
        expect(inCard('r-1', fr.myRidesStatusUnpaid), findsOneWidget);
        expect(inCard('r-1', fr.priceAmount('500')), findsNothing);
      }

      await tapIt(tester, card('r-1'));

      expect(find.text('suivi'), findsOneWidget);
      expect(container.read(orderProvider).ride?.id, 'r-1');
    });
  }

  testWidgets('chargement, puis liste vide et « Commander un tricycle »', (
    WidgetTester tester,
  ) async {
    gateway.gate = Completer<void>();
    await pumpMyRides(tester, gateway: gateway);
    expect(find.text(fr.myRidesLoading), findsOneWidget);

    gateway.gate!.complete();
    await pumpFrames(tester);
    expect(find.text(fr.myRidesEmptyTitle), findsOneWidget);

    await tapIt(tester, byName('my-rides-order'));
    expect(find.text('commande'), findsOneWidget);
  });

  testWidgets('sans compte : message et « Se connecter », aucun appel', (
    WidgetTester tester,
  ) async {
    await pumpMyRides(
      tester,
      gateway: gateway,
      session: FakeSession(const SessionSignedOut()),
    );

    expect(find.text(fr.myRidesSignedOut), findsOneWidget);
    expect(gateway.asked, isEmpty);

    await tapIt(tester, find.byKey(signInKey));
    expect(find.text('connexion /mes-courses'), findsOneWidget);
  });

  testWidgets('session terminée : aucune course affichée', (WidgetTester tester) async {
    await pumpMyRides(
      tester,
      gateway: gateway,
      session: FakeSession(const SessionExpired(SessionEndReason.refreshRejected)),
    );

    expect(find.text(fr.myRidesSessionEnded), findsOneWidget);
    expect(find.byKey(signInKey), findsOneWidget);
  });

  testWidgets('403 : message sans « Réessayer »', (WidgetTester tester) async {
    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.forbidden);
    await pumpMyRides(tester, gateway: gateway);

    expect(find.text(fr.myRidesForbidden), findsOneWidget);
    expect(find.byKey(retryKey), findsNothing);
  });

  for (final MyRidesFailure failure in <MyRidesFailure>[
    MyRidesFailure.offline,
    MyRidesFailure.unavailable,
  ]) {
    testWidgets('rien de chargé, ${failure.name} : message puis « Réessayer »', (
      WidgetTester tester,
    ) async {
      gateway.answer = (_) => MyRidesFailed(failure);
      await pumpMyRides(tester, gateway: gateway);
      expect(
        find.text(
          failure == MyRidesFailure.offline ? fr.myRidesOffline : fr.myRidesUnavailable,
        ),
        findsOneWidget,
      );

      answers(<MyRide>[myRide()]);
      await tapIt(tester, find.byKey(retryKey));
      expect(card('r-1'), findsOneWidget);
    });
  }

  testWidgets('coupure avec une liste : courses gardées, « plus anciennes » inactif', (
    WidgetTester tester,
  ) async {
    final FakeNetworkStatus network = FakeNetworkStatus();
    answers(<MyRide>[myRide()], nextCursor: 'c1');
    await pumpMyRides(tester, gateway: gateway, network: network);

    network.changes.add(false);
    await pumpFrames(tester);

    expect(find.text(fr.myRidesOfflineKept), findsOneWidget);
    expect(find.text(fr.myRidesMoreOffline), findsOneWidget);
    expect(card('r-1'), findsOneWidget);
  });

  testWidgets('actualisation en échec au retour au premier plan : liste gardée', (
    WidgetTester tester,
  ) async {
    answers(<MyRide>[myRide()]);
    await pumpMyRides(tester, gateway: gateway);

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await pumpFrames(tester);

    expect(find.text(fr.myRidesStale), findsOneWidget);
    expect(card('r-1'), findsOneWidget);
  });

  testWidgets('courses plus anciennes : échec, réessai, fin de liste', (WidgetTester tester) async {
    answers(<MyRide>[myRide()], nextCursor: 'c1');
    await pumpMyRides(tester, gateway: gateway);

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    await tapIt(tester, find.byKey(moreKey));
    expect(find.text(fr.myRidesMoreFailed), findsOneWidget);

    answers(<MyRide>[myRide(id: 'r-2')]);
    await tapIt(tester, find.byKey(moreKey));
    expect(card('r-1'), findsOneWidget);
    expect(card('r-2'), findsOneWidget);
    expect(find.byKey(moreKey), findsNothing);
    expect(gateway.asked, <String?>[null, 'c1', 'c1']);
  });

  testWidgets('texte à 130 % : aucun débordement', (WidgetTester tester) async {
    answers(<MyRide>[
      myRide(id: 'r', refunded: 500),
      myRide(id: 'e', anonymized: true),
      myRide(id: 'w', status: 'SUR_PLACE'),
    ], nextCursor: 'c1');
    await pumpMyRides(tester, gateway: gateway, textScale: 1.3);

    expect(tester.takeException(), isNull);
  });

  testWidgets('« Retour » sans écran dessous ramène à l\'accueil', (WidgetTester tester) async {
    await pumpMyRides(tester, gateway: gateway, session: FakeSession(signedInSession()));

    await tapIt(tester, find.byKey(backKey));

    expect(find.text('accueil'), findsOneWidget);
  });
}
