import 'dart:async';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Relectures automatiques de la course ouverte (issue #689) : elles attendent la fin d'un
/// `Retry-After` et s'arrêtent après un 401 ou un 403 ; « Actualiser » et les actions du
/// chauffeur ne sont jamais retardés.
void main() {
  const Duration interval = Duration(seconds: 5);
  const Duration wait = Duration(seconds: 30);
  const ApiProblem delayed = ApiProblem(status: 503, retryAfter: wait);

  late FakeRideGateway gateway;
  late ProviderContainer container;
  late DateTime now;

  RideController controller() => container.read(rideControllerProvider.notifier);
  RideState state() => container.read(rideControllerProvider);
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openWith(FakeRideGateway fake) async {
    now = demoNow;
    gateway = fake;
    container = rideContainer(fake, clock: () => now, waveInterval: interval);
    await controller().open(demoRideId);
  }

  group('relectures de la course (suivi, retour du réseau)', () {
    test('Retry-After : ni le suivi ni le retour du réseau ne relisent avant le terme, puis le suivi repart', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();
      expect(state().readFailed, isTrue);
      expect(state().rereadPending, isTrue);
      final int loads = gateway.loaded.length;

      await controller().followReload();
      await controller().autoReload();
      now = now.add(const Duration(seconds: 29));
      await controller().followReload();
      await controller().autoReload();
      expect(gateway.loaded, hasLength(loads), reason: 'le délai demandé est respecté');
      expect(state().rereadPending, isTrue, reason: 'la relecture reste due');

      gateway.loadError = null;
      now = now.add(const Duration(seconds: 2));
      await controller().followReload();

      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().rereadPending, isFalse);
      expect(state().readFailed, isFalse);
    });

    test('après le délai, le retour du réseau relit aussi', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      now = now.add(wait);
      await controller().autoReload();

      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().rereadPending, isFalse);
    });

    for (final Duration zero in <Duration>[Duration.zero, const Duration(seconds: -3)]) {
      test('délai nul ou négatif ($zero) : ignoré, la relecture suivante part, sans boucle', () async {
        await openWith(FakeRideGateway());
        gateway.loadError = ApiProblem(status: 503, retryAfter: zero);
        await controller().reload();
        final int loads = gateway.loaded.length;

        await controller().followReload();
        await controller().autoReload();

        // Une relecture par appel, jamais de relance toute seule.
        expect(gateway.loaded, hasLength(loads + 2));
        await settle();
        expect(gateway.loaded, hasLength(loads + 2));
      });
    }

    for (final int status in <int>[401, 403]) {
      test('$status : plus de relecture automatique, « Actualiser » la relance', () async {
        await openWith(FakeRideGateway());
        gateway.loadError = ApiProblem(status: status);
        await controller().reload();
        expect(state().phase, RidePhase.loadFailed);
        final int loads = gateway.loaded.length;

        gateway.loadError = null;
        await controller().followReload();
        await controller().autoReload();
        expect(gateway.loaded, hasLength(loads), reason: 'arrêt après un refus d\'accès');
        expect(state().rereadPending, isFalse, reason: 'rien ne la relancera seul');

        await controller().reload();

        expect(gateway.loaded, hasLength(loads + 1));
        expect(state().phase, RidePhase.ready);
        // Un nouveau départ : les relectures automatiques repartent.
        await controller().autoReload();
        expect(gateway.loaded, hasLength(loads + 2));
      });

      test('$status à l\'ouverture sans course connue : aucune relecture automatique', () async {
        await openWith(FakeRideGateway()..loadError = ApiProblem(status: status));
        expect(state().phase, RidePhase.loadFailed);
        final int loads = gateway.loaded.length;

        gateway.loadError = null;
        await controller().followReload();
        await controller().autoReload();
        expect(gateway.loaded, hasLength(loads));

        // Une nouvelle ouverture de l'écran lève l'arrêt.
        await controller().open(demoRideId);
        expect(state().phase, RidePhase.ready);
      });
    }

    test('sans course connue (lecture d\'ouverture en échec avec Retry-After) : relue après le délai', () async {
      await openWith(FakeRideGateway()..loadError = delayed);
      expect(state().phase, RidePhase.loadFailed);
      expect(state().rereadPending, isTrue, reason: 'le suivi de l\'hôte la relance');
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      await controller().followReload();
      await controller().autoReload();
      expect(gateway.loaded, hasLength(loads));

      now = now.add(wait);
      await controller().followReload();

      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().phase, RidePhase.ready);
      expect(state().rereadPending, isFalse);
    });

    test('« Actualiser » n\'est jamais retardé, et une lecture réussie efface le délai', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      await controller().reload();
      expect(gateway.loaded, hasLength(loads + 1));

      // Lecture réussie : le délai est oublié, le suivi relit tout de suite.
      await controller().followReload();
      expect(gateway.loaded, hasLength(loads + 2));
    });

    test('une action du chauffeur n\'est pas retardée par le délai', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();

      await controller().arrive();

      expect(gateway.performed, hasLength(1));
      expect(state().ride!.status, RideStatus.onSite);
      expect(state().phase, RidePhase.ready);
    });

    test('une action du chauffeur lève l\'arrêt sur 403, mais pas le Retry-After', () async {
      await openWith(FakeRideGateway(ride: demoRide(revision: 2)));
      gateway.loadError = const ApiProblem(status: 403);
      await controller().reload();
      // Un message direct plus récent rend l'écran prêt, l'arrêt reste.
      controller().onLiveRide(demoRide(revision: 3));
      expect(state().phase, RidePhase.ready);
      final int loads = gateway.loaded.length;
      gateway.loadError = null;
      await controller().autoReload();
      expect(gateway.loaded, hasLength(loads), reason: 'arrêt après un refus d\'accès');

      await controller().arrive();
      await controller().autoReload();
      expect(gateway.loaded, hasLength(loads + 1), reason: 'l\'action a levé l\'arrêt');

      // Un délai en cours n'est pas levé par une action.
      gateway.loadError = delayed;
      await controller().reload();
      final int delayedLoads = gateway.loaded.length;
      await controller().start();
      await controller().autoReload();
      expect(gateway.loaded, hasLength(delayedLoads));
    });

    test('horloge reculée pendant le délai : les relectures ne sont pas bloquées pour toujours', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      now = now.subtract(const Duration(hours: 1));
      await controller().followReload();

      expect(gateway.loaded, hasLength(loads + 1));
    });

    test('relecture sautée pendant le délai après un message direct : elle reste due', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();
      // Un message direct plus récent remplace l'état : l'indicateur est remis à zéro.
      controller().onLiveRide(demoRide(status: RideStatus.onSite, revision: 4));
      expect(state().rereadPending, isFalse);
      final int loads = gateway.loaded.length;

      await controller().autoReload();

      expect(gateway.loaded, hasLength(loads));
      expect(state().rereadPending, isTrue);
      gateway.loadError = null;
      now = now.add(wait);
      await controller().followReload();
      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().rereadPending, isFalse);
    });
  });

  group('une autre course n\'est pas retardée (course B)', () {
    test('le délai de la course A ne retarde pas la course B ouverte ensuite', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = delayed;
      await controller().reload();

      gateway.loadError = null;
      await controller().open('ride-b');
      final int loads = gateway.loaded.length;
      await controller().followReload();

      expect(gateway.loaded.last, 'ride-b');
      expect(gateway.loaded, hasLength(loads + 1));
    });

    test('le refus de la course A n\'arrête pas les relectures de la course B', () async {
      await openWith(FakeRideGateway());
      gateway.loadError = const ApiProblem(status: 403);
      await controller().reload();

      gateway.loadError = null;
      controller().begin(demoRide(id: 'ride-b'));
      final int loads = gateway.loaded.length;
      await controller().autoReload();

      expect(gateway.loaded, hasLength(loads + 1));
    });

    test('réponse de A arrivée après l\'ouverture de B : écartée', () async {
      await openWith(FakeRideGateway());
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      final Future<void> lateRead = controller().reload();
      await settle();

      gateway.loadGate = null;
      await controller().open('ride-b');
      gateway.loadError = delayed;
      gate.complete();
      await lateRead;
      gateway.loadError = null;
      final int loads = gateway.loaded.length;
      await controller().followReload();

      expect(gateway.loaded, hasLength(loads + 1), reason: 'le délai de A n\'est pas porté sur B');
    });

    test('réponse arrivée après une fin de session : écartée', () async {
      await openWith(FakeRideGateway());
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      final Future<void> lateRead = controller().reload();
      await settle();

      gateway.loadGate = null;
      container.invalidate(rideControllerProvider);
      await controller().open(demoRideId);
      gateway.loadError = const ApiProblem(status: 401, retryAfter: wait);
      gate.complete();
      await lateRead;
      gateway.loadError = null;
      final int loads = gateway.loaded.length;
      await controller().followReload();
      await controller().autoReload();

      expect(gateway.loaded, hasLength(loads + 2));
    });
  });

  group('paiement Wave', () {
    /// Test sans widget : la relecture et l'échéance sont des minuteurs, arrêtés à la fin.
    void waveTest(String name, Future<void> Function(WidgetTester tester) body) {
      testWidgets(name, (WidgetTester tester) async {
        await body(tester);
        controller().stopWave();
      });
    }

    Future<void> openWave(WidgetTester tester) async {
      await openWith(FakeRideGateway(ride: waveCompleted(deadline: demoDeadline)));
      await tester.pump();
    }

    waveTest('Retry-After : les battements sautent le délai, puis la relecture repart', (tester) async {
      await openWave(tester);
      gateway.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 12));
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      await tester.pump(interval * 2);
      expect(gateway.loaded, hasLength(loads), reason: 'le délai demandé est respecté');

      now = now.add(const Duration(seconds: 13));
      await tester.pump(interval);

      expect(gateway.loaded, hasLength(loads + 1));
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 2), reason: 'le rythme normal reprend');
    });

    waveTest('retour au premier plan pendant le délai : pas de relecture, la suivante part après', (tester) async {
      await openWave(tester);
      gateway.loadError = delayed;
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      gateway.loadError = null;
      controller().suspendWave();
      controller().resumeWave();
      await tester.pump();
      expect(gateway.loaded, hasLength(loads));

      now = now.add(wait);
      controller().suspendWave();
      controller().resumeWave();
      await tester.pump();
      expect(gateway.loaded, hasLength(loads + 1));
    });

    waveTest('délai nul : le rythme normal continue, sans boucle', (tester) async {
      await openWave(tester);
      gateway.loadError = const ApiProblem(status: 503, retryAfter: Duration.zero);
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      await tester.pump(interval * 3);

      expect(gateway.loaded, hasLength(loads + 3));
    });

    for (final int status in <int>[401, 403]) {
      waveTest('$status : ni le retour du réseau ni le suivi ne relisent, « Actualiser » oui', (tester) async {
        await openWave(tester);
        gateway.loadError = ApiProblem(status: status);
        await tester.pump(interval);
        final int loads = gateway.loaded.length;

        gateway.loadError = null;
        await controller().autoReload();
        await controller().followReload();
        controller().suspendWave();
        controller().resumeWave();
        await tester.pump(interval * 3);
        expect(gateway.loaded, hasLength(loads));

        await controller().reload();
        expect(gateway.loaded, hasLength(loads + 1));
      });
    }

    waveTest('paiement enregistré pendant le délai : « Course payée » tout de suite, plus de relecture', (tester) async {
      await openWave(tester);
      gateway.loadError = delayed;
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      controller().paymentRecorded(demoRideId);

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('le délai de la course A ne retarde pas la relecture Wave de la course B', (tester) async {
      await openWave(tester);
      gateway.loadError = delayed;
      await tester.pump(interval);

      gateway.loadError = null;
      await controller().open('ride-b');
      await tester.pump();
      final int loads = gateway.loaded.length;
      await tester.pump(interval);

      expect(gateway.loaded, hasLength(loads + 1));
      expect(gateway.loaded.last, 'ride-b');
    });
  });
}
