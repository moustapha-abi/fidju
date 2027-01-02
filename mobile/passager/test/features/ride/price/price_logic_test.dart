import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/price/price_api.dart';
import 'package:passager/features/ride/price/price_estimate.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../destination/support.dart' show landmark;
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

const String nbsp = ' ';

PriceRequest get request => PriceRequest(pickup: pickupPoint, dropoff: gare.point);

void main() {
  group('format du montant (francs CFA entiers)', () {
    test('groupes de trois chiffres séparés par une espace insécable', () {
      expect(formatXofNumber(0), '0');
      expect(formatXofNumber(5), '5');
      expect(formatXofNumber(500), '500');
      expect(formatXofNumber(1000), '1${nbsp}000');
      expect(formatXofNumber(1500), '1${nbsp}500');
      expect(formatXofNumber(12500), '12${nbsp}500');
      expect(formatXofNumber(123456), '123${nbsp}456');
      expect(formatXofNumber(1000000), '1${nbsp}000${nbsp}000');
    });

    test("pas d'espace ordinaire ni de U+202F (charte, section 9)", () {
      final String text = formatXofNumber(1234567);
      expect(text.contains(' '), isFalse);
      expect(text.contains(' '), isFalse);
    });

    test('jamais de virgule ni de point : un entier, pas un flottant', () {
      final String text = formatXofNumber(1500);
      expect(text.contains(','), isFalse);
      expect(text.contains('.'), isFalse);
    });

    test('un montant négatif est refusé', () {
      expect(() => formatXofNumber(-1), throwsArgumentError);
    });

    test("le montant et l'unité forment « 500 FCFA » avec une espace insécable", () {
      expect(fr.priceAmount(formatXofNumber(500)), '500${nbsp}FCFA');
      expect(fr.priceAmount(formatXofNumber(1500)), '1${nbsp}500${nbsp}FCFA');
    });
  });

  group("lecture de l'estimation du contrat", () {
    Map<String, Object?> json({
      Object? price = 500,
      Object? discount = 0,
      Object? due = 500,
      Object? currency = 'XOF',
    }) => <String, Object?>{
      'id': '5f1d9f4e-6a39-4a54-9a5c-6a2f7e1c0b11',
      'priceXof': price,
      'currency': currency,
      'discountXof': discount,
      'amountDueXof': due,
    };

    test('réponse sans compte : montant dû égal au prix', () {
      final PriceEstimate estimate = PriceEstimate.fromJson(json());
      expect(estimate.priceXof, 500);
      expect(estimate.discountXof, 0);
      expect(estimate.amountDueXof, 500);
    });

    test('réduction : le montant dû est le prix moins la réduction', () {
      final PriceEstimate estimate = PriceEstimate.fromJson(json(discount: 100, due: 400));
      expect(estimate.amountDueXof, 400);
    });

    test('montant à virgule refusé (jamais de flottant)', () {
      expect(() => PriceEstimate.fromJson(json(price: 500.0, due: 500.0)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(price: 499.5, due: 499.5)), throwsFormatException);
    });

    test('champ absent, texte à la place du nombre, devise autre : refusés', () {
      expect(() => PriceEstimate.fromJson(json(price: null)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(price: '500', due: 500)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(currency: 'EUR')), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(currency: null)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(null), throwsFormatException);
      expect(() => PriceEstimate.fromJson(<Object?>[]), throwsFormatException);
    });

    test('bornes du contrat : prix au moins 1, réduction et montant dû positifs ou nuls', () {
      expect(() => PriceEstimate.fromJson(json(price: 0, due: 0)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(discount: -1, due: 501)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(due: -500, discount: 1000)), throwsFormatException);
    });

    test('montants incohérents refusés', () {
      expect(() => PriceEstimate.fromJson(json(due: 400)), throwsFormatException);
      expect(() => PriceEstimate.fromJson(json(discount: 600, due: -100)), throwsFormatException);
    });
  });

  group('demande d\'estimation', () {
    test('le corps ne porte que le départ et l\'arrivée', () {
      expect(request.toJson(), <String, Object?>{
        'pickup': <String, Object?>{'lat': 12.581, 'lng': -16.271},
        'dropoff': gare.point.toJson(),
      });
      expect(request.toJson().keys, unorderedEquals(<String>['pickup', 'dropoff']));
    });

    test('aucune coordonnée dans le texte de la demande ni des échecs', () {
      expect(request.toString(), isNot(contains('12.58')));
      expect(request.toString(), isNot(contains('16.27')));
      expect(const PriceFailure(PriceFailureKind.failed).toString(), 'PriceFailure(failed)');
    });

    test('deux demandes identiques sont égales', () {
      expect(request, request);
      expect(request.hashCode, request.hashCode);
    });
  });

  group('appel createPriceEstimate', () {
    test('POST sans jeton ni clé d\'idempotence, au bon chemin', () async {
      final FakePriceClient client = pricingAt(500);

      final PriceEstimate estimate = await PriceApi(client).estimate(request);

      expect(estimate.amountDueXof, 500);
      expect(client.calls, hasLength(1));
      final PostedCall call = client.calls.single;
      expect(call.path, '/api/v1/pricing/estimates');
      expect(call.path, ApiOperation.createPriceEstimate.path);
      expect(call.authenticated, isFalse);
      expect(call.idempotencyKey, isNull);
      expect(call.body, request.toJson());
    });

    Future<PriceFailure> failureOf(Object error) async {
      try {
        await PriceApi(failingWith(error)).estimate(request);
      } on PriceFailure catch (failure) {
        return failure;
      }
      fail('une PriceFailure était attendue');
    }

    test('réseau absent : hors connexion', () async {
      final PriceFailure failure = await failureOf(
        const NetworkUnavailable(NetworkFailure.unreachable),
      );
      expect(failure.kind, PriceFailureKind.offline);
    });

    test('délai dépassé : échec général, pas « hors connexion »', () async {
      final PriceFailure failure = await failureOf(
        const NetworkUnavailable(NetworkFailure.timeout),
      );
      expect(failure.kind, PriceFailureKind.failed);
    });

    test('422 OUTSIDE_SERVICE_AREA : hors zone', () async {
      final PriceFailure failure = await failureOf(problem(422, code: 'OUTSIDE_SERVICE_AREA'));
      expect(failure.kind, PriceFailureKind.outsideZone);
    });

    test('un autre 422 reste un échec général', () async {
      expect((await failureOf(problem(422, code: 'PROMO_CODE_INVALID'))).kind, PriceFailureKind.failed);
      expect((await failureOf(problem(422))).kind, PriceFailureKind.failed);
    });

    test('429 : limite de débit, avec le délai demandé', () async {
      final PriceFailure failure = await failureOf(
        problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(seconds: 30)),
      );
      expect(failure.kind, PriceFailureKind.rateLimited);
      expect(failure.retryAfter, const Duration(seconds: 30));
    });

    test('429 sans Retry-After : limite de débit, délai inconnu', () async {
      final PriceFailure failure = await failureOf(problem(429, code: 'RATE_LIMITED'));
      expect(failure.kind, PriceFailureKind.rateLimited);
      expect(failure.retryAfter, isNull);
    });

    test('429 RATE_LIMITED avec un code envoyé : trop de codes essayés, avec le délai', () async {
      final FakePriceClient client = FakePriceClient(
        (PostedCall call) async =>
            throw problem(429, code: 'RATE_LIMITED', retryAfter: const Duration(seconds: 840)),
      );

      await expectLater(
        PriceApi(client).estimate(
          PriceRequest(pickup: pickupPoint, dropoff: gare.point, promoCode: 'BIENVENUE'),
          authenticated: true,
          idempotencyKey: 'cle-1',
        ),
        throwsA(
          isA<PriceFailure>()
              .having((PriceFailure f) => f.kind, 'kind', PriceFailureKind.promoTooManyAttempts)
              .having((PriceFailure f) => f.retryAfter, 'retryAfter', const Duration(seconds: 840)),
        ),
      );
    });

    test('429 avec un code mais sans RATE_LIMITED : limite de débit', () async {
      final FakePriceClient client = FakePriceClient((PostedCall call) async => throw problem(429));

      await expectLater(
        PriceApi(client).estimate(
          PriceRequest(pickup: pickupPoint, dropoff: gare.point, promoCode: 'BIENVENUE'),
          authenticated: true,
          idempotencyKey: 'cle-1',
        ),
        throwsA(
          isA<PriceFailure>().having(
            (PriceFailure f) => f.kind,
            'kind',
            PriceFailureKind.rateLimited,
          ),
        ),
      );
    });

    test('erreurs du serveur, 401, 403 et réponse hors contrat : échec général', () async {
      for (final int status in <int>[500, 502, 503, 401, 403, 400, 404]) {
        expect((await failureOf(problem(status))).kind, PriceFailureKind.failed, reason: '$status');
      }
      final FakePriceClient garbled = FakePriceClient(
        (PostedCall call) async =>
            ApiResponse(status: 201, headers: const <String, String>{}, json: const <String, Object?>{}),
      );
      await expectLater(
        PriceApi(garbled).estimate(request),
        throwsA(isA<PriceFailure>().having((PriceFailure f) => f.kind, 'kind', PriceFailureKind.failed)),
      );
    });
  });

  group("état de l'écran", () {
    ProviderContainer containerWith(FakePriceClient client) {
      final ProviderContainer container = ProviderContainer(overrides: priceOverrides(client));
      addTearDown(container.dispose);
      return container;
    }

    test('sans départ ou sans destination, aucune demande', () {
      final ProviderContainer container = containerWith(pricingAt(500));
      expect(container.read(priceRequestProvider), isNull);

      container.read(destinationSelectionProvider.notifier).select(gare);
      expect(container.read(priceRequestProvider), isNull, reason: 'le départ manque');

      container.read(departureProvider.notifier).mapCameraSettled(pickupPoint, byUser: true);
      expect(container.read(priceRequestProvider), request);
    });

    test('estimation réussie : le montant dû du cœur', () async {
      final FakePriceClient client = pricingAt(500);
      final ProviderContainer container = containerWith(client);
      chooseTrip(container);
      container.listen(priceEstimateProvider, (_, _) {});

      final PriceEstimate estimate = await container.read(priceEstimateProvider.future);

      expect(estimate.amountDueXof, 500);
      expect(client.calls, hasLength(1));
      expect(client.calls.single.authenticated, isFalse);
    });

    test('échec : l\'erreur est une PriceFailure classée, sans relance automatique', () async {
      final FakePriceClient client = failingWith(problem(500));
      final ProviderContainer container = containerWith(client);
      chooseTrip(container);
      container.listen(priceEstimateProvider, (_, _) {});

      await expectLater(
        container.read(priceEstimateProvider.future),
        throwsA(isA<PriceFailure>()),
      );
      await Future<void>.delayed(const Duration(milliseconds: 50));

      expect(client.calls, hasLength(1), reason: 'aucune relance automatique');
    });

    test('« Réessayer » redemande le prix', () async {
      int attempt = 0;
      final FakePriceClient client = FakePriceClient((PostedCall call) async {
        attempt++;
        if (attempt == 1) throw const NetworkUnavailable(NetworkFailure.unreachable);
        return estimateResponse();
      });
      final ProviderContainer container = containerWith(client);
      chooseTrip(container);
      container.listen(priceEstimateProvider, (_, _) {});
      await expectLater(container.read(priceEstimateProvider.future), throwsA(isA<PriceFailure>()));

      container.read(priceEstimateProvider.notifier).retry();
      final PriceEstimate estimate = await container.read(priceEstimateProvider.future);

      expect(estimate.amountDueXof, 500);
      expect(client.calls, hasLength(2));
    });

    test('changer la destination redemande le prix pour le nouveau trajet', () async {
      final FakePriceClient client = pricingAt(500);
      final ProviderContainer container = containerWith(client);
      chooseTrip(container);
      container.listen(priceEstimateProvider, (_, _) {});
      await container.read(priceEstimateProvider.future);

      // Les repères de test partagent leurs coordonnées : un point distinct force un nouveau trajet.
      final Landmark port = landmark('Port de Ziguinchor', id: 'port', lat: 12.55);
      container.read(destinationSelectionProvider.notifier).select(port);
      await container.pump();
      await container.read(priceEstimateProvider.future);

      expect(client.calls, hasLength(2));
      final Map<String, Object?> second = client.calls.last.body! as Map<String, Object?>;
      expect(second['dropoff'], port.point.toJson());
    });
  });

  group('mode de paiement', () {
    test('Wave et espèces seulement, aux valeurs du contrat ; Orange Money absent', () {
      expect(
        PassengerPaymentMethod.values.map((PassengerPaymentMethod m) => m.apiValue),
        <String>['WAVE', 'CASH'],
      );
    });

    test('aucun mode choisi d\'avance ; le choix est gardé', () {
      final ProviderContainer container = ProviderContainer();
      addTearDown(container.dispose);
      expect(container.read(paymentChoiceProvider), isNull);

      container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.cash);
      expect(container.read(paymentChoiceProvider), PassengerPaymentMethod.cash);

      container.read(paymentChoiceProvider.notifier).choose(PassengerPaymentMethod.wave);
      expect(container.read(paymentChoiceProvider), PassengerPaymentMethod.wave);
    });
  });
}
