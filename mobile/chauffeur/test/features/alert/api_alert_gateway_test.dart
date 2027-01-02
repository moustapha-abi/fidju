import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_position.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Fausse file : l'appelant décide du résultat de la mise en file et on retient ce qui est parti.
class FakeTransport implements AlertTransport {
  EnqueueResult result = const Queued(idempotencyKey: 'cle-1');
  Object? error;

  /// Clé de l'alerte déjà gardée pour la course demandée, `null` sans alerte gardée.
  String? existingKey;
  Object? readError;

  final List<Object?> enqueued = <Object?>[];
  int retries = 0;

  @override
  Future<void> retryNow() async => retries++;

  final StreamController<List<OutboxPendingAction>> pending =
      StreamController<List<OutboxPendingAction>>.broadcast();
  final StreamController<OutboxOutcome> results = StreamController<OutboxOutcome>.broadcast();

  @override
  Future<EnqueueResult> enqueue({required Object? body}) async {
    enqueued.add(body);
    if (error != null) throw error!;
    return result;
  }

  @override
  Future<String?> pendingKeyForRide(String rideId) async {
    if (readError != null) throw readError!;
    return existingKey;
  }

  @override
  Stream<List<OutboxPendingAction>> watchPending() => pending.stream;

  @override
  Stream<OutboxOutcome> get outcomes => results.stream;
}

ApiResponse created([int status = 201]) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: const <String, Object?>{});

OutboxPendingAction action({
  String key = 'cle-1',
  String path = '/api/v1/safety/alerts',
  String method = 'POST',
  Object? body = const <String, Object?>{'rideId': rideId},
}) => OutboxPendingAction(
  idempotencyKey: key,
  method: method,
  path: path,
  createdAt: DateTime.utc(2026, 12, 17, 9),
  body: body,
);

const String rideId = '7c9e6679-7425-40de-944b-e07fc1f90ae7';

