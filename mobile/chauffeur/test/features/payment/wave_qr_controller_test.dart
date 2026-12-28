import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart';

/// Déclaration « payé par Wave » (`declareWaveQrPayment`) : issue #562.
void main() {
  late FakeWaveQrGateway waveQr;
  late FakeRideGateway rides;
  late ProviderContainer container;
  late FakeNetworkStatus network;

  WaveQrController controller() => container.read(waveQrControllerProvider.notifier);
  WaveQrState state() => container.read(waveQrControllerProvider);

  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openWith(
    DriverRide ride, {
    FakeWaveQrGateway? fake,
    FakeRideGateway? fakeRides,
    FakeCashGateway? cash,
    bool online = true,
  }) async {
    waveQr = fake ?? FakeWaveQrGateway();
    rides = fakeRides ?? FakeRideGateway(ride: ride);
    network = FakeNetworkStatus()..online = online;
    container = waveQrContainer(waveQr, rides, network: network, cash: cash);
    await controller().open(ride);
  }

  FakeWaveQrGateway queuedGateway([String key = 'k1']) =>
      FakeWaveQrGateway()..answer = (String _, int _) => WaveQrQueued(key);

  FakeWaveQrGateway refusing(WaveQrFailure failure, {String? traceId}) =>
      FakeWaveQrGateway()..answer = (String _, int _) => WaveQrRefused(failure, traceId: traceId);

  group('ouverture', () {
    test('course TERMINEE de toute origine avec son montant dû : prête, montant du cœur', () async {
      await openWith(completedRide(amount: 700));

      expect(state().phase, WaveQrPhase.ready);
      expect(state().shownAmountXof, 700);
      expect(waveQr.declared, isEmpty);
    });

    test('course payée en ligne (mode prévu Wave) : déclarable aussi, le mode prévu ne change rien', () async {
      await openWith(waveCompleted());

      expect(state().phase, WaveQrPhase.ready);
    });

    test('course PAYEE : « déjà payée » sans mode ni montant affirmés', () async {
      await openWith(completedRide(status: RideStatus.paid, amount: 0));

      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment, isNull);
    });

    test('montant dû non servi : pas déclarable, aucun montant inventé', () async {
      await openWith(completedRide(amount: null));

      expect(state().phase, WaveQrPhase.notDeclarable);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('course qui n’est pas terminée : pas déclarable', () async {
      await openWith(demoRide(status: RideStatus.inProgress, revision: 4));

      expect(state().phase, WaveQrPhase.notDeclarable);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('déclaration restée en file (écran recréé) : retrouvée, geste non réactivé', () async {
      final FakeWaveQrGateway fake = FakeWaveQrGateway()..pending = 'k1';
      await openWith(completedRide(), fake: fake, online: false);

      expect(state().phase, WaveQrPhase.queued);
      expect(state().offline, isTrue);
      await controller().declare();
      expect(waveQr.declared, isEmpty);

      waveQr.emit('k1', WaveQrDone(demoWavePayment()));
      await settle();
      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment!.amountXof, 500);
    });

    test('sans réseau à l’ouverture : prête, avec l’indication hors réseau ; elle se retire au retour', () async {
      // La lecture de la course échoue vraiment : la course reçue fait foi, hors réseau.
      await openWith(
        completedRide(),
        fakeRides: FakeRideGateway(ride: completedRide())
          ..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
        online: false,
      );

      expect(state().phase, WaveQrPhase.ready);
      expect(state().offline, isTrue);

      network.changes.add(true);
      await settle();
      expect(state().offline, isFalse);
      expect(state().phase, WaveQrPhase.ready);
    });

    test('file illisible : ouverture comme sans attente connue', () async {
      final FakeWaveQrGateway fake = FakeWaveQrGateway()..pendingError = StateError('file');
      await openWith(completedRide(), fake: fake);

      expect(state().phase, WaveQrPhase.ready);
    });
  });

  group('« Le passager a payé par Wave »', () {
    test('le cœur enregistre : course payée, montant dû entier, heure du téléphone', () async {
      await openWith(completedRide(amount: 700));

      await controller().declare();

      expect(waveQr.declared.single, (demoRideId, 700, demoNow));
      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment!.method, OfferPaymentMethod.wave);
      expect(state().payment!.amountXof, 700);
      expect(state().offline, isFalse);
    });

    test('pendant l’envoi : phase sending, aucun second envoi', () async {
      await openWith(completedRide(), fake: FakeWaveQrGateway()..gate = Completer<void>());

      final Future<void> first = controller().declare();
      await settle();
      expect(state().phase, WaveQrPhase.sending);
      expect(state().sentAmountXof, 500);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));

      waveQr.gate!.complete();
      await first;
      expect(state().phase, WaveQrPhase.paid);
      expect(waveQr.declared, hasLength(1));
    });

    test('un second toucher après le succès n’envoie rien', () async {
      await openWith(completedRide());

      await controller().declare();
      await controller().declare();

      expect(waveQr.declared, hasLength(1));
    });

    test('sans réseau : « en file », aucun doublon au second toucher (une seule clé)', () async {
      await openWith(completedRide(), fake: queuedGateway(), online: false);

      await controller().declare();

      expect(state().phase, WaveQrPhase.queued);
      expect(state().offline, isTrue);
      expect(state().payment, isNull);
      expect(state().sentAmountXof, 500);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
    });

    test('rejeu au retour du réseau : réponse mémorisée de la même clé, course payée', () async {
      await openWith(completedRide(), fake: queuedGateway(), online: false);
      await controller().declare();

      // Une autre clé n'est pas la nôtre.
      waveQr.emit('autre', WaveQrDone(demoWavePayment()));
      await settle();
      expect(state().phase, WaveQrPhase.queued);

      network.online = true;
      waveQr.emit('k1', WaveQrDone(demoWavePayment()));
      await settle();

      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment!.amountXof, 500);
      expect(state().offline, isFalse);
      expect(waveQr.declared, hasLength(1));
    });

    test('erreur interne : incertain, rien d’affirmé ; « Actualiser » retrouve la file avant de rouvrir', () async {
      await openWith(completedRide(), fake: FakeWaveQrGateway()..declareError = StateError('boum'));

      await controller().declare();
      expect(state().phase, WaveQrPhase.uncertain);

      // La déclaration était partie en file malgré l'erreur : la file la retrouve.
      waveQr.pending = 'k9';
      await controller().refresh();
      expect(state().phase, WaveQrPhase.queued);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
    });

    test('réponse sans paiement lisible : incertain', () async {
      await openWith(completedRide(), fake: FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrUnknown());

      await controller().declare();

      expect(state().phase, WaveQrPhase.uncertain);
      expect(state().payment, isNull);
    });
  });

  group('refus du cœur', () {
    test('409 déjà payée : état payé, pas une erreur, ni mode ni montant', () async {
      await openWith(completedRide(), fake: refusing(WaveQrFailure.alreadyCompleted));

      await controller().declare();

      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment, isNull);
    });

    for (final WaveQrFailure failure in <WaveQrFailure>[
      WaveQrFailure.notAllowedInStatus,
      WaveQrFailure.amountMismatch,
      WaveQrFailure.notFound,
      WaveQrFailure.forbidden,
      WaveQrFailure.sessionRequired,
      WaveQrFailure.refused,
    ]) {
      test('${failure.name} : refus, course non payée, référence de trace gardée', () async {
        await openWith(completedRide(), fake: refusing(failure, traceId: 'T-1'));

        await controller().declare();

        expect(state().phase, WaveQrPhase.refused);
        expect(state().failure, failure);
        expect(state().traceId, 'T-1');
        expect(state().payment, isNull);
        // La course n'est pas perdue : elle reste dans l'état.
        expect(state().ride!.id, demoRideId);
      });
    }

    test('refus tardif d’une déclaration en file : refus, course non payée', () async {
      await openWith(completedRide(), fake: queuedGateway());
      await controller().declare();

      waveQr.emit('k1', const WaveQrRefused(WaveQrFailure.amountMismatch, traceId: 't-2'));
      await settle();

      expect(state().phase, WaveQrPhase.refused);
      expect(state().failure, WaveQrFailure.amountMismatch);
      expect(state().traceId, 't-2');
    });

    test('refus tardif « déjà payée » : état payé', () async {
      await openWith(completedRide(), fake: queuedGateway());
      await controller().declare();

      waveQr.emit('k1', const WaveQrRefused(WaveQrFailure.alreadyCompleted));
      await settle();

      expect(state().phase, WaveQrPhase.paid);
    });
  });

  group('un seul paiement en file par course', () {
    test('encaissement espèces déjà en file : aucun geste Wave, rien n’est envoyé', () async {
      await openWith(completedRide(), cash: FakeCashGateway()..pending = 'c1');

      expect(state().phase, WaveQrPhase.cashQueued);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('« Actualiser » : l’encaissement a quitté la file, le geste revient', () async {
      final FakeCashGateway cash = FakeCashGateway()..pending = 'c1';
      await openWith(completedRide(), cash: cash);
      cash.pending = null;

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
    });

    test('« Actualiser » : l’encaissement est toujours en file, l’état reste', () async {
      await openWith(completedRide(), cash: FakeCashGateway()..pending = 'c1');

      await controller().refresh();

      expect(state().phase, WaveQrPhase.cashQueued);
    });

    test('déclaration Wave déjà en file : son suivi passe avant', () async {
      await openWith(
        completedRide(),
        fake: FakeWaveQrGateway()..pending = 'k1',
        cash: FakeCashGateway()..pending = 'c1',
      );

      expect(state().phase, WaveQrPhase.queued);
    });
  });

  group('refus ou réponse sans clé', () {
    test('mise en file sans clé : incertain, pas « Payée · en file »', () async {
      await openWith(
        completedRide(),
        fake: FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrQueued(),
      );

      await controller().declare();

      expect(state().phase, WaveQrPhase.uncertain);
    });

    test('422 puis « Actualiser » : prêt avec le nouveau montant, ligne « Montant dû modifié »', () async {
      await openWith(completedRide(amount: 500), fake: refusing(WaveQrFailure.amountMismatch));
      await controller().declare();
      expect(state().phase, WaveQrPhase.refused);
      expect(state().shownAmountXof, 500);
      rides.ride = completedRide(amount: 700, revision: 9);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
      expect(state().shownAmountXof, 700);
      expect(state().sentAmountXof, isNull);
      expect(state().amountChanged, isTrue);
    });

    test('ouverture ordinaire : pas de ligne « Montant dû modifié »', () async {
      await openWith(completedRide());

      expect(state().amountChanged, isFalse);
    });
  });

  group('« Actualiser »', () {
    test('course relue payée (déclaration déjà reçue) : état payé', () async {
      await openWith(completedRide(), fake: queuedGateway());
      await controller().declare();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.paid);
    });

    test('hors réseau : l’attente reste, l’échec de lecture est dit', () async {
      await openWith(completedRide(), fake: queuedGateway(), online: false);
      await controller().declare();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.queued);
      expect(state().readFailure, WaveQrFailure.network);
      expect(state().offline, isTrue);
    });

    test('lecture refusée (401) : rangée pour l’interface, rien n’est perdu', () async {
      await openWith(completedRide());
      rides.loadError = const ApiProblem(status: 401, traceId: 'T-3');

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
      expect(state().readFailure, WaveQrFailure.sessionRequired);
      expect(state().traceId, 'T-3');
    });

    test('déclaration disparue de la file sans résultat : le geste peut être refait, nouvelle demande', () async {
      await openWith(completedRide(), fake: queuedGateway());
      await controller().declare();
      waveQr.pending = null;

      await controller().refresh();

      expect(state().phase, WaveQrPhase.expired);
      waveQr.answer = null;
      await controller().declare();
      expect(waveQr.declared, hasLength(2));
      expect(state().phase, WaveQrPhase.paid);
    });

    test('révision plus ancienne : ignorée', () async {
      await openWith(completedRide(revision: 5));
      rides.ride = completedRide(status: RideStatus.paid, revision: 4);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
    });
  });

  group('offerte depuis l’attente du paiement Wave en ligne', () {
    test('course dont le mode prévu est Wave, paiement en ligne en attente : même déclaration, montant dû', () async {
      await openWith(waveCompleted(paymentStatus: RidePaymentStatus.pending, deadline: demoDeadline));

      expect(state().phase, WaveQrPhase.ready);
      await controller().declare();

      expect(waveQr.declared.single, (demoRideId, 500, demoNow));
      expect(state().phase, WaveQrPhase.paid);
    });
  });
  group('course payée pendant la déclaration (paiement Wave en ligne abouti)', () {
    DriverRide paidRide() => completedRide(status: RideStatus.paid, revision: 6);

    test('prête : état « déjà payée » sans mode ni montant, plus aucun envoi possible', () async {
      await openWith(completedRide());
      expect(state().phase, WaveQrPhase.ready);

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, WaveQrPhase.paid);
      expect(state().payment, isNull);
      expect(state().ride!.status, RideStatus.paid);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('ouverture en cours : la course payée l’emporte, le geste n’apparaît jamais', () async {
      waveQr = FakeWaveQrGateway();
      rides = FakeRideGateway(ride: completedRide());
      network = FakeNetworkStatus();
      container = waveQrContainer(waveQr, rides, network: network);
      final Future<void> opening = controller().open(completedRide());
      expect(state().phase, WaveQrPhase.loading);

      controller().ridePaidElsewhere(paidRide());
      await opening;

      expect(state().phase, WaveQrPhase.paid);
      expect(state().ride!.status, RideStatus.paid);
    });

    test('refusé, non déclarable, autre encaissement en file : même retrait', () async {
      await openWith(completedRide(), cash: FakeCashGateway()..pending = 'c1');
      expect(state().phase, WaveQrPhase.cashQueued);
      controller().ridePaidElsewhere(paidRide());
      expect(state().phase, WaveQrPhase.paid);

      await openWith(completedRide(amount: null));
      expect(state().phase, WaveQrPhase.notDeclarable);
      controller().ridePaidElsewhere(paidRide());
      expect(state().phase, WaveQrPhase.paid);

      await openWith(completedRide(), fake: refusing(WaveQrFailure.refused));
      await controller().declare();
      expect(state().phase, WaveQrPhase.refused);
      controller().ridePaidElsewhere(paidRide());
      expect(state().phase, WaveQrPhase.paid);
    });

    test('déclaration en cours d’envoi : le résultat par clé est gardé, la course payée est retenue', () async {
      final FakeWaveQrGateway gateway = queuedGateway()..gate = Completer<void>();
      await openWith(completedRide(), fake: gateway);
      final Future<void> declaring = controller().declare();
      await settle();
      expect(state().phase, WaveQrPhase.sending);

      controller().ridePaidElsewhere(paidRide());
      expect(state().phase, WaveQrPhase.sending);
      expect(state().ride!.status, RideStatus.paid);
      gateway.gate!.complete();
      await declaring;

      expect(state().phase, WaveQrPhase.queued);
      expect(waveQr.declared, hasLength(1));
    });

    test('déclaration en file : la course payée est retenue, la déclaration ne redevient jamais un geste', () async {
      await openWith(completedRide(revision: 4), fake: queuedGateway());
      await controller().declare();
      expect(state().phase, WaveQrPhase.queued);

      controller().ridePaidElsewhere(paidRide());
      expect(state().phase, WaveQrPhase.queued);
      expect(state().ride!.status, RideStatus.paid);

      // La déclaration quitte la file sans résultat, la lecture rendue est plus ancienne.
      waveQr.pending = null;
      rides.ride = completedRide(revision: 4);
      await controller().refresh();
      expect(state().phase, isNot(WaveQrPhase.expired));
      expect(state().phase, isNot(WaveQrPhase.ready));
    });

    test('déclaration en file, refus tardif d’un autre motif : « déjà payée », pas de refus affiché', () async {
      await openWith(completedRide(), fake: queuedGateway());
      await controller().declare();
      controller().ridePaidElsewhere(paidRide());

      waveQr.emit('k1', const WaveQrRefused(WaveQrFailure.notAllowedInStatus));
      await settle();

      expect(state().phase, WaveQrPhase.paid);
    });
  });

  group('encaissement espèces sorti de la file : la relecture tranche', () {
    Future<FakeCashGateway> openCashQueued() async {
      final FakeCashGateway cash = FakeCashGateway()..pending = 'c1';
      await openWith(completedRide(), cash: cash);
      expect(state().phase, WaveQrPhase.cashQueued);
      cash.pending = null;
      return cash;
    }

    test('relecture en échec : l’état bloquant reste, avec le message d’échec', () async {
      await openCashQueued();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.cashQueued);
      expect(state().readFailure, WaveQrFailure.network);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('relecture en échec puis réussie : le geste revient', () async {
      await openCashQueued();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().refresh();
      rides.loadError = null;

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
      expect(state().readFailure, isNull);
    });

    test('relecture : course PAYEE, état payé et aucun geste', () async {
      await openCashQueued();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.paid);
    });

    test('relecture : course TERMINEE, le geste est rendu', () async {
      await openCashQueued();

      await controller().refresh();

      expect(state().phase, WaveQrPhase.ready);
    });

    test('relecture : montant dû non servi, non déclarable', () async {
      await openCashQueued();
      rides.ride = completedRide(amount: null, revision: 6);

      await controller().refresh();

      expect(state().phase, WaveQrPhase.notDeclarable);
    });
  });

  group('course payée : suite après la sortie de l’écran (retour Android, réouverture)', () {
    Future<void> openRideScreen() async {
      await container.read(rideControllerProvider.notifier).open(demoRideId);
      expect(container.read(rideControllerProvider).phase, RidePhase.completed);
    }

    test('déclaration réussie : l’écran de la course voit la course payée', () async {
      await openWith(completedRide());
      await openRideScreen();

      await controller().declare();

      final RideState ride = container.read(rideControllerProvider);
      expect(ride.ride!.status, RideStatus.paid);
      expect(ride.paidAfterWait, isTrue);
    });

    test('déclaration réussie puis réouverture avec la course capturée avant : aucun geste, état payé', () async {
      final DriverRide captured = completedRide();
      await openWith(captured);
      await openRideScreen();
      await controller().declare();
      expect(waveQr.declared, hasLength(1));

      // Retour Android puis réouverture : l'écran reçoit encore la course `TERMINEE`
      // capturée avant la déclaration ; le cœur, lui, la sert payée.
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);
      await controller().open(captured);

      expect(state().phase, WaveQrPhase.paid);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
    });

    test('résultat tardif de la file : l’écran de la course voit la course payée', () async {
      await openWith(completedRide(), fake: queuedGateway(), online: false);
      await openRideScreen();
      await controller().declare();
      expect(container.read(rideControllerProvider).ride!.status, RideStatus.completed);

      waveQr.emit('k1', WaveQrDone(demoWavePayment()));
      await settle();

      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);
    });

    test('course déjà payée (refus « déjà payée ») : l’écran de la course la voit payée', () async {
      await openWith(completedRide(), fake: refusing(WaveQrFailure.alreadyCompleted));
      await openRideScreen();

      await controller().declare();

      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);
    });

    test('ouverture : erreur du cœur à la lecture (503), aucun geste tant qu’elle n’a pas réussi', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const ApiProblem(status: 503, traceId: 'T-9');
      await openWith(completedRide(), fakeRides: failing);

      expect(state().phase, WaveQrPhase.notDeclarable);
      expect(state().readFailure, isNotNull);
      expect(state().readFailure, isNot(WaveQrFailure.network));
      await controller().declare();
      expect(waveQr.declared, isEmpty);

      // « Actualiser » : la lecture réussit, le geste est rendu.
      failing.loadError = null;
      await controller().refresh();
      expect(state().phase, WaveQrPhase.ready);
      expect(state().readFailure, isNull);
    });

    test('ouverture : accès refusé par le cœur (403), aucun geste', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const ApiProblem(status: 403, traceId: 'T-8');
      await openWith(completedRide(), fakeRides: failing);

      expect(state().phase, WaveQrPhase.notDeclarable);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    test('ouverture sans réseau, lecture en échec : le geste est rendu et la déclaration part en file', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await openWith(completedRide(), fakeRides: failing, fake: queuedGateway(), online: false);

      expect(state().phase, WaveQrPhase.ready);
      expect(state().offline, isTrue);
      expect(state().readFailure, isNull);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
      expect(state().phase, WaveQrPhase.queued);
    });

    test('ouverture sans réseau, lecture en échec, encaissement espèces en file : aucun geste', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await openWith(completedRide(), fakeRides: failing, cash: FakeCashGateway()..pending = 'c1', online: false);

      expect(state().phase, WaveQrPhase.cashQueued);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });

    group('ouverture, réseau actif et point de jeton de Keycloak en panne (#699)', () {
      FakeRideGateway down([DriverRide? known]) =>
          FakeRideGateway(ride: known ?? completedRide())..loadError = const TokenRefreshUnavailable();

      test('le geste reste offert avec le montant de la course connue, et la déclaration part en file', () async {
        await openWith(completedRide(amount: 700), fakeRides: down(completedRide(amount: 700)), fake: queuedGateway());

        expect(state().phase, WaveQrPhase.ready);
        expect(state().readFailure, isNull);
        expect(state().offline, isFalse, reason: 'le réseau est actif : pas de bandeau « Hors réseau »');
        expect(state().shownAmountXof, 700);
        await controller().declare();
        expect(waveQr.declared.single, (demoRideId, 700, demoNow));
        expect(state().phase, WaveQrPhase.queued);
        expect(state().phase, isNot(WaveQrPhase.paid), reason: 'jamais « Course payée » avant le cœur');
      });

      test('une seule déclaration, une seule clé : un second toucher n’envoie rien', () async {
        await openWith(completedRide(), fakeRides: down(), fake: queuedGateway());

        await controller().declare();
        await controller().declare();

        expect(waveQr.declared, hasLength(1));
        expect(waveQr.pending, 'k1');
      });

      test('retour de Keycloak : le résultat tardif de la même clé règle la déclaration', () async {
        await openWith(completedRide(), fakeRides: down(), fake: queuedGateway());
        await controller().declare();

        waveQr.emit('k1', WaveQrDone(demoWavePayment()));
        await settle();

        expect(state().phase, WaveQrPhase.paid);
        expect(waveQr.declared, hasLength(1));
      });

      test('course jamais lue (montant dû non servi) : aucun montant inventé, aucun geste', () async {
        final DriverRide unread = completedRide(amount: null);
        await openWith(unread, fakeRides: down(unread));

        expect(state().phase, WaveQrPhase.notDeclarable);
        await controller().declare();
        expect(waveQr.declared, isEmpty);
      });

      test('déclaration déjà en file : son suivi passe avant, le geste n’est pas rendu', () async {
        await openWith(completedRide(), fakeRides: down(), fake: FakeWaveQrGateway()..pending = 'k0');

        expect(state().phase, WaveQrPhase.queued);
        await controller().declare();
        expect(waveQr.declared, isEmpty);
      });

      test('encaissement espèces déjà en file : aucun geste', () async {
        await openWith(completedRide(), fakeRides: down(), cash: FakeCashGateway()..pending = 'c1');

        expect(state().phase, WaveQrPhase.cashQueued);
        await controller().declare();
        expect(waveQr.declared, isEmpty);
      });

      test('vrai refus (401 définitif, téléphone révoqué, compte désactivé) : aucun geste, comme avant', () async {
        for (final ApiProblem refusal in <ApiProblem>[
          const ApiProblem(status: 401, code: 'UNAUTHENTICATED', title: 'x'),
          const ApiProblem(status: 403, code: 'TABLET_REVOKED', title: 'x'),
          const ApiProblem(status: 403, code: 'ACCOUNT_DISABLED', title: 'x'),
        ]) {
          await openWith(completedRide(), fakeRides: FakeRideGateway(ride: completedRide())..loadError = refusal);

          expect(state().phase, WaveQrPhase.notDeclarable, reason: '${refusal.code}');
          await controller().declare();
          expect(waveQr.declared, isEmpty, reason: '${refusal.code}');
        }
      });
    });

    test('ouverture sans réseau, course locale déjà payée (paymentRecorded) : état payé, aucun geste', () async {
      final DriverRide captured = completedRide();
      await openWith(captured);
      await openRideScreen();
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);

      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      network.online = false;
      await controller().open(captured);

      expect(state().phase, WaveQrPhase.paid);
      await controller().declare();
      expect(waveQr.declared, hasLength(1));
    });

    test('ouverture : la lecture rend la course payée alors que l’écran précédent la croyait TERMINEE', () async {
      final FakeRideGateway paid = FakeRideGateway(ride: completedRide(status: RideStatus.paid, revision: 6));
      await openWith(completedRide(), fakeRides: paid);

      expect(state().phase, WaveQrPhase.paid);
      await controller().declare();
      expect(waveQr.declared, isEmpty);
    });
  });
}
