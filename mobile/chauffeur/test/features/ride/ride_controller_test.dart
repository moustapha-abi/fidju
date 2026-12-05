import 'dart:async';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

void main() {
  late FakeRideGateway gateway;
  late ProviderContainer container;

  RideController controller() => container.read(rideControllerProvider.notifier);
  RideState state() => container.read(rideControllerProvider);

  /// Laisse passer les événements en attente (résultat tardif, microtâches).
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openWith(FakeRideGateway fake) async {
    gateway = fake;
    container = rideContainer(fake);
    await controller().open(demoRideId);
  }

  group('lecture de la course', () {
    test('course acceptée : écran « Vers le passager » avec ce que le cœur sert', () async {
      await openWith(FakeRideGateway());

      expect(gateway.loaded, <String>[demoRideId]);
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().ride!.passengerName, 'Awa');
      expect(state().ride!.pickupLabel, 'Boucotte, près de la pharmacie');
      expect(state().offline, isFalse);
    });

    test('course sur place : écran « Sur place »', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('lecture en cours : phase loading', () async {
      gateway = FakeRideGateway()..loadGate = Completer<void>();
      container = rideContainer(gateway);
      final Future<void> opening = controller().open(demoRideId);
      await settle();

      expect(state().phase, RidePhase.loading);
      gateway.loadGate!.complete();
      await opening;
      expect(state().phase, RidePhase.ready);
    });

    test('sans réseau : lecture impossible, puis « Actualiser » relit', () async {
      await openWith(FakeRideGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable));

      expect(state().phase, RidePhase.loadFailed);
      expect(state().failure, RideFailure.network);

      gateway.loadError = null;
      await controller().reload();
      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
    });

    test('refus du cœur à la lecture : raison et référence du support', () async {
      await openWith(
        FakeRideGateway()
          ..loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND', traceId: 'T-404'),
      );

      expect(state().phase, RidePhase.loadFailed);
      expect(state().failure, RideFailure.notFound);
      expect(state().traceId, 'T-404');
    });

    test('réponse illisible ou erreur interne : rien n’est affirmé', () async {
      await openWith(FakeRideGateway()..loadError = const UnexpectedRideResponse());
      expect(state().phase, RidePhase.loadFailed);
      expect(state().failure, RideFailure.unexpected);

      gateway.loadError = StateError('panne');
      await controller().reload();
      expect(state().failure, RideFailure.unexpected);
    });

    test('course annulée ou déjà en course : l’écran ne la montre pas comme à prendre en charge', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)));
      expect(state().phase, RidePhase.closed);

      gateway.ride = demoRide(status: RideStatus.inProgress, revision: 4);
      await controller().reload();
      expect(state().phase, RidePhase.closed);
    });

    test('une lecture arrivée après l’ouverture d’une autre course est ignorée', () async {
      gateway = FakeRideGateway()..loadGate = Completer<void>();
      container = rideContainer(gateway);
      final Future<void> first = controller().open(demoRideId);
      await settle();
      final Completer<void> firstGate = gateway.loadGate!;

      gateway.loadGate = null;
      gateway.ride = demoRide(status: RideStatus.onSite);
      await controller().open('autre-course');
      expect(state().rideId, 'autre-course');
      expect(state().ride!.status, RideStatus.onSite);

      gateway.ride = demoRide(); // la première lecture rendrait « ACCEPTEE »
      firstGate.complete();
      await first;
      expect(state().rideId, 'autre-course');
      expect(state().ride!.status, RideStatus.onSite);
    });
  });

  group('« Je suis arrivé »', () {
    test('le cœur accepte : « Sur place », avec la clé de la course et l’heure du téléphone', () async {
      await openWith(FakeRideGateway());

      await controller().arrive();

      expect(gateway.performed, <(String, RideAction, DateTime)>[(demoRideId, RideAction.arrive, demoNow)]);
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().action, isNull);
    });

    test('pendant l’envoi : phase sending, aucun second envoi', () async {
      await openWith(FakeRideGateway()..gate = Completer<void>());

      final Future<void> first = controller().arrive();
      await settle();
      expect(state().phase, RidePhase.sending);
      expect(state().action, RideAction.arrive);
      // Second toucher pendant l'envoi : sans effet.
      await controller().arrive();
      expect(gateway.performed, hasLength(1));

      gateway.gate!.complete();
      await first;
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('sans réseau : enregistrée sur le téléphone, la course reste « Vers le passager »', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));

      await controller().arrive();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().offline, isTrue);
      expect(state().action, RideAction.arrive);
      // Jamais de passage simulé : pas de second envoi, pas de « Démarrer ».
      await controller().arrive();
      await controller().start();
      expect(gateway.performed, hasLength(1));
      expect(state().phase, RidePhase.queued);
    });

    test('résultat tardif de la même clé : le cœur accepte, « Sur place »', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 5)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().offline, isFalse);
    });

    test('résultat tardif d’une autre clé : ignoré', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();

      gateway.emit('autre-cle', RideActionDone(demoRide(status: RideStatus.onSite, revision: 5)));
      await settle();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('résultat tardif : refus du cœur (course annulée entre-temps)', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();

      gateway.emit(
        'k1',
        const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409'),
      );
      await settle();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.invalidTransition);
      expect(state().traceId, 'T-409');
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('une fois le résultat reçu, un nouveau résultat de la même clé est ignoré', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 5)));
      await settle();

      gateway.emit('k1', const RideActionRefused(RideFailure.refused));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('refus du cœur : transition invalide, message et référence, la course ne change pas', () async {
      await openWith(
        FakeRideGateway()
          ..answer = (RideAction _) =>
              const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409'),
      );

      await controller().arrive();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.invalidTransition);
      expect(state().traceId, 'T-409');
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('« Actualiser » après un refus : la course annulée est montrée comme telle', () async {
      await openWith(
        FakeRideGateway()
          ..answer = (RideAction _) => const RideActionRefused(RideFailure.invalidTransition),
      );
      await controller().arrive();

      gateway.ride = demoRide(status: RideStatus.cancelled, revision: 4);
      await controller().reload();

      expect(state().phase, RidePhase.closed);
      expect(state().failure, isNull);
    });

    test('« Actualiser » après un refus : course inchangée, le chauffeur peut réessayer', () async {
      await openWith(
        FakeRideGateway()..answer = (RideAction _) => const RideActionRefused(RideFailure.refused),
      );
      await controller().arrive();
      gateway.answer = null;

      await controller().reload();
      expect(state().phase, RidePhase.ready);
      await controller().arrive();
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('réponse illisible : état incertain, « Actualiser » tranche', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionUnknown());
      await controller().arrive();
      expect(state().phase, RidePhase.uncertain);

      gateway.ride = demoRide(status: RideStatus.onSite, revision: 4);
      await controller().reload();
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('erreur interne pendant l’envoi : état incertain, jamais « refusé »', () async {
      await openWith(FakeRideGateway()..performError = StateError('panne'));

      await controller().arrive();

      expect(state().phase, RidePhase.uncertain);
      expect(state().failure, isNull);
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('sans effet quand la course est déjà sur place', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));

      await controller().arrive();

      expect(gateway.performed, isEmpty);
    });
  });

  group('« Actualiser » pendant l’attente', () {
    Future<void> queueArrival() async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
    }

    test('sans réseau : l’attente reste affichée', () async {
      await queueArrival();
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().offline, isTrue);
    });

    test('course inchangée : l’attente reste affichée, réseau revenu', () async {
      await queueArrival();

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().offline, isFalse);
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('course déjà sur place côté cœur : l’attente se termine et la clé n’est plus suivie', () async {
      await queueArrival();
      gateway.ride = demoRide(status: RideStatus.onSite, revision: 4);

      await controller().reload();
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);

      // Le résultat tardif de l'ancienne clé n'écrase plus rien.
      gateway.emit('k1', const RideActionRefused(RideFailure.invalidTransition));
      await settle();
      expect(state().phase, RidePhase.ready);
    });

    test('relecture sans réseau depuis l’écran prêt : la course reste, le bandeau apparaît', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().offline, isTrue);
    });
  });

  group('« Démarrer la course »', () {
    test('le cœur accepte : la course n’est plus à ces écrans', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));

      await controller().start();

      expect(gateway.performed.single.$2, RideAction.start);
      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('sans réseau : enregistré sur le téléphone, la course reste « Sur place »', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..answer = (RideAction _) => const RideActionQueued('k2'),
      );

      await controller().start();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().action, RideAction.start);
      expect(state().offline, isTrue);
    });

    test('résultat tardif de la même clé : course en cours', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..answer = (RideAction _) => const RideActionQueued('k2'),
      );
      await controller().start();

      gateway.emit('k2', RideActionDone(demoRide(status: RideStatus.inProgress, revision: 6)));
      await settle();

      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('refus : course annulée entre-temps', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..answer = (RideAction _) => const RideActionRefused(RideFailure.notActive),
      );

      await controller().start();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.notActive);
    });

    test('sans effet quand la course est encore « Vers le passager »', () async {
      await openWith(FakeRideGateway());

      await controller().start();

      expect(gateway.performed, isEmpty);
      expect(state().phase, RidePhase.ready);
    });
  });

  group('ordre des états (revision)', () {
    Future<void> queueArrival() async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
    }

    test('lecture tardive « ACCEPTEE » après l’arrivée confirmée : reste « Sur place »', () async {
      await queueArrival();
      gateway.loadGate = Completer<void>();
      final Completer<void> gate = gateway.loadGate!;
      final Future<void> reading = controller().reload();
      await settle();

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 5)));
      await settle();
      expect(state().ride!.status, RideStatus.onSite);

      gateway.loadGate = null;
      gateway.ride = demoRide(); // ancienne réponse : ACCEPTEE, révision 3
      gate.complete();
      await reading;

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().ride!.revision, 5);
    });

    test('lecture tardive « SUR_PLACE » après le démarrage confirmé : reste « en course »', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..answer = (RideAction _) => const RideActionQueued('k2'),
      );
      await controller().start();
      gateway.loadGate = Completer<void>();
      final Completer<void> gate = gateway.loadGate!;
      final Future<void> reading = controller().reload();
      await settle();

      gateway.emit('k2', RideActionDone(demoRide(status: RideStatus.inProgress, revision: 6)));
      await settle();
      expect(state().phase, RidePhase.closed);

      gateway.loadGate = null;
      gateway.ride = demoRide(status: RideStatus.onSite); // révision 3
      gate.complete();
      await reading;

      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('lecture plus ancienne pendant l’attente en file : l’attente reste affichée', () async {
      await queueArrival();
      gateway.ride = demoRide(status: RideStatus.onSite, revision: 2);

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().offline, isFalse);
    });

    test('après une lecture dépassée, « Actualiser » relit normalement', () async {
      await queueArrival();
      gateway.ride = demoRide(status: RideStatus.onSite, revision: 2);
      await controller().reload();

      gateway.ride = demoRide(status: RideStatus.onSite, revision: 5);
      await controller().reload();

      expect(gateway.loaded, hasLength(3));
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('résultat de file plus ancien qu’une lecture déjà appliquée : la lecture est gardée', () async {
      await queueArrival();
      // Lecture de révision 5, statut inchangé (temps d'arrivée recalculé) : l'attente
      // reste affichée et la course lue remplace la précédente.
      gateway.ride = demoRide(etaSeconds: 120, revision: 5);
      await controller().reload();
      expect(state().phase, RidePhase.queued);
      expect(state().ride!.revision, 5);

      // Résultat de file de révision 4, plus ancien que la lecture déjà appliquée.
      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().ride!.revision, 5);
    });

    test('résultat d’envoi plus ancien qu’une lecture : course gardée, plus d’envoi en cours', () async {
      await openWith(FakeRideGateway()..gate = Completer<void>());
      final Completer<void> gate = gateway.gate!;
      final Future<void> arriving = controller().arrive();
      await settle();
      gateway.ride = demoRide(status: RideStatus.onSite, revision: 5);
      await controller().reload();
      expect(state().ride!.revision, 5);

      gate.complete(); // réponse d'envoi : SUR_PLACE, révision 4
      await arriving;

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().ride!.revision, 5);
    });

    test('révision égale à la lecture : ni statut ni phase ne changent, « Hors réseau » se retire', () async {
      await queueArrival();
      expect(state().offline, isTrue);
      gateway.ride = demoRide(status: RideStatus.onSite); // même révision (3)

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().offline, isFalse);
    });

    test('résultat de file de révision égale : le statut connu est gardé', () async {
      await queueArrival();

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.accepted);
    });
  });
}
