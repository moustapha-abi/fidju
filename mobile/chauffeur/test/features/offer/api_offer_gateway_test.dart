import 'dart:io' show HttpDate;

import 'package:chauffeur/core/session_reads.dart' show RequestNotSent;
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

/// Faux client : l'appelant décide de chaque réponse et on retient ce qui est parti.
class FakeTransport implements OfferTransport {
  ApiResponse? getResponse;
  Object? getError;
  ApiResponse? postResponse;
  Object? postError;
  final List<String> reads = <String>[];
  final List<(String path, String key)> writes = <(String, String)>[];

  @override
  Future<ApiResponse> get(String path) async {
    reads.add(path);
    if (getError != null) throw getError!;
    return getResponse!;
  }

  @override
  Future<ApiResponse> post(String path, {required String idempotencyKey}) async {
    writes.add((path, idempotencyKey));
    if (postError != null) throw postError!;
    return postResponse!;
  }
}

ApiResponse ok(int status, Object? json, {Map<String, String> headers = const <String, String>{}}) =>
    ApiResponse(status: status, headers: headers, json: json);

void main() {
  late FakeTransport transport;
  late ApiOfferGateway gateway;
  const String key = '3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f';

  setUp(() {
    transport = FakeTransport();
    gateway = ApiOfferGateway(transport);
  });

  group('getCurrentDispatchOffer', () {
    test('lit la route du contrat ; 204 : aucune proposition', () async {
      transport.getResponse = ok(204, null);

      expect(await gateway.loadCurrent(), isNull);
      expect(transport.reads, <String>['/api/v1/dispatch/offers/current']);
    });

    test('200 : la proposition et l\'heure du serveur (en-tête Date)', () async {
      final DateTime server = DateTime.utc(2026, 12, 5, 9, 5, 7);
      transport.getResponse = ok(200, offerJson(), headers: <String, String>{
        'date': HttpDate.format(server),
      });

      final CurrentOffer? current = await gateway.loadCurrent();

      expect(current!.offer.id, demoOfferId);
      expect(current.serverTime, server);
    });

    test('Date absente ou illisible : pas d\'heure du serveur', () async {
      transport.getResponse = ok(200, offerJson());
      expect((await gateway.loadCurrent())!.serverTime, isNull);

      transport.getResponse = ok(200, offerJson(), headers: <String, String>{'date': 'hier'});
      expect((await gateway.loadCurrent())!.serverTime, isNull);
    });

    test('200 sans proposition lisible : réponse hors contrat', () async {
      transport.getResponse = ok(200, <String, Object?>{'id': 'x'});

      expect(gateway.loadCurrent(), throwsA(isA<UnexpectedOfferResponse>()));
    });

    test('coupure et refus du cœur remontent à l\'appelant', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.timeout);
      expect(gateway.loadCurrent(), throwsA(isA<NetworkUnavailable>()));

      transport.getError = const ApiProblem(status: 403, code: 'FORBIDDEN');
      expect(gateway.loadCurrent(), throwsA(isA<ApiProblem>()));
    });
  });

  group('acceptDispatchOffer', () {
    test('POST sur la route du contrat avec l\'Idempotency-Key donnée', () async {
      transport.postResponse = ok(200, <String, Object?>{'id': demoRideId, 'status': 'ACCEPTEE'});

      final OfferAnswerResult result = await gateway.accept(demoOfferId, idempotencyKey: key);

      expect(transport.writes.single, ('/api/v1/dispatch/offers/$demoOfferId/accept', key));
      expect(result, isA<OfferAccepted>());
      expect((result as OfferAccepted).rideId, demoRideId);
    });

    test('200 sans course lisible : acceptée quand même, sans identifiant', () async {
      transport.postResponse = ok(200, null);

      final OfferAnswerResult result = await gateway.accept(demoOfferId, idempotencyKey: key);

      expect(result, isA<OfferAccepted>());
      expect((result as OfferAccepted).rideId, isNull);
    });

    test('l\'identifiant de la proposition est encodé dans le chemin', () async {
      transport.postResponse = ok(200, null);

      await gateway.accept('a/b c', idempotencyKey: key);

      expect(transport.writes.single.$1, '/api/v1/dispatch/offers/a%2Fb%20c/accept');
    });
  });

  group('declineDispatchOffer', () {
    test('POST sur la route du contrat, sans motif', () async {
      transport.postResponse = ok(200, offerJson(status: 'DECLINED'));

      final OfferAnswerResult result = await gateway.decline(demoOfferId, idempotencyKey: key);

      expect(transport.writes.single, ('/api/v1/dispatch/offers/$demoOfferId/decline', key));
      expect(result, isA<OfferDeclined>());
    });
  });

  group('erreurs de réponse', () {
    Future<OfferAnswerResult> answerWith(ApiProblem problem, {bool accept = true}) {
      transport.postError = problem;
      return accept
          ? gateway.accept(demoOfferId, idempotencyKey: key)
          : gateway.decline(demoOfferId, idempotencyKey: key);
    }

    void expectRefused(OfferAnswerResult result, OfferFailure failure, {String? traceId}) {
      expect(result, isA<OfferAnswerRefused>());
      expect((result as OfferAnswerRefused).failure, failure);
      expect(result.traceId, traceId);
    }

    test('OFFER_EXPIRED', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 409, code: 'OFFER_EXPIRED', traceId: 't1')),
        OfferFailure.expired,
        traceId: 't1',
      );
    });

    test('OFFER_ALREADY_ANSWERED', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 409, code: 'OFFER_ALREADY_ANSWERED')),
        OfferFailure.alreadyAnswered,
      );
    });

    test('DRIVER_NOT_AVAILABLE', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 409, code: 'DRIVER_NOT_AVAILABLE')),
        OfferFailure.driverNotAvailable,
      );
    });

    test('RESOURCE_NOT_FOUND', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND')),
        OfferFailure.notFound,
      );
    });

    test('mêmes codes pour le refus de la proposition', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 409, code: 'OFFER_EXPIRED'), accept: false),
        OfferFailure.expired,
      );
    });

    test('401, 403 et 404 sans code : rangés par statut', () async {
      expectRefused(await answerWith(const ApiProblem(status: 401)), OfferFailure.sessionRequired);
      expectRefused(await answerWith(const ApiProblem(status: 403)), OfferFailure.forbidden);
      expectRefused(await answerWith(const ApiProblem(status: 404)), OfferFailure.notFound);
    });

    test('tablette révoquée ou compte désactivé : interdit', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 403, code: 'TABLET_REVOKED')),
        OfferFailure.forbidden,
      );
      expectRefused(
        await answerWith(const ApiProblem(status: 403, code: 'ACCOUNT_DISABLED')),
        OfferFailure.forbidden,
      );
    });

    test('clé réutilisée, validation ou code inconnu : refus générique', () async {
      expectRefused(
        await answerWith(const ApiProblem(status: 422, code: 'IDEMPOTENCY_KEY_REUSED')),
        OfferFailure.refused,
      );
      expectRefused(
        await answerWith(const ApiProblem(status: 400, code: 'VALIDATION_ERROR')),
        OfferFailure.refused,
      );
      expectRefused(
        await answerWith(const ApiProblem(status: 409, code: 'CODE_DE_DEMAIN')),
        OfferFailure.refused,
      );
    });

    test('coupure ou délai dépassé : à renvoyer, hors réseau', () async {
      transport.postError = const NetworkUnavailable(NetworkFailure.unreachable);
      final OfferAnswerResult result = await gateway.accept(demoOfferId, idempotencyKey: key);

      expect(result, isA<OfferAnswerRetry>());
      expect((result as OfferAnswerRetry).offline, isTrue);

      transport.postError = const NetworkUnavailable(NetworkFailure.timeout);
      expect(await gateway.decline(demoOfferId, idempotencyKey: key), isA<OfferAnswerRetry>());
    });

    test('coupure avant le départ (jeton à renouveler) : sans réseau et jamais enregistrée, donc pas de suspens', () async {
      for (final NetworkFailure reason in NetworkFailure.values) {
        transport.postError = RequestNotSent(reason);

        final OfferAnswerResult accepted = await gateway.accept(demoOfferId, idempotencyKey: key);
        final OfferAnswerResult declined = await gateway.decline(demoOfferId, idempotencyKey: key);

        for (final OfferAnswerResult result in <OfferAnswerResult>[accepted, declined]) {
          expect(result, isA<OfferAnswerRetry>(), reason: '$reason');
          expect((result as OfferAnswerRetry).offline, isTrue, reason: '$reason');
          expect(result.neverRecorded, isTrue, reason: '$reason');
        }
      }
    });

    test('coupure pendant l\'envoi : toujours incertaine, le cœur a pu enregistrer', () async {
      transport.postError = const NetworkUnavailable(NetworkFailure.unreachable);

      final OfferAnswerRetry result =
          await gateway.accept(demoOfferId, idempotencyKey: key) as OfferAnswerRetry;

      expect(result.offline, isTrue);
      expect(result.neverRecorded, isFalse);
    });

    test('5xx, 429 et requête de même clé en cours : à renvoyer avec la même clé', () async {
      for (final ApiProblem problem in const <ApiProblem>[
        ApiProblem(status: 503, traceId: 't5'),
        ApiProblem(status: 429),
        ApiProblem(status: 409, code: ApiProblem.keyInProgress),
      ]) {
        final OfferAnswerResult result = await answerWith(problem);
        expect(result, isA<OfferAnswerRetry>(), reason: '$problem');
        expect((result as OfferAnswerRetry).offline, isFalse);
        expect(result.inProgress, problem.code == ApiProblem.keyInProgress, reason: '$problem');
      }
      expect(
        ((await answerWith(const ApiProblem(status: 503, traceId: 't5'))) as OfferAnswerRetry).traceId,
        't5',
      );
    });

    test('Retry-After du cœur : transmis pour que le renvoi l\'attende', () async {
      for (final ApiProblem problem in const <ApiProblem>[
        ApiProblem(status: 429, retryAfter: Duration(seconds: 12)),
        ApiProblem(status: 503, retryAfter: Duration(seconds: 12)),
        ApiProblem(status: 409, code: ApiProblem.keyInProgress, retryAfter: Duration(seconds: 12)),
      ]) {
        final OfferAnswerResult result = await answerWith(problem);
        expect((result as OfferAnswerRetry).retryAfter, const Duration(seconds: 12), reason: '$problem');
      }
      expect(
        ((await answerWith(const ApiProblem(status: 429))) as OfferAnswerRetry).retryAfter,
        isNull,
      );
    });
  });

  group('DispatchOffer', () {
    test('lit tous les champs servis', () {
      final DispatchOffer offer = DispatchOffer.tryParse(
        offerJson(amountDueXof: 450, pickupEtaSeconds: 240, pickupDistanceMeters: 1100),
      )!;

      expect(offer.id, demoOfferId);
      expect(offer.rideId, demoRideId);
      expect(offer.status, OfferStatus.pending);
      expect(offer.attempt, 1);
      expect(offer.pickup.label, 'Boucotte, près de la pharmacie');
      expect(offer.dropoff!.label, 'Marché Saint-Maur');
      expect(offer.announcedPriceXof, 500);
      expect(offer.amountDueXof, 450);
      expect(offer.priceXof, 450);
      expect(offer.paymentMethod, OfferPaymentMethod.wave);
      expect(offer.pickupEtaSeconds, 240);
      expect(offer.pickupDistanceMeters, 1100);
      expect(offer.window, demoWindow);
    });

    test('sans montant dû, le prix annoncé sert', () {
      expect(DispatchOffer.tryParse(offerJson())!.priceXof, 500);
      expect(DispatchOffer.tryParse(offerJson(announcedPriceXof: null))!.priceXof, isNull);
    });

    test('arrivée absente, libellé vide, valeurs négatives : tolérés', () {
      final DispatchOffer offer = DispatchOffer.tryParse(
        offerJson(
          dropoff: null,
          announcedPriceXof: -5,
          pickupEtaSeconds: -1,
          paymentMethod: 'CHEQUE',
        ),
      )!;

      expect(offer.dropoff, isNull);
      expect(offer.announcedPriceXof, isNull);
      expect(offer.pickupEtaSeconds, isNull);
      expect(offer.paymentMethod, isNull);
    });

    test('modes de paiement du contrat', () {
      expect(
        DispatchOffer.tryParse(offerJson(paymentMethod: 'CASH'))!.paymentMethod,
        OfferPaymentMethod.cash,
      );
      expect(
        DispatchOffer.tryParse(offerJson(paymentMethod: 'ORANGE_MONEY'))!.paymentMethod,
        OfferPaymentMethod.orangeMoney,
      );
    });

    test('champ obligatoire absent ou mal typé : pas de proposition', () {
      for (final String field in <String>[
        'id',
        'rideId',
        'status',
        'attempt',
        'pickup',
        'offeredAt',
        'expiresAt',
      ]) {
        final Map<String, Object?> json = offerJson()..remove(field);
        expect(DispatchOffer.tryParse(json), isNull, reason: field);
      }
      expect(DispatchOffer.tryParse(offerJson(extra: <String, Object?>{'status': 'AUTRE'})), isNull);
      expect(DispatchOffer.tryParse(offerJson(extra: <String, Object?>{'expiresAt': 'bientôt'})), isNull);
      expect(DispatchOffer.tryParse('texte'), isNull);
    });

    test('un champ du passager, même envoyé, n\'est jamais lu', () {
      final DispatchOffer offer = DispatchOffer.tryParse(
        offerJson(
          extra: <String, Object?>{
            'passengerId': '0192aaaa-0000-7000-8000-00000000abcd',
            'phoneNumber': '+221771234567',
            'passenger': <String, Object?>{'displayName': 'Awa', 'phoneNumber': '+221771234567'},
          },
        ),
      )!;

      // Le modèle n'a aucun champ pour eux : rien à afficher, rien à fuiter.
      expect(offer.toString(), isNot(contains('221')));
      expect(offer.pickup.label, isNot(contains('Awa')));
    });
  });
}
