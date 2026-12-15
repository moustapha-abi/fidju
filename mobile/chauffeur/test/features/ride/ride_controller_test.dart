import 'dart:async';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart' show OfferPaymentMethod;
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

    test('course annulée : l’écran ne la montre pas comme à prendre en charge ; en course ou terminée : il la suit', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)));
      expect(state().phase, RidePhase.closed);

      gateway.ride = demoRide(status: RideStatus.inProgress, revision: 4);
      await controller().reload();
      expect(state().phase, RidePhase.ready);

      gateway.ride = demoRide(status: RideStatus.completed, revision: 5);
      await controller().reload();
      expect(state().phase, RidePhase.completed);

      gateway.ride = demoRide(status: RideStatus.paid, revision: 6);
      await controller().reload();
      expect(state().phase, RidePhase.completed);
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
    test('le cœur accepte : la course est « En course »', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));

      await controller().start();

      expect(gateway.performed.single.$2, RideAction.start);
      expect(state().phase, RidePhase.ready);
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

      expect(state().phase, RidePhase.ready);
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

  group('origine de la course conservée à la fusion d\'états (L1-SAF-01)', () {
    DriverRide hailedInProgress({int revision = 4, RideOrigin? origin = RideOrigin.hailed}) =>
        demoRide(status: RideStatus.inProgress, revision: revision, origin: origin);

    test('message direct plus récent sans origine : l\'origine connue est gardée', () async {
      await openWith(FakeRideGateway(ride: hailedInProgress()));

      controller().onLiveRide(hailedInProgress(revision: 5, origin: null));

      expect(state().ride!.revision, 5);
      expect(state().ride!.origin, RideOrigin.hailed);
    });

    test('message direct avec une autre origine : l\'origine du message est prise', () async {
      await openWith(FakeRideGateway(ride: hailedInProgress(origin: null)));

      controller().onLiveRide(hailedInProgress(revision: 5));

      expect(state().ride!.origin, RideOrigin.hailed);
    });

    test('relecture sans origine : l\'origine connue est gardée', () async {
      await openWith(FakeRideGateway(ride: hailedInProgress()));
      gateway.ride = hailedInProgress(revision: 5, origin: null);

      await controller().reload();

      expect(state().ride!.revision, 5);
      expect(state().ride!.origin, RideOrigin.hailed);
    });

    test('course initiale (reprise) avec origine, relecture sans origine : gardée', () async {
      gateway = FakeRideGateway(ride: hailedInProgress(revision: 5, origin: null));
      container = rideContainer(gateway);

      await controller().open(demoRideId, initial: hailedInProgress());

      expect(state().ride!.revision, 5);
      expect(state().ride!.origin, RideOrigin.hailed);
    });

    test('réponse d\'une action sans origine : l\'origine connue est gardée', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite, origin: RideOrigin.dispatcher))
          ..answer = (RideAction _) => RideActionDone(
            demoRide(status: RideStatus.inProgress, revision: 4, origin: null),
          ),
      );

      await controller().start();

      expect(state().ride!.status, RideStatus.inProgress);
      expect(state().ride!.origin, RideOrigin.dispatcher);
    });

    test('une autre course reçue en direct n\'emprunte pas l\'origine de la course ouverte', () {
      final DriverRide other = demoRide(id: 'autre', origin: null);

      expect(other.keepingOriginOf(hailedInProgress()).origin, isNull);
    });

    test('course payée en local (asPaid) : l\'origine est gardée', () {
      expect(hailedInProgress().asPaid().origin, RideOrigin.hailed);
      expect(hailedInProgress().asPaid().status, RideStatus.paid);
    });

    test('règle unique : l\'origine connue prime sur le drapeau', () {
      expect(isHailedOrigin(RideOrigin.hailed), isTrue);
      expect(isHailedOrigin(RideOrigin.hailed, flag: true), isTrue);
      expect(isHailedOrigin(RideOrigin.app, flag: true), isFalse);
      expect(isHailedOrigin(RideOrigin.dispatcher, flag: true), isFalse);
      expect(isHailedOrigin(null, flag: true), isTrue);
      expect(isHailedOrigin(null), isFalse);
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
      expect(state().phase, RidePhase.ready);

      gateway.loadGate = null;
      gateway.ride = demoRide(status: RideStatus.onSite); // révision 3
      gate.complete();
      await reading;

      expect(state().phase, RidePhase.ready);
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

  group('échec de lecture pendant l’attente en file', () {
    Future<void> queueArrival() async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
    }

    test('503 : phase, course et suivi de la clé gardés, confirmation tardive appliquée', () async {
      await queueArrival();
      gateway.loadError = const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE', traceId: 'T-503');

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().ride!.status, RideStatus.accepted);
      expect(state().failure, RideFailure.refused);
      expect(state().traceId, 'T-503');

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('erreur inattendue : l’attente est gardée aussi', () async {
      await queueArrival();
      gateway.loadError = const UnexpectedRideResponse();

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().failure, RideFailure.unexpected);

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();
      expect(state().phase, RidePhase.ready);
    });

    test('« Actualiser » répété n’efface rien et ne réactive aucun bouton', () async {
      await queueArrival();
      gateway.loadError = const ApiProblem(status: 503);

      await controller().reload();
      await controller().reload();
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().ride, isNotNull);
      await controller().arrive();
      expect(gateway.performed, hasLength(1));
    });

    test('lecture réussie ensuite : l’indication d’échec se retire, l’attente reste', () async {
      await queueArrival();
      gateway.loadError = const ApiProblem(status: 503);
      await controller().reload();
      gateway.loadError = null;

      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().failure, isNull);
      expect(state().offline, isFalse);
    });

    test('refus tardif de la même clé après un échec de lecture : refus affiché', () async {
      await queueArrival();
      gateway.loadError = const ApiProblem(status: 503);
      await controller().reload();

      gateway.emit('k1', const RideActionRefused(RideFailure.invalidTransition));
      await settle();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.invalidTransition);
    });
  });

  group('reprise après un échec de lecture passager', () {
    test('503 puis lecture OK à même révision : écran normal, sans erreur, même course', () async {
      await openWith(FakeRideGateway());
      final DriverRide known = state().ride!;

      gateway.loadError = const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE', traceId: 'T-503');
      await controller().followReload();
      // La course connue reste à l'écran, sans bandeau « Hors réseau » (#642).
      expect(state().phase, RidePhase.ready);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);
      expect(state().ride, known);

      gateway.loadError = null;
      await controller().followReload();

      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
      expect(state().traceId, isNull);
      expect(state().offline, isFalse);
      expect(state().readFailed, isFalse);
      expect(state().ride, known);
    });

    test('refus définitif puis lecture OK à même révision : l\'écran d\'erreur se retire', () async {
      await openWith(FakeRideGateway());
      final DriverRide known = state().ride!;

      gateway.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND', traceId: 'T-404');
      await controller().reload();
      expect(state().phase, RidePhase.loadFailed);

      gateway.loadError = null;
      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
      expect(state().ride!.revision, known.revision);
    });

    test('503 puis lecture OK à même révision, action en attente : action gardée', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
      gateway.loadError = const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE', traceId: 'T-503');
      await controller().followReload();
      expect(state().phase, RidePhase.queued);

      gateway.loadError = null;
      await controller().followReload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().failure, isNull);
      expect(state().ride!.status, RideStatus.accepted);

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });
  });

  group('réouverture avec une action en file', () {
    PendingRideAction pendingArrive() =>
        const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');

    test('arrivée en file : phase « en file » avec sa clé, aucun bouton actif', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().ride!.status, RideStatus.accepted);

      // Aucune nouvelle action possible : pas de second envoi, donc pas de nouvelle clé.
      await controller().arrive();
      await controller().start();
      expect(gateway.performed, isEmpty);
    });

    test('départ en file sur une course sur place', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..pending = const PendingRideAction(action: RideAction.start, idempotencyKey: 'k2'),
      );

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.start);
      await controller().start();
      expect(gateway.performed, isEmpty);
    });

    test('résultat tardif de la clé retrouvée : appliqué', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('résultat d’une autre clé : ignoré', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.emit('autre', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('refus tardif de la clé retrouvée : refus affiché', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.emit('k1', const RideActionRefused(RideFailure.notActive));
      await settle();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.notActive);
    });

    test('course déjà sur place côté cœur : l’attente se termine et la clé n’est plus suivie', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite, revision: 4))..pending = pendingArrive(),
      );

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      gateway.emit('k1', const RideActionRefused(RideFailure.invalidTransition));
      await settle();
      expect(state().phase, RidePhase.ready);
    });

    test('lecture impossible à la réouverture : action gardée, « Actualiser » ne l’efface pas', () async {
      await openWith(
        FakeRideGateway()
          ..pending = pendingArrive()
          ..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );
      expect(state().phase, RidePhase.loadFailed);
      expect(state().action, RideAction.arrive);
      await controller().arrive();
      expect(gateway.performed, isEmpty);

      gateway.loadError = null;
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().ride!.status, RideStatus.accepted);
    });

    test('course pas encore lue : un résultat tardif qui la porte est appliqué', () async {
      await openWith(
        FakeRideGateway()
          ..pending = pendingArrive()
          ..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('course pas encore lue : un refus tardif déclenche une relecture', () async {
      await openWith(
        FakeRideGateway()
          ..pending = pendingArrive()
          ..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );
      gateway.loadError = null;
      gateway.ride = demoRide(status: RideStatus.cancelled, revision: 5);

      gateway.emit('k1', const RideActionRefused(RideFailure.notActive));
      await settle();

      expect(gateway.loaded, hasLength(2));
      expect(state().phase, RidePhase.closed);
    });

    test('clé disparue entre la lecture de la file et la course (même statut) : attente terminée', () async {
      await openWith(
        FakeRideGateway()
          ..pendingReads.addAll(<PendingRideAction?>[pendingArrive(), null]),
      );

      expect(state().phase, RidePhase.expired);
      expect(state().ride!.status, RideStatus.accepted);
      // Rien n'est affiché comme un succès, et la clé n'est plus suivie.
      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await settle();
      expect(state().phase, RidePhase.expired);

      // Le chauffeur reprend la main : une nouvelle action est possible.
      await controller().arrive();
      expect(gateway.performed, hasLength(1));
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('clé toujours en file : l’attente reste', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
    });

    test('« Actualiser » pendant l’attente, clé disparue : attente terminée', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());
      expect(state().phase, RidePhase.queued);

      gateway.pending = null;
      gateway.ride = demoRide(revision: 4);
      await controller().reload();

      expect(state().phase, RidePhase.expired);
      expect(state().action, RideAction.arrive);
      expect(state().offline, isFalse);
    });

    test('attente née hors réseau, clé disparue, lecture réussie : « Hors réseau » retiré', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
      expect(state().phase, RidePhase.queued);
      expect(state().offline, isTrue);

      gateway.pending = null;
      await controller().reload();

      // La lecture a réussi pour arriver là : le réseau est revenu.
      expect(state().phase, RidePhase.expired);
      expect(state().offline, isFalse);
      expect(state().failure, isNull);
    });

    test('503 avec référence puis échec illisible : la référence n’est pas gardée', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.loadError = const ApiProblem(status: 503, traceId: 'T-503');
      await controller().reload();
      expect(state().failure, RideFailure.refused);
      expect(state().traceId, 'T-503');

      gateway.loadError = StateError('illisible');
      await controller().reload();
      expect(state().phase, RidePhase.queued);
      expect(state().failure, RideFailure.unexpected);
      expect(state().traceId, isNull);
    });

    test('clé disparue et course avancée : réglée par la course, pas d’avertissement', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.pending = null;
      gateway.ride = demoRide(status: RideStatus.onSite, revision: 4);
      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('clé disparue mais lecture de la course impossible : attente gardée', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.pending = null;
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().offline, isTrue);
    });

    test('file illisible pendant « Actualiser » : attente gardée', () async {
      await openWith(FakeRideGateway()..pending = pendingArrive());

      gateway.pendingError = StateError('base fermée');
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
    });

    test('départ disparu de la file : attente terminée, « Démarrer la course » de nouveau possible', () async {
      await openWith(
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
          ..pending = const PendingRideAction(action: RideAction.start, idempotencyKey: 'k2'),
      );

      gateway.pending = null;
      await controller().reload();
      expect(state().phase, RidePhase.expired);

      await controller().start();
      expect(gateway.performed.single.$2, RideAction.start);
    });

    test('file illisible : ouverture normale', () async {
      await openWith(FakeRideGateway()..pendingError = StateError('base fermée'));

      expect(state().phase, RidePhase.ready);
    });

    test('aucune action en file : ouverture normale, boutons actifs', () async {
      await openWith(FakeRideGateway());

      expect(state().phase, RidePhase.ready);
      await controller().arrive();
      expect(gateway.performed, hasLength(1));
    });
  });

  group('course reçue en direct pendant l\'envoi d\'une action', () {
    /// « Je suis arrivé » en cours d'envoi (réponse retenue), [live] reçu en direct, puis la
    /// réponse du cœur est libérée.
    Future<void> sendWithLive(
      FakeRideGateway fake,
      DriverRide live,
    ) async {
      gateway = fake..gate = Completer<void>();
      container = rideContainer(gateway);
      await controller().open(demoRideId);
      final Future<void> sending = controller().arrive();
      await settle();
      expect(state().phase, RidePhase.sending);
      controller().onLiveRide(live);
      gateway.gate!.complete();
      await sending;
      await settle();
    }

    test('même statut, révision plus récente : phase « envoi » et action gardées, pas de second toucher', () async {
      gateway = FakeRideGateway()
        ..gate = Completer<void>()
        ..answer = (RideAction _) => RideActionDone(demoRide(status: RideStatus.onSite, revision: 5));
      container = rideContainer(gateway);
      await controller().open(demoRideId);
      final Future<void> sending = controller().arrive();
      await settle();

      controller().onLiveRide(demoRide(revision: 4));

      expect(state().phase, RidePhase.sending);
      expect(state().action, RideAction.arrive);
      expect(state().ride!.revision, 4);
      await controller().arrive();
      expect(gateway.performed, hasLength(1));

      gateway.gate!.complete();
      await sending;
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('statut avancé en direct, réponse perdue (en file) : l\'état reçu reste affiché', () async {
      await sendWithLive(
        FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'),
        demoRide(status: RideStatus.onSite, revision: 4),
      );

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().offline, isFalse);
    });

    test('statut avancé en direct, refus 409 : l\'état reçu reste affiché, sans refus par-dessus', () async {
      await sendWithLive(
        FakeRideGateway()
          ..answer = (RideAction _) => const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409'),
        demoRide(status: RideStatus.onSite, revision: 4),
      );

      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('annulation en direct, réponse inconnue ou exception : « annulée » reste affichée', () async {
      await sendWithLive(
        FakeRideGateway()..answer = (RideAction _) => const RideActionUnknown(),
        demoRide(status: RideStatus.cancelled, revision: 5),
      );
      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.cancelled);

      await sendWithLive(
        FakeRideGateway()..performError = StateError('interne'),
        demoRide(status: RideStatus.cancelled, revision: 5),
      );
      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.cancelled);
    });
  });

  group('réponse d\'un envoi dépassé par un état reçu en direct', () {
    // Premier envoi (« Je suis arrivé ») terminé par SUR_PLACE reçu en direct, second envoi
    // (« Démarrer la course »), puis la réponse tardive du premier pendant le second.
    final Map<String, RideActionResult> firstAnswers = <String, RideActionResult>{
      'acceptée': RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)),
      'en file': const RideActionQueued('k1'),
    };

    for (final MapEntry<String, RideActionResult> first in firstAnswers.entries) {
      Future<(_PerSendGateway, Future<void>)> secondSending() async {
        final _PerSendGateway fake = _PerSendGateway();
        gateway = fake;
        container = rideContainer(fake);
        await controller().open(demoRideId);
        unawaited(controller().arrive());
        await settle();
        controller().onLiveRide(demoRide(status: RideStatus.onSite, revision: 4));
        expect(state().phase, RidePhase.ready);
        final Future<void> second = controller().start();
        await settle();
        expect(state().phase, RidePhase.sending);
        expect(state().action, RideAction.start);

        fake.sends[0].complete(first.value);
        await settle();
        // La réponse du premier envoi ne touche ni la phase, ni l'action, ni l'échec.
        expect(state().phase, RidePhase.sending);
        expect(state().action, RideAction.start);
        expect(state().failure, isNull);
        return (fake, second);
      }

      test('première réponse ${first.key}, second envoi mis en file : sa clé est suivie, son résultat appliqué', () async {
        final (_PerSendGateway fake, Future<void> second) = await secondSending();

        fake.sends[1].complete(const RideActionQueued('k2'));
        await second;
        expect(state().phase, RidePhase.queued);
        expect(state().action, RideAction.start);

        fake.emit('k2', RideActionDone(demoRide(status: RideStatus.inProgress, revision: 5)));
        await settle();
        expect(state().phase, RidePhase.ready);
        expect(state().ride!.status, RideStatus.inProgress);
      });

      test('première réponse ${first.key}, second envoi refusé : le refus s\'affiche', () async {
        final (_PerSendGateway fake, Future<void> second) = await secondSending();

        fake.sends[1].complete(const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409'));
        await second;

        expect(state().phase, RidePhase.refused);
        expect(state().failure, RideFailure.invalidTransition);
      });
    }

    test('envoi terminé par le direct, sans second envoi : réponse acceptée fusionnée, état inchangé', () async {
      final _PerSendGateway fake = _PerSendGateway();
      gateway = fake;
      container = rideContainer(fake);
      await controller().open(demoRideId);
      final Future<void> first = controller().arrive();
      await settle();
      controller().onLiveRide(demoRide(status: RideStatus.onSite, revision: 4));

      fake.sends[0].complete(RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await first;

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().ride!.revision, 4);
    });
  });

  group('échec de lecture sur une course connue (#642)', () {
    final List<(String, Object, RideFailure?)> failures = <(String, Object, RideFailure?)>[
      ('5xx', const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE', traceId: 'T-503'), null),
      ('réponse illisible', const UnexpectedRideResponse(), null),
      ('erreur interne', StateError('panne'), null),
      ('401', const ApiProblem(status: 401), RideFailure.sessionRequired),
      ('403', const ApiProblem(status: 403, code: 'FORBIDDEN'), RideFailure.forbidden),
      ('404', const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND'), RideFailure.notFound),
    ];

    for (final (String label, Object error, RideFailure? definitive) in failures) {
      final String outcome = definitive == null ? 'la course reste' : 'l’erreur s’affiche';
      group(label, () {
        test('avec une annulation reçue en direct : $outcome', () async {
          await openWith(FakeRideGateway());
          controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
          expect(state().phase, RidePhase.closed);

          gateway.loadError = error;
          await controller().reload();

          if (definitive == null) {
            expect(state().phase, RidePhase.closed);
            expect(state().ride!.status, RideStatus.cancelled);
            expect(state().ride!.revision, 5);
            expect(state().offline, isFalse);
            expect(state().readFailed, isTrue);
            expect(state().failure, isNull);
          } else {
            expect(state().phase, RidePhase.loadFailed);
            expect(state().failure, definitive);
            expect(state().offline, isFalse);
            expect(state().readFailed, isFalse);
          }
        });

        test('avec une course connue sans statut reçu : $outcome', () async {
          await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite, revision: 4)));

          gateway.loadError = error;
          await controller().reload();

          if (definitive == null) {
            expect(state().phase, RidePhase.ready);
            expect(state().ride!.status, RideStatus.onSite);
            expect(state().ride!.revision, 4);
            expect(state().offline, isFalse);
            expect(state().readFailed, isTrue);
          } else {
            expect(state().phase, RidePhase.loadFailed);
            expect(state().failure, definitive);
          }
        });

        test('sans course connue : l’écran d’erreur', () async {
          await openWith(FakeRideGateway()..loadError = error);

          expect(state().phase, RidePhase.loadFailed);
          expect(state().ride, isNull);
          expect(state().failure, definitive ?? isNotNull);
        });

        test('course initiale annulée, lecture à l’ouverture en échec', () async {
          gateway = FakeRideGateway()..loadError = error;
          container = rideContainer(gateway);
          await controller().open(
            demoRideId,
            initial: demoRide(status: RideStatus.cancelled, revision: 5),
          );

          if (definitive == null) {
            expect(state().phase, RidePhase.closed);
            expect(state().ride!.status, RideStatus.cancelled);
            expect(state().offline, isFalse);
            expect(state().readFailed, isTrue);
          } else {
            expect(state().phase, RidePhase.loadFailed);
            expect(state().failure, definitive);
          }
        });

        if (definitive != null) {
          test('le suivi périodique ne relit plus, « Actualiser » relit', () async {
            await openWith(FakeRideGateway());
            gateway.loadError = error;
            await controller().reload();
            expect(gateway.loaded, hasLength(2));

            await controller().followReload();
            expect(gateway.loaded, hasLength(2));

            gateway.loadError = null;
            await controller().reload();
            expect(gateway.loaded, hasLength(3));
            expect(state().phase, RidePhase.ready);
          });
        }
      });
    }

    test('la lecture qui suit rend une course plus ancienne : l\'annulation reçue reste', () async {
      await openWith(FakeRideGateway());
      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      gateway.loadError = const ApiProblem(status: 503);
      await controller().reload();

      gateway.loadError = null;
      await controller().reload();

      expect(state().phase, RidePhase.closed);
      expect(state().ride!.revision, 5);
      expect(state().offline, isFalse);
    });

    test('annulation reçue pendant une lecture qui échoue en 5xx : elle reste', () async {
      gateway = FakeRideGateway()..loadGate = Completer<void>();
      container = rideContainer(gateway);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      gateway.loadError = const ApiProblem(status: 502);
      gateway.loadGate!.complete();
      await opening;

      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.cancelled);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);
    });

    test('changement de compte pendant la lecture en échec : rien n\'est affiché', () async {
      gateway = FakeRideGateway()..loadGate = Completer<void>();
      container = rideContainer(gateway);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      gateway.loadError = const ApiProblem(status: 503);
      container.invalidate(rideControllerProvider);
      container.read(rideControllerProvider);
      gateway.loadGate!.complete();
      await opening;

      expect(state().rideId, isNull);
      expect(state().ride, isNull);
      expect(state().phase, RidePhase.loading);
      expect(state().offline, isFalse);
      expect(state().failure, isNull);
    });
  });

  group('échec de lecture du cœur sur une course gardée : « Actualiser » et aucun bandeau (#642)', () {
    const ApiProblem fail = ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE');

    test('refus définitif puis message direct de même révision : le refus n\'est pas levé', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      await controller().reload();
      expect(state().phase, RidePhase.loadFailed);

      controller().onLiveRide(demoRide());

      expect(state().phase, RidePhase.loadFailed);
      expect(state().failure, RideFailure.notFound);
    });

    test('refus définitif puis lecture REST réussie de même révision : le refus est levé', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = const ApiProblem(status: 403, code: 'FORBIDDEN');
      await controller().reload();
      controller().onLiveRide(demoRide());
      expect(state().phase, RidePhase.loadFailed);

      gateway.loadError = null;
      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
    });

    test('5xx depuis « Vers le passager » : course gardée, readFailed, aucun bandeau ; lecture réussie : retour à la normale', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);

      gateway.loadError = null;
      await controller().reload();
      expect(state().phase, RidePhase.ready);
      expect(state().readFailed, isFalse);
      expect(state().offline, isFalse);
    });

    test('5xx puis absence de réponse : bandeau sans message, relecture à poursuivre', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = fail;
      await controller().reload();
      expect(state().readFailed, isTrue);
      expect(state().rereadPending, isTrue);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controller().reload();

      expect(state().phase, RidePhase.ready);
      expect(state().offline, isTrue);
      expect(state().readFailed, isFalse);
      expect(state().rereadPending, isTrue);

      gateway.loadError = null;
      await controller().reload();
      expect(state().offline, isFalse);
      expect(state().rereadPending, isFalse);
    });

    test('simple délai dépassé sans 5xx avant : relecture à poursuivre jusqu\'à une lecture réussie', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controller().reload();

      expect(state().offline, isTrue);
      expect(state().readFailed, isFalse);
      expect(state().rereadPending, isTrue);

      gateway.loadError = null;
      await controller().reload();
      expect(state().offline, isFalse);
      expect(state().rereadPending, isFalse);
    });

    test('5xx puis absence de réponse, puis refus définitif : plus de relecture à poursuivre', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = fail;
      await controller().reload();
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controller().reload();

      gateway.loadError = const ApiProblem(status: 403, code: 'FORBIDDEN');
      await controller().reload();

      expect(state().phase, RidePhase.loadFailed);
      expect(state().rereadPending, isFalse);
      expect(state().readFailed, isFalse);
    });

    test('absence de réponse pendant l\'attente Wave : la relecture Wave suffit, rien à poursuivre', () async {
      await openWith(FakeRideGateway(ride: waveCompleted(deadline: demoDeadline)));

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controller().reload();

      expect(state().offline, isTrue);
      expect(state().rereadPending, isFalse);
      controller().stopWave();
    });

    test('le suivi automatique ne relit pas tant qu\'une autre lecture est en cours', () async {
      await openWith(FakeRideGateway());
      gateway.loadGate = Completer<void>();
      final Future<void> explicit = controller().reload();
      await settle();
      final int loads = gateway.loaded.length;

      await controller().followReload();
      expect(gateway.loaded.length, loads);

      gateway.loadGate!.complete();
      await explicit;
      await controller().followReload();
      expect(gateway.loaded.length, loads + 1);
    });

    test('« Actualiser » reste possible pendant une autre lecture', () async {
      await openWith(FakeRideGateway());
      gateway.loadGate = Completer<void>();
      final Future<void> first = controller().reload();
      await settle();
      final Future<void> second = controller().reload();
      await settle();

      expect(gateway.loaded.length, 3);
      gateway.loadGate!.complete();
      await first;
      await second;
    });

    test('échec tardif d\'une lecture plus ancienne après une lecture plus récente réussie : rien n\'est effacé', () async {
      final _SeqGateway seq = _SeqGateway();
      gateway = seq;
      container = rideContainer(seq);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      seq.reads[0].complete(demoRide());
      await opening;
      expect(state().phase, RidePhase.ready);

      final Future<void> older = controller().reload();
      await settle();
      final Future<void> newer = controller().reload();
      await settle();
      seq.reads[2].complete(demoRide(status: RideStatus.onSite, revision: 4));
      await newer;
      seq.reads[1].completeError(const ApiProblem(status: 503));
      await older;

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().readFailed, isFalse);
      expect(state().rereadPending, isFalse);
      expect(state().offline, isFalse);
    });

    test('échec tardif d\'une lecture plus ancienne après une réussite : même règle pour l\'absence de réponse', () async {
      final _SeqGateway seq = _SeqGateway();
      gateway = seq;
      container = rideContainer(seq);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      seq.reads[0].complete(demoRide());
      await opening;

      final Future<void> older = controller().reload();
      await settle();
      final Future<void> newer = controller().reload();
      await settle();
      seq.reads[2].complete(demoRide());
      await newer;
      seq.reads[1].completeError(const NetworkUnavailable(NetworkFailure.timeout));
      await older;

      expect(state().offline, isFalse);
      expect(state().rereadPending, isFalse);
    });

    test('5xx depuis « Je suis arrivé » incertain : course gardée, phase gardée', () async {
      await openWith(FakeRideGateway()..performError = StateError('panne'));
      await controller().arrive();
      expect(state().phase, RidePhase.uncertain);

      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.uncertain);
      expect(state().ride, isNotNull);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);

      gateway.loadError = null;
      await controller().reload();
      expect(state().readFailed, isFalse);
    });

    test('5xx depuis un refus du cœur : le refus et sa raison restent', () async {
      await openWith(
        FakeRideGateway()..answer = (RideAction _) => const RideActionRefused(RideFailure.invalidTransition),
      );
      await controller().arrive();
      expect(state().phase, RidePhase.refused);

      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.invalidTransition);
      expect(state().offline, isFalse);
    });

    test('5xx depuis une action expirée : phase gardée, readFailed', () async {
      await openWith(
        FakeRideGateway()
          ..pendingReads.addAll(<PendingRideAction?>[
            const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1'),
            null,
          ]),
      );
      expect(state().phase, RidePhase.expired);

      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.expired);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);
    });

    test('5xx depuis « Course terminée » (espèces) : course gardée, readFailed, sans bandeau', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.completed, revision: 5, paymentMethod: OfferPaymentMethod.cash)));
      expect(state().phase, RidePhase.completed);

      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.completed);
      expect(state().offline, isFalse);
      expect(state().readFailed, isTrue);
    });

    test('5xx depuis « Course terminée » en attente Wave : rien ne change, la relecture Wave continue', () async {
      await openWith(FakeRideGateway(ride: waveCompleted(deadline: demoDeadline)));
      expect(state().waveStage, isNotNull);

      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, isNotNull);
      expect(state().offline, isFalse);
      expect(state().readFailed, isFalse);
      controller().stopWave();
    });

    test('5xx pendant l\'envoi ou la file : l\'attente reste, readFailed reste faux', () async {
      await openWith(FakeRideGateway()..answer = (RideAction _) => const RideActionQueued('k1'));
      await controller().arrive();
      gateway.loadError = fail;
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().readFailed, isFalse);
    });

    test('message direct plus récent : remplace la course, readFailed retombe', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = fail;
      await controller().reload();
      expect(state().readFailed, isTrue);

      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));

      expect(state().phase, RidePhase.closed);
      expect(state().readFailed, isFalse);
    });
  });

  group('course reçue en direct pendant la lecture de la file (#642)', () {
    const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
    const PendingRideAction pendingArrive =
        PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');

    /// Ouvre la course avec une action en file dont la lecture attend [gate], reçoit [live] en
    /// direct pendant cette attente, puis libère la lecture.
    Future<void> openWithLive(
      _GatedPendingGateway fake,
      Completer<void> gate,
      DriverRide live, {
      DriverRide? initial,
    }) async {
      gateway = fake;
      container = rideContainer(fake);
      final Future<void> opening = controller().open(demoRideId, initial: initial);
      await settle();
      controller().onLiveRide(live);
      gate.complete();
      await opening;
    }

    test('annulation reçue pendant la lecture, relecture REST en échec : « annulée » reste à l\'écran', () async {
      final Completer<void> gate = Completer<void>();
      await openWithLive(
        _GatedPendingGateway(gate)
          ..pending = pendingArrive
          ..loadError = offline,
        gate,
        demoRide(status: RideStatus.cancelled, revision: 5),
      );

      expect(state().ride!.status, RideStatus.cancelled);
      expect(state().ride!.revision, 5);
      expect(state().phase, RidePhase.closed);
      expect(state().offline, isTrue);
    });

    test('statut plus récent que la course initiale : le plus haut revision s\'affiche, lecture en échec', () async {
      final Completer<void> gate = Completer<void>();
      await openWithLive(
        _GatedPendingGateway(gate)
          ..pending = pendingArrive
          ..loadError = offline,
        gate,
        demoRide(status: RideStatus.onSite, revision: 4),
        initial: demoRide(revision: 3),
      );

      expect(state().ride!.status, RideStatus.onSite);
      expect(state().ride!.revision, 4);
      expect(state().phase, RidePhase.ready);
    });

    test('message plus ancien que la course initiale : ignoré', () async {
      final Completer<void> gate = Completer<void>();
      await openWithLive(
        _GatedPendingGateway(gate)
          ..pending = pendingArrive
          ..loadError = offline,
        gate,
        demoRide(revision: 2),
        initial: demoRide(status: RideStatus.onSite, revision: 4),
      );

      expect(state().ride!.status, RideStatus.onSite);
      expect(state().ride!.revision, 4);
    });

    test('même statut, révision plus récente : l\'action en file reste suivie par sa clé', () async {
      final Completer<void> gate = Completer<void>();
      await openWithLive(
        _GatedPendingGateway(gate)
          ..pending = pendingArrive
          ..loadError = offline,
        gate,
        demoRide(revision: 4),
      );

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.arrive);
      expect(state().ride!.revision, 4);

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 5)));
      await settle();
      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.onSite);
    });

    test('changement de course pendant la lecture : rien de l\'ancienne course n\'est affiché', () async {
      final Completer<void> gate = Completer<void>();
      final _GatedPendingGateway fake = _GatedPendingGateway(gate)
        ..pending = pendingArrive
        ..ride = demoRide(id: 'autre-course');
      gateway = fake;
      container = rideContainer(gateway);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      fake
        ..pendingGate = null
        ..pending = null;
      await controller().open('autre-course');
      gate.complete();
      await opening;

      expect(state().rideId, 'autre-course');
      expect(state().ride!.id, 'autre-course');
      expect(state().ride!.status, RideStatus.accepted);
      expect(gateway.loaded, <String>['autre-course']);
    });

    test('changement de compte pendant la lecture : état vide, aucune lecture', () async {
      final Completer<void> gate = Completer<void>();
      gateway = _GatedPendingGateway(gate)..pending = pendingArrive;
      container = rideContainer(gateway);
      final Future<void> opening = controller().open(demoRideId);
      await settle();
      controller().onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      container.invalidate(rideControllerProvider);
      container.read(rideControllerProvider);
      gate.complete();
      await opening;

      expect(state().rideId, isNull);
      expect(state().ride, isNull);
      expect(gateway.loaded, isEmpty);
    });
  });
}

