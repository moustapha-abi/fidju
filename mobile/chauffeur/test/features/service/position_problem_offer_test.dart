import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_host.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_screen.dart';
import 'package:chauffeur/features/offer/widgets/offer_outcome_notice.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/position_problem_view.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart';
import '../ride/ride_fakes.dart' as rd show FakeRideGateway;
import 'service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;

/// Problème de position actif en même temps qu'une proposition de course : la
/// proposition (puis la course acceptée) passe devant l'écran d'exception de position,
/// qui revient à la fin de la proposition si la position manque toujours.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  late DateTime now;
  late FakeOfferGateway offers;
  late rd.FakeRideGateway rides;
  late StreamController<PositionProblem?> problems;

  setUp(() {
    now = demoNow;
    offers = FakeOfferGateway()..current = null;
    rides = rd.FakeRideGateway();
    problems = StreamController<PositionProblem?>.broadcast();
  });
  tearDown(() => problems.close());

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => now),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
  }

  Finder button(String label) => find.widgetWithText(TextButton, label);

  /// Service ouvert sans proposition, problème de position annoncé, puis une
  /// proposition en attente trouvée à la reprise de l'app.
  Future<ProviderContainer> pumpProblemThenOffer(WidgetTester tester) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      positionProblems: problems.stream,
      extra: extra(),
    );
    await settle(tester);
    problems.add(PositionProblem.notFound);
    await settle(tester);
    expect(find.byType(PositionProblemView), findsOneWidget, reason: 'point de départ : exception de position');

    offers.current = CurrentOffer(offer: demoOffer());
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await settle(tester);
    return container;
  }

  void expectBackOnPositionProblem() {
    expect(find.byType(PositionProblemView), findsOneWidget);
    expect(find.text(fr.positionNotFoundTitle), findsOneWidget);
    expect(find.byType(OfferScreen), findsNothing);
    expect(find.byType(OfferOutcomeNotice), findsNothing);
    expect(find.text(fr.serviceCloseShift), findsNothing);
    expect(find.text(fr.hailedButton), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsNothing);
  }

  group('problème de position et proposition de course', () {
    testWidgets('proposition en attente : « Course proposée » passe devant l\'exception de position', (tester) async {
      await pumpProblemThenOffer(tester);

      expect(find.byType(OfferScreen), findsOneWidget);
      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(button(fr.offerAccept), findsOneWidget);
      expect(find.byType(PositionProblemView), findsNothing);
      expect(find.text(fr.positionNotFoundTitle), findsNothing);
    });

    testWidgets('acceptation confirmée : l\'écran de la course s\'affiche', (tester) async {
      await pumpProblemThenOffer(tester);

      await tester.tap(button(fr.offerAccept));
      await settle(tester);

      expect(offers.accepts.length, 1);
      expect(find.byType(RideScreen), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.byType(OfferScreen), findsNothing);
      expect(find.byType(PositionProblemView), findsNothing);
    });

    testWidgets('proposition refusée : message de fin, puis retour à l\'exception de position', (tester) async {
      await pumpProblemThenOffer(tester);

      await tester.tap(button(fr.offerDecline));
      await settle(tester);
      expect(offers.declines.length, 1);

      await tester.pump(offerNoticeDuration);
      await settle(tester);

      expectBackOnPositionProblem();
      expect(find.text(fr.offerTitle), findsNothing, reason: 'la même proposition ne revient pas');
    });

    testWidgets('délai écoulé : message de fin, puis retour à l\'exception de position', (tester) async {
      final ProviderContainer container = await pumpProblemThenOffer(tester);

      now = demoNow.add(demoWindow + const Duration(seconds: 1));
      container.read(offerControllerProvider.notifier).tick();
      await settle(tester);
      expect(offers.accepts, isEmpty);
      expect(offers.declines, isEmpty);

      await tester.pump(offerNoticeDuration);
      await settle(tester);

      expectBackOnPositionProblem();
      expect(find.text(fr.offerTitle), findsNothing, reason: 'la même proposition ne revient pas');
    });
  });
}
