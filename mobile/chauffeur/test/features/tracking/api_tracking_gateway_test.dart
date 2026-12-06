import 'package:chauffeur/features/tracking/tracking_gateway.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

class FakeTransport implements TrackingTransport {
  /// Réponse de [getConfig] ou de [postPositions] ; une exception est levée.
  Object? answer;

  Object? lastBody;
  String? lastKey;
  String? lastUser;

  Future<ApiResponse> _respond() async {
    final Object? value = answer;
    if (value is ApiResponse) return value;
    throw value!;
  }

  @override
  Future<String?> currentUserId() async => 'u1';

  @override
  Future<ApiResponse> getConfig() => _respond();

  @override
  Future<ApiResponse> postPositions({
    required String userId,
    required Object body,
    required String idempotencyKey,
  }) {
    lastUser = userId;
    lastBody = body;
    lastKey = idempotencyKey;
    return _respond();
  }
}

ApiResponse ok(Object? json) => ApiResponse(status: 200, headers: const <String, String>{}, json: json);

final StoredPosition demoPoint = StoredPosition(
  userId: 'u1',
  shiftId: 's1',
  recordedAt: DateTime.utc(2026, 12, 6, 8, 0, 5, 120),
  latitude: 12.5681,
  longitude: -16.2733,
);

