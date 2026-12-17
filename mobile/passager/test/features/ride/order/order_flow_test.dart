import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/price_route.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../price/support.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

/// Le bouton de la barre de commande, actif (il a une action).
Finder activeOrderButton() => find.descendant(
  of: find.byKey(const ValueKey<String>('order-button')),
  matching: find.byWidgetPredicate((Widget w) => w is TextButton && w.onPressed != null),
);

void main() {
  group('commande envoyée', () {
    testWidgets('connecté : estimation avec jeton, puis commande au format du contrat', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);
      expect(backend.anonymousEstimates, hasLength(1), reason: 'le prix se voit sans compte');

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.authenticatedEstimates, hasLength(1));
      expect(backend.authenticatedEstimates.single.body, <String, Object?>{
        'pickup': pickupPoint.toJson(),
        'dropoff': gare.point.toJson(),
      });
      expect(backend.rides, hasLength(1));
      final PostedCall call = backend.rides.single;
      expect(call.path, '/api/v1/rides');
      expect(call.authenticated, isTrue);
      expect(call.idempotencyKey, testKeys[0]);
      expect(IdempotencyKey.isValid(call.idempotencyKey!), isTrue);
      // L'estimation avec jeton porte sa propre clé ; l'estimation anonyme n'en porte aucune.
      expect(backend.authenticatedEstimates.single.idempotencyKey, testEstimateKeys[0]);
      expect(backend.authenticatedEstimates.single.idempotencyKey, isNot(call.idempotencyKey));
      expect(backend.anonymousEstimates.single.idempotencyKey, isNull);
      expect(call.body, <String, Object?>{
        'priceEstimateId': authEstimateId,
        'pickup': <String, Object?>{'point': pickupPoint.toJson()},
        'dropoff': <String, Object?>{
          'point': gare.point.toJson(),
          'label': 'Gare routière',
          'landmarkId': 'gare',
        },
        'paymentMethod': 'WAVE',
      });
      expect(h.location, trackingRoutePath);
    });

    testWidgets('espèces : le mode CASH est envoyé', (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend();
      await pumpOrderApp(tester, backend: backend, method: PassengerPaymentMethod.cash);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect((backend.rides.single.body! as Map<String, Object?>)['paymentMethod'], 'CASH');
    });

    testWidgets('après succès : mode de paiement remis à zéro, suivi à « Recherche d\'un chauffeur »', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.container.read(paymentChoiceProvider), isNull);
      expect(h.container.read(orderProvider).phase, OrderPhase.placed);
      expect(h.container.read(orderProvider).ride!.id, rideId);
      expect(h.location, trackingRoutePath);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(find.text(fr.trackingSearchingText), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.text(fr.trackingSummary('500', 'Wave')), findsOneWidget);
      // L'annulation de la demande est offerte dès la recherche (L1-RID-04) ; rien ne part
      // avant « Confirmer l'annulation ».
      expect(find.text(fr.cancelRequestButton), findsOneWidget);
    });

    testWidgets('« Retour » du système depuis le suivi ne ramène pas au prix', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await pumpOrderApp(tester, backend: OrderBackend());

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.router.canPop(), isFalse);
    });
  });

  group('double appui', () {
    testWidgets('bouton occupé pendant l\'envoi : un seul appel, jamais deux courses', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final Completer<ApiResponse> gate = Completer<ApiResponse>();
      backend.rideScript.add(gate);
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await tester.pump();
      await tester.pump();

      expect(find.text(fr.priceOrderSending), findsOneWidget);
      expect(activeOrderButton(), findsNothing);
      expect(backend.rides, hasLength(1));

      // Un second appui sur le bouton occupé, puis un second ordre au contrôleur.
      await tester.tap(find.text(fr.priceOrder), warnIfMissed: false);
      await h.container.read(orderProvider.notifier).order(signedIn: true);
      await tester.pump();
      expect(backend.rides, hasLength(1));
      expect(backend.authenticatedEstimates, hasLength(1));

      gate.complete(rideResponse());
      await pumpFrames(tester);

      expect(backend.rides, hasLength(1));
      expect(h.location, trackingRoutePath);
    });
  });

  group('connexion au moment de commander', () {
    testWidgets('sans session : la connexion s\'ouvre, rien n\'est envoyé, la clé est déjà fixée', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(
        tester,
        backend: backend,
        session: signedOutSession(),
      );

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(fakeLoginShown(), findsOneWidget);
      expect(h.loginReturns, <String?>[priceRoutePath]);
      expect(backend.authenticatedEstimates, isEmpty);
      expect(backend.rides, isEmpty);
      expect(h.generatedKeys, <String>[testKeys[0]]);
    });

    testWidgets('au retour de la connexion : la commande part seule, sans ressaisie, avec la même clé', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(
        tester,
        backend: backend,
        session: signedOutSession(),
      );
      await tapOrder(tester);
      await pumpFrames(tester);

      await tester.tap(fakeLoginShown());
      await pumpFrames(tester);

      expect(backend.rides, hasLength(1), reason: 'une seule course, sans second appui');
      expect(backend.rides.single.idempotencyKey, testKeys[0]);
      expect(h.generatedKeys, hasLength(1));
      expect((backend.rides.single.body! as Map<String, Object?>)['paymentMethod'], 'WAVE');
      expect(backend.rides.single.body, containsPair('priceEstimateId', authEstimateId));
      expect(h.location, trackingRoutePath);
    });

    testWidgets('connexion fermée sans se connecter : le bouton redevient actif, même clé au nouvel appui', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(
        tester,
        backend: backend,
        session: signedOutSession(),
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      h.router.pop();
      await pumpFrames(tester);

      expect(backend.rides, isEmpty);
      expect(activeOrderButton(), findsOneWidget, reason: 'le passager n\'est pas bloqué');

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(fakeLoginShown(), findsOneWidget);
      expect(h.generatedKeys, <String>[testKeys[0]], reason: 'une seule tentative, une seule clé');
    });
  });

  group('sans réseau : pas de file, la même clé au renvoi', () {
    testWidgets('message clair, « Réessayer la commande », même clé et même corps', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(find.text(fr.orderErrorOffline), findsOneWidget);
      expect(find.text(fr.priceOrderRetry), findsOneWidget);
      expect(activeOrderButton(), findsOneWidget);
      expect(h.location, priceRoutePath);
      expect(h.container.read(paymentChoiceProvider), PassengerPaymentMethod.wave);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, hasLength(2));
      expect(backend.rides[1].idempotencyKey, backend.rides[0].idempotencyKey);
      expect(backend.rides[1].body, backend.rides[0].body);
      expect(backend.authenticatedEstimates, hasLength(1), reason: 'même estimation au renvoi');
      expect(h.generatedKeys, hasLength(1));
      expect(h.location, trackingRoutePath);
    });

    testWidgets('l\'estimation elle-même sans réseau : rien n\'est envoyé, la clé est gardée', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);
      backend.estimateFailure = const NetworkUnavailable(NetworkFailure.unreachable);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(find.text(fr.orderErrorOffline), findsOneWidget);
      expect(backend.rides, isEmpty);

      backend.estimateFailure = null;
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides.single.idempotencyKey, testKeys[0]);
      expect(h.generatedKeys, hasLength(1));
      expect(backend.authenticatedEstimates, hasLength(2));
      expect(
        backend.authenticatedEstimates.map((PostedCall c) => c.idempotencyKey).toSet(),
        <String?>{testEstimateKeys[0]},
        reason: 'la clé de l\'estimation est reprise au renvoi',
      );
      expect(h.estimateGenerated, hasLength(1));
    });

    testWidgets('échec ambigu (délai) puis changement de mode : nouvelle commande, nouvelle clé', (
      WidgetTester tester,
    ) async {
      // Comportement voulu et documenté : après un échec ambigu, le texte demande de ne
      // pas changer le trajet. Si le passager change quand même de mode, c'est une autre
      // commande (autre clé, autre estimation) : le cœur a pu créer la première, et
      // `PASSENGER_RIDE_ALREADY_OPEN` protège alors d'une seconde course.
      final OrderBackend backend = OrderBackend();
      backend.rideScript
        ..add(const NetworkUnavailable(NetworkFailure.timeout))
        ..add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend, height: 1400);

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(find.text(fr.orderErrorFailed), findsOneWidget);

      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides[1].idempotencyKey, testKeys[1]);
      expect(h.estimateGenerated, <String>[testEstimateKeys[0], testEstimateKeys[1]]);
      expect(find.text(fr.orderErrorAlreadyOpen), findsOneWidget);
    });

    testWidgets('un prix demandé alors qu\'une course vient d\'être commandée mène au suivi, pas à « Commander »', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await pumpOrderApp(tester, backend: OrderBackend());
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.location, trackingRoutePath);

      h.router.go(priceRoutePath);
      await pumpFrames(tester);

      expect(h.location, trackingRoutePath);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(h.backend.rides, hasLength(1));
    });

    testWidgets('changer le mode après l\'échec : autre commande, autre clé', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend, height: 1400);

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(find.text(fr.orderErrorOffline), findsOneWidget);

      await tapVisible(tester, find.byKey(const ValueKey<String>('payment-cash')));
      await tester.pump();
      expect(find.text(fr.orderErrorOffline), findsNothing);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, hasLength(2));
      expect(backend.rides[1].idempotencyKey, testKeys[1]);
      expect((backend.rides[1].body! as Map<String, Object?>)['paymentMethod'], 'CASH');
      expect(h.generatedKeys, hasLength(2));
    });
  });

  group('erreurs du cœur, en français', () {
    /// Une erreur renvoyée par `createPassengerRide`, le message affiché et le
    /// libellé du bouton qui suit.
    Future<OrderHarness> failWith(
      WidgetTester tester,
      Object error, {
      required String message,
      required String button,
      List<Object> then = const <Object>[],
    }) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript
        ..add(error)
        ..addAll(then);
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(find.text(message), findsOneWidget);
      expect(find.descendant(
        of: find.byKey(const ValueKey<String>('order-button')),
        matching: find.text(button),
      ), findsOneWidget);
      expect(h.location, priceRoutePath, reason: 'on reste sur le prix');
      expect(tester.takeException(), isNull);
      return h;
    }

    testWidgets('délai dépassé : message, même clé au renvoi', (WidgetTester tester) async {
      final OrderHarness h = await failWith(
        tester,
        const NetworkUnavailable(NetworkFailure.timeout),
        message: fr.orderErrorFailed,
        button: fr.priceOrderRetry,
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
    });

    testWidgets('erreur du serveur : message, même clé au renvoi', (WidgetTester tester) async {
      final OrderHarness h = await failWith(
        tester,
        problem(503),
        message: fr.orderErrorFailed,
        button: fr.priceOrderRetry,
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
    });

    testWidgets('trop de demandes : message, même clé au renvoi', (WidgetTester tester) async {
      final OrderHarness h = await failWith(
        tester,
        problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(seconds: 5)),
        message: fr.orderErrorBusy,
        button: fr.priceOrderRetry,
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
    });

    testWidgets('même commande encore en traitement : message, même clé au renvoi', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        problem(409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS'),
        message: fr.orderErrorBusy,
        button: fr.priceOrderRetry,
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
    });

    testWidgets('409 course déjà ouverte : message clair, réponse définitive, nouvelle clé ensuite', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'),
        message: fr.orderErrorAlreadyOpen,
        button: fr.priceOrder,
      );
      h.backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides[1].idempotencyKey, testKeys[1]);
    });

    testWidgets('422 hors zone : message, bouton pour modifier la destination', (
      WidgetTester tester,
    ) async {
      await failWith(
        tester,
        problem(422, code: 'OUTSIDE_SERVICE_AREA'),
        message: fr.priceOutsideMessage,
        button: fr.priceChangeDestination,
      );
    });

    testWidgets('422 estimation expirée : bouton pour recalculer le prix, puis nouvelle commande', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        problem(422, code: 'ESTIMATE_EXPIRED'),
        message: fr.orderErrorExpired,
        button: fr.priceRecalculate,
      );
      expect(h.backend.anonymousEstimates, hasLength(1));

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.backend.anonymousEstimates, hasLength(2), reason: 'le prix est recalculé');
      expect(find.text(fr.orderErrorExpired), findsNothing);
      expect(activeOrderButton(), findsOneWidget);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.backend.authenticatedEstimates, hasLength(2), reason: 'nouvelle estimation avec jeton');
      expect(h.backend.rides[1].idempotencyKey, testKeys[1]);
      expect(h.location, trackingRoutePath);
    });

    testWidgets('404 estimation introuvable : même traitement que l\'expiration', (
      WidgetTester tester,
    ) async {
      await failWith(
        tester,
        problem(404, code: 'RESOURCE_NOT_FOUND'),
        message: fr.orderErrorExpired,
        button: fr.priceRecalculate,
      );
    });

    testWidgets('422 mode de paiement indisponible : message', (WidgetTester tester) async {
      await failWith(
        tester,
        problem(422, code: 'PAYMENT_PROVIDER_NOT_AVAILABLE'),
        message: fr.orderErrorPayment,
        button: fr.priceOrder,
      );
    });

    testWidgets('401 définitif (renouvellement puis 401 encore) : message, « Se connecter », la commande repart', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        problem(401),
        then: <Object>[problem(401)],
        message: fr.orderErrorSession,
        button: fr.priceOrderLogin,
      );
      expect(h.session.renewals, 1);
      expect(h.session.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
      expect(h.backend.rides, hasLength(2), reason: 'un seul nouvel essai');
      expect(h.backend.rides[1].idempotencyKey, testKeys[0]);

      // La session est encore ouverte (la fausse session ne se ferme pas) : le bouton
      // renvoie la commande, il ne rouvre pas l'écran de connexion.
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(fakeLoginShown(), findsNothing);

      expect(h.backend.rides, hasLength(3));
      expect(h.backend.rides[2].idempotencyKey, testKeys[1], reason: 'le 401 clôt la tentative');
      expect(h.location, trackingRoutePath);
    });

    testWidgets('401 puis renouvellement réussi : une seule course, même clé', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(problem(401));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.session.renewals, 1);
      expect(h.session.ended, isEmpty);
      expect(backend.rides, hasLength(2));
      expect(backend.rides[0].idempotencyKey, testKeys[0]);
      expect(backend.rides[1].idempotencyKey, testKeys[0]);
      expect(backend.rides[1].body, backend.rides[0].body);
      expect(h.container.read(orderProvider).phase, OrderPhase.placed);
      expect(h.generatedKeys, hasLength(1));
      expect(h.location, trackingRoutePath);
    });

    testWidgets('401 à l\'estimation avec jeton : renouvellement, même clé d\'estimation', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);
      backend.estimateFailure = problem(401);
      backend.estimateFailureOnce = true;

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.session.renewals, 1);
      expect(backend.authenticatedEstimates, hasLength(2));
      expect(
        backend.authenticatedEstimates.map((PostedCall c) => c.idempotencyKey).toSet(),
        <String?>{testEstimateKeys[0]},
      );
      expect(h.location, trackingRoutePath);
    });

    testWidgets('403 ACCOUNT_DISABLED : session terminée, pas de nouvel essai', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        problem(403, code: 'ACCOUNT_DISABLED'),
        message: fr.loginErrorAccountDisabled,
        button: fr.priceOrder,
      );

      expect(h.session.ended, <SessionEndReason>[SessionEndReason.accountDisabled]);
      expect(h.session.renewals, 0);
      expect(h.backend.rides, hasLength(1));
    });

    testWidgets('autre refus : message général', (WidgetTester tester) async {
      await failWith(
        tester,
        problem(403, code: 'FORBIDDEN'),
        message: fr.orderErrorRejected,
        button: fr.priceOrder,
      );
    });

    testWidgets('réponse 201 illisible : traitée comme un échec renvoyable avec la même clé', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await failWith(
        tester,
        ApiResponse(status: 201, headers: const <String, String>{}, json: 'pas une course'),
        message: fr.orderErrorFailed,
        button: fr.priceOrderRetry,
      );
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(h.backend.rides.map((PostedCall c) => c.idempotencyKey).toSet(), <String>{testKeys[0]});
    });
  });

  group('prix changé entre l\'affichage et la commande', () {
    testWidgets('rien n\'est envoyé, le prix est redemandé et le passager commande de nouveau', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend(price: 500, authenticatedPrice: 600);
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, isEmpty);
      expect(backend.anonymousEstimates, hasLength(2));
      expect(find.text(fr.orderErrorPriceChanged), findsOneWidget);
      expect(h.location, priceRoutePath);
    });
  });

  group('suivi sans course', () {
    testWidgets('ouvert sans commande : message et retour à l\'accueil', (
      WidgetTester tester,
    ) async {
      final OrderHarness h = await pumpOrderApp(tester, backend: OrderBackend());

      h.router.go(trackingRoutePath);
      await tester.pumpAndSettle();

      expect(find.text(fr.trackingNoRide), findsOneWidget);
      await tester.tap(find.text(fr.trackingBackHome));
      await tester.pumpAndSettle();
      expect(h.location, '/');
    });
  });

  group('course déjà ouverte', () {
    testWidgets('409 : le suivi s\'ouvre sur la course existante, sans message d\'erreur', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.location, trackingRoutePath);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(find.text(fr.orderErrorAlreadyOpen), findsNothing);
      expect(backend.rides, hasLength(1));
      expect(tester.takeException(), isNull);
    });

    testWidgets('409 sans course retrouvée : on reste sur le prix, avec le message', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
      backend.listScript.add(const NetworkUnavailable(NetworkFailure.unreachable));
      final OrderHarness h = await pumpOrderApp(tester, backend: backend);

      await tapOrder(tester);
      await pumpFrames(tester);

      expect(h.location, priceRoutePath);
      expect(find.text(fr.orderErrorAlreadyOpen), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });
}
