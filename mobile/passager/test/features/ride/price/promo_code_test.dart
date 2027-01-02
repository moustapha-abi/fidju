import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/price/price_api.dart';
import 'package:passager/features/ride/price/price_estimate.dart';
import 'package:passager/features/ride/price/price_route.dart';
import 'package:passager/features/ride/price/promo_controller.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';

import '../destination/support.dart';
import '../order/support.dart';
import 'promo_support.dart';
import 'support.dart';

/// Code promotionnel sur l'écran « Prix et paiement » (L1-PRC-02).
const String nbsp = '\u00a0';

void main() {
  group('code valide', () {
    testWidgets('réduction et montant dû affichés avant la commande', (WidgetTester tester) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, ' bienvenue ');

      final PostedCall call = app.backend.promoEstimates.single;
      expect(call.authenticated, isTrue);
      expect(call.idempotencyKey, testEstimateKeys.first);
      expect((call.body! as Map<String, Object?>)['promoCode'], 'BIENVENUE');
      expect(find.text('Code BIENVENUE appliqué'), findsOneWidget);
      expect(find.text('Réduction −100${nbsp}FCFA'), findsOneWidget);
      expect(find.text('À payer 400${nbsp}FCFA'), findsOneWidget);
      expect(app.backend.rides, isEmpty);
    });

    testWidgets('la commande part avec l\'estimation qui porte le code', (
      WidgetTester tester,
    ) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, 'BIENVENUE');
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(app.backend.promoEstimates, hasLength(2));
      final Map<String, Object?> ride = app.backend.rides.single.body! as Map<String, Object?>;
      expect(ride['priceEstimateId'], authEstimateId);
      expect(app.location, trackingRoutePath);
      expect(app.container.read(promoProvider).applied, isNull);
    });

    testWidgets('réponse perdue : même clé et même estimation au renvoi', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(const NetworkUnavailable(NetworkFailure.timeout));
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      await tapOrder(tester);
      await pumpFrames(tester);
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, hasLength(2));
      expect(backend.rides.last.idempotencyKey, backend.rides.first.idempotencyKey);
      expect(backend.rides.last.body, backend.rides.first.body);
      expect(backend.promoEstimates, hasLength(2), reason: 'application, puis commande');
    });

    testWidgets('« Retirer » rend le prix sans réduction, la commande part sans code', (
      WidgetTester tester,
    ) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, 'BIENVENUE');
      await tapVisible(tester, find.text('Retirer'));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
      expect(find.text('Ajouter un code promo'), findsOneWidget);
      await tapOrder(tester);
      await pumpFrames(tester);
      expect(app.backend.promoEstimates, hasLength(1));
      expect(app.backend.rides, hasLength(1));
    });

    testWidgets('changer de destination retire le code', (WidgetTester tester) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, 'BIENVENUE');
      final Landmark other = sampleLandmarks.firstWhere((Landmark l) => l.id != gare.id);
      app.container.read(destinationSelectionProvider.notifier).select(other);
      await tester.pumpAndSettle();

      expect(app.container.read(promoProvider).applied, isNull);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
    });

    testWidgets('autre compte connecté : la réduction est retirée', (WidgetTester tester) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, 'BIENVENUE');
      app.session.openSession(userId: 'u-2');
      await tester.pumpAndSettle();

      expect(app.container.read(promoProvider).applied, isNull);
    });

    testWidgets('« Commander » est inactif pendant la vérification', (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()..promoFailure = Completer<ApiResponse>();
      await pumpOrderApp(tester, backend: backend);
      await typeCode(tester, 'BIENVENUE');
      await tapVisible(tester, find.text('Appliquer'));
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('order-button')), findsNothing);
      expect(find.text('Vérification du code…'), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
    });
  });

  group('code refusé : message, aucune réduction, commande possible', () {
    const Map<String, String> refusals = <String, String>{
      'PROMO_CODE_INVALID': 'inconnu, expiré ou pas encore actif',
      'PROMO_CODE_EXHAUSTED': 'nombre total d\'utilisations',
      'PROMO_CODE_PASSENGER_LIMIT_REACHED': 'autant de fois que permis',
    };
    for (final MapEntry<String, String> refusal in refusals.entries) {
      testWidgets(refusal.key, (WidgetTester tester) async {
        final OrderBackend backend = OrderBackend()
          ..promoFailure = problem(422, code: refusal.key);
        await pumpOrderApp(tester, backend: backend);
        await applyCode(tester, 'DEMO-CODE');

        expect(find.textContaining(refusal.value), findsOneWidget);
        expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
        expect(find.byKey(const ValueKey<String>('price-before-discount')), findsNothing);
        await tapOrder(tester);
        await pumpFrames(tester);
        final PostedCall estimate = backend.authenticatedEstimates.last;
        expect((estimate.body! as Map<String, Object?>).containsKey('promoCode'), isFalse);
        expect(backend.rides, hasLength(1));
      });
    }

    testWidgets('champ vide : rien n\'est envoyé', (WidgetTester tester) async {
      final OrderHarness app = await pumpOrderApp(tester, backend: OrderBackend());
      await applyCode(tester, '   ');

      expect(find.text('Saisissez un code.'), findsOneWidget);
      expect(app.backend.authenticatedEstimates, isEmpty);
    });

    testWidgets('réponse sans réduction ou gratuite : rien n\'est affiché comme appliqué', (
      WidgetTester tester,
    ) async {
      for (final int discount in <int>[0, 500]) {
        final OrderBackend backend = OrderBackend()..discount = discount;
        final OrderHarness app = await pumpOrderApp(tester, backend: backend);
        await applyCode(tester, 'BIENVENUE');

        expect(app.container.read(promoProvider).applied, isNull, reason: '$discount');
        expect(find.textContaining('n\'a pas pu être vérifié'), findsOneWidget);
        await tester.pumpWidget(const SizedBox.shrink());
      }
    });

    test('un montant dû négatif n\'est jamais lu', () {
      expect(
        () => PriceEstimate.fromJson(
          estimateResponse(price: 500, discount: 600, promoCode: 'TROP').json,
        ),
        throwsFormatException,
      );
    });

    testWidgets('refus au moment de commander : aucune course, nouveau montant', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness app = await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      backend.promoFailure = problem(422, code: 'PROMO_CODE_EXHAUSTED');
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, isEmpty);
      expect(find.textContaining('La course n\'est pas commandée'), findsOneWidget);
      expect(find.text('Commander à 500${nbsp}FCFA'), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
      expect(app.location, priceRoutePath);

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(backend.rides, hasLength(1));
      final PostedCall estimate = backend.authenticatedEstimates.last;
      expect((estimate.body! as Map<String, Object?>).containsKey('promoCode'), isFalse);
    });

    testWidgets('refus rendu par createPassengerRide : même traitement', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      backend.rideScript.add(problem(422, code: 'PROMO_CODE_PASSENGER_LIMIT_REACHED'));
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(find.textContaining('La course n\'est pas commandée'), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
    });
  });

  group('trop de codes essayés (429 avec un code)', () {
    ApiProblem limited([Duration? wait]) =>
        problem(429, code: 'RATE_LIMITED', retryAfter: wait);

    testWidgets('message propre avec le délai arrondi à la minute supérieure', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..promoFailure = limited(const Duration(seconds: 841));
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');

      expect(
        find.textContaining('Vous avez essayé trop de codes. Réessayez dans 15${nbsp}minutes.'),
        findsOneWidget,
      );
      expect(find.textContaining('Trop de demandes'), findsNothing);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
      expect(
        tester.getSize(find.byKey(const ValueKey<String>('promo-continue-without'))).height,
        greaterThanOrEqualTo(48),
      );
    });

    testWidgets('délai de moins d\'une minute : « 1 minute »', (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()
        ..promoFailure = limited(const Duration(seconds: 20));
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');

      expect(find.textContaining('dans 1${nbsp}minute.'), findsOneWidget);
    });

    testWidgets('sans Retry-After : « Réessayez plus tard »', (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()..promoFailure = limited();
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');

      expect(find.textContaining('Réessayez plus tard.'), findsOneWidget);
    });

    testWidgets('« Continuer sans code » retire le code et redemande le prix', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..promoFailure = limited(const Duration(minutes: 15));
      final OrderHarness app = await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      final int before = backend.anonymousEstimates.length;

      await tapVisible(tester, find.text('Continuer sans code'));
      await tester.pumpAndSettle();

      expect(backend.anonymousEstimates, hasLength(before + 1));
      expect(
        (backend.anonymousEstimates.last.body! as Map<String, Object?>).containsKey('promoCode'),
        isFalse,
      );
      expect(app.container.read(promoProvider).input, isEmpty);
      expect(find.byKey(const ValueKey<String>('promo-notice')), findsNothing);
      expect(find.text('Ajouter un code promo'), findsOneWidget);
      expect(backend.rides, isEmpty);

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(backend.rides, hasLength(1));
    });

    testWidgets('au moment de commander : aucune course, message propre', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend();
      final OrderHarness app = await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      backend.promoFailure = limited(const Duration(minutes: 15));
      await tapOrder(tester);
      await pumpFrames(tester);

      expect(backend.rides, isEmpty);
      expect(find.textContaining('Vous avez essayé trop de codes'), findsOneWidget);
      expect(find.text('Commander à 500${nbsp}FCFA'), findsOneWidget);
      expect(app.container.read(promoProvider).applied, isNull);

      await tapOrder(tester);
      await pumpFrames(tester);
      expect(backend.rides, hasLength(1));
      final PostedCall estimate = backend.authenticatedEstimates.last;
      expect((estimate.body! as Map<String, Object?>).containsKey('promoCode'), isFalse);
    });
  });

  group('visiteur sans compte', () {
    testWidgets('invitation à se connecter, puis code vérifié au retour', (
      WidgetTester tester,
    ) async {
      final OrderHarness app = await pumpOrderApp(
        tester,
        backend: OrderBackend(),
        session: signedOutSession(),
      );
      await applyCode(tester, 'bienvenue');

      expect(find.textContaining('Connectez-vous pour utiliser un code promo'), findsOneWidget);
      expect(app.backend.authenticatedEstimates, isEmpty);
      expect(app.backend.promoEstimates, isEmpty);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);

      await tapVisible(tester, find.text('Se connecter'));
      await tester.pumpAndSettle();
      await tester.tap(fakeLoginShown());
      await tester.pumpAndSettle();

      expect(app.location, priceRoutePath);
      expect(app.container.read(promoProvider).applied?.amountDueXof, 400);
      expect(find.textContaining('Vous êtes connecté'), findsOneWidget);
      expect(app.backend.rides, isEmpty);
    });

    testWidgets('« Commander » avec un code saisi : connexion, rien n\'est commandé d\'office', (
      WidgetTester tester,
    ) async {
      final OrderHarness app = await pumpOrderApp(
        tester,
        backend: OrderBackend(),
        session: signedOutSession(),
      );
      await typeCode(tester, 'BIENVENUE');
      await tapOrder(tester);
      await tester.pumpAndSettle();
      expect(app.backend.promoEstimates, isEmpty);
      await tester.tap(fakeLoginShown());
      await tester.pumpAndSettle();

      expect(app.backend.rides, isEmpty);
      expect(app.container.read(promoProvider).applied?.amountDueXof, 400);
    });
  });

  group('sans réseau ou sans réponse', () {
    testWidgets('sans réseau : code non vérifié, aucune réduction', (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()
        ..promoFailure = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');

      expect(find.textContaining('Sans réseau, le code ne peut pas être vérifié'), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('promo-recap')), findsNothing);
      expect(find.byKey(const ValueKey<String>('price-before-discount')), findsNothing);
    });

    testWidgets('pas de réponse : le nouvel essai reprend la même clé', (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..promoFailure = const NetworkUnavailable(NetworkFailure.timeout);
      await pumpOrderApp(tester, backend: backend);
      await applyCode(tester, 'BIENVENUE');
      expect(find.textContaining('n\'a pas pu être vérifié'), findsOneWidget);

      backend.promoFailure = null;
      await tapVisible(tester, find.text('Appliquer'));
      await tester.pumpAndSettle();
      expect(backend.promoEstimates.last.idempotencyKey, backend.promoEstimates.first.idempotencyKey);
      expect(find.text('Code BIENVENUE appliqué'), findsOneWidget);
    });
  });

  testWidgets('autre compte après un essai sans réponse : nouvelle clé', (
    WidgetTester tester,
  ) async {
    final OrderBackend backend = OrderBackend()
      ..promoFailure = const NetworkUnavailable(NetworkFailure.timeout);
    final OrderHarness app = await pumpOrderApp(tester, backend: backend);
    await applyCode(tester, 'BIENVENUE');

    app.session.openSession(userId: 'u-2');
    await tester.pumpAndSettle();
    backend.promoFailure = null;
    await tapVisible(tester, find.text('Appliquer'));
    await tester.pumpAndSettle();

    expect(backend.promoEstimates, hasLength(2));
    expect(
      backend.promoEstimates.last.idempotencyKey,
      isNot(backend.promoEstimates.first.idempotencyKey),
    );
  });

  test('un code sans jeton : rien n\'est envoyé', () async {
    final FakePriceClient client = pricingAt(500);

    await expectLater(
      PriceApi(client).estimate(
        PriceRequest(pickup: pickupPoint, dropoff: gare.point, promoCode: 'BIENVENUE'),
      ),
      throwsA(
        isA<PriceFailure>().having((PriceFailure f) => f.kind, 'kind', PriceFailureKind.failed),
      ),
    );
    expect(client.calls, isEmpty);
  });

  testWidgets('texte à 200 % avec un code : aucun débordement, zones de 48 dp', (
    WidgetTester tester,
  ) async {
    await pumpOrderApp(tester, backend: OrderBackend(), textScale: 2, height: 1600);
    await applyCode(tester, 'BIENVENUE');

    expect(tester.takeException(), isNull);
    final Finder remove = find.byKey(const ValueKey<String>('promo-remove'));
    expect(tester.getSize(remove).height, greaterThanOrEqualTo(48));
  });
}
