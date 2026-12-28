import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Paiement Wave après la course, côté téléphone du chauffeur (L1-PAY-02, partie
/// mobile chauffeur 1) : attente, paiement reçu, refus, abandon ou délai écoulé,
/// absence de réseau.
///
/// Les écrans de ces tests tournent en temps simulé (`testWidgets` et `pump`), sans
/// widget : la relecture régulière et l'échéance sont des `Timer`.
void main() {
  /// Intervalle de relecture des tests (valeur technique, pas le délai d'attente).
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

  /// Test sans widget : la relecture et l'échéance sont des minuteurs, arrêtés à la
  /// fin du test (un minuteur encore armé le ferait échouer).
  void waveTest(String name, Future<void> Function(WidgetTester tester) body) {
    testWidgets(name, (WidgetTester tester) async {
      await body(tester);
      controller().stopWave();
    });
  }

  group('étape du paiement Wave (waveStageOf)', () {
    test('en attente : aucun paiement lancé ou paiement en attente, avant l’échéance', () {
      expect(waveStageOf(waveCompleted(deadline: demoDeadline), demoNow), RideWaveStage.waiting);
      expect(
        waveStageOf(
          waveCompleted(paymentStatus: RidePaymentStatus.pending, deadline: demoDeadline),
          demoNow,
        ),
        RideWaveStage.waiting,
      );
    });

    test('sans échéance (délai jamais saisi) : l’attente n’est jamais « dépassée »', () {
      final DriverRide ride = waveCompleted();
      expect(waveStageOf(ride, demoNow), RideWaveStage.waiting);
      expect(waveStageOf(ride, demoNow.add(const Duration(days: 30))), RideWaveStage.waiting);
    });

    test('échéance atteinte : l’encaissement en espèces est proposé', () {
      final DriverRide ride = waveCompleted(deadline: demoDeadline);
      expect(
        waveStageOf(ride, demoDeadline.subtract(const Duration(seconds: 1))),
        RideWaveStage.waiting,
      );
      // Le cœur n'a rien refusé : « non reçu », jamais « refusé ».
      expect(waveStageOf(ride, demoDeadline), RideWaveStage.notReceived);
      expect(
        waveStageOf(ride, demoDeadline.add(const Duration(minutes: 1))),
        RideWaveStage.notReceived,
      );
      expect(
        waveStageOf(
          waveCompleted(paymentStatus: RidePaymentStatus.pending, deadline: demoDeadline),
          demoDeadline,
        ),
        RideWaveStage.notReceived,
      );
    });

    test('« refusé » est réservé au statut FAILED du cœur', () {
      expect(
        waveStageOf(
          waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline),
          demoNow,
        ),
        RideWaveStage.refused,
      );
    });

    test('abandonné ou session expirée : « abandonné »', () {
      for (final RidePaymentStatus status in <RidePaymentStatus>[
        RidePaymentStatus.cancelled,
        RidePaymentStatus.expired,
      ]) {
        expect(
          waveStageOf(waveCompleted(paymentStatus: status, deadline: demoDeadline), demoNow),
          RideWaveStage.abandoned,
          reason: status.wire,
        );
      }
    });

    test('le statut du cœur l’emporte sur l’échéance', () {
      expect(
        waveStageOf(
          waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline),
          demoDeadline.add(const Duration(minutes: 5)),
        ),
        RideWaveStage.refused,
      );
    });

    test('hors du paiement Wave d’une course terminée : aucune étape', () {
      expect(waveStageOf(wavePaid(), demoNow), isNull);
      expect(
        waveStageOf(
          demoRide(status: RideStatus.completed, paymentMethod: OfferPaymentMethod.cash),
          demoNow,
        ),
        isNull,
      );
      expect(
        waveStageOf(
          demoRide(status: RideStatus.completed, paymentMethod: OfferPaymentMethod.orangeMoney),
          demoNow,
        ),
        isNull,
      );
      expect(demoRide(status: RideStatus.completed, paymentMethod: null).paymentMethod, isNull);
      expect(
        waveStageOf(demoRide(status: RideStatus.completed, paymentMethod: null), demoNow),
        isNull,
      );
      expect(waveStageOf(demoRide(status: RideStatus.inProgress), demoNow), isNull);
      expect(
        waveStageOf(waveCompleted(paymentStatus: RidePaymentStatus.succeeded), demoNow),
        isNull,
      );
    });
  });

  group('attente du paiement Wave', () {
    waveTest('course TERMINEE en mode Wave : « en attente », avec le montant dû du cœur', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().ride!.amountDueXof, 500);
      expect(state().offline, isFalse);
    });

    waveTest('course TERMINEE en mode espèces : aucune attente Wave ni relecture régulière', (tester) async {
      await openWith(
        tester,
        demoRide(status: RideStatus.completed, revision: 5, paymentMethod: OfferPaymentMethod.cash),
      );

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, isNull);
      // Aucune relecture régulière hors du paiement Wave.
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('paiement confirmé par le cœur (PAYEE) : « payée », la relecture régulière s’arrête', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      expect(state().paidAfterWait, isFalse);

      gateway.ride = wavePaid();
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().ride!.status, RideStatus.paid);
      expect(state().waveStage, isNull);
      expect(state().paidAfterWait, isTrue);
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 4);
      expect(gateway.loaded, hasLength(loads));
    });

    waveTest('attente puis « Actualiser » : la course PAYEE est lue', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.ride = wavePaid();
      await controller().reload();

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
    });

    waveTest('paiement refusé : l’encaissement en espèces est proposé', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      );
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.refused);
    });

    waveTest('paiement abandonné puis nouvelle tentative avant l’échéance : retour à l’attente', (tester) async {
      await openWith(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.cancelled, deadline: demoDeadline, revision: 6),
      );
      expect(state().waveStage, RideWaveStage.abandoned);

      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.pending,
        deadline: demoDeadline,
        revision: 7,
      );
      await tester.pump(interval);

      expect(state().waveStage, RideWaveStage.waiting);
    });

    waveTest('délai écoulé (échéance du cœur) : l’encaissement en espèces est proposé sans relecture', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      expect(state().waveStage, RideWaveStage.waiting);

      // Le cœur sert la même course (même révision) : seul le temps change l'écran.
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().ride!.status, RideStatus.completed);
    });

    waveTest('sans échéance : l’attente dure tant que le cœur ne dit pas refusé ou abandonné', (tester) async {
      await openWith(tester, waveCompleted());

      now = demoNow.add(const Duration(days: 2));
      await tester.pump(const Duration(hours: 1));

      expect(state().waveStage, RideWaveStage.waiting);
    });

    waveTest('une lecture plus ancienne (révision inférieure) est ignorée', (tester) async {
      await openWith(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
      );

      // Une lecture dépassée (révision 5) ne ramène pas à l'attente.
      gateway.ride = waveCompleted(deadline: demoDeadline, revision: 5);
      await tester.pump(interval);

      expect(state().waveStage, RideWaveStage.refused);
    });
  });

  group('sans réseau pendant l’attente', () {
    waveTest('l’attente reste affichée, seul « Pas de réseau » est indiqué', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().ride!.amountDueXof, 500);
      expect(state().offline, isTrue);

      // Retour du réseau : l'indication se retire, la course est relue.
      gateway.loadError = null;
      await tester.pump(interval);
      expect(state().offline, isFalse);
      expect(state().waveStage, RideWaveStage.waiting);
    });

    waveTest('réseau revenu avec le paiement confirmé : « payée »', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await tester.pump(interval);
      expect(state().offline, isTrue);

      gateway
        ..loadError = null
        ..ride = wavePaid();
      await tester.pump(interval);

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
      expect(state().offline, isFalse);
    });

    waveTest('l’échéance atteinte sans réseau propose quand même l’encaissement en espèces', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));

      expect(state().waveStage, RideWaveStage.notReceived);
      expect(state().offline, isTrue);
    });

    waveTest('un refus du cœur pendant la relecture ne remplace pas l’écran', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.loadError = const ApiProblem(status: 503);
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().failure, isNull);
    });
  });

  group('échéance d’une autre course (issue #765)', () {
    testWidgets('minuteur posé pour la course A, course B affichée : l’écran de B ne change pas', (tester) async {
      const String otherRideId = 'b1111111-2222-4333-8444-555555555555';
      now = demoNow;
      gateway = FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));
      // Relecture très espacée : seule l'échéance se déclenche pendant le test.
      container = rideContainer(gateway, clock: () => now, waveInterval: const Duration(hours: 1));
      await controller().open(demoRideId);
      await tester.pump();

      // Aucun chemin public ne change de course sans arrêter les minuteurs : l'état est posé
      // à la main pour jouer le déclenchement tardif. L'échéance de B est dépassée au
      // déclenchement : sans la garde, son étape passerait à « non reçu ».
      final RideState other = RideState(
        rideId: otherRideId,
        phase: RidePhase.completed,
        ride: DriverRide(
          id: otherRideId,
          status: RideStatus.completed,
          amountDueXof: 500,
          paymentMethod: OfferPaymentMethod.wave,
          mobilePaymentDeadlineAt: demoDeadline,
          revision: 5,
        ),
        waveStage: RideWaveStage.waiting,
      );
      // ignore: invalid_use_of_protected_member, invalid_use_of_visible_for_testing_member
      controller().state = other;

      now = demoDeadline;
      await tester.pump(demoDeadline.difference(demoNow));

      expect(state(), same(other));
      controller().stopWave();
    });
  });

  group('relecture régulière', () {
    waveTest('une seule lecture à la fois : une lecture lente n’en déclenche pas une seconde', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      final int loads = gateway.loaded.length;
      gateway.loadGate = Completer<void>();

      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads + 1));

      gateway.loadGate!.complete();
      await tester.pump();
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 2));
    });

    waveTest('ouvrir une autre course arrête la relecture de la précédente', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.ride = demoRide(status: RideStatus.inProgress, revision: 4);
      await controller().open(demoRideId);
      await tester.pump();
      expect(state().phase, RidePhase.ready);

      final int loads = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(gateway.loaded, hasLength(loads));
    });
  });

  group('arrêts de la relecture', () {
    waveTest('sortie de l’écran de la course : plus aucune relecture, ni bascule à l’échéance', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      await tester.pump(interval);
      final int loads = gateway.loaded.length;

      controller().stopWave();
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 30));

      expect(gateway.loaded, hasLength(loads));
      expect(state().waveStage, RideWaveStage.waiting);
    });

    waveTest('une nouvelle ouverture de l’écran reprend la relecture', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      controller().stopWave();

      await controller().open(demoRideId);
      await tester.pump();
      final int loads = gateway.loaded.length;
      await tester.pump(interval);

      expect(gateway.loaded, hasLength(loads + 1));
    });

    waveTest('fin de session ou changement de compte : l’état est vidé et la relecture s’arrête', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
        (Ref ref) => ServiceScopeListener(ref),
      );
      final int loads = gateway.loaded.length;

      await container.read(listenerProvider).onSessionExpired();
      await tester.pump(interval * 3);

      expect(state().ride, isNull);
      expect(state().phase, RidePhase.loading);
      expect(gateway.loaded, hasLength(loads));

      await openWith(tester, waveCompleted(deadline: demoDeadline));
      await container.read(listenerProvider).onUserChanged();
      final int loadsAfter = gateway.loaded.length;
      await tester.pump(interval * 3);
      expect(state().ride, isNull);
      expect(gateway.loaded, hasLength(loadsAfter));
    });

    waveTest('arrière-plan : relecture suspendue ; au retour, la course est relue tout de suite', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      controller().suspendWave();
      final int loads = gateway.loaded.length;
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 30));
      expect(gateway.loaded, hasLength(loads));
      expect(state().waveStage, RideWaveStage.waiting);

      // Retour au premier plan : la course payée pendant l'absence est lue.
      gateway.ride = wavePaid();
      controller().resumeWave();
      await tester.pump();

      expect(gateway.loaded, hasLength(loads + 1));
      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
    });

    waveTest('retour au premier plan sans paiement reçu : la relecture et l’échéance reprennent', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      controller().suspendWave();
      now = demoDeadline;

      controller().resumeWave();
      await tester.pump();
      await tester.pump(interval);

      expect(state().waveStage, RideWaveStage.notReceived);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });

    for (final int status in <int>[401, 403, 404]) {
      waveTest('refus définitif $status : la relecture s’arrête et l’écran reste', (tester) async {
        await openWith(tester, waveCompleted(deadline: demoDeadline));

        gateway.loadError = ApiProblem(status: status);
        await tester.pump(interval);
        final int loads = gateway.loaded.length;
        await tester.pump(interval * 6);

        expect(gateway.loaded, hasLength(loads));
        expect(state().phase, RidePhase.completed);
        expect(state().waveStage, RideWaveStage.waiting);

        // « Actualiser » redonne sa chance.
        gateway.loadError = null;
        await controller().reload();
        final int reloaded = gateway.loaded.length;
        await tester.pump(interval);
        expect(gateway.loaded, hasLength(reloaded + 1));
      });
    }

    waveTest('refus tardif (403) de la course A après l’ouverture de B : la relecture de B continue', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      // La relecture de A part, puis reste en vol.
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      await tester.pump(interval);
      // B s'ouvre pendant ce temps : ses lectures ne sont plus retenues.
      gateway.loadGate = null;
      await controller().open('ride-b');
      await tester.pump();
      expect(state().rideId, 'ride-b');
      expect(state().waveStage, RideWaveStage.waiting);

      // Le refus de A arrive après l'ouverture de B.
      gateway.loadError = const ApiProblem(status: 403);
      gate.complete();
      await tester.pump();
      gateway.loadError = null;

      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
      expect(gateway.loaded.last, 'ride-b');
      // L'échéance de B s'applique aussi.
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));
      expect(state().waveStage, RideWaveStage.notReceived);
    });

    waveTest('une erreur passagère (503) ne l’arrête pas', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.loadError = const ApiProblem(status: 503);
      await tester.pump(interval);
      final int loads = gateway.loaded.length;
      await tester.pump(interval * 2);

      expect(gateway.loaded, hasLength(loads + 2));
    });

    waveTest('« refusé » : la relecture continue tant que l’écran est visible', (tester) async {
      await openWith(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
      );
      final int loads = gateway.loaded.length;

      await tester.pump(interval * 2);

      expect(gateway.loaded, hasLength(loads + 2));
    });
  });
}
