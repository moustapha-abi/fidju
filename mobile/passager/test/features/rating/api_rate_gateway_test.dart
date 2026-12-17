import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rating/rate_gateway.dart';
import 'package:passager/features/rating/rate_models.dart';

import 'rate_fakes.dart' show rideId;

/// Faux client : l'appelant décide de la réponse et on retient ce qui est parti.
class FakeRateTransport implements RateTransport {
  /// Réponses successives ; la dernière se répète. Une `ApiResponse` est rendue, tout autre
  /// objet est levé.
  final List<Object> script = <Object>[];
  final List<(String path, Object body, String key)> writes = <(String, Object, String)>[];

  @override
  Future<ApiResponse> post(
    String path, {
    required Object body,
    required String idempotencyKey,
  }) async {
    writes.add((path, body, idempotencyKey));
    final Object next = script.length > 1 ? script.removeAt(0) : script.first;
    if (next is ApiResponse) return next;
    throw next;
  }
}

ApiResponse reply([int status = 201]) => ApiResponse(
  status: status,
  headers: const <String, String>{},
  json: <String, Object?>{'id': 'r-1', 'rideId': rideId, 'score': 4},
);

void main() {
  late FakeRateTransport transport;
  late ApiRateGateway gateway;
  const String key = '3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f';

  setUp(() {
    transport = FakeRateTransport();
    gateway = ApiRateGateway(transport);
  });

  Future<RateResult> send({int score = 4, String? comment}) =>
      gateway.rate(rideId, score: score, comment: comment, idempotencyKey: key);

  RateDoubtCause? doubtOf(RateResult result) =>
      result is RateUnconfirmed ? result.cause : null;
  RateRefusal? refusalOf(RateResult result) => result is RateRefused ? result.refusal : null;

  test('l\'opération est celle du contrat : POST /api/v1/safety/ratings', () {
    expect(ApiOperation.rateRide.operationId, 'rateRide');
    expect(ApiOperation.rateRide.method, 'POST');
    expect(ApiOperation.rateRide.path, '/api/v1/safety/ratings');
    expect(ApiOperation.rateRide.isModification, isTrue);
    expect(ApiOperation.declared, contains(ApiOperation.rateRide));
  });

  test('201 : enregistrée ; chemin, corps et clé exacts', () async {
    transport.script.add(reply());

    final RateResult result = await send(comment: 'Course rapide.');

    expect(result, isA<RateDone>());
    expect(transport.writes, hasLength(1));
    expect(transport.writes.single.$1, '/api/v1/safety/ratings');
    expect(transport.writes.single.$2, <String, Object>{
      'rideId': rideId,
      'score': 4,
      'comment': 'Course rapide.',
    });
    expect(transport.writes.single.$3, key);
  });

  test('sans commentaire : le champ est absent du corps, pas vide', () async {
    transport.script.add(reply());

    await send();

    final Map<String, Object> body = transport.writes.single.$2 as Map<String, Object>;
    expect(body, <String, Object>{'rideId': rideId, 'score': 4});
    expect(body.containsKey('comment'), isFalse);
  });

  test('le corps ne porte que la course, la note et le commentaire', () async {
    transport.script.add(reply());

    await send(score: 5, comment: 'Bien.');

    final Map<String, Object> body = transport.writes.single.$2 as Map<String, Object>;
    expect(body.keys.toSet(), <String>{'rideId', 'score', 'comment'});
  });

  test('un succès autre que 201 n\'est jamais « enregistrée »', () async {
    for (final int status in <int>[200, 202, 204]) {
      transport.script
        ..clear()
        ..add(reply(status));

      expect(doubtOf(await send()), RateDoubtCause.network, reason: '$status');
    }
  });

  test('coupure ou délai dépassé : rien ne tranche, la clé peut être rejouée', () async {
    for (final NetworkFailure failure in NetworkFailure.values) {
      transport.script
        ..clear()
        ..add(NetworkUnavailable(failure));

      expect(doubtOf(await send()), RateDoubtCause.network, reason: '$failure');
    }
  });

  test('coupure puis renvoi : la même clé repart et le renvoi aboutit', () async {
    transport.script.addAll(<Object>[const NetworkUnavailable(NetworkFailure.timeout), reply()]);

    final RateResult first = await send(comment: 'Texte.');
    final RateResult second = await send(comment: 'Texte.');

    expect(first, isA<RateUnconfirmed>());
    expect(second, isA<RateDone>());
    expect(transport.writes.map(((String, Object, String) w) => w.$3), <String>[key, key]);
    expect(transport.writes.first.$2, transport.writes.last.$2);
  });

  test('408 et redirections : le cœur a pu traiter la note', () async {
    for (final int status in <int>[408, 301, 302, 307]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));

      expect(doubtOf(await send()), RateDoubtCause.network, reason: '$status');
    }
  });

  test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : en cours de traitement, renvoi sous la même clé', () async {
    transport.script.add(const ApiProblem(status: 409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS'));

    expect(doubtOf(await send()), RateDoubtCause.inProgress);
  });

  test('5xx et 429 : serveur occupé, renvoi sous la même clé', () async {
    for (final int status in <int>[500, 502, 503, 504, 429]) {
      transport.script
        ..clear()
        ..add(ApiProblem(status: status));

      expect(doubtOf(await send()), RateDoubtCause.serverBusy, reason: '$status');
    }
  });

  group('refus définitifs', () {
    test('409 RATING_ALREADY_SUBMITTED : déjà notée', () async {
      transport.script.add(const ApiProblem(status: 409, code: 'RATING_ALREADY_SUBMITTED'));

      expect(refusalOf(await send()), RateRefusal.alreadyRated);
    });

    test('409 RIDE_NOT_FINISHED : course non terminée', () async {
      transport.script.add(const ApiProblem(status: 409, code: 'RIDE_NOT_FINISHED'));

      expect(refusalOf(await send()), RateRefusal.notFinished);
    });

    test('409 d\'un autre code : refus quelconque, jamais « déjà notée »', () async {
      transport.script.add(const ApiProblem(status: 409, code: 'CODE_INCONNU'));

      expect(refusalOf(await send()), RateRefusal.refused);
    });

    test('401 : session terminée', () async {
      transport.script.add(const ApiProblem(status: 401, code: 'UNAUTHENTICATED'));

      expect(refusalOf(await send()), RateRefusal.sessionRequired);
    });

    test('403 et 403 ACCOUNT_DISABLED : accès refusé', () async {
      for (final ApiProblem problem in const <ApiProblem>[
        ApiProblem(status: 403, code: 'FORBIDDEN'),
        ApiProblem(status: 403, code: 'ACCOUNT_DISABLED'),
        ApiProblem(status: 403),
      ]) {
        transport.script
          ..clear()
          ..add(problem);

        expect(refusalOf(await send()), RateRefusal.forbidden, reason: '${problem.code}');
      }
    });

    test('404 : course introuvable (aussi la course d\'un autre compte)', () async {
      transport.script.add(const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND'));

      expect(refusalOf(await send()), RateRefusal.notFound);
    });

    test('400, 422 IDEMPOTENCY_KEY_REUSED et code inconnu : refus quelconque', () async {
      for (final ApiProblem problem in const <ApiProblem>[
        ApiProblem(status: 400, code: 'VALIDATION_ERROR'),
        ApiProblem(status: 422, code: 'IDEMPOTENCY_KEY_REUSED'),
        ApiProblem(status: 418, code: 'CODE_INCONNU'),
      ]) {
        transport.script
          ..clear()
          ..add(problem);

        expect(refusalOf(await send()), RateRefusal.refused, reason: '${problem.status}');
      }
    });
  });
}
