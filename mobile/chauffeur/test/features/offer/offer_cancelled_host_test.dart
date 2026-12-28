import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart' show OfferPhase;
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart' show DriverRide;
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, cancelledRide, demoRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, demoVehicle, pumpService;
import 'offer_fakes.dart';

/// État du réseau dont le test fait varier le retour.
class _ControlledNetwork implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  @override
  Future<bool> get isOnline async => true;

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

/// Accès à la course qui rend la course choisie par son identifiant : la course annulée et la
/// course attribuée se lisent chacune à leur tour, comme au cœur.
class _RidesById extends rd.FakeRideGateway {
  _RidesById() : super(ride: rd.demoRide(id: demoRideId));

  final Map<String, DriverRide> byId = <String, DriverRide>{};

  @override
  Future<DriverRide> loadRide(String rideId) async {
    final DriverRide? known = byId[rideId];
    if (known == null) return super.loadRide(rideId);
    loaded.add(rideId);
    if (loadError != null) throw loadError!;
    return known;
  }
}

/// Autre course que [demoRideId], attribuée par l'opérateur.
const String _otherRideId = '0192b6f0-8888-7000-8000-000000000008';

/// « Course annulée » par le passager ou l'opérateur, dans l'hôte de l'écran Disponible
/// (L1-RID-04, proposition 60 du design, choix 1 A, 2 A et 3 A) : « Je suis disponible » ramène à
/// Disponible, une proposition ou une attribution reçue passe devant l'écran, une annulation
/// apprise après une coupure de réseau donne le même écran et le même geste.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late _RidesById rides;
  late svc.FakeShiftGateway shifts;
  late _ControlledNetwork network;

  setUp(() {
    offers = FakeOfferGateway();
    rides = _RidesById();
    shifts = svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift()));
    network = _ControlledNetwork();
  });

  tearDown(() => unawaited(network.changes.close()));

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => demoNow),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  /// Le chauffeur accepte la proposition lue par REST : « Vers le passager ».
  Future<ProviderContainer> acceptedRide(WidgetTester tester, {double textScale = 1.0}) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      network: network,
      extra: extra(),
      textScale: textScale,
    );
    await settle(tester);
    final Finder accept = find.widgetWithText(TextButton, fr.offerAccept);
    await tester.ensureVisible(accept);
    await tester.tap(accept);
    await settle(tester);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    return container;
  }

  /// Le cœur dit la course annulée : message direct reçu par l'hôte, comme en production.
  Future<void> cancelled(
    WidgetTester tester,
    ProviderContainer container, {
    String? role = 'PASSENGER',
    int revision = 9,
  }) async {
    container
        .read(offerControllerProvider.notifier)
        .onLiveRide(rd.cancelledRide(id: demoRideId, role: role, revision: revision));
    await settle(tester);
  }

  OfferController controllerOf(ProviderContainer container) =>
      container.read(offerControllerProvider.notifier);

  Finder available() => find.widgetWithText(RideButton, fr.cashAvailable);

  /// Une autre proposition que celle acceptée.
  DispatchOffer secondOffer({String status = 'PENDING'}) => DispatchOffer.tryParse(
    offerJson(
      status: status,
      extra: <String, Object?>{'id': '0192b6f5-9999-7000-8000-00000000000a'},
    ),
  )!;

  /// Service ouvert dont la course en cours est [rideId] (`Shift.currentRideId`).
  ServiceContext serviceWith(String? rideId) => ServiceContext(
    openShift: Shift(
      id: '11111111-2222-4333-8444-555555555555',
      startedAt: demoNow,
      vehicle: svc.demoVehicle,
      startOdometerKm: 12486,
      currentRideId: rideId,
    ),
  );

  /// Le cœur a attribué la course B au chauffeur : elle est la course en cours du service.
  void assignB() {
    rides.byId[_otherRideId] = rd.demoRide(id: _otherRideId, revision: 5);
    shifts.context = serviceWith(_otherRideId);
  }

  void expectBOpen(WidgetTester tester, ProviderContainer container) {
    expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    expect(container.read(offerControllerProvider).rideId, _otherRideId);
    expect(rides.loaded, contains(_otherRideId));
  }

  /// Ferme l'hôte : plus de minuterie de relecture en attente à la fin du test.
  Future<void> finish(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  group('l\'écran et ses phrases', () {
    testWidgets('annulée par le passager : sa phrase et un seul geste de 72 dp', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);

      await cancelled(tester, container);

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text('Le passager a annulé la course.'), findsOneWidget);
      expect(find.text('Prise en charge : Boucotte, près de la pharmacie'), findsOneWidget);
      expect(available(), findsOneWidget);
      expect(tester.getSize(available()).height, greaterThanOrEqualTo(72));
      expect(find.byType(RideButton), findsOneWidget);
      // Le motif servi par le cœur n'est ni lu ni affiché.
      expect(find.textContaining('MOTIF'), findsNothing);
      await finish(tester);
    });

    testWidgets('annulée par un opérateur : « Un opérateur FIDJU a annulé la course. »', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);

      await cancelled(tester, container, role: 'OPERATOR');

      expect(find.text('Un opérateur FIDJU a annulé la course.'), findsOneWidget);
      expect(find.text(fr.rideCancelledByPassenger), findsNothing);
      await finish(tester);
    });

    testWidgets('autre rôle, rôle inconnu ou annulation absente : « Cette course a été annulée. »', (tester) async {
      for (final String? role in <String?>['DRIVER', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN', 'SYSTEM', 'ROLE_DU_FUTUR', null]) {
        await tester.pumpWidget(const SizedBox());
        final ProviderContainer container = await acceptedRide(tester);

        await cancelled(tester, container, role: role);

        expect(find.text('Cette course a été annulée.'), findsOneWidget, reason: '$role');
        expect(find.text(fr.rideCancelledByPassenger), findsNothing, reason: '$role');
        expect(find.text(fr.rideCancelledByOperator), findsNothing, reason: '$role');
        expect(available(), findsOneWidget, reason: '$role');
      }
      await finish(tester);
    });

    testWidgets('texte à 130 % : le geste reste visible sans défiler', (tester) async {
      final ProviderContainer container = await acceptedRide(tester, textScale: 1.3);

      await cancelled(tester, container);

      final Rect rect = tester.getRect(available());
      expect(rect.top, greaterThanOrEqualTo(0));
      expect(rect.bottom, lessThanOrEqualTo(800));
      expect(rect.height, greaterThanOrEqualTo(72));
      expect(tester.takeException(), isNull);
      await finish(tester);
    });
  });

  group('« Je suis disponible » (critères 1 et 2)', () {
    testWidgets('ramène à Disponible, puis une nouvelle proposition s\'affiche', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      // Aucune autre proposition à ce stade : le geste mène à Disponible.
      offers.current = null;
      await tester.tap(available());
      await settle(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      expect(find.byType(RideButton), findsNothing);

      // Une nouvelle proposition arrive : elle s'affiche (le contrôleur n'est plus « en course »).
      controllerOf(container).onLiveOffer(secondOffer());
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.widgetWithText(TextButton, fr.offerAccept), findsOneWidget);
      await finish(tester);
    });

    testWidgets('une proposition déjà en attente côté cœur s\'affiche dès le retour à Disponible', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      // La proposition arrive côté cœur sans message direct : la lecture du geste la trouve.
      offers.current = CurrentOffer(offer: secondOffer());
      // Pas de lecture entre-temps (l'annulation est déjà passée) : le test pose la proposition
      // après le rattrapage de l'annulation, puis touche le bouton.
      await tester.tap(available());
      await settle(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      await finish(tester);
    });

    testWidgets('la course annulée n\'est pas reproposée par la lecture qui suit', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);

      // Le cœur rend encore la proposition de la course annulée : elle n'est pas rouverte.
      await tester.tap(available());
      await settle(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.offerTitle), findsNothing);
      await finish(tester);
    });
  });

  group('une proposition ou une attribution passe devant l\'écran (choix 1 A)', () {
    testWidgets('proposition reçue en direct sur l\'écran', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      controllerOf(container).onLiveOffer(secondOffer());
      await settle(tester);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      expect(container.read(offerControllerProvider).phase, OfferPhase.offered);
      await finish(tester);
    });

    testWidgets('la proposition de la course annulée, reçue de nouveau, ne passe pas devant', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);

      controllerOf(container).onLiveOffer(demoOffer());
      await settle(tester);

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text(fr.offerTitle), findsNothing);
      await finish(tester);
    });

    testWidgets('proposition lue au rattrapage dès que l\'annulation arrive', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      // Le cœur a déjà une proposition pour ce chauffeur au moment où l'annulation arrive.
      offers.current = CurrentOffer(offer: secondOffer());

      await cancelled(tester, container);

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      await finish(tester);
    });

    testWidgets('aucune proposition (204), proposition finie, expirée ou lecture en échec : l\'écran reste', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      final List<Object?> reads = <Object?>[
        null,
        CurrentOffer(offer: secondOffer(status: 'EXPIRED')),
        CurrentOffer(offer: secondOffer(status: 'DECLINED')),
        const NetworkUnavailable(NetworkFailure.unreachable),
        const ApiProblem(status: 503),
      ];
      for (final Object? read in reads) {
        offers
          ..loadError = read is CurrentOffer ? null : read
          ..current = read is CurrentOffer ? read : null;
        await controllerOf(container).catchUp();
        await settle(tester);

        expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget, reason: '$read');
        expect(find.text(fr.serviceAvailableTitle), findsNothing, reason: '$read');
        expect(find.text(fr.offerLoadFailedOffline), findsNothing, reason: '$read');
        expect(available(), findsOneWidget, reason: '$read');
      }
      await finish(tester);
    });

    testWidgets('attribution reçue sur l\'écran : la course attribuée s\'ouvre à « Vers le passager »', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      rides.ride = rd.demoRide(id: _otherRideId, revision: 5);
      controllerOf(container).onLiveAssigned(_otherRideId, 5);
      await settle(tester);

      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(container.read(offerControllerProvider).rideId, _otherRideId);
      // Elle est retrouvée : la course attribuée est lue, et c'est celle de l'écran.
      expect(rides.loaded, contains(_otherRideId));
      expect(container.read(rideControllerProvider).rideId, _otherRideId);
      await finish(tester);
    });

    testWidgets('attribution de la course déjà annulée : l\'écran reste, rien n\'est rouvert', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      final int loads = rides.loaded.length;

      controllerOf(container).onLiveAssigned(demoRideId, 12);
      await settle(tester);

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(rides.loaded.length, loads);
      await finish(tester);
    });

    testWidgets('attribution illisible, course relue ACCEPTEE : elle est retrouvée aussi', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);

      // La course attribuée est la course en cours du service : l'attribution illisible la relit par là.
      rides.ride = rd.demoRide(id: _otherRideId, revision: 5);
      shifts.context = ServiceContext(
        openShift: Shift(
          id: '11111111-2222-4333-8444-555555555555',
          startedAt: demoNow,
          vehicle: svc.demoVehicle,
          startOdometerKm: 12486,
          currentRideId: _otherRideId,
        ),
      );
      await controllerOf(container).onLiveAssignmentUnreadable();
      await settle(tester);

      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      expect(container.read(offerControllerProvider).rideId, _otherRideId);
      await finish(tester);
    });

    testWidgets('proposition et attribution reçues avant l\'annulation : rien ne change', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);

      // Course en cours (pas annulée) : une proposition ou une attribution ne la remplace pas.
      controllerOf(container).onLiveOffer(secondOffer());
      controllerOf(container).onLiveAssigned(_otherRideId, 5);
      await settle(tester);

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(container.read(offerControllerProvider).rideId, demoRideId);
      await finish(tester);
    });
  });

  group('sans réseau (choix 3 A, critère 3)', () {
    testWidgets('« Hors réseau » seul sur l\'écran, et le geste marche sans réseau', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);

      // Le téléphone perd le réseau : la relecture de la course échoue, rien d'autre ne change.
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      offers.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      expect(find.text('Hors réseau'), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.queueSee), findsNothing);
      expect(find.text(fr.rideCancelledByPassenger), findsOneWidget);
      expect(tester.widget<RideButton>(available()).onPressed, isNotNull);

      await tester.tap(available());
      await settle(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.offerLoadFailedOffline), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);

      // Le réseau revient : la proposition en attente s'affiche.
      offers
        ..loadError = null
        ..current = CurrentOffer(offer: secondOffer());
      network.changes.add(true);
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      await finish(tester);
    });

    testWidgets('annulation apprise après une coupure : même écran, même geste', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);

      // Coupure : la course reste « Vers le passager », avec le bandeau habituel.
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      // Retour du réseau : la course relue est annulée par le passager.
      rides.loadError = null;
      rides.ride = rd.cancelledRide(id: demoRideId, role: 'PASSENGER');
      network.changes.add(true);
      await settle(tester);

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text('Le passager a annulé la course.'), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(available(), findsOneWidget);

      await tester.tap(available());
      await settle(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      await finish(tester);
    });

    testWidgets('annulation apprise par « Actualiser » (relecture) : même écran, même geste', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);

      rides.ride = rd.cancelledRide(id: demoRideId, role: 'OPERATOR');
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      expect(find.text('Un opérateur FIDJU a annulé la course.'), findsOneWidget);
      await tester.tap(available());
      await settle(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      await finish(tester);
    });
  });

  group('course en cours du service retrouvée (shifts/current, #654)', () {
    testWidgets('attribution reçue AVANT l\'annulation : retrouvée dès que « Course annulée » apparaît', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      assignB();
      // Le message arrive pendant la course A : il est noté et ignoré, comme sur main.
      controllerOf(container).onLiveAssigned(_otherRideId, 5);
      await settle(tester);
      expect(container.read(offerControllerProvider).rideId, demoRideId);

      await cancelled(tester, container);

      expectBOpen(tester, container);
      await finish(tester);
    });

    testWidgets('attribution manquée pendant une coupure : retrouvée à l\'annulation, au retour du réseau', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      shifts.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await cancelled(tester, container);
      // Sans réseau, la lecture échoue : « Course annulée » reste, rien n'est affirmé.
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      // L'attribution a eu lieu sans que le message arrive ; le réseau revient.
      shifts.loadError = null;
      assignB();
      network.changes.add(true);
      await settle(tester);

      expectBOpen(tester, container);
      await finish(tester);
    });

    testWidgets('première lecture sans course, puis nouvelle coupure : attribution manquée retrouvée au retour du réseau', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      final int before = shifts.loadCount;

      await cancelled(tester, container);
      // La lecture aboutit et ne rend aucune course : une seule lecture, l'écran reste.
      expect(shifts.loadCount, before + 1);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      // Nouvelle coupure : l'opérateur attribue la course B, le message n'arrive jamais.
      assignB();
      await settle(tester);
      expect(shifts.loadCount, before + 1, reason: 'aucune lecture sans événement');
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      network.changes.add(true);
      await settle(tester);

      expectBOpen(tester, container);
      // Une lecture pour ce retour du réseau, et plus aucune une fois la course B ouverte.
      expect(shifts.loadCount, before + 2);
      network.changes.add(true);
      await settle(tester);
      expect(shifts.loadCount, before + 2);
      await finish(tester);
    });

    testWidgets('attribution survenue sous « Course annulée » : retrouvée au toucher de « Je suis disponible »', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      assignB();
      await tester.tap(available());
      await settle(tester);

      expectBOpen(tester, container);
      await finish(tester);
    });

    testWidgets('la lecture rend encore la course annulée (réponse périmée) : jamais rouverte', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      // Le service dit encore la course A en cours, et la lecture de A la rend « acceptée ».
      shifts.context = serviceWith(demoRideId);
      rides.byId[demoRideId] = rd.demoRide(id: demoRideId, revision: 3);

      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      await tester.tap(available());
      await settle(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(container.read(offerControllerProvider).rideId, isNull);
      await finish(tester);
    });

    testWidgets('échec de lecture : le geste mène tout de suite à Disponible, la course est relue au retour du réseau', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      shifts.loadError = const ApiProblem(status: 503);
      await cancelled(tester, container);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);

      await tester.tap(available());
      await settle(tester);

      // Aucun message d'erreur de cette lecture : Disponible, comme sans elle.
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);

      shifts.loadError = null;
      assignB();
      network.changes.add(true);
      await settle(tester);

      expectBOpen(tester, container);
      await finish(tester);
    });

    testWidgets('changement de session pendant la lecture : la réponse tardive n\'ouvre rien', (tester) async {
      final ProviderContainer container = await acceptedRide(tester);
      assignB();
      shifts.loadGate = Completer<void>();

      await cancelled(tester, container);
      // La lecture du service est en cours ; la session change (fin de session, autre compte).
      container.invalidate(offerControllerProvider);
      await settle(tester);

      shifts.loadGate!.complete();
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(container.read(offerControllerProvider).phase, isNot(OfferPhase.accepted));
      expect(rides.loaded, isNot(contains(_otherRideId)));
      await finish(tester);
    });
  });
}
