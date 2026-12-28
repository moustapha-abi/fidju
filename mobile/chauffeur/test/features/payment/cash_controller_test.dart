import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_controller.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/cash_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart' show rideGatewayProvider;
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart' show FakeWaveQrGateway;

/// Encaissement en espèces (`recordCashPayment`) : L1-PAY-01, partie chauffeur 1.
void main() {
  late FakeCashGateway cash;
  late FakeRideGateway rides;
  late ProviderContainer container;
  late FakeNetworkStatus network;

  CashController controller() => container.read(cashControllerProvider.notifier);
  CashState state() => container.read(cashControllerProvider);

  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openWith(
    DriverRide ride, {
    FakeCashGateway? fakeCash,
    FakeRideGateway? fakeRides,
    FakeWaveQrGateway? waveQr,
    bool online = true,
  }) async {
    cash = fakeCash ?? FakeCashGateway();
    rides = fakeRides ?? FakeRideGateway(ride: ride);
    network = FakeNetworkStatus()..online = online;
    container = cashContainer(cash, rides, network: network, waveQr: waveQr);
    await controller().open(ride);
  }

  ApiProblem problem(int status, String code) => ApiProblem(status: status, code: code, title: code);

  group('un seul paiement en file par course', () {
    test('déclaration Wave déjà en file : aucun geste d’encaissement, rien n’est envoyé', () async {
      await openWith(completedRide(), waveQr: FakeWaveQrGateway()..pending = 'w1');

      expect(state().phase, CashPhase.waveQueued);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('« Actualiser » : la déclaration a quitté la file, le geste revient', () async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..pending = 'w1';
      await openWith(completedRide(), waveQr: waveQr);
      waveQr.pending = null;

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
    });

    test('encaissement déjà en file : son suivi passe avant', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..pending = 'c1',
        waveQr: FakeWaveQrGateway()..pending = 'w1',
      );

      expect(state().phase, CashPhase.queued);
    });
  });

  group('ouverture', () {
    test('course TERMINEE avec son montant dû : prête, montant du cœur', () async {
      await openWith(completedRide(amount: 700));

      expect(state().phase, CashPhase.ready);
      expect(state().shownAmountXof, 700);
      expect(cash.recorded, isEmpty);
    });

    test('course PAYEE : « Course payée » sans mode ni montant affirmés', () async {
      await openWith(completedRide(status: RideStatus.paid, amount: 0));

      expect(state().phase, CashPhase.paid);
      expect(state().payment, isNull);
    });

    test('montant dû non servi : pas encaissable, aucun montant inventé', () async {
      await openWith(completedRide(amount: null));

      expect(state().phase, CashPhase.notCollectable);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('course qui n’est pas terminée : pas encaissable', () async {
      await openWith(demoRide(status: RideStatus.inProgress, revision: 4));

      expect(state().phase, CashPhase.notCollectable);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('encaissement resté en file (écran recréé) : retrouvé, geste non réactivé', () async {
      final FakeCashGateway fake = FakeCashGateway()..pending = 'k1';
      await openWith(completedRide(), fakeCash: fake, online: false);

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isTrue);
      await controller().confirm();
      expect(cash.recorded, isEmpty);

      cash.emit('k1', CashDone(demoPayment()));
      await settle();
      expect(state().phase, CashPhase.paid);
      expect(state().payment!.amountXof, 500);
    });

    test('file illisible : ouverture comme sans attente connue', () async {
      final FakeCashGateway fake = FakeCashGateway()..pendingError = StateError('file');
      await openWith(completedRide(), fakeCash: fake);

      expect(state().phase, CashPhase.ready);
    });
  });

  group('« Confirmer … encaissés »', () {
    test('le cœur enregistre : course payée, montant dû exact, heure du téléphone', () async {
      await openWith(completedRide(amount: 700));

      await controller().confirm();

      expect(cash.recorded.single, (demoRideId, 700, demoNow));
      expect(state().phase, CashPhase.paid);
      expect(state().payment!.method, OfferPaymentMethod.cash);
      expect(state().payment!.amountXof, 700);
      expect(state().offline, isFalse);
    });

    test('pendant l’envoi : phase sending, aucun second envoi', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..gate = Completer<void>());

      final Future<void> first = controller().confirm();
      await settle();
      expect(state().phase, CashPhase.sending);
      expect(state().sentAmountXof, 500);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));

      cash.gate!.complete();
      await first;
      expect(state().phase, CashPhase.paid);
      expect(cash.recorded, hasLength(1));
    });

    test('un second toucher après le succès n’envoie rien', () async {
      await openWith(completedRide());

      await controller().confirm();
      await controller().confirm();

      expect(cash.recorded, hasLength(1));
    });

    test('sans réseau : en file, jamais « payée », aucun doublon au second toucher', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        online: false,
      );

      await controller().confirm();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isTrue);
      expect(state().payment, isNull);
      expect(state().sentAmountXof, 500);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));
    });

    test('résultat tardif : seule la clé de la demande compte', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();

      cash.emit('autre', CashDone(demoPayment()));
      await settle();
      expect(state().phase, CashPhase.queued);

      cash.emit('k1', CashDone(demoPayment()));
      await settle();
      expect(state().phase, CashPhase.paid);
      expect(state().payment!.amountXof, 500);
      expect(state().offline, isFalse);
    });

    test('résultat tardif refusé (remise validée) : refus, course non payée', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();

      cash.emit('k1', const CashRefused(CashFailure.handoverValidated, traceId: 't-1'));
      await settle();

      expect(state().phase, CashPhase.refused);
      expect(state().failure, CashFailure.handoverValidated);
      expect(state().traceId, 't-1');
      expect(state().payment, isNull);
    });

    test('résultat tardif « déjà payée » : état payé, pas une erreur', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();

      cash.emit('k1', const CashRefused(CashFailure.alreadyCompleted));
      await settle();

      expect(state().phase, CashPhase.paid);
      expect(state().payment, isNull);
      expect(state().failure, isNull);
    });

    test('refus PAYMENT_ALREADY_COMPLETED : état payé, mode et montant non affirmés', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()
          ..answer = (String _, int _) => const CashRefused(CashFailure.alreadyCompleted),
      );

      await controller().confirm();

      expect(state().phase, CashPhase.paid);
      expect(state().payment, isNull);
    });

    test('refus CASH_HANDOVER_ALREADY_VALIDATED : refus avec référence, non payée', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()
          ..answer = (String _, int _) =>
              const CashRefused(CashFailure.handoverValidated, traceId: 't-9'),
      );

      await controller().confirm();

      expect(state().phase, CashPhase.refused);
      expect(state().failure, CashFailure.handoverValidated);
      expect(state().traceId, 't-9');
      expect(state().payment, isNull);
    });

    test('autres refus : 404, 403, refus quelconque', () async {
      for (final CashFailure failure in <CashFailure>[
        CashFailure.notFound,
        CashFailure.forbidden,
        CashFailure.refused,
        CashFailure.sessionRequired,
        CashFailure.amountChanged,
      ]) {
        await openWith(
          completedRide(),
          fakeCash: FakeCashGateway()..answer = (String _, int _) => CashRefused(failure),
        );

        await controller().confirm();

        expect(state().phase, CashPhase.refused, reason: '$failure');
        expect(state().failure, failure);
        expect(state().traceId, isNull);
      }
    });

    test('erreur interne : état incertain, rien n’est affirmé', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));

      await controller().confirm();

      expect(state().phase, CashPhase.uncertain);
      expect(state().payment, isNull);
      await controller().confirm();
      expect(cash.recorded, hasLength(1), reason: 'pas de renvoi tant que « Actualiser » n’a pas tranché');
    });

    test('réponse illisible : état incertain', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashUnknown(),
      );

      await controller().confirm();

      expect(state().phase, CashPhase.uncertain);
    });
  });

  group('« Actualiser »', () {
    test('incertain, la course relue est PAYEE : « Course payée »', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, CashPhase.paid);
    });

    test('incertain, action restée en file, course encore TERMINEE : en file, aucun second envoi', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      expect(state().phase, CashPhase.uncertain);
      // L'action a bien été mise en file malgré l'erreur interne.
      cash.pending = 'k9';

      await controller().refresh();

      expect(state().phase, CashPhase.queued);
      // La lecture de la course a réussi : le réseau répond, l'action reste en file.
      expect(state().offline, isFalse);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));

      cash.emit('k9', CashDone(demoPayment()));
      await settle();
      expect(state().phase, CashPhase.paid);
    });

    test('incertain, action restée en file, course relue PAYEE : « Course payée »', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      cash.pending = 'k9';
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, CashPhase.paid);
    });

    test('incertain, file vide, la course relue est encore TERMINEE : le geste est de nouveau possible', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
      expect(state().sentAmountXof, isNull);
    });

    test('refus « montant dû changé » : la relecture apporte le nouveau montant', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()
          ..answer = (String _, int _) => const CashRefused(CashFailure.amountChanged),
      );
      await controller().confirm();
      rides.ride = completedRide(amount: 400, revision: 6);

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
      expect(state().shownAmountXof, 400);
    });

    test('remise validée : relire la course ne rouvre pas l’encaissement', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()
          ..answer = (String _, int _) => const CashRefused(CashFailure.handoverValidated),
      );
      await controller().confirm();

      await controller().refresh();

      expect(state().phase, CashPhase.refused);
      expect(state().failure, CashFailure.handoverValidated);
    });

    test('en file, la course relue est PAYEE : « Course payée », attente terminée', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, CashPhase.paid);
      // Le résultat tardif de la demande n'est plus suivi.
      cash.emit('k1', const CashRefused(CashFailure.alreadyCompleted));
      await settle();
      expect(state().phase, CashPhase.paid);
    });

    test('en file et toujours en attente : l’attente reste, aucun doublon', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();

      await controller().refresh();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
      expect(cash.recorded, hasLength(1));
    });

    test('en file, sortie de file sans résultat et course inchangée : non prise en compte, geste refait', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();
      // L'encaissement a quitté la file sans résultat vu (refus manqué, purge par âge).
      cash.pending = null;

      await controller().refresh();

      expect(state().phase, CashPhase.expired);
      cash.answer = null;
      await controller().confirm();
      expect(cash.recorded, hasLength(2));
      expect(state().phase, CashPhase.paid);
    });

    test('sans réseau, état incertain : l’état reste, l’échec de lecture est dit, « Actualiser » reste possible', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().refresh();

      expect(state().phase, CashPhase.uncertain);
      expect(state().offline, isFalse);
      expect(state().readFailure, CashFailure.network);
    });

    test('sans réseau, encaissement en file : l’attente reste, bandeau « Hors réseau » gardé', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        online: false,
      );
      await controller().confirm();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().refresh();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isTrue);
      expect(state().readFailure, CashFailure.network);
    });

    test('lecture refusée (404) : l’état reste, l’échec de lecture est noté', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      rides.loadError = problem(404, 'RESOURCE_NOT_FOUND');

      await controller().refresh();

      expect(state().phase, CashPhase.uncertain);
      expect(state().readFailure, CashFailure.notFound);
    });

    test('lecture plus ancienne que la course connue : ignorée', () async {
      await openWith(completedRide(revision: 5));
      rides.ride = completedRide(amount: 300, revision: 4);

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
      expect(state().shownAmountXof, 500);
    });
  });

  group('état réel du réseau', () {
    test('en file avec le réseau présent : pas de « Hors réseau »', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );

      await controller().confirm();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
    });

    test('encaissement retrouvé en file avec le réseau présent : pas de « Hors réseau »', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..pending = 'k1');

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
    });

    test('incertain puis retrouvé en file avec le réseau présent : pas de « Hors réseau »', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..recordError = StateError('x'));
      await controller().confirm();
      cash.pending = 'k9';

      await controller().refresh();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
    });

    test('lecture du réseau en échec : « Hors réseau » non affiché', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      network.error = StateError('plugin');

      await controller().confirm();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
    });

    test('en file, réseau présent, lecture en délai dépassé : pas de « Hors réseau », « Actualiser » possible', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();
      rides.loadError = const NetworkUnavailable(NetworkFailure.timeout);

      await controller().refresh();

      expect(state().phase, CashPhase.queued);
      expect(state().offline, isFalse);
      expect(state().readFailure, CashFailure.network);
      expect(cash.recorded, hasLength(1));
    });

    test('en file, réseau présent, sortie de file sans résultat : non prise en compte', () async {
      final FakeCashGateway fake = FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1');
      await openWith(completedRide(), fakeCash: fake);
      await controller().confirm();
      cash.pending = null;

      await controller().refresh();

      expect(state().phase, CashPhase.expired);
    });
  });

  group('retour du réseau', () {
    Future<void> queuedOffline() async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        online: false,
      );
      await controller().confirm();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().refresh();
      expect(state().offline, isTrue);
      expect(controller().watchesNetwork, isTrue);
      rides.loadError = null;
      rides.loaded.clear();
    }

    test('en file hors réseau, le réseau revient : bandeau retiré, course relue une fois, aucun second envoi', () async {
      await queuedOffline();

      network.changes.add(true);
      await settle();
      await settle();

      expect(state().offline, isFalse);
      expect(state().readFailure, isNull);
      expect(state().phase, CashPhase.queued);
      expect(rides.loaded, hasLength(1));
      expect(cash.recorded, hasLength(1));
    });

    test('le réseau revient et la course est payée : « Course payée »', () async {
      await queuedOffline();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      network.changes.add(true);
      await settle();
      await settle();

      expect(state().phase, CashPhase.paid);
      expect(cash.recorded, hasLength(1));
    });

    test('perte du réseau : rien ne change', () async {
      await queuedOffline();

      network.changes.add(false);
      await settle();

      expect(state().offline, isTrue);
      expect(rides.loaded, isEmpty);
    });

    test('hors encaissement en file : le retour du réseau ne relit rien', () async {
      await openWith(completedRide());
      rides.loaded.clear();

      network.changes.add(true);
      await settle();

      expect(state().phase, CashPhase.ready);
      expect(rides.loaded, isEmpty);
    });

    test('abonnement fermé à la destruction du contrôleur', () async {
      final FakeNetworkStatus fake = FakeNetworkStatus();
      final ProviderContainer own = ProviderContainer(
        overrides: <Override>[
          cashGatewayProvider.overrideWithValue(FakeCashGateway()),
          rideGatewayProvider.overrideWithValue(FakeRideGateway()),
          networkStatusProvider.overrideWithValue(fake),
        ],
      );
      own.read(cashControllerProvider);
      expect(fake.changes.hasListener, isTrue);

      own.dispose();

      expect(fake.changes.hasListener, isFalse);
    });
  });

  group('clé d’idempotence', () {
    test('une demande en file n’est jamais renvoyée sous une autre clé par un toucher', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );

      await controller().confirm();
      await controller().confirm();
      await controller().refresh();
      await controller().confirm();

      expect(cash.recorded, hasLength(1));
    });
  });

  group('course payée pendant l’encaissement (paiement Wave arrivé)', () {
    DriverRide paidRide() => completedRide(status: RideStatus.paid, revision: 6);

    test('rien d’envoyé : la demande d’espèces se retire, « déjà payée » sans mode ni montant', () async {
      await openWith(completedRide());
      expect(state().phase, CashPhase.ready);

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, CashPhase.paid);
      expect(state().payment, isNull);
      expect(state().ride!.status, RideStatus.paid);
      // Le geste ne part plus.
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('course non encaissable (montant dû non servi) : même retrait', () async {
      await openWith(completedRide(amount: null));
      expect(state().phase, CashPhase.notCollectable);

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, CashPhase.paid);
    });

    test('encaissement en file : le flux existant est gardé', () async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();
      expect(state().phase, CashPhase.queued);

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, CashPhase.queued);
      expect(state().payment, isNull);
      // Le cœur dira « déjà payée » : état payé, géré comme avant.
      cash.emit('k1', const CashRefused(CashFailure.alreadyCompleted));
      await settle();
      expect(state().phase, CashPhase.paid);
    });

    test('envoi en cours : le flux existant est gardé', () async {
      final FakeCashGateway fake = FakeCashGateway()..gate = Completer<void>();
      await openWith(completedRide(), fakeCash: fake);
      final Future<void> sending = controller().confirm();
      await settle();
      expect(state().phase, CashPhase.sending);

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, CashPhase.sending);
      fake.gate!.complete();
      await sending;
    });

    test('course relue encore non payée : ignorée', () async {
      await openWith(completedRide());

      controller().ridePaidElsewhere(completedRide());

      expect(state().phase, CashPhase.ready);
    });

    Future<void> openExpired() async {
      await openWith(
        completedRide(),
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      );
      await controller().confirm();
      // L'encaissement a quitté la file sans résultat vu : le geste est à refaire.
      cash.pending = null;
      await controller().refresh();
      expect(state().phase, CashPhase.expired);
    }

    test('encaissement expiré : la course vue payée retire le geste, « déjà payée »', () async {
      await openExpired();

      controller().ridePaidElsewhere(paidRide());

      expect(state().phase, CashPhase.paid);
      expect(state().payment, isNull);
      expect(state().ride!.status, RideStatus.paid);
      final int sent = cash.recorded.length;
      await controller().confirm();
      expect(cash.recorded, hasLength(sent));
    });

    test('encaissement expiré : la relecture régulière qui trouve la course payée retire le geste', () async {
      await openExpired();
      rides.ride = paidRide();

      await controller().followPayment();

      expect(state().phase, CashPhase.paid);
      final int sent = cash.recorded.length;
      await controller().confirm();
      expect(cash.recorded, hasLength(sent));
    });

    group('relecture régulière : l’écran de la course est averti', () {
      Future<void> openRideScreen() async {
        await container.read(rideControllerProvider.notifier).open(demoRideId);
        expect(container.read(rideControllerProvider).phase, RidePhase.completed);
      }

      RideStatus? rideScreenStatus() => container.read(rideControllerProvider).ride?.status;

      test('course trouvée payée : l’écran de la course la voit payée', () async {
        await openWith(completedRide());
        await openRideScreen();
        rides.ride = paidRide();

        await controller().followPayment();

        expect(state().phase, CashPhase.paid);
        expect(rideScreenStatus(), RideStatus.paid);
        expect(container.read(rideControllerProvider).paidAfterWait, isTrue);
      });

      test('course trouvée payée : les relectures suivantes ne changent plus l’écran de la course', () async {
        await openWith(completedRide());
        await openRideScreen();
        rides.ride = paidRide();

        await controller().followPayment();
        final RideState after = container.read(rideControllerProvider);
        // Les relectures suivantes sont sans effet : l’encaissement est payé.
        await controller().followPayment();

        expect(container.read(rideControllerProvider), same(after));
      });

      test('course relue non payée : l’écran de la course reste inchangé', () async {
        await openWith(completedRide());
        await openRideScreen();

        await controller().followPayment();

        expect(state().phase, CashPhase.ready);
        expect(rideScreenStatus(), RideStatus.completed);
      });

      test('échec de lecture : l’écran de la course reste inchangé', () async {
        await openWith(completedRide());
        await openRideScreen();
        rides.ride = paidRide();
        rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

        await controller().followPayment();

        expect(state().phase, CashPhase.ready);
        expect(rideScreenStatus(), RideStatus.completed);
      });

      test('aucun écran de la course ouvert : l’encaissement se règle sans erreur', () async {
        await openWith(completedRide());
        rides.ride = paidRide();

        await controller().followPayment();

        expect(state().phase, CashPhase.paid);
        expect(container.read(rideControllerProvider).ride, isNull);
      });

      test('course vue payée par l’écran de la course : pas de seconde notification', () async {
        await openWith(completedRide());
        await openRideScreen();
        final RideState before = container.read(rideControllerProvider);

        controller().ridePaidElsewhere(paidRide());

        expect(state().phase, CashPhase.paid);
        expect(container.read(rideControllerProvider), same(before));
      });
    });

    test('encaissement expiré, course relue encore non payée : le geste reste', () async {
      await openExpired();

      controller().ridePaidElsewhere(completedRide());

      expect(state().phase, CashPhase.expired);
    });
  });

  group('déclaration Wave sortie de la file : la relecture tranche', () {
    Future<FakeWaveQrGateway> openWaveQueued() async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..pending = 'w1';
      await openWith(completedRide(), waveQr: waveQr);
      expect(state().phase, CashPhase.waveQueued);
      waveQr.pending = null;
      return waveQr;
    }

    test('relecture en échec : l’état bloquant reste, avec le message d’échec', () async {
      await openWaveQueued();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controller().refresh();

      expect(state().phase, CashPhase.waveQueued);
      expect(state().readFailure, CashFailure.network);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('relecture en échec puis réussie : le geste revient', () async {
      await openWaveQueued();
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controller().refresh();
      rides.loadError = null;

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
      expect(state().readFailure, isNull);
    });

    test('relecture : course PAYEE, état payé et aucun geste', () async {
      await openWaveQueued();
      rides.ride = completedRide(status: RideStatus.paid, revision: 6);

      await controller().refresh();

      expect(state().phase, CashPhase.paid);
    });

    test('relecture : course TERMINEE, le geste est rendu', () async {
      await openWaveQueued();

      await controller().refresh();

      expect(state().phase, CashPhase.ready);
    });
  });

  group('course payée : suite après la sortie de l’écran (retour Android, réouverture)', () {
    Future<void> openRideScreen() async {
      await container.read(rideControllerProvider.notifier).open(demoRideId);
      expect(container.read(rideControllerProvider).phase, RidePhase.completed);
    }

    test('encaissement réussi puis réouverture avec la course capturée avant : aucun geste, état payé', () async {
      final DriverRide captured = completedRide();
      await openWith(captured);
      await openRideScreen();

      await controller().confirm();
      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);
      expect(cash.recorded, hasLength(1));

      rides.ride = completedRide(status: RideStatus.paid, revision: 6);
      await controller().open(captured);

      expect(state().phase, CashPhase.paid);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));
    });

    test('résultat tardif de la file : l’écran de la course voit la course payée', () async {
      await openWith(completedRide(), fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'), online: false);
      await openRideScreen();
      await controller().confirm();
      expect(container.read(rideControllerProvider).ride!.status, RideStatus.completed);

      cash.emit('k1', CashDone(demoPayment()));
      await settle();

      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);
    });

    test('ouverture : erreur du cœur à la lecture (503), aucun geste tant qu’elle n’a pas réussi', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const ApiProblem(status: 503, traceId: 'T-9');
      await openWith(completedRide(), fakeRides: failing);

      expect(state().phase, CashPhase.notCollectable);
      expect(state().readFailure, isNotNull);
      expect(state().readFailure, isNot(CashFailure.network));
      await controller().confirm();
      expect(cash.recorded, isEmpty);

      failing.loadError = null;
      await controller().refresh();
      expect(state().phase, CashPhase.ready);
    });

    test('ouverture : accès refusé par le cœur (403), aucun geste', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const ApiProblem(status: 403, traceId: 'T-8');
      await openWith(completedRide(), fakeRides: failing);

      expect(state().phase, CashPhase.notCollectable);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    test('ouverture sans réseau, lecture en échec : le geste est rendu et l’encaissement part en file', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await openWith(
        completedRide(),
        fakeRides: failing,
        fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        online: false,
      );

      expect(state().phase, CashPhase.ready);
      expect(state().readFailure, isNull);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));
      expect(state().phase, CashPhase.queued);
    });

    test('ouverture sans réseau, lecture en échec, déclaration Wave en file : aucun geste', () async {
      final FakeRideGateway failing = FakeRideGateway(ride: completedRide())
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await openWith(completedRide(), fakeRides: failing, waveQr: FakeWaveQrGateway()..pending = 'w1', online: false);

      expect(state().phase, CashPhase.waveQueued);
      await controller().confirm();
      expect(cash.recorded, isEmpty);
    });

    group('ouverture, réseau actif et point de jeton de Keycloak en panne (#699)', () {
      FakeRideGateway down([DriverRide? known]) =>
          FakeRideGateway(ride: known ?? completedRide())..loadError = const TokenRefreshUnavailable();

      test('le geste reste offert avec le montant de la course connue, et l’encaissement part en file', () async {
        await openWith(
          completedRide(amount: 700),
          fakeRides: down(completedRide(amount: 700)),
          fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        );

        expect(state().phase, CashPhase.ready);
        expect(state().readFailure, isNull);
        expect(state().offline, isFalse, reason: 'le réseau est actif : pas de bandeau « Hors réseau »');
        expect(state().shownAmountXof, 700);
        await controller().confirm();
        expect(cash.recorded.single.$2, 700);
        expect(state().phase, CashPhase.queued);
        expect(state().phase, isNot(CashPhase.paid), reason: 'jamais « Course payée » avant le cœur');
      });

      test('une seule action, une seule clé : un second toucher n’envoie rien', () async {
        await openWith(
          completedRide(),
          fakeRides: down(),
          fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        );

        await controller().confirm();
        await controller().confirm();

        expect(cash.recorded, hasLength(1));
        expect(cash.pending, 'k1');
      });

      test('retour de Keycloak : le résultat tardif de la même clé règle l’encaissement', () async {
        await openWith(
          completedRide(),
          fakeRides: down(),
          fakeCash: FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        );
        await controller().confirm();

        cash.emit('k1', CashDone(demoPayment()));
        await settle();

        expect(state().phase, CashPhase.paid);
        expect(cash.recorded, hasLength(1));
      });

      test('course jamais lue (montant dû non servi) : aucun montant inventé, aucun geste', () async {
        final DriverRide unread = completedRide(amount: null);
        await openWith(unread, fakeRides: down(unread));

        expect(state().phase, CashPhase.notCollectable);
        await controller().confirm();
        expect(cash.recorded, isEmpty);
      });

      test('encaissement déjà en file : son suivi passe avant, le geste n’est pas rendu', () async {
        await openWith(completedRide(), fakeRides: down(), fakeCash: FakeCashGateway()..pending = 'k0');

        expect(state().phase, CashPhase.queued);
        await controller().confirm();
        expect(cash.recorded, isEmpty);
      });

      test('déclaration Wave déjà en file : aucun geste d’encaissement', () async {
        await openWith(completedRide(), fakeRides: down(), waveQr: FakeWaveQrGateway()..pending = 'w1');

        expect(state().phase, CashPhase.waveQueued);
        await controller().confirm();
        expect(cash.recorded, isEmpty);
      });

      test('course payée sur ce téléphone (paymentRecorded) : état payé, aucun geste', () async {
        final DriverRide captured = completedRide();
        await openWith(captured);
        await openRideScreen();
        await controller().confirm();
        expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);

        rides.loadError = const TokenRefreshUnavailable();
        await controller().open(captured);

        expect(state().phase, CashPhase.paid);
        await controller().confirm();
        expect(cash.recorded, hasLength(1));
      });

      test('vrai refus (401 définitif, téléphone révoqué, compte désactivé) : aucun geste, comme avant', () async {
        for (final ApiProblem refusal in <ApiProblem>[
          problem(401, 'UNAUTHENTICATED'),
          problem(403, 'TABLET_REVOKED'),
          problem(403, 'ACCOUNT_DISABLED'),
        ]) {
          await openWith(completedRide(), fakeRides: FakeRideGateway(ride: completedRide())..loadError = refusal);

          expect(state().phase, CashPhase.notCollectable, reason: '${refusal.code}');
          await controller().confirm();
          expect(cash.recorded, isEmpty, reason: '${refusal.code}');
        }
      });
    });

    test('ouverture sans réseau, course locale déjà payée (paymentRecorded) : état payé, aucun geste', () async {
      final DriverRide captured = completedRide();
      await openWith(captured);
      await openRideScreen();
      await controller().confirm();
      expect(container.read(rideControllerProvider).ride!.status, RideStatus.paid);
      expect(cash.recorded, hasLength(1));

      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      network.online = false;
      await controller().open(captured);

      expect(state().phase, CashPhase.paid);
      await controller().confirm();
      expect(cash.recorded, hasLength(1));
    });
  });
}
