import 'dart:async';

import 'package:chauffeur/features/alert/widgets/alert_entry_button.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/hailed/resumed_dropoff_controller.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart' show FakeRideGateway, demoRide;
import 'hailed_fakes.dart';

/// Course hélée reprise après un redémarrage de l'app, sans destination (L1-RID-03, #661) :
/// elle est affichée par `RideScreen` (« En course »), non par l'écran « Course hélée ».
/// Téléphone en portrait 360 × 800 dp.
void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);

  const Landmark gare = Landmark(
    id: '0b1d7c5e-1111-4a2b-8c3d-000000000002',
    name: 'Gare routière',
    neighborhood: 'Kandé',
    latitude: 12.5511,
    longitude: -16.2650,
  );

  ProviderContainer container(
    FakeRideGateway rides,
    FakeHailedGateway hailed, {
    FakeNetworkStatus? network,
  }) {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        rideGatewayProvider.overrideWithValue(rides),
        rideClockProvider.overrideWithValue(() => demoNow),
        hailedGatewayProvider.overrideWithValue(hailed),
        networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
        hailedClockProvider.overrideWithValue(() => demoNow),
      ],
    );
    addTearDown(c.dispose);
    return c;
  }

  /// `RideScreen` ouvert sur la course, comme à la reprise de l'app (sans `hailed`).
  Future<ProviderContainer> pumpResumed(
    WidgetTester tester,
    FakeRideGateway rides,
    FakeHailedGateway hailed, {
    double textScale = 1.0,
  }) async {
    usePhonePortrait(tester);
    final ProviderContainer c = container(rides, hailed);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: c,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          builder: (BuildContext context, Widget? child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
            child: child!,
          ),
          home: const RideScreen(rideId: demoRideId),
        ),
      ),
    );
    await tester.pump();
    await tester.pumpAndSettle();
    return c;
  }

  /// Course commandée par un passager, `EN_COURSE`, sans lieu d'arrivée.
  DriverRide orderedWithoutDropoff({RideOrigin? origin = RideOrigin.app}) =>
      demoRide(status: RideStatus.inProgress, dropoffLabel: null, revision: 4, origin: origin);

  /// Le cœur refuse de terminer tant que la destination manque, puis accepte.
  FakeRideGateway refusingWithoutDropoff(FakeHailedGateway hailed, {DriverRide? ride}) {
    final FakeRideGateway rides = FakeRideGateway(ride: ride ?? hailedRide());
    rides.answer = (RideAction action) => hailed.dropoffs.isEmpty
        ? const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-9')
        : RideActionDone(
            hailedRide(revision: 5, dropoffLabel: 'Gare routière', status: RideStatus.completed),
          );
    return rides;
  }

  group('reprise sans destination, « En course »', () {
    testWidgets('« Ajouter la destination » est proposé sous « Terminer la course »', (tester) async {
      await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), FakeHailedGateway());

      expect(button(fr.rideComplete), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
      expect(find.text(fr.rideDropoffUnknown), findsOneWidget);
      // Le geste principal reste le premier ; la destination vient dessous.
      expect(
        tester.getTopLeft(button(fr.hailedAddDropoff)).dy,
        greaterThan(tester.getTopLeft(button(fr.rideComplete)).dy),
      );
      // Zone tactile d'au moins 64 dp (charte).
      expect(tester.getSize(button(fr.hailedAddDropoff)).height, greaterThanOrEqualTo(64));
    });

    testWidgets('un repère choisi : la destination part, puis « Terminer la course » termine', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway();
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      final ProviderContainer c = await pumpResumed(tester, rides, hailed);

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
      expect(find.text('Marché Saint-Maur'), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.text('Hôpital régional'), findsOneWidget);

      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      expect(hailed.dropoffs, hasLength(1));
      expect(hailed.dropoffs.single.$1, demoRideId);
      expect(hailed.dropoffs.single.$2.name, 'Gare routière');
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.text(fr.rideDropoffUnknown), findsNothing);
      expect(button(fr.hailedAddDropoff), findsNothing);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(rides.performed, hasLength(1));
      expect(rides.performed.single.$2, RideAction.complete);
      expect(c.read(rideControllerProvider).ride!.status, RideStatus.completed);
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
    });

    testWidgets('refus 422 DROPOFF_REQUIRED : « Ajouter la destination » est proposé, puis la course se termine', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway();
      final FakeRideGateway rides = refusingWithoutDropoff(hailed);
      final ProviderContainer c = await pumpResumed(tester, rides, hailed);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(c.read(rideControllerProvider).phase, RidePhase.refused);
      expect(find.text(fr.hailedDropoffRequired), findsOneWidget);
      expect(find.text(fr.rideFailureDropoffRequired), findsNothing);
      expect(find.text(fr.rideTrace('T-9')), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
      // La course est encore « En course » : « Alerte » reste le dernier bouton.
      expect(find.byType(AlertEntryButton), findsOneWidget);
      expect(
        tester.getTopLeft(find.byType(AlertEntryButton)).dy,
        greaterThan(tester.getTopLeft(button(fr.rideRefresh)).dy),
      );

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      // Le refus est levé : le geste de fin de course est de nouveau offert.
      expect(c.read(rideControllerProvider).phase, RidePhase.ready);
      expect(find.text(fr.hailedDropoffRequired), findsNothing);
      expect(button(fr.rideComplete), findsOneWidget);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(rides.performed, hasLength(2));
      expect(c.read(rideControllerProvider).ride!.status, RideStatus.completed);
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
    });

    testWidgets('refus 422 puis destination refusée par le cœur : le message s\'ajoute au refus, le geste reste', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) =>
            const HailedRefused(HailedFailure.dropoffNotEditable, traceId: 'T-78'));
      final FakeRideGateway rides = refusingWithoutDropoff(hailed);
      await pumpResumed(tester, rides, hailed);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureDropoffNotEditable), findsOneWidget);
      expect(find.text(fr.hailedDropoffRequired), findsOneWidget);
      expect(find.text(fr.rideTrace('T-78')), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
    });

    testWidgets('destination en file purgée sans résultat, puis 422 : la liste des repères s\'ouvre', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      await pumpResumed(tester, rides, hailed);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);

      // La clé a quitté la file sans résultat (purge par âge).
      hailed.pendingDropoff = null;
      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
      expect(find.byType(SnackBar), findsNothing);
    });

    testWidgets('double toucher pendant la relecture : pas de message à tort', (tester) async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      await pumpResumed(tester, rides, hailed);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      hailed.pendingDropoff = null;

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
      expect(find.byType(SnackBar), findsNothing);
    });

    testWidgets('destination encore en file ou file illisible, puis 422 : le bouton réagit', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      await pumpResumed(tester, rides, hailed);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.byType(SnackBar), findsOneWidget);
      expect(find.text(fr.hailedDropoffPickerTitle), findsNothing);

      // File illisible : même réaction, l'attente est gardée.
      await tester.pumpAndSettle(const Duration(seconds: 10));
      hailed.pendingDropoffError = StateError('file');
      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.byType(SnackBar), findsOneWidget);
      expect(find.text(fr.hailedDropoffPickerTitle), findsNothing);
    });

    testWidgets('destination mise en file (réseau coupé) : refus levé, la fin de course reste possible', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedQueued('k-dest'));
      final FakeRideGateway rides = refusingWithoutDropoff(hailed);
      final ProviderContainer c = await pumpResumed(tester, rides, hailed);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      expect(button(fr.hailedAddDropoff), findsOneWidget);

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      // Rien n'est confirmé : le lieu est celui du téléphone, avec sa légende.
      expect(hailed.dropoffs, hasLength(1));
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsNothing);
      expect(c.read(rideControllerProvider).phase, RidePhase.ready);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, isNull);
      expect(button(fr.rideComplete), findsOneWidget);

      // Le cœur répond au retour du réseau : la course porte sa destination.
      hailed.emit(
        'k-dest',
        HailedDone(hailedRide(revision: 2, dropoffLabel: 'Gare routière')),
      );
      await tester.pumpAndSettle();
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');
      expect(find.text(fr.hailedDropoffQueuedNote), findsNothing);
    });

    testWidgets('destination en file avant le redémarrage : retrouvée, jamais renvoyée, fin de course derrière elle', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      final ProviderContainer c = await pumpResumed(tester, rides, hailed);

      // Rien d'inventé : le nom du repère n'est pas gardé, la légende dit où est la destination.
      expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsNothing);
      expect(button(fr.rideComplete), findsOneWidget);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      // La fin de course est demandée une fois ; aucune seconde destination n'est envoyée.
      expect(rides.performed, hasLength(1));
      expect(hailed.dropoffs, isEmpty);

      hailed.emit('k-avant', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Gare routière')));
      await tester.pumpAndSettle();
      expect(c.read(rideControllerProvider).ride, isNotNull);
    });

    testWidgets('la destination en file est refusée par le cœur : le message le dit, la saisie reste possible', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), hailed);
      expect(button(fr.hailedAddDropoff), findsNothing);

      hailed.emit('k-avant', const HailedRefused(HailedFailure.dropoffNotEditable));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureDropoffNotEditable), findsOneWidget);
      expect(find.text(fr.hailedDropoffQueuedNote), findsNothing);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
    });

    testWidgets('destination refusée par le cœur : le message le dit, la course n\'est pas changée', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) =>
            const HailedRefused(HailedFailure.dropoffNotEditable, traceId: 'T-77'));
      final ProviderContainer c = await pumpResumed(
        tester,
        FakeRideGateway(ride: hailedRide()),
        hailed,
      );

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureDropoffNotEditable), findsOneWidget);
      expect(find.text(fr.rideTrace('T-77')), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, isNull);
    });

    testWidgets('repères illisibles faute de réseau : « Réessayer » et « Plus tard », rien n\'est envoyé', (
      tester,
    ) async {
      final FakeHailedGateway hailed = FakeHailedGateway()
        ..landmarksError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), hailed);

      await tester.tap(button(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedLandmarksFailedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureNetwork), findsOneWidget);
      expect(button(fr.hailedRetry), findsOneWidget);

      hailed.landmarksError = null;
      await tester.tap(button(fr.hailedRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);

      // « Plus tard » referme la liste sans rien envoyer.
      await tester.tap(find.text(fr.hailedDropoffLater));
      await tester.pumpAndSettle();
      expect(hailed.dropoffs, isEmpty);
      expect(button(fr.rideComplete), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
    });

    testWidgets('texte agrandi à 130 % : les gestes restent offerts', (tester) async {
      await pumpResumed(
        tester,
        FakeRideGateway(ride: hailedRide()),
        FakeHailedGateway(),
        textScale: 1.3,
      );

      expect(button(fr.rideComplete), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsOneWidget);
    });
  });

  group('reprise avec destination', () {
    testWidgets('course hélée avec lieu d\'arrivée : pas de « Ajouter la destination »', (tester) async {
      final FakeHailedGateway hailed = FakeHailedGateway();
      await pumpResumed(
        tester,
        FakeRideGateway(ride: hailedRide(dropoffLabel: 'Marché Saint-Maur')),
        hailed,
      );

      expect(find.text('Marché Saint-Maur'), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsNothing);
    });

    testWidgets('« Terminer la course » termine, sans passer par la destination', (tester) async {
      final FakeHailedGateway hailed = FakeHailedGateway();
      final FakeRideGateway rides = FakeRideGateway(
        ride: hailedRide(dropoffLabel: 'Marché Saint-Maur'),
      );
      final ProviderContainer c = await pumpResumed(tester, rides, hailed);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(rides.performed.single.$2, RideAction.complete);
      expect(hailed.dropoffs, isEmpty);
      expect(c.read(rideControllerProvider).ride!.status, RideStatus.completed);
    });
  });

  group('pas de régression', () {
    testWidgets('course commandée : aucune porte vers la destination', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: orderedWithoutDropoff());
      await pumpResumed(tester, rides, FakeHailedGateway());

      expect(button(fr.rideComplete), findsOneWidget);
      expect(button(fr.hailedAddDropoff), findsNothing);
    });

    testWidgets('course commandée refusée en DROPOFF_REQUIRED : texte d\'origine, pas de porte', (
      tester,
    ) async {
      final FakeRideGateway rides = FakeRideGateway(ride: orderedWithoutDropoff())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      await pumpResumed(tester, rides, FakeHailedGateway());

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideFailureDropoffRequired), findsOneWidget);
      expect(find.text(fr.hailedDropoffRequired), findsNothing);
      expect(button(fr.hailedAddDropoff), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
    });

    testWidgets('origine inconnue du cœur : rien n\'est supposé, pas de porte', (tester) async {
      await pumpResumed(
        tester,
        FakeRideGateway(ride: orderedWithoutDropoff(origin: null)),
        FakeHailedGateway(),
      );

      expect(button(fr.hailedAddDropoff), findsNothing);
    });
  });

  group('ResumedDropoffController', () {
    Future<(ProviderContainer, ResumedDropoffController)> opened(
      FakeHailedGateway hailed, {
      FakeRideGateway? rides,
      FakeNetworkStatus? network,
    }) async {
      final ProviderContainer c = container(
        rides ?? FakeRideGateway(ride: hailedRide()),
        hailed,
        network: network,
      );
      await c.read(rideControllerProvider.notifier).open(demoRideId);
      final ResumedDropoffController controller = c.read(resumedDropoffControllerProvider.notifier);
      await controller.attach(demoRideId);
      return (c, controller);
    }

    test('sans destination en file : repos, rien de suivi', () async {
      final (ProviderContainer c, _) = await opened(FakeHailedGateway());

      expect(c.read(resumedDropoffControllerProvider).rideId, demoRideId);
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
    });

    test('file illisible : rien n\'est affirmé, la saisie reste possible', () async {
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(
        FakeHailedGateway()..pendingDropoffError = StateError('file'),
      );

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      await controller.openPicker();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.choosing);
    });

    test('destination en file avant le redémarrage : étape « en file », saisie fermée', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);
      await controller.openPicker();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);
      expect(hailed.landmarkReads, 0);
    });

    test('destination en file purgée sans résultat : « non enregistrée », la saisie est refaite', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);

      hailed.pendingDropoff = null;
      await controller.checkQueue();

      final ResumedDropoffState state = c.read(resumedDropoffControllerProvider);
      expect(state.step, DropoffStep.refused);
      expect(state.failure, HailedFailure.dropoffNotSent);
      expect(await controller.openPicker(), isTrue);
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.choosing);
    });

    test('retour du réseau : la file est relue, la clé disparue sans résultat est signalée', () async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final (ProviderContainer c, _) = await opened(hailed, network: network);

      // Réseau de retour, destination toujours en file : l'attente est gardée.
      network.changes.add(true);
      await pumpEventQueue();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);

      hailed.pendingDropoff = null;
      network.changes.add(true);
      await pumpEventQueue();

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.refused);
      expect(c.read(resumedDropoffControllerProvider).failure, HailedFailure.dropoffNotSent);
    });

    test('résultat en vol au moment de la relecture : il l\'emporte sur « non enregistrée »', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);

      hailed.emit('k-avant', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Gare routière')));
      await controller.checkQueue();

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');
    });

    test('file illisible ou toujours en file : l\'attente est gardée, la liste ne s\'ouvre pas', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);

      expect(await controller.openPicker(), isFalse);
      hailed.pendingDropoffError = StateError('file');
      expect(await controller.openPicker(), isFalse);

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);
    });

    group('lecture de la file retenue par attach', () {
      test('clé trouvée : « en file », la liste ne s\'ouvre pas, aucun second envoi', () async {
        final FakeHailedGateway hailed = FakeHailedGateway()
          ..pendingDropoff = 'k-avant'
          ..pendingDropoffGate = Completer<void>();
        final ProviderContainer c = container(FakeRideGateway(ride: hailedRide()), hailed);
        final ResumedDropoffController controller = c.read(resumedDropoffControllerProvider.notifier);

        final Future<void> attaching = controller.attach(demoRideId);
        final Future<bool> opening = controller.openPicker();
        hailed.pendingDropoffGate!.complete();
        await attaching;

        expect(await opening, isFalse);
        expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);
        expect(hailed.landmarkReads, 0);
        expect(hailed.dropoffs, isEmpty);
      });

      test('aucune clé ou file illisible : la liste s\'ouvre, sans attente sans fin', () async {
        for (final Object? error in <Object?>[null, StateError('file')]) {
          final FakeHailedGateway hailed = FakeHailedGateway()
            ..pendingDropoffError = error
            ..pendingDropoffGate = Completer<void>();
          final ProviderContainer c = container(FakeRideGateway(ride: hailedRide()), hailed);
          final ResumedDropoffController controller = c.read(
            resumedDropoffControllerProvider.notifier,
          );

          unawaited(controller.attach(demoRideId));
          final Future<bool> opening = controller.openPicker();
          hailed.pendingDropoffGate!.complete();

          expect(await opening, isTrue);
          expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.choosing);
        }
      });

      test('double toucher pendant l\'attente : une seule ouverture', () async {
        final FakeHailedGateway hailed = FakeHailedGateway()
          ..pendingDropoffGate = Completer<void>();
        final ProviderContainer c = container(FakeRideGateway(ride: hailedRide()), hailed);
        final ResumedDropoffController controller = c.read(resumedDropoffControllerProvider.notifier);

        unawaited(controller.attach(demoRideId));
        final Future<bool> first = controller.openPicker();
        final Future<bool> second = controller.openPicker();
        hailed.pendingDropoffGate!.complete();
        final List<bool> results = await Future.wait(<Future<bool>>[first, second]);

        expect(results.where((bool opened) => opened), hasLength(1));
        expect(hailed.landmarkReads, 1);
        expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.choosing);
      });

      test('changement de course pendant l\'attente : rien n\'est ouvert', () async {
        final FakeHailedGateway hailed = FakeHailedGateway()
          ..pendingDropoffGate = Completer<void>();
        final ProviderContainer c = container(FakeRideGateway(ride: hailedRide()), hailed);
        final ResumedDropoffController controller = c.read(resumedDropoffControllerProvider.notifier);

        unawaited(controller.attach(demoRideId));
        final Future<bool> opening = controller.openPicker();
        unawaited(controller.attach('11111111-2222-4333-8444-555555555555'));
        hailed.pendingDropoffGate!.complete();

        expect(await opening, isFalse);
        expect(hailed.landmarkReads, 0);
        expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      });
    });

    test('deux touchers pendant l\'envoi : une seule destination, une seule clé', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..dropoffGate = Completer<void>();
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);
      await controller.openPicker();

      final Future<void> first = controller.choose(gare);
      final Future<void> second = controller.choose(gare);
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.sending);
      hailed.dropoffGate!.complete();
      await Future.wait(<Future<void>>[first, second]);

      expect(hailed.dropoffs, hasLength(1));
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');
    });

    test('changement de compte pendant l\'envoi : la réponse tardive n\'écrit rien', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..dropoffGate = Completer<void>();
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);
      await controller.openPicker();

      final Future<void> sending = controller.choose(gare);
      c.invalidate(resumedDropoffControllerProvider);
      final ResumedDropoffState reset = c.read(resumedDropoffControllerProvider);
      expect(reset.rideId, isNull);
      expect(reset.step, DropoffStep.none);
      hailed.dropoffGate!.complete();
      await sending;

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, isNull);
    });

    test('erreur interne à l\'envoi : refus affiché, la saisie peut être refaite', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()..dropoffError = StateError('interne');
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);
      await controller.openPicker();

      await controller.choose(gare);

      final ResumedDropoffState state = c.read(resumedDropoffControllerProvider);
      expect(state.step, DropoffStep.refused);
      expect(state.failure, HailedFailure.unexpected);
      expect(state.chosen, isNull);
      await controller.openPicker();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.choosing);
    });

    test('réponse du cœur illisible : ni acceptée ni refusée, la saisie peut être refaite', () async {
      final FakeHailedGateway hailed = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedUnknown());
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(hailed);
      await controller.openPicker();

      await controller.choose(gare);

      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.refused);
      expect(c.read(resumedDropoffControllerProvider).failure, HailedFailure.unexpected);
    });

    test('« Plus tard » referme la liste ; sans liste, il ne fait rien', () async {
      final (ProviderContainer c, ResumedDropoffController controller) = await opened(
        FakeHailedGateway(),
      );

      controller.close();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      await controller.openPicker();
      controller.close();
      expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
      expect(c.read(resumedDropoffControllerProvider).landmarks, isEmpty);
    });

    test('un repère ne part pas hors de la liste', () async {
      final FakeHailedGateway hailed = FakeHailedGateway();
      final (_, ResumedDropoffController controller) = await opened(hailed);

      await controller.choose(gare);

      expect(hailed.dropoffs, isEmpty);
    });
  });

  group('RideController.dropoffAdded', () {
    Future<(ProviderContainer, RideController)> open(FakeRideGateway rides) async {
      final ProviderContainer c = container(rides, FakeHailedGateway());
      final RideController controller = c.read(rideControllerProvider.notifier);
      await controller.open(demoRideId);
      return (c, controller);
    }

    test('la course rendue par le cœur porte la destination', () async {
      final (ProviderContainer c, RideController controller) = await open(
        FakeRideGateway(ride: hailedRide(revision: 3)),
      );

      controller.dropoffAdded(hailedRide(revision: 4, dropoffLabel: 'Gare routière'));

      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');
      expect(c.read(rideControllerProvider).ride!.origin, RideOrigin.hailed);
    });

    test('même révision : la destination rendue par le cœur n\'est pas perdue', () async {
      final (ProviderContainer c, RideController controller) = await open(
        FakeRideGateway(ride: hailedRide(revision: 3)),
      );

      controller.dropoffAdded(hailedRide(revision: 3, dropoffLabel: 'Gare routière'));

      expect(c.read(rideControllerProvider).ride!.dropoffLabel, 'Gare routière');
    });

    test('course plus ancienne : ignorée', () async {
      final (ProviderContainer c, RideController controller) = await open(
        FakeRideGateway(ride: hailedRide(revision: 3)),
      );

      controller.dropoffAdded(hailedRide(revision: 2, dropoffLabel: 'Gare routière'));

      expect(c.read(rideControllerProvider).ride!.dropoffLabel, isNull);
    });

    test('autre course : ignorée', () async {
      final (ProviderContainer c, RideController controller) = await open(
        FakeRideGateway(ride: hailedRide(revision: 3)),
      );
      const String other = '11111111-2222-4333-8444-555555555555';

      controller.dropoffAdded(
        DriverRide(
          id: other,
          status: RideStatus.inProgress,
          dropoffLabel: 'Gare routière',
          revision: 9,
          origin: RideOrigin.hailed,
        ),
      );

      expect(c.read(rideControllerProvider).ride!.id, demoRideId);
      expect(c.read(rideControllerProvider).ride!.dropoffLabel, isNull);
    });

    test('lève le seul refus « destination requise » ; un autre refus reste', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide(revision: 3))
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      final (ProviderContainer c, RideController controller) = await open(rides);
      await controller.complete();
      expect(c.read(rideControllerProvider).phase, RidePhase.refused);

      controller.dropoffAdded();

      expect(c.read(rideControllerProvider).phase, RidePhase.ready);
      expect(c.read(rideControllerProvider).failure, isNull);
      expect(c.read(rideControllerProvider).action, isNull);

      rides.answer = (RideAction _) => const RideActionRefused(RideFailure.invalidTransition);
      await controller.complete();
      expect(c.read(rideControllerProvider).phase, RidePhase.refused);

      controller.dropoffAdded();

      expect(c.read(rideControllerProvider).phase, RidePhase.refused);
      expect(c.read(rideControllerProvider).failure, RideFailure.invalidTransition);
    });

    test('sans course ouverte : sans effet', () async {
      final ProviderContainer c = container(FakeRideGateway(), FakeHailedGateway());

      c
          .read(rideControllerProvider.notifier)
          .dropoffAdded(hailedRide(dropoffLabel: 'Gare routière'));

      expect(c.read(rideControllerProvider).ride, isNull);
    });
  });
}
