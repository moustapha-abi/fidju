import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart' show OfferPaymentMethod;
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Relecture du paiement Wave arrêtée par un refus du cœur (L1-PAY-02, issue #694) : l'état
/// le dit, « Actualiser » la reprend, et son échec ne fait jamais perdre l'encaissement.
void main() {
  const Duration interval = Duration(seconds: 5);

  late FakeRideGateway gateway;
  late ProviderContainer container;
  late DateTime now;

  RideController controller() => container.read(rideControllerProvider.notifier);
  RideState state() => container.read(rideControllerProvider);

  Future<void> openWith(WidgetTester tester, DriverRide ride) async {
    now = demoNow;
    gateway = FakeRideGateway(ride: ride);
    container = rideContainer(gateway, clock: () => now, waveInterval: interval);
    await controller().open(demoRideId);
    await tester.pump();
  }

  /// Ouvre une course Wave puis fait refuser la relecture automatique par [status].
  Future<void> stopWith(WidgetTester tester, int status, {DriverRide? ride}) async {
    await openWith(tester, ride ?? waveCompleted(deadline: demoDeadline));
    gateway.loadError = ApiProblem(status: status);
    await tester.pump(interval);
    expect(state().waveReadStopped, isTrue, reason: 'refus $status');
  }

  void waveTest(String name, Future<void> Function(WidgetTester tester) body) {
    testWidgets(name, (WidgetTester tester) async {
      await body(tester);
      controller().stopWave();
    });
  }

  group('la relecture s’arrête et l’état le dit', () {
    for (final int status in <int>[401, 403, 404]) {
      waveTest('refus $status : waveReadStopped, course et étape gardées, plus de relecture', (tester) async {
        await stopWith(tester, status);
        final int loads = gateway.loaded.length;

        await tester.pump(interval * 6);

        expect(gateway.loaded, hasLength(loads));
        expect(state().phase, RidePhase.completed);
        expect(state().waveStage, RideWaveStage.waiting);
        expect(state().ride!.amountDueXof, 500);
        expect(state().offline, isFalse);
      });
    }

    for (final (String, RidePaymentStatus?, DateTime, RideWaveStage) stage in <(String, RidePaymentStatus?, DateTime, RideWaveStage)>[
      ('refusé', RidePaymentStatus.failed, demoDeadline, RideWaveStage.refused),
      ('abandonné', RidePaymentStatus.cancelled, demoDeadline, RideWaveStage.abandoned),
      // Échéance déjà passée à l'ouverture : le cœur n'a rien refusé.
      ('non reçu', null, DateTime.utc(2026, 12, 5, 10, 0), RideWaveStage.notReceived),
    ]) {
      waveTest('étape « ${stage.$1} » : le refus 404 arrête aussi la relecture', (tester) async {
        await stopWith(
          tester,
          404,
          ride: waveCompleted(paymentStatus: stage.$2, deadline: stage.$3),
        );

        // L'étape reste celle du cœur ; seul le message s'ajoute.
        expect(state().waveStage, stage.$4);
        expect(state().phase, RidePhase.completed);
        final int loads = gateway.loaded.length;
        await tester.pump(interval * 4);
        expect(gateway.loaded, hasLength(loads));
      });
    }

    waveTest('hors étape Wave (course en cours) : un 404 affiche toujours l’erreur de lecture', (tester) async {
      await openWith(tester, demoRide());
      gateway.loadError = const ApiProblem(status: 404);
      await controller().reload();

      expect(state().waveReadStopped, isFalse);
      expect(state().phase, RidePhase.loadFailed);
    });
  });

  group('suivi REST de l’hôte et cause de l’arrêt', () {
    for (final int status in <int>[401, 403, 404]) {
      waveTest('$status à l’étape Wave : le suivi périodique ne relit pas, « Actualiser » réussi le relance', (tester) async {
        await stopWith(tester, status);
        final int loads = gateway.loaded.length;
        gateway.loadError = null;

        await controller().followReload();
        await controller().followReload();
        expect(gateway.loaded, hasLength(loads), reason: 'arrêt $status');

        await controller().reload();
        expect(gateway.loaded, hasLength(loads + 1));
        await controller().followReload();
        expect(gateway.loaded, hasLength(loads + 2), reason: 'le suivi repart');
      });
    }

    waveTest('404 : une relecture automatique d’un événement relit encore (comme hors étape Wave) et lève l’arrêt', (tester) async {
      await stopWith(tester, 404);
      final int loads = gateway.loaded.length;
      gateway.loadError = null;
      await controller().autoReload();
      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().waveReadStopped, isFalse);
    });

    final Map<int, RideFailure> causes = <int, RideFailure>{
      401: RideFailure.sessionRequired,
      403: RideFailure.forbidden,
      404: RideFailure.notFound,
    };
    for (final MapEntry<int, RideFailure> cause in causes.entries) {
      waveTest('${cause.key} de la relecture automatique : la cause est gardée (${cause.value.name})', (tester) async {
        await stopWith(tester, cause.key);

        expect(state().waveStopCause, cause.value);
      });
      waveTest('${cause.key} de « Actualiser » : la cause suit le dernier refus', (tester) async {
        await stopWith(tester, 404);
        gateway.loadError = ApiProblem(status: cause.key);

        await controller().reload();

        expect(state().waveStopCause, cause.value);
        expect(state().phase, RidePhase.completed);
      });
    }

    waveTest('« Actualiser » en échec réseau ou 5xx : la cause dit cette réponse, sans autre message', (tester) async {
      await stopWith(tester, 403);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().reload();
      expect(state().waveStopCause, RideFailure.network);

      gateway.loadError = const ApiProblem(status: 503);
      await controller().reload();
      expect(state().waveStopCause, RideFailure.unexpected);

      gateway.loadError = const FormatException('illisible');
      await controller().reload();
      expect(state().waveStopCause, RideFailure.unexpected);
      expect(state().waveReadStopped, isTrue);
    });

    waveTest('la cause survit à un message direct et disparaît à la lecture réussie', (tester) async {
      await stopWith(tester, 403);

      controller().onLiveRide(
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
      );
      expect(state().waveStopCause, RideFailure.forbidden);

      gateway.loadError = null;
      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      );
      await controller().reload();
      expect(state().waveStopCause, isNull);
    });
  });

  group('« Actualiser » réussi', () {
    waveTest('même révision : message retiré, relecture automatique reprise', (tester) async {
      await stopWith(tester, 404);

      gateway.loadError = null;
      await controller().reload();

      expect(state().waveReadStopped, isFalse);
      expect(state().waveStage, RideWaveStage.waiting);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });

    waveTest('après un 401 : la lecture manuelle réussie lève aussi l’arrêt', (tester) async {
      await stopWith(tester, 401);

      gateway.loadError = null;
      await controller().reload();

      expect(state().waveReadStopped, isFalse);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });

    waveTest('paiement arrivé : « Course payée », plus de relecture', (tester) async {
      await stopWith(tester, 403);

      gateway.loadError = null;
      gateway.ride = wavePaid();
      await controller().reload();

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
      expect(state().waveReadStopped, isFalse);
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('le cœur a refusé le paiement entre-temps : l’étape change, le message disparaît', (tester) async {
      await stopWith(tester, 404);

      gateway.loadError = null;
      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      );
      await controller().reload();

      expect(state().waveStage, RideWaveStage.refused);
      expect(state().waveReadStopped, isFalse);
    });
  });

  group('« Actualiser » qui échoue', () {
    final Map<String, Object> failures = <String, Object>{
      'réseau': const NetworkUnavailable(NetworkFailure.unreachable),
      '401': const ApiProblem(status: 401),
      '403': const ApiProblem(status: 403),
      '404': const ApiProblem(status: 404),
      '5xx': const ApiProblem(status: 503),
      'réponse illisible': const FormatException('illisible'),
    };
    for (final MapEntry<String, Object> failure in failures.entries) {
      waveTest('${failure.key} : course, montant, étape et message restent, aucune relecture', (tester) async {
        await stopWith(tester, 404);

        gateway.loadError = failure.value;
        await controller().reload();

        expect(state().phase, RidePhase.completed);
        expect(state().ride!.id, demoRideId);
        expect(state().ride!.amountDueXof, 500);
        expect(state().waveStage, RideWaveStage.waiting);
        expect(state().waveReadStopped, isTrue);
        final int loads = gateway.loaded.length;
        await tester.pump(interval * 4);
        expect(gateway.loaded, hasLength(loads), reason: 'la relecture reste arrêtée');
      });
    }

    waveTest('un échec suivi d’un succès reprend la relecture', (tester) async {
      await stopWith(tester, 404);
      gateway.loadError = const ApiProblem(status: 503);
      await controller().reload();
      expect(state().waveReadStopped, isTrue);

      gateway.loadError = null;
      await controller().reload();

      expect(state().waveReadStopped, isFalse);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });

    waveTest('une relecture automatique (retour du réseau) qui échoue ne reprend pas la relecture', (tester) async {
      await stopWith(tester, 404);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().autoReload();

      expect(state().waveReadStopped, isTrue);
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('une relecture automatique réussie reprend la relecture et retire le message', (tester) async {
      await stopWith(tester, 404);

      gateway.loadError = null;
      await controller().autoReload();

      expect(state().waveReadStopped, isFalse);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });
  });

  group('le geste manuel', () {
    waveTest('n’est jamais retardé par Retry-After', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      gateway.loadError = const ApiProblem(status: 404, retryAfter: Duration(minutes: 10));
      await tester.pump(interval);
      expect(state().waveReadStopped, isTrue);
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      await controller().reload();

      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().waveReadStopped, isFalse);
    });

    waveTest('un double toucher ne lance qu’une lecture', (tester) async {
      await stopWith(tester, 404);
      final int loads = gateway.loaded.length;
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      gateway.loadError = null;

      final Future<void> first = controller().reload();
      final Future<void> second = controller().reload();
      await tester.pump();
      expect(gateway.loaded, hasLength(loads + 1));

      gate.complete();
      await Future.wait(<Future<void>>[first, second]);
      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().waveReadStopped, isFalse);

      // La lecture terminée, un nouveau toucher relit.
      gateway.loadGate = null;
      await controller().reload();
      expect(gateway.loaded, hasLength(loads + 2));
    });
  });

  group('échéance pendant la relecture arrêtée (issue #760)', () {
    /// Délai entre l'ouverture de la course ([demoNow]) et son échéance ([demoDeadline]).
    final Duration wait = demoDeadline.difference(demoNow);
    const Duration second = Duration(seconds: 1);

    final Map<int, RideFailure> causes = <int, RideFailure>{
      401: RideFailure.sessionRequired,
      403: RideFailure.forbidden,
      404: RideFailure.notFound,
    };
    for (final MapEntry<int, RideFailure> cause in causes.entries) {
      waveTest('${cause.key} : « non reçu » à l’échéance, message gardé, aucune lecture', (tester) async {
        await stopWith(tester, cause.key);
        final int loads = gateway.loaded.length;

        await tester.pump(wait - interval - second);
        expect(state().waveStage, RideWaveStage.waiting);

        now = demoDeadline;
        await tester.pump(second);

        expect(state().waveStage, RideWaveStage.notReceived);
        expect(state().waveStopCause, cause.value);
        expect(state().phase, RidePhase.completed);
        expect(state().ride!.amountDueXof, 500);

        await tester.pump(interval * 6);
        expect(gateway.loaded, hasLength(loads), reason: 'aucune relecture après le refus');
      });
    }

    waveTest('refus lu par « Actualiser » : l’échéance reste suivie', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      gateway.loadError = const ApiProblem(status: 403);
      await controller().reload();
      expect(state().waveStopCause, RideFailure.forbidden);
      final int loads = gateway.loaded.length;

      now = demoDeadline;
      await tester.pump(wait);

      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().waveStopCause, RideFailure.forbidden);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('course reçue en direct pendant l’arrêt : l’échéance reste suivie, sans relecture', (tester) async {
      await stopWith(tester, 404);
      final int loads = gateway.loaded.length;
      controller().onLiveRide(waveCompleted(deadline: demoDeadline, revision: 6));

      now = demoDeadline;
      await tester.pump(wait);

      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().waveStopCause, RideFailure.notFound);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('arrière-plan pendant l’échéance : « non reçu » au retour, sans lecture', (tester) async {
      await stopWith(tester, 404);
      final int loads = gateway.loaded.length;

      controller().suspendWave();
      now = demoDeadline.add(const Duration(minutes: 1));
      await tester.pump(wait);
      expect(state().waveStage, RideWaveStage.waiting, reason: 'minuteur suspendu');

      controller().resumeWave();
      await tester.pump(Duration.zero);

      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().waveStopCause, RideFailure.notFound);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('écran fermé : l’échéance ne change plus rien', (tester) async {
      await stopWith(tester, 404);

      controller().stopWave();
      now = demoDeadline;
      await tester.pump(wait);

      expect(state().waveStage, RideWaveStage.waiting);
    });

    waveTest('sans échéance : l’attente reste', (tester) async {
      await stopWith(tester, 404, ride: waveCompleted());
      final int loads = gateway.loaded.length;

      now = demoNow.add(const Duration(days: 1));
      await tester.pump(const Duration(days: 1));

      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().waveReadStopped, isTrue);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('refus tardif de A après l’ouverture de B : seule l’échéance de B compte', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      await tester.pump(interval);
      gateway.loadGate = null;
      final DateTime deadlineB = demoDeadline.add(const Duration(minutes: 10));
      gateway.ride = DriverRide(
        id: 'ride-b',
        status: RideStatus.completed,
        amountDueXof: 500,
        paymentMethod: OfferPaymentMethod.wave,
        mobilePaymentDeadlineAt: deadlineB,
        revision: 5,
      );
      await controller().open('ride-b');
      await tester.pump();

      gateway.loadError = const ApiProblem(status: 404);
      gate.complete();
      await tester.pump();
      gateway.loadError = null;

      // Échéance de A : B attend toujours.
      now = demoDeadline;
      await tester.pump(wait);
      expect(state().rideId, 'ride-b');
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().waveReadStopped, isFalse);

      now = deadlineB;
      await tester.pump(const Duration(minutes: 10));
      expect(state().waveStage, RideWaveStage.notReceived);
    });
  });

  group('remises à zéro', () {
    waveTest('autre course ouverte : le message de la course précédente disparaît', (tester) async {
      await stopWith(tester, 404);

      gateway.loadError = null;
      await controller().open('ride-b');
      await tester.pump();

      expect(state().rideId, 'ride-b');
      expect(state().waveReadStopped, isFalse);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1), reason: 'la relecture de B tourne');
    });

    waveTest('refus tardif de la course A pendant la lecture de B : B n’est pas marquée', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      await tester.pump(interval);
      gateway.loadGate = null;
      await controller().open('ride-b');
      await tester.pump();

      gateway.loadError = const ApiProblem(status: 404);
      gate.complete();
      await tester.pump();
      gateway.loadError = null;

      expect(state().waveReadStopped, isFalse);
    });

    waveTest('fin de session : état vidé', (tester) async {
      await stopWith(tester, 401);

      container.invalidate(rideControllerProvider);
      await tester.pump(interval * 3);

      expect(state().waveReadStopped, isFalse);
      expect(state().ride, isNull);
    });

    waveTest('course reçue en direct, plus récente, encore à l’étape Wave : le message reste', (tester) async {
      await stopWith(tester, 404);

      controller().onLiveRide(
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
      );

      expect(state().waveStage, RideWaveStage.refused);
      expect(state().waveReadStopped, isTrue);
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads), reason: 'un message direct ne lève pas le refus');
    });

    waveTest('course reçue en direct `PAYEE` : « Course payée », message retiré', (tester) async {
      await stopWith(tester, 404);

      controller().onLiveRide(wavePaid());

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
      expect(state().waveReadStopped, isFalse);
    });

    waveTest('paiement en espèces enregistré : plus de message', (tester) async {
      await stopWith(tester, 404);

      controller().paymentRecorded(demoRideId);

      expect(state().ride!.status, RideStatus.paid);
      expect(state().waveReadStopped, isFalse);
    });

    waveTest('arrière-plan puis premier plan sans lecture réussie : le message reste, aucune lecture', (tester) async {
      await stopWith(tester, 404);
      final int loads = gateway.loaded.length;

      controller().suspendWave();
      controller().resumeWave();
      await tester.pump(interval * 3);

      expect(state().waveReadStopped, isTrue);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('l’échéance atteinte, une lecture réussie donne « non reçu » sans message', (tester) async {
      await stopWith(tester, 404);

      now = demoDeadline.add(const Duration(minutes: 1));
      gateway.loadError = null;
      gateway.ride = waveCompleted(deadline: demoDeadline, revision: 6);
      await controller().reload();

      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().waveReadStopped, isFalse);
    });
  });
}