void main() {
  late FakeTransport transport;
  late ApiAlertGateway gateway;

  setUp(() {
    transport = FakeTransport();
    gateway = ApiAlertGateway(transport);
  });

  test('l\'opération est celle du contrat : POST /api/v1/safety/alerts', () {
    expect(triggerSafetyAlertOperation.operationId, 'triggerSafetyAlert');
    expect(triggerSafetyAlertOperation.method, 'POST');
    expect(triggerSafetyAlertOperation.path, '/api/v1/safety/alerts');
  });

  group('demande d\'une alerte', () {
    test('toute alerte passe par la file : sans position connue, la course seule dans le corps', () async {
      await gateway.send(rideId);

      expect(transport.enqueued, <Object?>[
        <String, Object>{'rideId': rideId},
      ]);
    });

    test('position connue au geste : jointe au format `Point` du contrat', () async {
      gateway = ApiAlertGateway(
        transport,
        position: () => const LocationFix(latitude: 12.5833, longitude: -16.2719),
      );

      await gateway.send(rideId);

      expect(transport.enqueued, <Object?>[
        <String, Object>{
          'rideId': rideId,
          'position': <String, Object>{'lat': 12.5833, 'lng': -16.2719},
        },
      ]);
    });

    test('la position est celle du geste, lue avant toute attente', () async {
      LocationFix known = const LocationFix(latitude: 12.1, longitude: -16.2);
      gateway = ApiAlertGateway(transport, position: () => known);

      final Future<AlertResult> sending = gateway.send(rideId);
      known = const LocationFix(latitude: 12.9, longitude: -16.9);
      await sending;

      expect((transport.enqueued.single as Map<String, Object>)['position'], <String, Object>{
        'lat': 12.1,
        'lng': -16.2,
      });
    });

    test('aucune position, lecture en échec ou valeur illisible : l\'alerte part sans position', () async {
      final List<AlertPositionSource> sources = <AlertPositionSource>[
        () => null,
        () => throw StateError('lecteur en échec'),
        () => const LocationFix(latitude: double.nan, longitude: -16.2),
        () => const LocationFix(latitude: 12.5, longitude: double.infinity),
      ];
      for (final AlertPositionSource source in sources) {
        transport.enqueued.clear();

        await ApiAlertGateway(transport, position: source).send(rideId);

        expect(transport.enqueued, <Object?>[
          <String, Object>{'rideId': rideId},
        ]);
      }
    });

    test('201 tout de suite : envoyée', () async {
      transport.result = Sent(created());

      expect(await gateway.send(rideId), isA<AlertSent>());
    });

    test('un succès autre que 201 n\'est jamais « envoyée »', () async {
      transport.result = Sent(created(200));

      expect(await gateway.send(rideId), isA<AlertUnconfirmed>());
    });

    test('coupure, panne ou attente : l\'alerte est gardée, avec sa clé', () async {
      transport.result = const Queued(idempotencyKey: 'cle-7');

      final AlertResult result = await gateway.send(rideId);

      expect(result, isA<AlertQueued>().having((AlertQueued r) => r.idempotencyKey, 'clé', 'cle-7'));
    });

    test('une alerte déjà gardée pour la course est retrouvée : rien n\'est enregistré une seconde fois', () async {
      transport.existingKey = 'cle-deja-la';

      final AlertResult result = await gateway.send(rideId);

      expect(
        result,
        isA<AlertQueued>().having((AlertQueued r) => r.idempotencyKey, 'clé', 'cle-deja-la'),
      );
      expect(transport.enqueued, isEmpty);
      await Future<void>.delayed(Duration.zero);
      expect(transport.retries, 1, reason: 'retrouvée : relancée tout de suite');
    });

    test('file illisible : l\'erreur remonte, rien n\'est enregistré', () async {
      transport.readError = StateError('base illisible');

      await expectLater(gateway.send(rideId), throwsStateError);
      expect(transport.enqueued, isEmpty);
    });

    test('409 RIDE_NOT_ACTIVE : refus définitif « course non active »', () async {
      transport.result = const Rejected(ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE', traceId: 'tr-1'));

      final AlertResult result = await gateway.send(rideId);

      expect(result, isA<AlertRefused>());
      expect((result as AlertRefused).failure, AlertFailure.notActive);
      expect(result.traceId, 'tr-1');
    });

    test('401 : session ; 403 : accès refusé ; 404 : course inconnue', () async {
      for (final (int status, AlertFailure expected) in <(int, AlertFailure)>[
        (401, AlertFailure.sessionRequired),
        (403, AlertFailure.forbidden),
        (404, AlertFailure.notFound),
      ]) {
        transport.result = Rejected(ApiProblem(status: status));
        final AlertResult result = await gateway.send(rideId);
        expect((result as AlertRefused).failure, expected, reason: '$status');
      }
    });

    test('TABLET_REVOKED et ACCOUNT_DISABLED : accès refusé', () async {
      for (final String code in <String>['TABLET_REVOKED', 'ACCOUNT_DISABLED']) {
        transport.result = Rejected(ApiProblem(status: 403, code: code));
        final AlertResult result = await gateway.send(rideId);
        expect((result as AlertRefused).failure, AlertFailure.forbidden, reason: code);
      }
    });

    test('un code ou un statut inconnu est un refus définitif', () async {
      transport.result = const Rejected(ApiProblem(status: 422, code: 'CODE_DU_FUTUR'));

      final AlertResult result = await gateway.send(rideId);

      expect((result as AlertRefused).failure, AlertFailure.refused);
    });

    test('aucune session ouverte : refus « session », rien n\'est enregistré', () async {
      transport.error = const OutboxRefusedException('aucune session ouverte');

      final AlertResult result = await gateway.send(rideId);

      expect((result as AlertRefused).failure, AlertFailure.sessionRequired);
    });
  });

  group('alertes gardées', () {
    test('seules les alertes de sécurité de la file sont rendues, avec leur course', () async {
      final Future<List<List<PendingAlert>>> seen = gateway.watchPending().take(1).toList();

      transport.pending.add(<OutboxPendingAction>[
        action(),
        action(key: 'cle-paiement', path: '/api/v1/payments/cash', body: <String, Object?>{'rideId': 'autre'}),
        action(key: 'cle-sans-course', body: <String, Object?>{}),
        action(key: 'cle-sans-corps', body: null),
      ]);
      final List<PendingAlert> alerts = (await seen).single;

      expect(alerts.map((PendingAlert a) => a.idempotencyKey), <String>['cle-1']);
      expect(alerts.single.rideId, rideId);
      expect(alerts.single.createdAt, DateTime.utc(2026, 12, 17, 9));
    });

    test('les résultats de la file : 201 envoyée, 4xx refusée, 200 non confirmée', () async {
      final Future<List<AlertOutcome>> seen = gateway.outcomes.take(3).toList();

      transport.results
        ..add(OutboxOutcome('a', Sent(created())))
        ..add(OutboxOutcome('b', const Rejected(ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE', traceId: 'tr-3'))))
        ..add(OutboxOutcome('c', Sent(created(200))));
      final List<AlertOutcome> outcomes = await seen;

      expect(outcomes[0].idempotencyKey, 'a');
      expect(outcomes[0].result, isA<AlertSent>());
      expect(outcomes[1].idempotencyKey, 'b');
      expect((outcomes[1].result as AlertRefused).failure, AlertFailure.notActive);
      expect((outcomes[1].result as AlertRefused).traceId, 'tr-3');
      expect(outcomes[2].result, isA<AlertUnconfirmed>());
    });
  });

  test('seul un envoi dont l\'issue est inconnue peut être refait par un geste', () {
    expect(<AlertFailure>[
      for (final AlertFailure f in AlertFailure.values)
        if (f.canRetry) f,
    ], <AlertFailure>[
      AlertFailure.unexpected,
    ]);
  });

  test('isAlertAction : méthode et chemin du contrat seulement', () {
    expect(isAlertAction(action()), isTrue);
    expect(isAlertAction(action(path: '/api/v1/safety/alerts/x')), isFalse);
    expect(isAlertAction(action(method: 'PUT')), isFalse);
  });
}
