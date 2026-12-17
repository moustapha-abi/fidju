import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart' show OfferPhase;
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart' show DriverRide, RideStatus;
import 'package:chauffeur/features/service/shift_gateway.dart' show shiftGatewayProvider;
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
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

/// Reprise de la course X après un redémarrage.
class _Resume extends OfferResumeRideId {
  _Resume(this.rideId);

  final String? rideId;

  @override
  String? build() => rideId;
}

/// Accès à la course qui rend la course choisie par son identifiant, ou son erreur.
class _RidesById extends rd.FakeRideGateway {
  final Map<String, DriverRide> byId = <String, DriverRide>{};
  final Map<String, Object> errors = <String, Object>{};

  @override
  Future<DriverRide> loadRide(String rideId) async {
    loaded.add(rideId);
    final Object? error = errors[rideId];
    if (error != null) throw error;
    return byId[rideId]!;
  }
}

/// Course attribuée par l'opérateur, dont le message `RIDE_ASSIGNED` est illisible.
const String _assignedRideId = '0192b6f0-8888-7000-8000-000000000008';

/// Attribution `RIDE_ASSIGNED` illisible (issue #689) : la course attribuée est retrouvée par la
/// relecture du service, comme une attribution manquée (#688) : « Actualiser » si elle échoue,
/// retour du réseau, `Retry-After` et arrêt sur 401 ou 403 respectés, une seule lecture.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late rd.FakeRideGateway rides;
  late svc.FakeShiftGateway shifts;
  late _ControlledNetwork network;
  late DateTime now;

  setUp(() {
    offers = FakeOfferGateway()..current = null;
    rides = rd.FakeRideGateway(ride: rd.demoRide(id: _assignedRideId, status: RideStatus.accepted, revision: 5));
    shifts = svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift()));
    network = _ControlledNetwork();
    now = demoNow;
  });

  tearDown(() => unawaited(network.changes.close()));

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => now),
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

  Future<ProviderContainer> pumpAvailable(WidgetTester tester) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      network: network,
      extra: extra(),
    );
    await settle(tester);
    return container;
  }

  OfferController controllerOf(ProviderContainer container) =>
      container.read(offerControllerProvider.notifier);

  /// Le cœur a attribué la course : elle est la course en cours du service.
  void assign() {
    shifts.context = ServiceContext(
      openShift: Shift(
        id: '11111111-2222-4333-8444-555555555555',
        startedAt: demoNow,
        vehicle: svc.demoVehicle,
        startOdometerKm: 12486,
        currentRideId: _assignedRideId,
      ),
    );
  }

  /// Le message `RIDE_ASSIGNED` arrive, illisible, avec son identifiant de course.
  Future<void> unreadable(WidgetTester tester, ProviderContainer container) async {
    await controllerOf(container).onLiveAssignmentUnreadable();
    await settle(tester);
  }

  void expectOpen(ProviderContainer container) {
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    expect(container.read(offerControllerProvider).phase, OfferPhase.accepted);
    expect(container.read(offerControllerProvider).rideId, _assignedRideId);
  }

  Future<void> finish(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  group('critère 1 : relecture en échec, la course reste à retrouver', () {
    testWidgets('lecture du service en échec : « Actualiser », puis le retour du réseau la retrouve', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadError = const ApiProblem(status: 503);
      await unreadable(tester, container);

      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(find.text(fr.offerRefresh), findsOneWidget);

      shifts.loadError = null;
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('sans réseau : « Actualiser » aussi, puis « Actualiser » touché la retrouve', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await unreadable(tester, container);
      expect(find.text(fr.offerRefresh), findsOneWidget);

      shifts.loadError = null;
      await tester.tap(find.text(fr.offerRefresh));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('lecture réussie : la course s\'ouvre, une seule lecture du service', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      final int before = shifts.loadCount;

      await unreadable(tester, container);

      expectOpen(container);
      expect(shifts.loadCount, before + 1, reason: 'pas de double lecture');
      await finish(tester);
    });

    testWidgets('proposition affichée : la relecture attend sa fin, puis la course s\'ouvre', (tester) async {
      offers.current = CurrentOffer(offer: demoOffer());
      final ProviderContainer container = await pumpAvailable(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      assign();
      final int before = shifts.loadCount;

      await unreadable(tester, container);
      expect(shifts.loadCount, before, reason: 'rien n\'est lu sous la proposition');
      expect(find.text(fr.offerTitle), findsOneWidget);

      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    test('course déjà ouverte : aucune lecture du service', () async {
      final svc.FakeShiftGateway quiet = svc.FakeShiftGateway();
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()..current = null,
        extraOverrides: <Override>[shiftGatewayProvider.overrideWithValue(quiet), rideGatewayProvider.overrideWithValue(rides)],
      );
      await env.start();
      env.controller.onLiveAssigned(_assignedRideId, 5);
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);

      await env.controller.onLiveAssignmentUnreadable();
      await pumpEventQueue();

      expect(quiet.loadCount, 0);
      expect(env.container.read(offerControllerProvider).rideId, _assignedRideId);
    });
  });

  group('critère 2 : Retry-After', () {
    testWidgets('aucune relecture avant le terme, même sur un nouveau message ou un geste, puis elle repart', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      final int before = shifts.loadCount;
      await unreadable(tester, container);
      expect(shifts.loadCount, before + 1);
      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);

      shifts.loadError = null;
      await unreadable(tester, container);
      network.changes.add(true);
      await controllerOf(container).reload();
      await settle(tester);
      expect(shifts.loadCount, before + 1, reason: 'le délai demandé est respecté');
      expect(container.read(offerControllerProvider).rideId, isNull);

      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    for (final Duration wait in <Duration>[Duration.zero, const Duration(seconds: -5)]) {
      testWidgets('délai nul ou négatif ($wait) : aucune relance automatique, pas de boucle', (tester) async {
        final ProviderContainer container = await pumpAvailable(tester);
        assign();
        shifts.loadError = ApiProblem(status: 503, retryAfter: wait);
        final int before = shifts.loadCount;
        await unreadable(tester, container);
        expect(shifts.loadCount, before + 1);

        now = now.add(const Duration(minutes: 10));
        await tester.pump(const Duration(minutes: 10));
        await settle(tester);

        expect(shifts.loadCount, before + 1);
        expect(find.text(fr.offerRefresh), findsOneWidget);
        await finish(tester);
      });
    }
  });

  group('critère 3 : refus 401 ou 403', () {
    for (final int status in <int>[401, 403]) {
      testWidgets('$status : plus de relecture automatique, un geste du chauffeur la relance', (tester) async {
        final ProviderContainer container = await pumpAvailable(tester);
        assign();
        shifts.loadError = ApiProblem(status: status);
        final int before = shifts.loadCount;
        await unreadable(tester, container);
        expect(shifts.loadCount, before + 1);

        shifts.loadError = null;
        await unreadable(tester, container);
        network.changes.add(true);
        await controllerOf(container).catchUp();
        await settle(tester);
        expect(shifts.loadCount, before + 1, reason: 'arrêt après un refus d\'accès');
        expect(container.read(offerControllerProvider).rideId, isNull);

        await controllerOf(container).reload();
        await settle(tester);

        expectOpen(container);
        await finish(tester);
      });
    }

    testWidgets('403 : un nouvel affichage de Disponible lève l\'arrêt', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadError = const ApiProblem(status: 403);
      await unreadable(tester, container);
      shifts.loadError = null;

      await controllerOf(container).enter();
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });
  });

  group('attribution illisible pendant une reprise (course X reprise, course Y attribuée)', () {
    const String resumedRideId = demoRideId;
    late _RidesById byId;
    late svc.FakeShiftGateway service;

    setUp(() {
      byId = _RidesById();
      byId.byId[_assignedRideId] = rd.demoRide(id: _assignedRideId, revision: 5);
      service = svc.FakeShiftGateway(
        context: ServiceContext(
          openShift: Shift(
            id: '11111111-2222-4333-8444-555555555555',
            startedAt: demoNow,
            vehicle: svc.demoVehicle,
            startOdometerKm: 12486,
            currentRideId: _assignedRideId,
          ),
        ),
      );
    });

    OfferEnv resumeEnv() => OfferEnv(
      gateway: FakeOfferGateway()..current = null,
      extraOverrides: <Override>[
        rideGatewayProvider.overrideWithValue(byId),
        shiftGatewayProvider.overrideWithValue(service),
        offerResumeRideIdProvider.overrideWith(() => _Resume(resumedRideId)),
      ],
    );

    Future<void> unreadableDuringResume(OfferEnv env) async {
      await env.start();
      env.controller.markResumeReady();
      await env.controller.onLiveAssignmentUnreadable();
      await pumpEventQueue();
    }

    test('X annulée : la reprise ne l\'ouvre pas, Y est relue par le service et s\'ouvre', () async {
      byId.byId[resumedRideId] = rd.demoRide(id: resumedRideId, status: RideStatus.cancelled, revision: 9);
      final OfferEnv env = resumeEnv();

      await unreadableDuringResume(env);

      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);
      expect(env.container.read(offerControllerProvider).rideId, _assignedRideId);
      expect(service.loadCount, 1);
    });

    test('X en 404 : de même, Y s\'ouvre', () async {
      byId.errors[resumedRideId] = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      final OfferEnv env = resumeEnv();

      await unreadableDuringResume(env);

      expect(env.container.read(offerControllerProvider).rideId, _assignedRideId);
    });

    test('la relecture du service échoue : « Actualiser » (notice), puis le geste retrouve Y', () async {
      byId.byId[resumedRideId] = rd.demoRide(id: resumedRideId, status: RideStatus.cancelled, revision: 9);
      service.loadError = const ApiProblem(status: 503);
      final OfferEnv env = resumeEnv();

      await unreadableDuringResume(env);

      expect(env.container.read(offerControllerProvider).rideId, isNull);
      expect(env.container.read(offerRecoverNoticeProvider), isNotNull);

      service.loadError = null;
      await env.controller.reload();
      await pumpEventQueue();

      expect(env.container.read(offerControllerProvider).rideId, _assignedRideId);
    });

    test('X rouverte par la reprise : rien n\'est lu tout de suite, la sortie de X relit le service et ouvre Y', () async {
      byId.byId[resumedRideId] = rd.demoRide(id: resumedRideId, revision: 4);
      final OfferEnv env = resumeEnv();

      await unreadableDuringResume(env);

      expect(env.container.read(offerControllerProvider).rideId, resumedRideId);
      expect(service.loadCount, 0);

      await env.controller.acknowledge();
      await pumpEventQueue();

      expect(env.container.read(offerControllerProvider).rideId, _assignedRideId);
    });
  });
}
