import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
import 'offer_fakes.dart';

/// Reprise de la course en cours après un redémarrage (L1-RID-04, contrat 3.23.0) : la course
/// désignée par `Shift.currentRideId` est relue par `getRide` APRÈS l'abonnement à son statut,
/// et passe avant toute proposition.
class _Resume extends OfferResumeRideId {
  _Resume(this.rideId);

  final String? rideId;

  @override
  String? build() => rideId;
}

/// Première lecture : attend [firstReadGate] puis échoue avec [firstError] ; les suivantes réussissent.
class _FailsOnceGateway extends rd.FakeRideGateway {
  _FailsOnceGateway({required super.ride, required this.firstReadGate, required this.firstError});

  final Completer<void> firstReadGate;
  final Object firstError;

  @override
  Future<DriverRide> loadRide(String rideId) async {
    loaded.add(rideId);
    if (loaded.length == 1) {
      await firstReadGate.future;
      throw firstError;
    }
    return ride;
  }
}

void main() {
  late rd.FakeRideGateway rides;

  OfferEnv envFor({String? resume = demoRideId, FakeOfferGateway? offers}) {
    return OfferEnv(
      gateway: offers ?? (FakeOfferGateway()..current = null),
      extraOverrides: <Override>[
        rideGatewayProvider.overrideWithValue(rides),
        offerResumeRideIdProvider.overrideWith(() => _Resume(resume)),
      ],
    );
  }

  setUp(() {
    rides = rd.FakeRideGateway(ride: rd.demoRide(id: demoRideId));
  });

  group('course en cours désignée par le service ouvert', () {
    for (final (RideStatus status, String label) in <(RideStatus, String)>[
      (RideStatus.accepted, 'ACCEPTEE'),
      (RideStatus.onSite, 'SUR_PLACE'),
      (RideStatus.inProgress, 'EN_COURSE'),
    ]) {
      test('$label : relue après l\'abonnement, ouverte sans lire de proposition', () async {
        rides.ride = rd.demoRide(id: demoRideId, status: status, revision: 7);
        final OfferEnv env = envFor();
        await env.start();

        // Avant l'abonnement du direct : aucune lecture, ni de la course ni d'une proposition.
        expect(rides.loaded, isEmpty);
        expect(env.gateway.loadCount, 0);
        expect(env.container.read(offerControllerProvider).phase, OfferPhase.loading);
        expect(env.controller.resumePending, isTrue);

        // L'abonnement est envoyé : la course est relue.
        env.controller.markResumeReady();
        await env.controller.catchUp();

        expect(rides.loaded, <String>[demoRideId]);
        expect(env.gateway.loadCount, 0);
        final OfferState state = env.container.read(offerControllerProvider);
        expect(state.phase, OfferPhase.accepted);
        expect(state.rideId, demoRideId);
        expect(env.controller.resumePending, isFalse);
        expect(env.container.read(offerResumeRideIdProvider), isNull);
      });
    }

    test('la reprise ne se rejoue pas une fois réglée', () async {
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();
      await env.controller.catchUp();

      expect(rides.loaded, <String>[demoRideId]);
    });
  });

  group('course relue transmise à l\'écran de la course', () {
    test('la course fusionnée est gardée avec sa revision ; un échec réseau de la seconde lecture ne l\'efface pas', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 7);
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      final DriverRide? resumed = env.controller.resumedRideFor(demoRideId);
      expect(resumed, isNotNull);
      expect(resumed!.revision, 7);
      expect(env.controller.resumedRideFor('autre'), isNull);

      // L'écran de la course s'ouvre avec cet état initial ; sa lecture échoue (coupure).
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final RideController ride = env.container.read(rideControllerProvider.notifier);
      await ride.open(demoRideId, initial: resumed);

      final RideState state = env.container.read(rideControllerProvider);
      expect(state.ride?.revision, 7);
      expect(state.ride?.status, RideStatus.onSite);
      expect(state.phase, RidePhase.ready);
      expect(state.offline, isTrue);
    });

    test('sans état initial, la même coupure laisse l\'écran en échec de lecture (contrôle)', () async {
      final OfferEnv env = envFor();
      await env.start();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await env.container.read(rideControllerProvider.notifier).open(demoRideId);

      expect(env.container.read(rideControllerProvider).ride, isNull);
      expect(env.container.read(rideControllerProvider).phase, RidePhase.loadFailed);
    });

    test('un message reçu pendant la relecture, plus récent, est la course transmise', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 3);
      final Completer<void> gate = Completer<void>();
      rides.loadGate = gate;
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      final Future<void> reading = env.controller.catchUp();
      await pumpEventQueue();
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 5));
      gate.complete();
      await reading;

      expect(env.controller.resumedRideFor(demoRideId)?.revision, 5);
      expect(env.controller.resumedRideFor(demoRideId)?.status, RideStatus.onSite);
    });

    test('message direct plus récent sans origine : la course transmise garde l\'origine lue', () async {
      rides.ride = rd.demoRide(
        id: demoRideId,
        status: RideStatus.inProgress,
        revision: 3,
        origin: RideOrigin.hailed,
      );
      final Completer<void> gate = Completer<void>();
      rides.loadGate = gate;
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      final Future<void> reading = env.controller.catchUp();
      await pumpEventQueue();
      env.controller.onLiveRide(
        rd.demoRide(id: demoRideId, status: RideStatus.inProgress, revision: 5, origin: null),
      );
      gate.complete();
      await reading;

      expect(env.controller.resumedRideFor(demoRideId)?.revision, 5);
      expect(env.controller.resumedRideFor(demoRideId)?.origin, RideOrigin.hailed);
    });
  });

  group('sans course en cours', () {
    test('champ absent ou null : chemin des propositions, course jamais lue', () async {
      final OfferEnv env = envFor(resume: null);
      await env.start();

      expect(env.gateway.loadCount, 1);
      expect(rides.loaded, isEmpty);
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.none);
      expect(env.controller.resumePending, isFalse);
    });

    test('markResumeReady sans reprise n\'a aucun effet', () async {
      final OfferEnv env = envFor(resume: null);
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      expect(rides.loaded, isEmpty);
    });
  });

  group('course qui n\'est plus à reprendre', () {
    for (final (RideStatus status, String label) in <(RideStatus, String)>[
      (RideStatus.completed, 'TERMINEE'),
      (RideStatus.paid, 'PAYEE'),
      (RideStatus.cancelled, 'ANNULEE'),
    ]) {
      test('$label : aucun écran de course, le chemin des propositions prend le relais', () async {
        rides.ride = rd.demoRide(id: demoRideId, status: status, revision: 8);
        final OfferEnv env = envFor();
        await env.start();
        env.controller.markResumeReady();
        await env.controller.catchUp();

        expect(rides.loaded, <String>[demoRideId]);
        expect(env.gateway.loadCount, 1);
        final OfferState state = env.container.read(offerControllerProvider);
        expect(state.phase, OfferPhase.none);
        expect(state.rideId, isNull);
        expect(env.controller.resumePending, isFalse);
      });
    }

    test('404 : rien à reprendre, chemin des propositions', () async {
      rides.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      expect(env.gateway.loadCount, 1);
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.none);
      expect(env.controller.resumePending, isFalse);
    });
  });

  group('relecture en échec', () {
    test('hors réseau : état honnête, aucune proposition lue, « Actualiser » reprend', () async {
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      OfferState state = env.container.read(offerControllerProvider);
      expect(state.phase, OfferPhase.loadFailed);
      expect(state.offline, isTrue);
      expect(state.rideId, isNull);
      expect(env.gateway.loadCount, 0);
      expect(env.controller.resumePending, isTrue);

      // Retour du réseau : la même reprise repart, sans inventer d'écran entre-temps.
      rides.loadError = null;
      await env.controller.reload();

      state = env.container.read(offerControllerProvider);
      expect(state.phase, OfferPhase.accepted);
      expect(state.rideId, demoRideId);
      expect(rides.loaded, <String>[demoRideId, demoRideId]);
      expect(env.gateway.loadCount, 0);
    });

    test('erreur du cœur : message du cœur, reprise gardée, relancée par le rattrapage', () async {
      rides.loadError = const ApiProblem(status: 500, traceId: 'trace-reprise');
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      final OfferState failed = env.container.read(offerControllerProvider);
      expect(failed.phase, OfferPhase.loadFailed);
      expect(failed.traceId, 'trace-reprise');
      expect(env.controller.resumePending, isTrue);

      rides.loadError = null;
      await env.controller.catchUp();

      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);
    });

    for (final (Object error, bool rereads, String label) in <(Object, bool, String)>[
      (const NetworkUnavailable(NetworkFailure.unreachable), true, 'hors réseau'),
      (const ApiProblem(status: 403, code: 'FORBIDDEN'), false, '403'),
      (const ApiProblem(status: 401, code: 'UNAUTHORIZED'), false, '401'),
    ]) {
      test(
        'rattrapage demandé pendant la lecture de reprise puis échec ($label) : '
        '${rereads ? 'la lecture différée part et la course est reprise' : 'aucune relecture ne part'}',
        () async {
          final Completer<void> gate = Completer<void>();
          final _FailsOnceGateway gateway = _FailsOnceGateway(
            ride: rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4),
            firstReadGate: gate,
            firstError: error,
          );
          rides = gateway;
          final OfferEnv env = envFor();
          await env.start();
          env.controller.markResumeReady();

          final Future<void> reading = env.controller.catchUp();
          await pumpEventQueue();
          expect(rides.loaded, <String>[demoRideId]);

          // Retour de CONNECTED pendant la lecture : le rattrapage est seulement différé.
          await env.controller.catchUp();
          expect(rides.loaded, <String>[demoRideId]);

          // La lecture échoue ; le réseau est revenu : la lecture différée part.
          gate.complete();
          await reading;
          await pumpEventQueue();

          if (rereads) {
            expect(rides.loaded, <String>[demoRideId, demoRideId]);
            final OfferState state = env.container.read(offerControllerProvider);
            expect(state.phase, OfferPhase.accepted);
            expect(state.rideId, demoRideId);
            expect(env.controller.resumePending, isFalse);
          } else {
            expect(rides.loaded, <String>[demoRideId]);
            expect(env.container.read(offerControllerProvider).phase, OfferPhase.loadFailed);
            expect(env.controller.resumePending, isTrue);
          }
        },
      );
    }

    test('réponse illisible : reprise gardée, rien n\'est affirmé', () async {
      rides.loadError = const UnexpectedRideResponse();
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();

      expect(env.container.read(offerControllerProvider).phase, OfferPhase.loadFailed);
      expect(env.controller.resumePending, isTrue);
      expect(env.gateway.loadCount, 0);
    });
  });

  group('messages de statut reçus pendant la relecture (fusion par revision)', () {
    Future<OfferState> readWhile(
      OfferEnv env,
      void Function(OfferController controller) during,
    ) async {
      final Completer<void> gate = Completer<void>();
      rides.loadGate = gate;
      await env.start();
      env.controller.markResumeReady();
      final Future<void> reading = env.controller.catchUp();
      await pumpEventQueue();
      expect(rides.loaded, <String>[demoRideId]);
      during(env.controller);
      gate.complete();
      await reading;
      return env.container.read(offerControllerProvider);
    }

    test('message plus récent que la lecture : il l\'emporte (course annulée : pas d\'écran)', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 3);
      final OfferEnv env = envFor();
      final OfferState state = await readWhile(env, (OfferController controller) {
        controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 4));
      });

      expect(state.phase, OfferPhase.none);
      expect(state.rideId, isNull);
    });

    test('message plus ancien que la lecture : ignoré', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 5);
      final OfferEnv env = envFor();
      final OfferState state = await readWhile(env, (OfferController controller) {
        controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 4));
      });

      expect(state.phase, OfferPhase.accepted);
      expect(state.rideId, demoRideId);
    });

    test('plusieurs messages : le plus récent est gardé, quel que soit l\'ordre d\'arrivée', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 3);
      final OfferEnv env = envFor();
      final OfferState state = await readWhile(env, (OfferController controller) {
        controller
          ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 6))
          ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4));
      });

      expect(state.phase, OfferPhase.none);
    });

    test('message d\'une autre course : ignoré', () async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 3);
      final OfferEnv env = envFor();
      final OfferState state = await readWhile(env, (OfferController controller) {
        controller.onLiveRide(
          rd.demoRide(id: 'autre-course', status: RideStatus.cancelled, revision: 9),
        );
      });

      expect(state.phase, OfferPhase.accepted);
    });

    test('après la reprise, un message va à l\'écran de la course ouvert, fusionné par revision', () async {
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();
      final RideController ride = env.container.read(rideControllerProvider.notifier);
      await ride.open(demoRideId);
      expect(env.container.read(rideControllerProvider).ride!.status, RideStatus.accepted);

      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4));
      expect(env.container.read(rideControllerProvider).ride!.status, RideStatus.onSite);

      // Révision inférieure : ignorée.
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 2));
      expect(env.container.read(rideControllerProvider).ride!.status, RideStatus.onSite);
    });
  });

  group('messages reçus après la reprise, avant la prise en charge par l\'écran de la course', () {
    Future<OfferEnv> resumed({int revision = 3, RideStatus status = RideStatus.accepted}) async {
      rides.ride = rd.demoRide(id: demoRideId, status: status, revision: revision);
      final OfferEnv env = envFor();
      await env.start();
      env.controller.markResumeReady();
      await env.controller.catchUp();
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);
      expect(env.controller.resumePending, isFalse);
      return env;
    }

    test('annulation reçue dans la fenêtre : gardée même si la relecture REST échoue (STOMP connecté)', () async {
      final OfferEnv env = await resumed();

      // L'écran n'est pas encore ouvert : le contrôleur de la course ne suit aucune course.
      expect(env.container.read(rideControllerProvider).rideId, isNull);
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      final DriverRide? initial = env.controller.resumedRideFor(demoRideId);
      expect(initial?.status, RideStatus.cancelled);
      expect(initial?.revision, 5);

      // L'écran s'ouvre avec cet état initial ; sa relecture échoue (coupure), le direct reste connecté.
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await env.container.read(rideControllerProvider.notifier).open(demoRideId, initial: initial);

      final RideState state = env.container.read(rideControllerProvider);
      expect(state.ride?.status, RideStatus.cancelled);
      expect(state.ride?.revision, 5);
      expect(state.phase, RidePhase.closed);
    });

    test('statut plus récent : fusionné dans l\'état initial, le plus récent l\'emporte', () async {
      final OfferEnv env = await resumed();

      env.controller
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.inProgress, revision: 6))
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4));

      expect(env.controller.resumedRideFor(demoRideId)?.status, RideStatus.inProgress);
      expect(env.controller.resumedRideFor(demoRideId)?.revision, 6);
    });

    test('révision plus ancienne ou égale : ignorée', () async {
      final OfferEnv env = await resumed(revision: 5, status: RideStatus.onSite);

      env.controller
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 4))
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      expect(env.controller.resumedRideFor(demoRideId)?.status, RideStatus.onSite);
      expect(env.controller.resumedRideFor(demoRideId)?.revision, 5);
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);
    });

    test('message d\'une autre course : ignoré', () async {
      final OfferEnv env = await resumed();

      env.controller.onLiveRide(
        rd.demoRide(id: 'autre-course', status: RideStatus.cancelled, revision: 9),
      );

      expect(env.controller.resumedRideFor(demoRideId)?.status, RideStatus.accepted);
      expect(env.controller.resumedRideFor(demoRideId)?.revision, 3);
      expect(env.controller.resumedRideFor('autre-course'), isNull);
      expect(env.container.read(rideControllerProvider).rideId, isNull);
    });

    test('dès que le contrôleur de la course a pris la main, les messages lui sont transmis', () async {
      final OfferEnv env = await resumed();
      await env.container
          .read(rideControllerProvider.notifier)
          .open(demoRideId, initial: env.controller.resumedRideFor(demoRideId));

      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4));

      expect(env.container.read(rideControllerProvider).ride?.status, RideStatus.onSite);
      // L'état initial gardé par la reprise n'a pas bougé.
      expect(env.controller.resumedRideFor(demoRideId)?.revision, 3);
    });

    test('changement de compte : l\'état initial et les messages gardés sont purgés', () async {
      final OfferEnv env = await resumed();
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));
      expect(env.controller.resumedRideFor(demoRideId), isNotNull);

      env.container.invalidate(offerControllerProvider);
      await pumpEventQueue();

      expect(env.controller.resumedRideFor(demoRideId), isNull);
      expect(env.controller.resumePending, isFalse);
      // Un message tardif de l'ancien compte n'est plus retenu : il va au contrôleur de la course,
      // qui l'écarte faute de course ouverte.
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 9));
      expect(env.controller.resumedRideFor(demoRideId), isNull);
      expect(env.container.read(rideControllerProvider).ride, isNull);
    });
  });

  group('messages reçus entre l\'attribution et l\'ouverture de l\'écran de la course (#642)', () {
    Future<OfferEnv> assigned({int revision = 3}) async {
      final OfferEnv env = envFor(resume: null);
      await env.start();
      env.controller.onLiveAssigned(demoRideId, revision);
      expect(env.container.read(offerControllerProvider).phase, OfferPhase.accepted);
      expect(env.container.read(rideControllerProvider).rideId, isNull);
      expect(env.controller.resumedRideFor(demoRideId), isNull);
      return env;
    }

    test('annulation reçue dans la fenêtre : gardée, et affichée si la relecture REST échoue en 5xx', () async {
      final OfferEnv env = await assigned();

      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      final DriverRide? initial = env.controller.resumedRideFor(demoRideId);
      expect(initial?.status, RideStatus.cancelled);
      expect(initial?.revision, 5);

      rides.loadError = const ApiProblem(status: 503);
      await env.container.read(rideControllerProvider.notifier).open(demoRideId, initial: initial);

      final RideState state = env.container.read(rideControllerProvider);
      expect(state.phase, RidePhase.closed);
      expect(state.ride?.status, RideStatus.cancelled);
      expect(state.ride?.revision, 5);
    });

    test('même annulation, relecture REST refusée (404) : l\'erreur s\'affiche, rien de la course', () async {
      final OfferEnv env = await assigned();
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      rides.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      await env.container
          .read(rideControllerProvider.notifier)
          .open(demoRideId, initial: env.controller.resumedRideFor(demoRideId));

      final RideState state = env.container.read(rideControllerProvider);
      expect(state.phase, RidePhase.loadFailed);
      expect(state.failure, RideFailure.notFound);
    });

    test('plus récent l\'emporte, plus ancien ou égal est ignoré', () async {
      final OfferEnv env = await assigned();

      env.controller
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 5))
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 4))
        ..onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      expect(env.controller.resumedRideFor(demoRideId)?.status, RideStatus.onSite);
      expect(env.controller.resumedRideFor(demoRideId)?.revision, 5);
    });

    test('message d\'une autre course : ignoré', () async {
      final OfferEnv env = await assigned();

      env.controller.onLiveRide(rd.demoRide(id: 'autre-course', status: RideStatus.cancelled, revision: 9));

      expect(env.controller.resumedRideFor(demoRideId), isNull);
      expect(env.controller.resumedRideFor('autre-course'), isNull);
      expect(env.container.read(rideControllerProvider).ride, isNull);
    });

    test('sans course à l\'écran (Disponible) : rien n\'est gardé', () async {
      final OfferEnv env = envFor(resume: null);
      await env.start();

      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      expect(env.controller.resumedRideFor(demoRideId), isNull);
      expect(env.container.read(rideControllerProvider).ride, isNull);
    });

    test('dès que le contrôleur de la course a pris la main, les messages lui sont transmis', () async {
      final OfferEnv env = await assigned();
      await env.container.read(rideControllerProvider.notifier).open(demoRideId);

      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));

      expect(env.container.read(rideControllerProvider).ride?.status, RideStatus.cancelled);
      expect(env.controller.resumedRideFor(demoRideId), isNull);
    });

    test('changement de compte : le message gardé est purgé', () async {
      final OfferEnv env = await assigned();
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5));
      expect(env.controller.resumedRideFor(demoRideId), isNotNull);

      env.container.invalidate(offerControllerProvider);
      await pumpEventQueue();

      expect(env.controller.resumedRideFor(demoRideId), isNull);
      env.controller.onLiveRide(rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 9));
      expect(env.controller.resumedRideFor(demoRideId), isNull);
      expect(env.container.read(rideControllerProvider).ride, isNull);
    });
  });
}
