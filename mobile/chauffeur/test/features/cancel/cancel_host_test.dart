import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_controller.dart';
import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/cancel/cancel_screen.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_host.dart';
import 'package:chauffeur/features/offer/widgets/offer_outcome_notice.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart';
import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'cancel_fakes.dart' as cf show FakeCancelGateway, demoReason;

/// Parcours complet de l'annulation par le chauffeur (L1-RID-04) : course acceptée depuis
/// Disponible, bouton d'annulation, motif, retour à Disponible avec son message.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late rd.FakeRideGateway rides;
  late cf.FakeCancelGateway cancels;

  setUp(() {
    offers = FakeOfferGateway();
    rides = rd.FakeRideGateway();
    cancels = cf.FakeCancelGateway();
  });

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => demoNow),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
    cancelGatewayProvider.overrideWithValue(cancels),
    cancelNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
  }

  /// Disponible, proposition acceptée : l'écran de la course rendue par le cœur.
  Future<ProviderContainer> pumpRide(WidgetTester tester) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      extra: extra(),
    );
    await settle(tester);
    await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
    await settle(tester);
    return container;
  }

  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<void> writeReason(WidgetTester tester) async {
    await tester.enterText(find.byType(TextField), cf.demoReason);
    await tester.pump();
  }

  testWidgets('« Annuler la course » : motif, confirmation, retour à Disponible avec le message', (tester) async {
    await pumpRide(tester);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);

    await tester.tap(button(fr.cancelRideButton));
    await settle(tester);
    expect(find.byType(CancelScreen), findsOneWidget);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await settle(tester);

    expect(cancels.calls, hasLength(1));
    expect(cancels.calls.single.reason, cf.demoReason);
    expect(find.byType(CancelScreen), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(find.text(fr.cancelDone), findsOneWidget);
    expect(find.byType(OfferOutcomeNotice), findsOneWidget);
    expect(button(fr.rideArrive), findsNothing);
    // Aucun bouton en plus : le message est seul, comme les autres fins de proposition.
    expect(find.text(fr.cancelRideButton), findsNothing);

    // Retour automatique, la même proposition ne revient pas.
    await tester.pump(offerNoticeDuration);
    await settle(tester);
    expect(find.text(fr.cancelDone), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(find.text(fr.offerTitle), findsNothing);
  });

  testWidgets('« Passager absent : annuler » en « Sur place » mène au même écran', (tester) async {
    rides = rd.FakeRideGateway(ride: rd.demoRide(status: RideStatus.onSite));
    await pumpRide(tester);
    expect(find.text(fr.rideStatusOnSite), findsWidgets);
    expect(button(fr.cancelRideButton), findsNothing);

    await tester.tap(button(fr.cancelAbsentButton));
    await settle(tester);

    expect(find.byType(CancelScreen), findsOneWidget);
    expect(find.text(fr.cancelTitle), findsOneWidget);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await settle(tester);
    expect(cancels.calls, hasLength(1));
    expect(find.text(fr.cancelDone), findsOneWidget);
  });

  testWidgets('pas d\'annulation en « En course »', (tester) async {
    rides = rd.FakeRideGateway(ride: rd.demoRide(status: RideStatus.inProgress, revision: 4));
    await pumpRide(tester);

    expect(button(fr.rideComplete), findsOneWidget);
    expect(find.textContaining('Annuler'), findsNothing);
    expect(find.textContaining('Passager absent'), findsNothing);
  });

  testWidgets('409 : « Annulation impossible », puis « Revenir à la course » relit la course', (tester) async {
    cancels.results.add(const CancelNotCancellable());
    await pumpRide(tester);
    final int before = rides.loaded.length;
    await tester.tap(button(fr.cancelRideButton));
    await settle(tester);
    await writeReason(tester);

    await tester.tap(button(fr.cancelConfirm));
    await settle(tester);
    expect(find.text(fr.cancelRefusedTitle), findsOneWidget);
    expect(rides.loaded.length, greaterThan(before), reason: 'la course est relue');

    await tester.tap(find.text(fr.cancelBack));
    await settle(tester);

    expect(find.byType(CancelScreen), findsNothing);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    expect(find.text(fr.cancelDone), findsNothing);
  });

  testWidgets('« Revenir à la course » n\'annule rien ; la course est de retour', (tester) async {
    await pumpRide(tester);
    await tester.tap(button(fr.cancelRideButton));
    await settle(tester);
    await writeReason(tester);

    await tester.tap(button(fr.cancelBack));
    await settle(tester);

    expect(cancels.calls, isEmpty);
    expect(find.byType(CancelScreen), findsNothing);
    expect(button(fr.rideArrive), findsOneWidget);
    expect(button(fr.cancelRideButton), findsOneWidget);
  });

  testWidgets('le message se retire avec le contrôleur recréé (fin de session)', (tester) async {
    final ProviderContainer container = await pumpRide(tester);
    await tester.tap(button(fr.cancelRideButton));
    await settle(tester);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await settle(tester);
    expect(find.text(fr.cancelDone), findsOneWidget);

    container.invalidate(offerControllerProvider);
    container.invalidate(cancelControllerProvider);
    await settle(tester);

    expect(find.text(fr.cancelDone), findsNothing);
  });
}