/// Faux accès dont la lecture de la file attend [gate] (une seule fois) : la course peut
/// recevoir un message en direct pendant cette attente.
class _GatedPendingGateway extends FakeRideGateway {
  _GatedPendingGateway(this.pendingGate);

  Completer<void>? pendingGate;

  @override
  Future<PendingRideAction?> pendingAction(String rideId) async {
    final Completer<void>? held = pendingGate;
    if (held != null) await held.future;
    return super.pendingAction(rideId);
  }
}

/// Faux accès dont chaque lecture de la course attend sa propre réponse : [reads] garde une porte
/// par lecture, dans l'ordre.
class _SeqGateway extends FakeRideGateway {
  final List<Completer<DriverRide>> reads = <Completer<DriverRide>>[];

  @override
  Future<DriverRide> loadRide(String rideId) {
    loaded.add(rideId);
    final Completer<DriverRide> read = Completer<DriverRide>();
    reads.add(read);
    return read.future;
  }
}

/// Faux accès dont chaque envoi d'action attend sa propre réponse : [sends] garde une porte par
/// envoi, dans l'ordre.
class _PerSendGateway extends FakeRideGateway {
  final List<Completer<RideActionResult>> sends = <Completer<RideActionResult>>[];

  @override
  Future<RideActionResult> perform(
    String rideId,
    RideAction action, {
    required DateTime occurredAt,
  }) {
    performed.add((rideId, action, occurredAt));
    final Completer<RideActionResult> answer = Completer<RideActionResult>();
    sends.add(answer);
    return answer.future;
  }
}