void main() {
  late FakeTransport transport;
  late ApiTrackingGateway gateway;

  setUp(() {
    transport = FakeTransport();
    gateway = ApiTrackingGateway(transport);
  });

  Future<PositionBatchOutcome> submit() =>
      gateway.submit(userId: 'u1', shiftId: 's1', points: <StoredPosition>[demoPoint], idempotencyKey: 'cle-1');

  group('configuration', () {
    test('cadences et taille de lot lues telles que rendues par le cœur', () async {
      transport.answer = ok(<String, Object?>{
        'reportingIntervals': <String, Object?>{'idleSeconds': 20, 'onRideSeconds': 4, 'offDutySeconds': 60},
        'maxBatchSize': 50,
        'lastOdometerKm': 12480,
      });

      final TrackingConfig config = await gateway.loadConfig();

      expect(config.intervals?.idle, const Duration(seconds: 20));
      expect(config.intervals?.onRide, const Duration(seconds: 4));
      expect(config.maxBatchSize, 50);
    });

    test('paramètres jamais saisis : clés absentes ou `null`, aucune valeur inventée', () async {
      transport.answer = ok(<String, Object?>{'reportingIntervals': null, 'maxBatchSize': null});
      final TrackingConfig withNulls = await gateway.loadConfig();
      transport.answer = ok(<String, Object?>{'vehicle': null});
      final TrackingConfig withoutKeys = await gateway.loadConfig();

      for (final TrackingConfig config in <TrackingConfig>[withNulls, withoutKeys]) {
        expect(config.intervals, isNull);
        expect(config.maxBatchSize, isNull);
      }
    });

    test('cadence ou taille illisible : ignorée', () async {
      transport.answer = ok(<String, Object?>{
        'reportingIntervals': <String, Object?>{'idleSeconds': 0, 'onRideSeconds': 5},
        'maxBatchSize': 0,
      });

      final TrackingConfig config = await gateway.loadConfig();

      expect(config.intervals, isNull);
      expect(config.maxBatchSize, isNull);
    });

    test('coupure : l\'exception remonte à l\'appelant', () async {
      transport.answer = const NetworkUnavailable(NetworkFailure.timeout);

      await expectLater(gateway.loadConfig(), throwsA(isA<NetworkUnavailable>()));
    });
  });

  group('envoi', () {
    test('corps du contrat : service, heure UTC, point et source `TABLET`, sans véhicule', () async {
      transport.answer = ok(<String, Object?>{'acceptedCount': 1, 'offDutyCount': 0, 'duplicateCount': 0, 'rejected': <Object?>[]});

      await submit();

      expect(transport.lastKey, 'cle-1');
      expect(transport.lastUser, 'u1');
      expect(transport.lastBody, <String, Object>{
        'shiftId': 's1',
        'points': <Object>[
          <String, Object>{
            'recordedAt': '2026-12-06T08:00:05.120Z',
            'point': <String, Object>{'lat': 12.5681, 'lng': -16.2733},
            'source': 'TABLET',
          },
        ],
      });
    });

    test('`200` : points rejetés et cadences rendus', () async {
      transport.answer = ok(<String, Object?>{
        'acceptedCount': 0,
        'offDutyCount': 0,
        'duplicateCount': 0,
        'rejected': <Object?>[
          <String, Object?>{'index': 0, 'reason': 'BEFORE_TABLET_ASSOCIATION'},
        ],
        'reportingIntervals': <String, Object?>{'idleSeconds': 30, 'onRideSeconds': 10, 'offDutySeconds': 90},
      });

      final PositionBatchOutcome outcome = await submit();

      expect(outcome, isA<BatchAccepted>());
      final BatchAccepted accepted = outcome as BatchAccepted;
      expect(accepted.rejected.single.reason, 'BEFORE_TABLET_ASSOCIATION');
      expect(accepted.carriesIntervals, isTrue);
      expect(accepted.intervals?.idle, const Duration(seconds: 30));
    });

    test('`200` sans cadence : « jamais saisies », lu comme `null`', () async {
      transport.answer = ok(<String, Object?>{'acceptedCount': 1, 'offDutyCount': 0, 'duplicateCount': 0, 'rejected': <Object?>[]});

      final BatchAccepted accepted = await submit() as BatchAccepted;

      expect(accepted.carriesIntervals, isTrue);
      expect(accepted.intervals, isNull);
    });

    test('`200` illisible : traité, mais les cadences connues ne bougent pas', () async {
      transport.answer = ok(null);

      final BatchAccepted accepted = await submit() as BatchAccepted;

      expect(accepted.carriesIntervals, isFalse);
    });

    test('refus du cœur rangés par code et par statut', () async {
      final Map<ApiProblem, Matcher> cases = <ApiProblem, Matcher>{
        const ApiProblem(status: 422, code: 'POSITION_BATCH_TOO_LARGE'): isA<BatchTooLarge>(),
        const ApiProblem(status: 403, code: 'TABLET_REVOKED'): isA<BatchRevoked>(),
        const ApiProblem(status: 403, code: 'TABLET_IDENTITY_REQUIRED'): isA<BatchRevoked>(),
        const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND'): isA<BatchNotFound>(),
        const ApiProblem(status: 401): isA<BatchAuthRequired>(),
        const ApiProblem(status: 400, code: 'VALIDATION_ERROR'): isA<BatchMalformed>(),
        const ApiProblem(status: 422, code: 'VALIDATION_ERROR'): isA<BatchMalformed>(),
        const ApiProblem(status: 500): isA<BatchRetry>(),
        const ApiProblem(status: 503): isA<BatchRetry>(),
        const ApiProblem(status: 409, code: 'TABLET_NOT_ASSOCIATED'): isA<BatchRetry>(),
        const ApiProblem(status: 403, code: 'FORBIDDEN'): isA<BatchRetry>(),
        const ApiProblem(status: 422, code: 'IDEMPOTENCY_KEY_REUSED'): isA<BatchRetry>(),
      };

      for (final MapEntry<ApiProblem, Matcher> entry in cases.entries) {
        transport.answer = entry.key;
        expect(await submit(), entry.value, reason: entry.key.toString());
      }
    });

    test('`429` : le délai du cœur est repris, même clé', () async {
      transport.answer = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));

      final BatchRetry retry = await submit() as BatchRetry;

      expect(retry.retryAfter, const Duration(seconds: 30));
      expect(retry.freshKey, isFalse);
    });

    test('refus mémorisé avec la clé (`TABLET_NOT_ASSOCIATED`) : nouvelle clé au prochain essai', () async {
      transport.answer = const ApiProblem(status: 409, code: 'TABLET_NOT_ASSOCIATED');

      expect((await submit() as BatchRetry).freshKey, isTrue);
    });

    test('`422 IDEMPOTENCY_KEY_REUSED` : jamais malformé, points gardés sous une nouvelle clé', () async {
      transport.answer = const ApiProblem(status: 422, code: 'IDEMPOTENCY_KEY_REUSED');

      final PositionBatchOutcome outcome = await submit();

      expect(outcome, isA<BatchRetry>());
      expect((outcome as BatchRetry).freshKey, isTrue);
    });

    test('coupure ou changement de compte pendant l’envoi : points gardés, même clé', () async {
      for (final Object failure in <Object>[
        const NetworkUnavailable(NetworkFailure.unreachable),
        const OutboxUserChanged(),
      ]) {
        transport.answer = failure;
        final PositionBatchOutcome outcome = await submit();
        expect(outcome, isA<BatchRetry>());
        expect((outcome as BatchRetry).freshKey, isFalse);
      }
    });
  });

  test('la configuration et l\'envoi n\'ont pas de route inventée', () {
    expect(ApiOperation.submitPositions.path, '/api/v1/tracking/positions');
    expect(ApiOperation.submitPositions.method, 'POST');
    expect(ApiOperation.getTabletReportingConfig.path, '/api/v1/tracking/reporting-config');
  });
}
