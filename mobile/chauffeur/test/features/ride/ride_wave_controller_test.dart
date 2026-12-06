import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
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
      expect(waveStageOf(ride, demoDeadline), RideWaveStage.failed);
      expect(waveStageOf(ride, demoDeadline.add(const Duration(minutes: 1))), RideWaveStage.failed);
    });

    test('paiement refusé, abandonné ou expiré : encaissement en espèces', () {
      for (final RidePaymentStatus status in <RidePaymentStatus>[
        RidePaymentStatus.failed,
        RidePaymentStatus.cancelled,
        RidePaymentStatus.expired,
      ]) {
        expect(
          waveStageOf(waveCompleted(paymentStatus: status, deadline: demoDeadline), demoNow),
          RideWaveStage.failed,
          reason: status.wire,
        );
      }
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
    testWidgets('course TERMINEE en mode Wave : « en attente », avec le montant dû du cœur', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().ride!.amountDueXof, 500);
      expect(state().offline, isFalse);
    });

    testWidgets('course TERMINEE en mode espèces : aucune attente Wave ni relecture régulière', (tester) async {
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

    testWidgets('paiement confirmé par le cœur (PAYEE) : « payée », la relecture régulière s’arrête', (tester) async {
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

    testWidgets('attente puis « Actualiser » : la course PAYEE est lue', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.ride = wavePaid();
      await controller().reload();

      expect(state().ride!.status, RideStatus.paid);
      expect(state().paidAfterWait, isTrue);
    });

    testWidgets('paiement refusé : l’encaissement en espèces est proposé', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.failed,
        deadline: demoDeadline,
        revision: 6,
      );
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.failed);
    });

    testWidgets('paiement abandonné puis nouvelle tentative avant l’échéance : retour à l’attente', (tester) async {
      await openWith(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.cancelled, deadline: demoDeadline, revision: 6),
      );
      expect(state().waveStage, RideWaveStage.failed);

      gateway.ride = waveCompleted(
        paymentStatus: RidePaymentStatus.pending,
        deadline: demoDeadline,
        revision: 7,
      );
      await tester.pump(interval);

      expect(state().waveStage, RideWaveStage.waiting);
    });

    testWidgets('délai écoulé (échéance du cœur) : l’encaissement en espèces est proposé sans relecture', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      expect(state().waveStage, RideWaveStage.waiting);

      // Le cœur sert la même course (même révision) : seul le temps change l'écran.
      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.failed);
      expect(state().ride!.status, RideStatus.completed);
    });

    testWidgets('sans échéance : l’attente dure tant que le cœur ne dit pas refusé ou abandonné', (tester) async {
      await openWith(tester, waveCompleted());

      now = demoNow.add(const Duration(days: 2));
      await tester.pump(const Duration(hours: 1));

      expect(state().waveStage, RideWaveStage.waiting);
    });

    testWidgets('une lecture plus ancienne (révision inférieure) est ignorée', (tester) async {
      await openWith(
        tester,
        waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline, revision: 6),
      );

      // Une lecture dépassée (révision 5) ne ramène pas à l'attente.
      gateway.ride = waveCompleted(deadline: demoDeadline, revision: 5);
      await tester.pump(interval);

      expect(state().waveStage, RideWaveStage.failed);
    });
  });

  group('sans réseau pendant l’attente', () {
    testWidgets('l’attente reste affichée, seul « Pas de réseau » est indiqué', (tester) async {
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

    testWidgets('réseau revenu avec le paiement confirmé : « payée »', (tester) async {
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

    testWidgets('l’échéance atteinte sans réseau propose quand même l’encaissement en espèces', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      now = demoDeadline;
      await tester.pump(const Duration(minutes: 10));

      expect(state().waveStage, RideWaveStage.failed);
      expect(state().offline, isTrue);
    });

    testWidgets('un refus du cœur pendant la relecture ne remplace pas l’écran', (tester) async {
      await openWith(tester, waveCompleted(deadline: demoDeadline));

      gateway.loadError = const ApiProblem(status: 503);
      await tester.pump(interval);

      expect(state().phase, RidePhase.completed);
      expect(state().waveStage, RideWaveStage.waiting);
      expect(state().failure, isNull);
    });
  });

  group('relecture régulière', () {
    testWidgets('une seule lecture à la fois : une lecture lente n’en déclenche pas une seconde', (tester) async {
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

    testWidgets('ouvrir une autre course arrête la relecture de la précédente', (tester) async {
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
}
