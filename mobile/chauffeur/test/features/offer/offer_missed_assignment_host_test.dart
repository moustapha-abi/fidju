import 'dart:async';
import 'dart:io' show HttpDate;

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_host.dart' show offerNoticeDuration;
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart' show OfferPhase;
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart' show DriverRide, RideStatus;
import 'package:chauffeur/features/service/service_scope_listener.dart';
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

/// Accès à la course qui rend la course choisie par son identifiant.
class _RidesById extends rd.FakeRideGateway {
  _RidesById() : super(ride: rd.demoRide(id: demoRideId));

  final Map<String, DriverRide> byId = <String, DriverRide>{};

  @override
  Future<DriverRide> loadRide(String rideId) async {
    final DriverRide? known = byId[rideId];
    if (known == null) return super.loadRide(rideId);
    loaded.add(rideId);
    if (loadGate != null) await loadGate!.future;
    if (loadError != null) throw loadError!;
    return known;
  }
}

/// Course attribuée par l'opérateur.
const String _assignedRideId = '0192b6f0-8888-7000-8000-000000000008';

/// Course attribuée manquée ou ignorée (L1-DSP-01, #681) : elle est retrouvée sur « Disponible »
/// au retour du réseau, à la fin d'une proposition affichée, par « Actualiser », et la relecture
/// respecte `Retry-After` et l'arrêt après un 401 ou un 403.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late _RidesById rides;
  late svc.FakeShiftGateway shifts;
  late _ControlledNetwork network;
  late DateTime now;

  setUp(() {
    offers = FakeOfferGateway()..current = null;
    rides = _RidesById();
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
  void assign({RideStatus status = RideStatus.accepted, String id = _assignedRideId}) {
    rides.byId[id] = rd.demoRide(id: id, status: status, revision: 5);
    shifts.context = ServiceContext(
      openShift: Shift(
        id: '11111111-2222-4333-8444-555555555555',
        startedAt: demoNow,
        vehicle: svc.demoVehicle,
        startOdometerKm: 12486,
        currentRideId: id,
      ),
    );
  }

  void expectOpen(ProviderContainer container) {
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    expect(container.read(offerControllerProvider).phase, OfferPhase.accepted);
    expect(container.read(offerControllerProvider).rideId, _assignedRideId);
    expect(rides.loaded, contains(_assignedRideId));
  }

  void expectAvailable(ProviderContainer container) {
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(container.read(offerControllerProvider).rideId, isNull);
  }

  /// Ferme l'hôte : plus de minuterie en attente à la fin du test.
  Future<void> finish(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  group('sur « Disponible », au retour du réseau (critère 1)', () {
    testWidgets('attribution manquée pendant une coupure : la course s\'ouvre au retour du réseau', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      expectAvailable(container);

      // Coupure : l'opérateur attribue la course, le message n'arrive jamais.
      assign();
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('la relecture du service échoue d\'abord sans réseau, puis aboutit', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      assign();

      await controllerOf(container).catchUp();
      await settle(tester);
      expectAvailable(container);

      shifts.loadError = null;
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('retour du direct (rattrapage) : même résultat', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();

      await controllerOf(container).catchUp();
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('aucune course en cours : une lecture du service, rien ne s\'ouvre', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      final int before = shifts.loadCount;

      network.changes.add(true);
      await settle(tester);

      expect(shifts.loadCount, before + 1);
      expectAvailable(container);
      await finish(tester);
    });

    testWidgets('course déjà terminée côté cœur : jamais rouverte', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign(status: RideStatus.completed);

      network.changes.add(true);
      await settle(tester);

      expectAvailable(container);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      await finish(tester);
    });

    testWidgets('course ouverte par la relecture : un second retour du réseau ne la rouvre pas', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      network.changes.add(true);
      await settle(tester);
      expectOpen(container);
      final int shiftReads = shifts.loadCount;

      network.changes.add(true);
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await controllerOf(container).catchUp();
      await settle(tester);

      expectOpen(container);
      expect(shifts.loadCount, shiftReads);
      await finish(tester);
    });

    testWidgets('réponse arrivée après un changement de session : rien n\'est ouvert', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadGate = Completer<void>();

      network.changes.add(true);
      await settle(tester);
      container.invalidate(offerControllerProvider);
      await settle(tester);
      shifts.loadGate!.complete();
      await settle(tester);

      expect(container.read(offerControllerProvider).phase, isNot(OfferPhase.accepted));
      expect(rides.loaded, isNot(contains(_assignedRideId)));
      await finish(tester);
    });
  });

  group('attribution reçue pendant une proposition (critère 2)', () {
    Future<ProviderContainer> pumpOffered(WidgetTester tester) async {
      offers.current = CurrentOffer(offer: demoOffer());
      final ProviderContainer container = await pumpAvailable(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      return container;
    }

    testWidgets('proposition refusée : la course attribuée s\'ouvre', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      assign();
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await settle(tester);
      // Ignorée tant que la proposition est affichée : rien n'est écrasé.
      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(container.read(offerControllerProvider).rideId, isNull);

      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    for (final String status in <String>['EXPIRED', 'WITHDRAWN']) {
      testWidgets('proposition $status en direct : la course attribuée s\'ouvre', (tester) async {
        final ProviderContainer container = await pumpOffered(tester);
        assign();
        controllerOf(container).onLiveAssigned(_assignedRideId, 5);
        await settle(tester);
        expect(find.text(fr.offerTitle), findsOneWidget);

        controllerOf(container).onLiveClosed(demoOfferId, status);
        await settle(tester);

        expectOpen(container);
        await finish(tester);
      });
    }

    testWidgets('proposition expirée à l\'échéance : la course attribuée s\'ouvre', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      assign();
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await settle(tester);

      now = demoNow.add(demoWindow + const Duration(seconds: 1));
      controllerOf(container).tick();
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('pas de relecture du service tant que la proposition est affichée', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      assign();
      final int before = shifts.loadCount;

      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await controllerOf(container).catchUp();
      await settle(tester);

      expect(shifts.loadCount, before);
      expect(find.text(fr.offerTitle), findsOneWidget);
      await finish(tester);
    });

    testWidgets('proposition acceptée : la course acceptée reste, l\'autre n\'est pas ouverte', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      assign();
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await settle(tester);

      final Finder accept = find.widgetWithText(TextButton, fr.offerAccept);
      await tester.ensureVisible(accept);
      await tester.tap(accept);
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, demoRideId);
      expect(rides.loaded, isNot(contains(_assignedRideId)));
      await finish(tester);
    });

    testWidgets('course attribuée déjà terminée à la fin de la proposition : jamais rouverte', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      assign(status: RideStatus.cancelled);
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await settle(tester);

      controllerOf(container).onLiveClosed(demoOfferId, 'EXPIRED');
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      await finish(tester);
    });
  });

  group('« Actualiser » refait la relecture en échec (critère 3)', () {
    testWidgets('erreur du cœur alors que le réseau est bon : « Actualiser » relit la course en cours', (tester) async {
      // Disponible sans proposition lisible : « Actualiser » est à l'écran.
      offers.loadError = const ApiProblem(status: 503);
      final ProviderContainer container = await pumpAvailable(tester);
      expect(find.text(fr.offerRefresh), findsOneWidget);

      // Le rattrapage de la course en cours échoue aussi (503), puis le cœur répond de nouveau.
      shifts.loadError = const ApiProblem(status: 503);
      final int before = shifts.loadCount;
      network.changes.add(true);
      await settle(tester);
      expect(shifts.loadCount, before + 1);
      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(container.read(offerControllerProvider).phase, OfferPhase.loadFailed);

      shifts.loadError = null;
      assign();
      await tester.tap(find.text(fr.offerRefresh));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('« Actualiser » sans échec préalable relit aussi la course en cours', (tester) async {
      offers.loadError = const ApiProblem(status: 503);
      final ProviderContainer container = await pumpAvailable(tester);
      assign();

      await tester.tap(find.text(fr.offerRefresh));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });
  });

  group('délai demandé par le serveur et refus d\'accès (critère 4)', () {
    testWidgets('Retry-After : pas de relecture avant son terme, même sur un geste, puis elle repart', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      final int before = shifts.loadCount;
      network.changes.add(true);
      await settle(tester);
      expect(shifts.loadCount, before + 1);

      shifts.loadError = null;
      assign();
      network.changes.add(true);
      await controllerOf(container).catchUp();
      await controllerOf(container).reload();
      await settle(tester);
      expect(shifts.loadCount, before + 1, reason: 'le délai demandé est respecté');
      expectAvailable(container);

      now = now.add(const Duration(seconds: 31));
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    for (final int status in <int>[401, 403]) {
      testWidgets('$status : plus de relecture automatique, un geste du chauffeur la relance', (tester) async {
        final ProviderContainer container = await pumpAvailable(tester);
        shifts.loadError = ApiProblem(status: status);
        final int before = shifts.loadCount;
        network.changes.add(true);
        await settle(tester);
        expect(shifts.loadCount, before + 1);

        shifts.loadError = null;
        assign();
        network.changes.add(true);
        await controllerOf(container).catchUp();
        await settle(tester);
        expect(shifts.loadCount, before + 1, reason: 'arrêt après un refus d\'accès');
        expectAvailable(container);

        // Un geste du chauffeur lève l'arrêt.
        await controllerOf(container).reload();
        await settle(tester);

        expectOpen(container);
        await finish(tester);
      });
    }

    testWidgets('401 : un nouvel affichage de Disponible lève l\'arrêt', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 401);
      await controllerOf(container).catchUp();
      await settle(tester);
      shifts.loadError = null;
      assign();

      await controllerOf(container).enter();
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });
  });

  group('corrections de la revue conformité (#681)', () {
    Future<ProviderContainer> pumpOffered(WidgetTester tester) async {
      offers.current = CurrentOffer(offer: demoOffer());
      final ProviderContainer container = await pumpAvailable(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      return container;
    }

    // Point 1 : « Actualiser » visible tant que la relecture du service est due et en échec.
    testWidgets('relecture du service en échec, propositions lues : « Actualiser » est là et la refait', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      expect(find.text(fr.offerRefresh), findsNothing);

      shifts.loadError = const ApiProblem(status: 503);
      network.changes.add(true);
      await settle(tester);

      expect(container.read(offerControllerProvider).phase, OfferPhase.none);
      expect(find.text(fr.offerRefresh), findsOneWidget);
      expect(find.text(fr.offerRecoverFailed), findsOneWidget);
      expect(find.text(fr.offerLoadFailed), findsNothing);

      shifts.loadError = null;
      assign();
      await tester.tap(find.text(fr.offerRefresh));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('relecture du service en échec sans réseau : texte « pas de réseau » et « Actualiser »', (tester) async {
      await pumpAvailable(tester);
      shifts.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      network.changes.add(true);
      await settle(tester);

      expect(find.text(fr.offerRefresh), findsOneWidget);
      expect(find.text(fr.offerRecoverFailedOffline), findsOneWidget);
      expect(find.text(fr.offerLoadFailedOffline), findsNothing);
      await finish(tester);
    });

    testWidgets('Retry-After : « Actualiser » inactif, une seule relance au terme, puis plus de boucle', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      final int before = shifts.loadCount;
      network.changes.add(true);
      await settle(tester);
      expect(shifts.loadCount, before + 1);
      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);

      // Inactif : un toucher ne relit rien.
      await tester.tap(find.text(fr.offerRefresh), warnIfMissed: false);
      await settle(tester);
      expect(shifts.loadCount, before + 1);

      // Au terme du délai, une relance : elle aboutit.
      shifts.loadError = null;
      assign();
      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('Retry-After : la relance échoue autrement, aucune boucle ; un nouveau délai repousse', (tester) async {
      await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      final int before = shifts.loadCount;
      network.changes.add(true);
      await settle(tester);

      // Premier terme : nouveau délai du cœur, la relance est repoussée.
      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));
      await settle(tester);
      expect(shifts.loadCount, before + 2);
      expect(find.text(fr.offerNoticeRetryWait), findsOneWidget);

      // Second terme : autre erreur, plus de relance automatique.
      shifts.loadError = const ApiProblem(status: 500);
      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));
      await settle(tester);
      expect(shifts.loadCount, before + 3);
      expect(find.text(fr.offerRefresh), findsOneWidget);
      expect(find.text(fr.offerNoticeRetryWait), findsNothing);

      now = now.add(const Duration(minutes: 5));
      await tester.pump(const Duration(minutes: 5));
      await settle(tester);
      expect(shifts.loadCount, before + 3, reason: 'pas de boucle');
      await finish(tester);
    });

    testWidgets('minuterie de relance annulée à la fin de session : aucune relecture après', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      network.changes.add(true);
      await settle(tester);
      final int reads = shifts.loadCount;

      await finish(tester);
      container.invalidate(offerControllerProvider);
      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));

      expect(shifts.loadCount, reads);
    });

    // Point 2 : retour du réseau pendant une proposition, un message de fin.
    testWidgets('retour du réseau pendant une proposition, message perdu : la course s\'ouvre à sa fin', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      // Aucun message RIDE_ASSIGNED n'arrive : seul le réseau revient.
      assign();
      network.changes.add(true);
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('retour du réseau sous un message de fin, message perdu : la course s\'ouvre', (tester) async {
      final ProviderContainer container = await pumpOffered(tester);
      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);
      expect(container.read(offerControllerProvider).phase, OfferPhase.declined);

      assign();
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    // Point 3 : une réponse partie avant l'attribution n'efface pas l'attente.
    testWidgets('relecture en vol, proposition, RIDE_ASSIGNED : la réponse sans course ne l\'efface pas', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadGate = Completer<void>();
      network.changes.add(true);
      await settle(tester);

      controllerOf(container).onLiveOffer(demoOffer());
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      // Le rattrapage que l'attribution lance relit la proposition, toujours en attente.
      offers.current = CurrentOffer(offer: demoOffer());
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);

      // La réponse partie avant l'attribution arrive : aucune course.
      shifts.loadGate!.complete();
      shifts.loadGate = null;
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      assign();
      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    // Point 4 : le retour automatique n'est pas un geste.
    testWidgets('retour automatique après le message de fin : l\'arrêt sur 401 n\'est pas levé', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 401);
      network.changes.add(true);
      await settle(tester);
      final int reads = shifts.loadCount;

      controllerOf(container).onLiveOffer(demoOffer());
      await settle(tester);
      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);
      expect(container.read(offerControllerProvider).phase, OfferPhase.declined);

      // Le délai du message s'écoule : retour automatique à Disponible.
      shifts.loadError = null;
      assign();
      await tester.pump(offerNoticeDuration + const Duration(seconds: 1));
      await settle(tester);
      expect(container.read(offerControllerProvider).phase, isNot(OfferPhase.accepted));
      expect(shifts.loadCount, reads, reason: 'arrêt sur 401 gardé sans geste');

      // Un vrai geste le lève.
      await controllerOf(container).acknowledge();
      await settle(tester);
      expectOpen(container);
      await finish(tester);
    });
  });

  group('corrections de la revue conformité, seconde passe (#681)', () {
    Future<void> declineOffer(WidgetTester tester) async {
      final Finder decline = find.widgetWithText(TextButton, fr.offerDecline);
      await tester.ensureVisible(decline);
      await tester.tap(decline);
      await settle(tester);
    }

    // R1 : un délai nul ou déjà passé ne relance pas la relecture en boucle.
    final Map<String, ApiProblem Function()> zeroDelays = <String, ApiProblem Function()>{
      'Retry-After: 0': () => const ApiProblem(status: 503, retryAfter: Duration.zero),
      'Retry-After en date passée': () => ApiProblem.fromResponse(
        status: 503,
        headers: <String, String>{
          'retry-after': HttpDate.format(demoNow.subtract(const Duration(minutes: 5))),
        },
        now: () => demoNow,
      ),
    };
    for (final MapEntry<String, ApiProblem Function()> entry in zeroDelays.entries) {
      testWidgets('${entry.key} : aucune relance automatique, « Actualiser » reste actif', (tester) async {
        final ProviderContainer container = await pumpAvailable(tester);
        shifts.loadError = entry.value();
        final int before = shifts.loadCount;
        network.changes.add(true);
        await settle(tester);
        expect(shifts.loadCount, before + 1);

        for (int i = 0; i < 4; i++) {
          now = now.add(const Duration(seconds: 2));
          await tester.pump(const Duration(seconds: 2));
          await settle(tester);
        }
        expect(shifts.loadCount, before + 1, reason: 'pas de boucle toutes les 250 ms');
        expect(find.text(fr.offerRefresh), findsOneWidget);
        expect(find.text(fr.offerNoticeRetryWait), findsNothing);

        // Le geste du chauffeur refait la relecture.
        shifts.loadError = null;
        assign();
        await tester.tap(find.text(fr.offerRefresh));
        await settle(tester);
        expectOpen(container);
        await finish(tester);
      });
    }

    // R2 : sous « Course annulée » (annulation par le chauffeur), une AUTRE course passe devant.
    testWidgets('sous « Course annulée », une autre course lue par la relecture s\'ouvre sans attendre', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      controllerOf(container).rideCancelled(rideId: demoRideId);
      await settle(tester);
      expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);

      assign();
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    // R5 : la course annulée par le chauffeur n'est jamais rouverte, même si le service la rend encore.
    testWidgets('course annulée par le chauffeur : une réponse périmée du service ne la rouvre pas', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      controllerOf(container).rideCancelled(rideId: demoRideId);
      await settle(tester);

      assign(id: demoRideId);
      network.changes.add(true);
      await settle(tester);

      expect(container.read(offerControllerProvider).phase, OfferPhase.rideCancelled);
      expect(rides.loaded, isNot(contains(demoRideId)));
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      await finish(tester);
    });

    // R3 : une course attribuée pendant qu'une autre est ouverte est relue à la sortie de celle-ci.
    testWidgets('autre course attribuée pendant une course ouverte : relue à la sortie par « Je suis disponible »', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      controllerOf(container).onLiveAssigned(demoRideId, 1);
      await settle(tester);
      expect(container.read(offerControllerProvider).rideId, demoRideId);

      assign();
      controllerOf(container).onLiveAssigned(_assignedRideId, 5);
      await settle(tester);
      // La course ouverte n'est pas écrasée.
      expect(container.read(offerControllerProvider).rideId, demoRideId);

      await controllerOf(container).acknowledge();
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    // R4 : un rattrapage pendant une proposition garde l'attente malgré une réponse partie avant.
    testWidgets('retour du réseau pendant une proposition, réponse partie avant : l\'attente est gardée', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadGate = Completer<void>();
      network.changes.add(true);
      await settle(tester);

      controllerOf(container).onLiveOffer(demoOffer());
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);
      offers.current = CurrentOffer(offer: demoOffer());
      network.changes.add(true);
      await settle(tester);

      // La réponse partie avant ce retour du réseau arrive : aucune course.
      shifts.loadGate!.complete();
      shifts.loadGate = null;
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      assign();
      await declineOffer(tester);

      expectOpen(container);
      await finish(tester);
    });

    // R6 : l'horloge recule pendant le délai : la relance au terme du minuteur n'est pas bloquée.
    testWidgets('Retry-After puis horloge reculée : la relance au terme du délai a bien lieu', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      network.changes.add(true);
      await settle(tester);

      shifts.loadError = null;
      assign();
      now = now.subtract(const Duration(hours: 1));
      await tester.pump(const Duration(seconds: 31));
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    // R7 : 404 sur la lecture de la course : rien à reprendre, comme la reprise.
    testWidgets('404 sur la lecture de la course : rien à reprendre, pas d\'« Actualiser », pas de boucle', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      rides.loadError = const ApiProblem(status: 404);
      network.changes.add(true);
      await settle(tester);

      expectAvailable(container);
      expect(find.text(fr.offerRefresh), findsNothing);
      expect(container.read(offerRecoverNoticeProvider), isNull);

      final int reads = shifts.loadCount;
      for (int i = 0; i < 3; i++) {
        await tester.pump(const Duration(seconds: 5));
        await settle(tester);
      }
      expect(shifts.loadCount, reads);
      await finish(tester);
    });

    // Proposition arrivée pendant la lecture de la course attribuée.
    testWidgets('proposition arrivée pendant la lecture de la course : elle reste, la course s\'ouvre à sa fin', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      rides.loadGate = Completer<void>();
      network.changes.add(true);
      await settle(tester);
      expect(rides.loaded, contains(_assignedRideId));

      offers.current = CurrentOffer(offer: demoOffer());
      controllerOf(container).onLiveOffer(demoOffer());
      await settle(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      rides.loadGate!.complete();
      rides.loadGate = null;
      await settle(tester);
      // La proposition n'est pas écrasée par la course relue.
      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(container.read(offerControllerProvider).rideId, isNull);

      await declineOffer(tester);

      expectOpen(container);
      await finish(tester);
    });

    // Textes dédiés à la relecture du service.
    testWidgets('403 : texte dédié avec « Appelez le gestionnaire de flotte », « Actualiser » actif', (tester) async {
      await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 403);
      network.changes.add(true);
      await settle(tester);

      expect(find.text(fr.offerRecoverForbidden), findsOneWidget);
      expect(find.text(fr.offerNoticeForbidden), findsNothing);
      expect(find.text(fr.offerRefresh), findsOneWidget);
      await finish(tester);
    });

    testWidgets('401 : « Votre session a expiré », texte inchangé', (tester) async {
      await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 401);
      network.changes.add(true);
      await settle(tester);

      expect(find.text(fr.offerNoticeSession), findsOneWidget);
      await finish(tester);
    });

    // R8 : le message « Actualiser » d'une session n'est pas montré à la suivante.
    test('fin de session : la notice de relecture du service est purgée', () async {
      final svc.FakeShiftGateway shiftsFake = svc.FakeShiftGateway(
        context: ServiceContext(openShift: svc.demoShift()),
      );
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()..current = null,
        extraOverrides: <Override>[shiftGatewayProvider.overrideWithValue(shiftsFake)],
      );
      await env.start();
      shiftsFake.loadError = const ApiProblem(status: 503);
      await env.controller.catchUp();
      await pumpEventQueue();
      expect(env.container.read(offerRecoverNoticeProvider), isNotNull);

      final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
        (Ref ref) => ServiceScopeListener(ref),
      );
      await env.container.read(listenerProvider).onUserChanged();
      expect(env.container.read(offerRecoverNoticeProvider), isNull);

      env.container.read(offerRecoverNoticeProvider.notifier).set(const OfferRecoverNotice(offline: true));
      await env.container.read(listenerProvider).onSessionExpired();
      expect(env.container.read(offerRecoverNoticeProvider), isNull);
      await pumpEventQueue();
    });
  });

  group('hôte démonté (N1, #681)', () {
    // Démontage de l'hôte : une course hélée, la fermeture du service ou un autre écran le
    // remplacent, le conteneur reste.
    Future<void> unmount(WidgetTester tester) => tester.pumpWidget(const SizedBox());

    bool opened(ProviderContainer container) =>
        container.read(offerControllerProvider).phase == OfferPhase.accepted;

    testWidgets('Retry-After en cours puis hôte démonté : rien ne s\'ouvre au terme du délai', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      network.changes.add(true);
      await settle(tester);
      final int reads = shifts.loadCount;

      await unmount(tester);
      shifts.loadError = null;
      assign();
      now = now.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 31));
      await tester.runAsync(() => pumpEventQueue());

      expect(opened(container), isFalse);
      expect(shifts.loadCount, reads, reason: 'minuteur annulé au démontage');

      // Aucun autre chemin ne relit tant que l'hôte est démonté.
      await controllerOf(container).catchUp();
      await tester.runAsync(() => pumpEventQueue());
      expect(opened(container), isFalse);
      expect(shifts.loadCount, reads);
    });

    testWidgets('retour de l\'hôte après le délai : la course attribuée due s\'ouvre', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      network.changes.add(true);
      await settle(tester);
      await unmount(tester);

      shifts.loadError = null;
      assign();
      now = now.add(const Duration(seconds: 31));
      await controllerOf(container).enter();
      await tester.runAsync(() => pumpEventQueue());

      expect(opened(container), isTrue);
      expect(container.read(offerControllerProvider).rideId, _assignedRideId);
    });

    testWidgets('retour de l\'hôte avant la fin du délai : l\'échéance est gardée, le minuteur réarmé', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      shifts.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      network.changes.add(true);
      await settle(tester);
      final int reads = shifts.loadCount;
      await unmount(tester);

      shifts.loadError = null;
      assign();
      now = now.add(const Duration(seconds: 10));
      await controllerOf(container).enter();
      await tester.runAsync(() => pumpEventQueue());
      expect(opened(container), isFalse, reason: 'le délai du cœur court encore');
      expect(shifts.loadCount, reads);

      now = now.add(const Duration(seconds: 21));
      await tester.pump(const Duration(seconds: 22));
      await tester.runAsync(() => pumpEventQueue());

      expect(opened(container), isTrue);
    });

    testWidgets('lecture en vol au démontage : sa réponse est écartée, le retour de l\'hôte la refait', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      assign();
      shifts.loadGate = Completer<void>();
      network.changes.add(true);
      await settle(tester);
      await unmount(tester);

      shifts.loadGate!.complete();
      shifts.loadGate = null;
      await tester.runAsync(() => pumpEventQueue());
      expect(opened(container), isFalse);

      await controllerOf(container).enter();
      await tester.runAsync(() => pumpEventQueue());
      expect(opened(container), isTrue);
    });
  });

  group('sortie d\'une course hors réseau (N1, #681)', () {
    const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

    Future<ProviderContainer> leaveRide(WidgetTester tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      controllerOf(container).onLiveAssigned(demoRideId, 1);
      await settle(tester);
      expect(container.read(offerControllerProvider).rideId, demoRideId);
      shifts.loadError = offline;
      await controllerOf(container).acknowledge();
      await settle(tester);
      return container;
    }

    testWidgets('les deux lectures échouent : une seule notice, celle des propositions, puis relecture au retour', (tester) async {
      offers.loadError = offline;
      final ProviderContainer container = await leaveRide(tester);

      expect(find.text(fr.offerLoadFailedOffline), findsOneWidget);
      expect(find.text(fr.offerRecoverFailedOffline), findsNothing);
      expect(find.text(fr.offerRefresh), findsOneWidget);

      offers.loadError = null;
      shifts.loadError = null;
      assign();
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });

    testWidgets('seule la relecture du service échoue : une seule notice, la sienne, puis relecture au retour', (tester) async {
      final ProviderContainer container = await leaveRide(tester);

      expect(find.text(fr.offerRecoverFailedOffline), findsOneWidget);
      expect(find.text(fr.offerLoadFailedOffline), findsNothing);
      expect(find.text(fr.offerRefresh), findsOneWidget);

      shifts.loadError = null;
      assign();
      network.changes.add(true);
      await settle(tester);

      expectOpen(container);
      await finish(tester);
    });
  });
}
