import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// « Terminer la course » (`completeRide`) et la course terminée : L1-RID-04, partie
/// chauffeur 2.
void main() {
  late FakeRideGateway gateway;
  late ProviderContainer container;

  RideController controller() => container.read(rideControllerProvider.notifier);
  RideState state() => container.read(rideControllerProvider);

  Future<void> settle() => Future<void>.delayed(Duration.zero);

  DriverRide inProgress({int revision = 4}) =>
      demoRide(status: RideStatus.inProgress, revision: revision);

  DriverRide completed({int revision = 5, int? amount = 500}) =>
      demoRide(status: RideStatus.completed, revision: revision, amountDueXof: amount);

  Future<void> openWith(FakeRideGateway fake) async {
    gateway = fake;
    container = rideContainer(fake);
    await controller().open(demoRideId);
  }

  FakeRideGateway inProgressGateway() => FakeRideGateway(ride: inProgress());

  group('lecture d’une course en cours', () {
    test('EN_COURSE : écran prêt, avec l’arrivée, le montant dû et le mode servis par le cœur', () async {
      await openWith(inProgressGateway());

      expect(state().phase, RidePhase.ready);
      expect(state().ride!.status, RideStatus.inProgress);
      expect(state().ride!.dropoffLabel, 'Marché Saint-Maur');
      expect(state().ride!.amountDueXof, 500);
      expect(state().ride!.paymentMethod, OfferPaymentMethod.wave);
    });
  });

  group('« Terminer la course »', () {
    test('le cœur accepte : course terminée, montant dû du cœur, clé et heure du téléphone', () async {
      await openWith(
        inProgressGateway()..answer = (RideAction _) => RideActionDone(completed(amount: 700)),
      );

      await controller().complete();

      expect(gateway.performed.single, (demoRideId, RideAction.complete, demoNow));
      expect(state().phase, RidePhase.completed);
      expect(state().ride!.status, RideStatus.completed);
      expect(state().ride!.amountDueXof, 700);
      expect(state().action, isNull);
    });

    test('le cœur rend PAYEE (montant dû nul) : course terminée aussi', () async {
      await openWith(
        inProgressGateway()
          ..answer = (RideAction _) => RideActionDone(
            demoRide(status: RideStatus.paid, revision: 5, amountDueXof: 0),
          ),
      );

      await controller().complete();

      expect(state().phase, RidePhase.completed);
      expect(state().ride!.status, RideStatus.paid);
    });

    test('pendant l’envoi : phase sending, aucun second envoi', () async {
      await openWith(inProgressGateway()..gate = Completer<void>());

      final Future<void> first = controller().complete();
      await settle();
      expect(state().phase, RidePhase.sending);
      expect(state().action, RideAction.complete);
      await controller().complete();
      expect(gateway.performed, hasLength(1));

      gateway.gate!.complete();
      await first;
      expect(state().phase, RidePhase.completed);
    });

    test('sans réseau : enregistrée sur le téléphone, la course reste « En course », jamais TERMINEE', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionQueued('k3'));

      await controller().complete();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.inProgress);
      expect(state().action, RideAction.complete);
      expect(state().offline, isTrue);
      // Ni second envoi ni nouvelle clé tant que l’action attend.
      await controller().complete();
      expect(gateway.performed, hasLength(1));
    });

    test('résultat tardif de la même clé : course terminée', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionQueued('k3'));
      await controller().complete();

      gateway.emit('k3', RideActionDone(completed()));
      await settle();

      expect(state().phase, RidePhase.completed);
      expect(state().ride!.status, RideStatus.completed);
      expect(state().offline, isFalse);
    });

    test('résultat tardif d’une autre clé : ignoré, l’attente reste', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionQueued('k3'));
      await controller().complete();

      gateway.emit('autre', RideActionDone(completed()));
      await settle();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('résultat tardif : refus du cœur, code et référence du support', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionQueued('k3'));
      await controller().complete();

      gateway.emit('k3', const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409'));
      await settle();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.invalidTransition);
      expect(state().traceId, 'T-409');
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('refus du cœur : destination manquante (course hélée), la course ne change pas', () async {
      await openWith(
        inProgressGateway()
          ..answer = (RideAction _) =>
              const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-422'),
      );

      await controller().complete();

      expect(state().phase, RidePhase.refused);
      expect(state().failure, RideFailure.dropoffRequired);
      expect(state().traceId, 'T-422');
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('« Actualiser » après un refus : course inchangée, le chauffeur peut réessayer', () async {
      await openWith(
        inProgressGateway()
          ..answer = (RideAction _) => const RideActionRefused(RideFailure.refused),
      );
      await controller().complete();
      expect(state().phase, RidePhase.refused);

      await controller().reload();
      expect(state().phase, RidePhase.ready);
      expect(state().failure, isNull);
      expect(state().traceId, isNull);
    });

    test('« Actualiser » après un refus : course annulée entre-temps', () async {
      await openWith(
        inProgressGateway()
          ..answer = (RideAction _) => const RideActionRefused(RideFailure.invalidTransition),
      );
      await controller().complete();

      gateway.ride = demoRide(status: RideStatus.cancelled, revision: 6);
      await controller().reload();

      expect(state().phase, RidePhase.closed);
      expect(state().ride!.status, RideStatus.cancelled);
    });

    test('réponse illisible : état incertain, « Actualiser » tranche', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionUnknown());
      await controller().complete();
      expect(state().phase, RidePhase.uncertain);
      expect(state().action, RideAction.complete);

      // Le cœur avait accepté : la relecture le montre.
      gateway.ride = completed();
      await controller().reload();
      expect(state().phase, RidePhase.completed);
    });

    test('erreur interne pendant l’envoi : état incertain, jamais « refusé »', () async {
      await openWith(inProgressGateway()..performError = StateError('panne'));

      await controller().complete();

      expect(state().phase, RidePhase.uncertain);
      expect(state().failure, isNull);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('sans effet hors de « En course »', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));
      await controller().complete();
      expect(gateway.performed, isEmpty);

      gateway.ride = completed();
      await controller().reload();
      await controller().complete();
      expect(gateway.performed, isEmpty);
    });

    test('sans réseau à la lecture après l’envoi en file : l’attente reste, la course ne passe pas à TERMINEE', () async {
      await openWith(inProgressGateway()..answer = (RideAction _) => const RideActionQueued('k3'));
      await controller().complete();

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().reload();

      expect(state().phase, RidePhase.queued);
      expect(state().ride!.status, RideStatus.inProgress);
      expect(state().offline, isTrue);
    });
  });

  group('course terminée', () {
    test('lecture d’une course TERMINEE : montant dû du cœur, aucune action', () async {
      await openWith(FakeRideGateway(ride: completed(amount: 1500)));

      expect(state().phase, RidePhase.completed);
      expect(state().ride!.amountDueXof, 1500);
      await controller().complete();
      await controller().start();
      await controller().arrive();
      expect(gateway.performed, isEmpty);
    });

    test('lecture d’une course PAYEE : course terminée', () async {
      await openWith(FakeRideGateway(ride: demoRide(status: RideStatus.paid, revision: 6)));

      expect(state().phase, RidePhase.completed);
    });

    test('un montant absent ou négatif n’est pas inventé', () async {
      expect(
        DriverRide.tryParse(<String, Object?>{
          'id': demoRideId,
          'status': 'TERMINEE',
          'amountDueXof': -5,
          'paymentMethod': 'CHEQUE',
        }),
        isA<DriverRide>()
            .having((DriverRide r) => r.amountDueXof, 'amountDueXof', isNull)
            .having((DriverRide r) => r.paymentMethod, 'paymentMethod', isNull),
      );
      expect(
        DriverRide.tryParse(<String, Object?>{
          'id': demoRideId,
          'status': 'TERMINEE',
          'amountDueXof': 500.5,
        })!.amountDueXof,
        isNull,
      );
    });
  });

  group('réouverture avec la fin de course en file', () {
    const PendingRideAction pendingComplete = PendingRideAction(
      action: RideAction.complete,
      idempotencyKey: 'k3',
    );

    test('fin de course en file : phase « en file », aucun bouton actif', () async {
      await openWith(inProgressGateway()..pending = pendingComplete);

      expect(state().phase, RidePhase.queued);
      expect(state().action, RideAction.complete);
      expect(state().ride!.status, RideStatus.inProgress);
      await controller().complete();
      expect(gateway.performed, isEmpty);
    });

    test('résultat tardif de la clé retrouvée : course terminée', () async {
      await openWith(inProgressGateway()..pending = pendingComplete);

      gateway.emit('k3', RideActionDone(completed()));
      await settle();

      expect(state().phase, RidePhase.completed);
    });

    test('course déjà terminée côté cœur : l’attente se termine', () async {
      await openWith(FakeRideGateway(ride: completed())..pending = pendingComplete);

      expect(state().phase, RidePhase.completed);
    });

    test('fin de course disparue de la file sans résultat : refaire le geste est possible, avec une nouvelle action', () async {
      await openWith(inProgressGateway()..pending = pendingComplete);

      gateway.pending = null;
      await controller().reload();
      expect(state().phase, RidePhase.expired);
      expect(state().action, RideAction.complete);

      await controller().complete();
      expect(gateway.performed.single.$2, RideAction.complete);
      expect(state().phase, RidePhase.completed);
    });
  });

  group('paiement enregistré par un écran de paiement', () {
    test('course terminée : elle passe à PAYEE, « Course payée » avec « Je suis disponible »', () async {
      await openWith(FakeRideGateway(ride: completed()));

      controller().paymentRecorded(demoRideId);

      expect(state().ride!.status, RideStatus.paid);
      expect(state().phase, RidePhase.completed);
      expect(state().paidAfterWait, isTrue);
    });

    test('autre course ou course pas terminée : sans effet', () async {
      await openWith(FakeRideGateway(ride: completed()));
      controller().paymentRecorded('autre-course');
      expect(state().ride!.status, RideStatus.completed);

      await openWith(inProgressGateway());
      controller().paymentRecorded(demoRideId);
      expect(state().ride!.status, RideStatus.inProgress);
    });

    test('la lecture suivante du cœur, plus récente, remplace la course locale', () async {
      await openWith(FakeRideGateway(ride: completed()));
      controller().paymentRecorded(demoRideId);

      gateway.ride = completed(revision: 6).asPaid();
      await controller().reload();

      expect(state().ride!.revision, 6);
      expect(state().ride!.status, RideStatus.paid);
    });
  });
}
