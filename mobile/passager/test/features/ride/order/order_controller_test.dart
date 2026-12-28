import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/order_models.dart';
import 'package:passager/features/ride/price/price_providers.dart';

import '../destination/support.dart' show sampleLandmarks;
import '../price/support.dart';
import 'support.dart';

/// Conteneur sans écran : le contrôleur de commande, son faux cœur et sa session.
class Rig {
  Rig({SessionState? session, OrderBackend? backend})
    : backend = backend ?? OrderBackend(),
      fakeSession = FakeSession(session ?? signedInSession()) {
    container = ProviderContainer(
      overrides: orderOverrides(this.backend, fakeSession, generatedKeys, estimateKeys),
    );
    chooseTrip(container);
    container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.wave);
  }

  final OrderBackend backend;
  final FakeSession fakeSession;
  final List<String> generatedKeys = <String>[];
  final List<String> estimateKeys = <String>[];
  late final ProviderContainer container;

  OrderController get controller => container.read(orderProvider.notifier);
  OrderState get state => container.read(orderProvider);

  /// Laisse la session de test se lire.
  Future<void> ready() => container.read(sessionControllerProvider.future);
}

void main() {
  late Rig rig;

  Future<Rig> start({SessionState? session, OrderBackend? backend}) async {
    rig = Rig(session: session, backend: backend);
    addTearDown(rig.container.dispose);
    await rig.ready();
    // Le contrôleur écoute la session dès sa création.
    rig.container.read(orderProvider);
    return rig;
  }

  group('une clé par tentative', () {
    test('la clé est générée une fois et reprise à chaque renvoi tant que la réponse n\'est pas définitive', () async {
      final Rig r = await start();
      r.backend.rideScript
        ..add(const NetworkUnavailable(NetworkFailure.unreachable))
        ..add(const NetworkUnavailable(NetworkFailure.timeout))
        ..add(problem(503));

      await r.controller.order(signedIn: true);
      await r.controller.order(signedIn: true);
      await r.controller.order(signedIn: true);
      await r.controller.order(signedIn: true);

      expect(r.backend.rides, hasLength(4));
      expect(r.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
      expect(r.generatedKeys, hasLength(1));
      expect(r.state.phase, OrderPhase.placed);
      expect(r.backend.authenticatedEstimates, hasLength(1));
    });

    test('une réponse définitive clôt la tentative : la commande suivante a une nouvelle clé', () async {
      final Rig r = await start();
      r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));

      await r.controller.order(signedIn: true);
      expect(r.state.failure, OrderFailureKind.rideAlreadyOpen);
      await r.controller.order(signedIn: true);

      expect(r.backend.rides.map((PostedCall c) => c.idempotencyKey), <String>[
        testKeys[0],
        testKeys[1],
      ]);
    });

    test('après une course créée, la commande suivante repart d\'une nouvelle clé', () async {
      final Rig r = await start();
      await r.controller.order(signedIn: true);
      expect(r.state.phase, OrderPhase.placed);

      r.container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.cash);
      await r.controller.order(signedIn: true);

      expect(r.backend.rides.map((PostedCall c) => c.idempotencyKey), <String>[
        testKeys[0],
        testKeys[1],
      ]);
    });

    test('un autre mode de paiement ou une autre destination change la clé', () async {
      final Rig r = await start();
      r.backend.rideScript
        ..add(const NetworkUnavailable(NetworkFailure.unreachable))
        ..add(const NetworkUnavailable(NetworkFailure.unreachable))
        ..add(const NetworkUnavailable(NetworkFailure.unreachable));

      await r.controller.order(signedIn: true);
      r.container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.cash);
      await r.controller.order(signedIn: true);
      r.container
          .read(destinationSelectionProvider.notifier)
          .select(sampleLandmarks.firstWhere((l) => l.id == 'hopital'));
      await r.controller.order(signedIn: true);

      expect(r.backend.rides.map((PostedCall c) => c.idempotencyKey), <String>[
        testKeys[0],
        testKeys[1],
        testKeys[2],
      ]);
    });

    test('au renvoi, l\'estimation avec jeton déjà obtenue est reprise (corps identique)', () async {
      final Rig r = await start();
      r.backend.rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await r.controller.order(signedIn: true);
      await r.controller.order(signedIn: true);

      expect(r.backend.authenticatedEstimates, hasLength(1));
      expect(r.backend.rides[1].body, r.backend.rides[0].body);
    });
  });

  group('envoi unique', () {
    test('deux ordres coup sur coup : une seule course', () async {
      final Rig r = await start();

      final Future<void> first = r.controller.order(signedIn: true);
      final Future<void> second = r.controller.order(signedIn: true);
      await Future.wait(<Future<void>>[first, second]);

      expect(r.backend.rides, hasLength(1));
      expect(r.backend.authenticatedEstimates, hasLength(1));
    });

    test('l\'état passe par « envoi en cours » avant la réponse', () async {
      final Rig r = await start();
      final List<OrderPhase> phases = <OrderPhase>[];
      r.container.listen<OrderState>(
        orderProvider,
        (OrderState? previous, OrderState next) => phases.add(next.phase),
      );

      await r.controller.order(signedIn: true);

      expect(phases, <OrderPhase>[OrderPhase.sending, OrderPhase.placed]);
    });

    test('sans trajet ou sans mode choisi : rien n\'est envoyé', () async {
      final Rig r = await start();
      r.container.read(paymentChoiceProvider.notifier).reset();

      await r.controller.order(signedIn: true);

      expect(r.backend.rides, isEmpty);
      expect(r.backend.estimates.where((PostedCall c) => c.authenticated), isEmpty);
      expect(r.state.phase, OrderPhase.idle);
    });
  });

  group('mode de paiement remis à zéro', () {
    test('après la course créée', () async {
      final Rig r = await start();

      await r.controller.order(signedIn: true);

      expect(r.container.read(paymentChoiceProvider), isNull);
      expect(r.state.ride!.destinationName, 'Gare routière');
      expect(r.state.ride!.paymentMethod, PassengerPaymentMethod.wave);
    });

    test('pas après un échec : le passager garde son choix pour réessayer', () async {
      final Rig r = await start();
      r.backend.rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await r.controller.order(signedIn: true);

      expect(r.container.read(paymentChoiceProvider), PassengerPaymentMethod.wave);
    });
  });

  group('connexion au moment de commander', () {
    test('sans session : la commande attend, la clé est fixée, rien ne part', () async {
      final Rig r = await start(session: signedOutSession());

      await r.controller.order(signedIn: false);

      expect(r.state.phase, OrderPhase.awaitingLogin);
      expect(r.generatedKeys, <String>[testKeys[0]]);
      expect(r.backend.rides, isEmpty);
      expect(r.backend.authenticatedEstimates, isEmpty);
    });

    test('session ouverte : la commande en attente part d\'elle-même, avec la clé déjà fixée', () async {
      final Rig r = await start(session: signedOutSession());
      await r.controller.order(signedIn: false);

      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);

      expect(r.backend.rides, hasLength(1));
      expect(r.backend.rides.single.idempotencyKey, testKeys[0]);
      expect(r.generatedKeys, hasLength(1));
      expect(r.state.phase, OrderPhase.placed);
    });

    test('un simple renouvellement de la session ne lance pas la commande en attente', () async {
      final Rig r = await start();
      await r.controller.order(signedIn: false);
      expect(r.state.phase, OrderPhase.awaitingLogin);

      // La session déjà ouverte est republiée avec des jetons neufs : ce n'est pas une connexion.
      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);

      expect(r.backend.rides, isEmpty);
      expect(r.state.phase, OrderPhase.awaitingLogin);
    });

    test('session finie pendant l\'envoi : la commande attend la connexion, repart une fois, même clé', () async {
      final Rig r = await start();
      r.fakeSession.endsSession = true;
      r.backend.rideScript
        ..add(problem(401))
        ..add(problem(401));

      await r.controller.order(signedIn: true);

      expect(r.fakeSession.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
      expect(r.state.phase, OrderPhase.awaitingLogin);
      expect(r.backend.rides, hasLength(2), reason: 'envoi, puis renvoi après le renouvellement');

      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);

      expect(r.backend.rides, hasLength(3));
      expect(r.backend.rides[2].idempotencyKey, testKeys[0], reason: 'la même tentative, la même clé');
      expect(r.generatedKeys, hasLength(1));
      expect(r.state.phase, OrderPhase.placed);
    });

    test('session finie pendant l\'envoi, autre compte à la reconnexion : rien n\'est envoyé sous lui', () async {
      final Rig r = await start();
      r.fakeSession.endsSession = true;
      r.backend.rideScript
        ..add(problem(401))
        ..add(problem(401));
      await r.controller.order(signedIn: true);
      expect(r.state.phase, OrderPhase.awaitingLogin);

      r.fakeSession.openSession(userId: 'u-2');
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);

      expect(r.backend.rides, hasLength(2));
      expect(r.state.phase, OrderPhase.idle);
    });

    test('connexion fermée sans se connecter : la commande est abandonnée, « Commander » repart', () async {
      final Rig r = await start();
      r.fakeSession.endsSession = true;
      r.backend.rideScript
        ..add(problem(401))
        ..add(problem(401));
      await r.controller.order(signedIn: true);

      r.controller.abandonLogin();

      expect(r.state.phase, OrderPhase.failed);
      expect(r.state.failure, OrderFailureKind.sessionExpired);

      // Une connexion sans rapport ensuite ne lance rien.
      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);
      expect(r.backend.rides, hasLength(2));
      expect(r.state.phase, OrderPhase.failed);
    });

    test('sans session au départ, connexion fermée : retour à l\'état libre, même clé au nouvel appui', () async {
      final Rig r = await start(session: signedOutSession());
      await r.controller.order(signedIn: false);

      r.controller.abandonLogin();
      expect(r.state.phase, OrderPhase.idle);

      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);
      expect(r.backend.rides, isEmpty);

      await r.controller.order(signedIn: true);
      expect(r.generatedKeys, hasLength(1));
      expect(r.backend.rides.single.idempotencyKey, testKeys[0]);
    });

    test('réponse 201 arrivée après la fin de session : pas gardée, un autre compte ne la voit pas', () async {
      final Rig r = await start();
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      r.backend.rideScript.add(held);
      final Future<void> ordering = r.controller.order(signedIn: true);
      await pumpEventQueue();
      expect(r.backend.rides, hasLength(1));

      r.fakeSession.closeSession();
      held.complete(rideResponse());
      await ordering;

      expect(r.state.phase, OrderPhase.awaitingLogin, reason: 'même clé à la reconnexion');
      expect(r.state.ride, isNull);

      r.fakeSession.openSession(userId: 'u-2');
      await pumpEventQueue();

      expect(r.state.ride, isNull);
      expect(r.state.phase, OrderPhase.idle);
      expect(r.backend.rides, hasLength(1), reason: 'rien n\'est envoyé sous u-2');
    });

    test('course retrouvée après un 409 sous un autre compte : oubliée', () async {
      final Rig r = await start();
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      r.backend.rideScript.add(held);
      r.backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide()]));
      final Future<void> ordering = r.controller.order(signedIn: true);
      await pumpEventQueue();

      r.fakeSession.openSession(userId: 'u-2');
      held.completeError(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      await ordering;

      expect(r.state.ride, isNull);
      expect(r.state.phase, OrderPhase.idle);
    });

    test('resume() sous un autre compte : la tentative est abandonnée, la suivante a une clé neuve', () async {
      final Rig r = await start();
      r.fakeSession.endsSession = true;
      r.backend.rideScript
        ..add(problem(401))
        ..add(problem(401));
      await r.controller.order(signedIn: true);
      expect(r.state.phase, OrderPhase.awaitingLogin);

      r.fakeSession.openSession(userId: 'u-2');
      await pumpEventQueue();
      expect(r.state.phase, OrderPhase.idle);
      expect(r.backend.rides, hasLength(2));

      await r.controller.order(signedIn: true);
      expect(r.backend.rides.last.idempotencyKey, testKeys[1]);
      expect(r.generatedKeys, hasLength(2));
      expect(r.estimateKeys, hasLength(2), reason: 'estimation neuve aussi');
    });

    test('order() sous un autre compte que celui de la tentative gardée : clé et estimation neuves', () async {
      final Rig r = await start();
      r.fakeSession.endsSession = true;
      r.backend.rideScript
        ..add(problem(401))
        ..add(problem(401));
      await r.controller.order(signedIn: true);
      r.controller.abandonLogin();
      expect(r.state.phase, OrderPhase.failed);

      r.fakeSession.openSession(userId: 'u-2');
      await pumpEventQueue();
      expect(r.backend.rides, hasLength(2), reason: 'la connexion seule ne lance rien');
      await r.controller.order(signedIn: true);

      expect(r.backend.rides.last.idempotencyKey, testKeys[1]);
      expect(r.estimateKeys, hasLength(2));
      expect(r.state.phase, OrderPhase.placed);
    });

    test('compte désactivé pendant l\'envoi : échec « compte désactivé », pas d\'attente de connexion', () async {
      final Rig r = await start();
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      r.backend.rideScript.add(held);
      r.fakeSession.endsSession = true;
      final Future<void> ordering = r.controller.order(signedIn: true);
      await pumpEventQueue();

      await r.fakeSession.endBecause(SessionEndReason.accountDisabled);
      held.complete(rideResponse());
      await ordering;

      expect(r.state.phase, OrderPhase.failed);
      expect(r.state.failure, OrderFailureKind.accountDisabled);
    });

    test('connexion fermée pendant l\'envoi : la fin de session ne laisse pas une commande en attente', () async {
      final Rig r = await start();
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      r.backend.rideScript.add(held);
      final Future<void> ordering = r.controller.order(signedIn: true);
      await pumpEventQueue();

      r.fakeSession.closeSession();
      r.controller.abandonLogin();
      held.complete(rideResponse());
      await ordering;

      expect(r.state.phase, OrderPhase.failed);
      expect(r.state.failure, OrderFailureKind.sessionExpired);
    });

    test('une session ouverte sans commande en attente n\'envoie rien', () async {
      final Rig r = await start(session: signedOutSession());

      r.fakeSession.openSession();
      await Future<void>.delayed(Duration.zero);

      expect(r.backend.rides, isEmpty);
      expect(r.state.phase, OrderPhase.idle);
    });
  });

  group('échecs de l\'estimation avec jeton', () {
    test('hors zone, trop de demandes, 401 : classés comme à la commande', () async {
      final Map<Object, OrderFailureKind> cases = <Object, OrderFailureKind>{
        problem(422, code: 'OUTSIDE_SERVICE_AREA'): OrderFailureKind.outsideZone,
        problem(429): OrderFailureKind.busy,
        problem(401): OrderFailureKind.sessionExpired,
        problem(403, code: 'ACCOUNT_DISABLED'): OrderFailureKind.accountDisabled,
        problem(500): OrderFailureKind.failed,
        const NetworkUnavailable(NetworkFailure.unreachable): OrderFailureKind.offline,
      };
      for (final MapEntry<Object, OrderFailureKind> entry in cases.entries) {
        final OrderBackend backend = OrderBackend()..estimateFailure = entry.key;
        final Rig r = await start(backend: backend);

        await r.controller.order(signedIn: true);

        expect(r.state.failure, entry.value, reason: '${entry.key}');
        expect(r.backend.rides, isEmpty);
      }
    });

    test('une estimation sans identifiant n\'est jamais envoyée', () async {
      final OrderBackend backend = OrderBackend()..omitEstimateId = true;
      final Rig r = await start(backend: backend);

      await r.controller.order(signedIn: true);

      expect(r.state.failure, OrderFailureKind.failed);
      expect(r.backend.rides, isEmpty);
    });
  });

  group('fin du suivi', () {
    test('finish() remet la commande à zéro et oublie la tentative', () async {
      final Rig r = await start();
      await r.controller.order(signedIn: true);

      r.controller.finish();

      expect(r.state.phase, OrderPhase.idle);
      expect(r.state.ride, isNull);
    });
  });

  group('course ouverte retrouvée', () {
    test('409 course déjà ouverte : la course existante est reprise, sans message d\'erreur', () async {
      final Rig r = await start();
      r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      r.backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));

      await r.controller.order(signedIn: true);

      expect(r.state.phase, OrderPhase.placed);
      expect(r.state.failure, isNull);
      expect(r.state.ride!.status, 'RECHERCHE');
      expect(r.backend.rides, hasLength(1), reason: 'aucune seconde commande');
      expect(r.backend.listCalls, hasLength(1));
      expect(r.container.read(paymentChoiceProvider), isNull);
    });

    test('409 sans course retrouvée (lecture en échec) : le message reste', () async {
      final Rig r = await start();
      r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      r.backend.listScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await r.controller.order(signedIn: true);

      expect(r.state.phase, OrderPhase.failed);
      expect(r.state.failure, OrderFailureKind.rideAlreadyOpen);
    });

    test('409 avec une course ouverte à tout statut que le suivi décrit : elle est reprise', () async {
      for (final String status in <String>['TERMINEE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE']) {
        final Rig r = await start();
        r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
        r.backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: status)]));

        await r.controller.order(signedIn: true);

        expect(r.state.phase, OrderPhase.placed, reason: status);
        expect(r.state.ride!.status, status, reason: status);
      }
    });

    test('409 avec une course PAYEE ou ANNULEE seulement : le message reste', () async {
      for (final String status in <String>['PAYEE', 'ANNULEE']) {
        final Rig r = await start();
        r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
        r.backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: status)]));

        await r.controller.order(signedIn: true);

        expect(r.state.phase, OrderPhase.failed, reason: status);
        expect(r.state.failure, OrderFailureKind.rideAlreadyOpen, reason: status);
      }
    });

    test('un autre échec ne relit pas les courses', () async {
      final Rig r = await start();
      r.backend.rideScript.add(problem(422, code: 'OUTSIDE_SERVICE_AREA'));

      await r.controller.order(signedIn: true);

      expect(r.state.failure, OrderFailureKind.outsideZone);
      expect(r.backend.listCalls, isEmpty);
    });

    test('au lancement : une course ouverte passe en suivi', () async {
      final Rig r = await start();
      r.backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'DEMANDEE')]));

      expect(await r.controller.recoverOpenRide(), isTrue);

      expect(r.state.phase, OrderPhase.placed);
      expect(r.state.ride!.status, 'DEMANDEE');
    });

    test('au lancement : aucune course ouverte, rien ne change', () async {
      final Rig r = await start();
      r.backend.listScript.add(ridePage(<Map<String, Object?>>[
        listedRide(status: 'PAYEE'),
        listedRide(status: 'ANNULEE'),
      ]));

      expect(await r.controller.recoverOpenRide(), isFalse);

      expect(r.state.phase, OrderPhase.idle);
    });

    test('au lancement : sans réseau ou erreur du cœur, rien ne change et rien ne plante', () async {
      for (final Object error in <Object>[
        const NetworkUnavailable(NetworkFailure.unreachable),
        problem(500),
        problem(401),
      ]) {
        final Rig r = await start();
        r.backend.listScript.add(error);

        expect(await r.controller.recoverOpenRide(), isFalse, reason: '$error');

        expect(r.state.phase, OrderPhase.idle);
      }
    });

    test('au lancement : session changée pendant la lecture, rien n\'est repris', () async {
      final Rig r = await start();
      final Completer<ApiResponse> page = Completer<ApiResponse>();
      r.backend.listScript.add(page);

      final Future<bool> recovering = r.controller.recoverOpenRide();
      r.fakeSession.epoch++;
      page.complete(ridePage(<Map<String, Object?>>[listedRide()]));

      expect(await recovering, isFalse);
      expect(r.state.phase, OrderPhase.idle);
    });

    test('409 : session changée pendant la lecture, la course n\'est pas reprise', () async {
      final Rig r = await start();
      final Completer<ApiResponse> page = Completer<ApiResponse>();
      r.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      r.backend.listScript.add(page);

      final Future<void> ordering = r.controller.order(signedIn: true);
      await pumpEventQueue();
      r.fakeSession.epoch++;
      page.complete(ridePage(<Map<String, Object?>>[listedRide()]));
      await ordering;

      expect(r.state.phase, OrderPhase.failed);
      expect(r.state.failure, OrderFailureKind.rideAlreadyOpen);
    });

    test('deux demandes en même temps (lancement et suivi) : une seule lecture, même résultat', () async {
      final Rig r = await start();
      final Completer<ApiResponse> page = Completer<ApiResponse>();
      r.backend.listScript.add(page);

      final Future<bool> first = r.controller.recoverOpenRide();
      final Future<bool> second = r.controller.reopenOpenRide();
      page.complete(ridePage(<Map<String, Object?>>[listedRide()]));

      expect(await first, isTrue);
      expect(await second, isTrue);
      expect(r.backend.listCalls, hasLength(1));
      expect(r.state.phase, OrderPhase.placed);
    });

    test('une lecture partie sous une autre session n\'est pas partagée avec la nouvelle', () async {
      final Rig r = await start();
      final Completer<ApiResponse> stale = Completer<ApiResponse>();
      r.backend.listScript
        ..add(stale)
        ..add(ridePage(<Map<String, Object?>>[listedRide()]));

      final Future<bool> before = r.controller.recoverOpenRide();
      r.fakeSession.epoch++;
      final Future<bool> after = r.controller.recoverOpenRide();
      // La lecture de l'ancienne session rend la course d'un autre compte.
      stale.complete(
        ridePage(<Map<String, Object?>>[
          <String, Object?>{...listedRide(), 'id': 'dddddddd-1111-4222-8333-444455556666'},
        ]),
      );

      expect(await before, isFalse);
      expect(await after, isTrue);
      expect(r.backend.listCalls, hasLength(2));
      expect(r.state.phase, OrderPhase.placed);
      expect(r.state.ride!.id, rideId, reason: 'seule la course du nouveau compte est gardée');
    });

    test('une lecture terminée n\'empêche pas la suivante', () async {
      final Rig r = await start();
      r.backend.listScript.add(ridePage(<Map<String, Object?>>[]));

      expect(await r.controller.recoverOpenRide(), isFalse);
      expect(await r.controller.recoverOpenRide(), isFalse);

      expect(r.backend.listCalls, hasLength(2));
    });

    test('au lancement : une commande déjà en cours n\'est pas écrasée, aucune lecture', () async {
      final Rig r = await start();
      await r.controller.order(signedIn: true);
      expect(r.state.phase, OrderPhase.placed);

      expect(await r.controller.recoverOpenRide(), isFalse);

      expect(r.backend.listCalls, isEmpty);
    });
  });
}
