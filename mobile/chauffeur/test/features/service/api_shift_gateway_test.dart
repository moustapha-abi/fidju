import 'dart:async';

import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Faux socle : l'appelant décide de chaque lecture et du sort de l'action mise en file.
class FakeTransport implements ShiftTransport {
  final Map<String, ApiResponse> responses = <String, ApiResponse>{};
  Object? getError;
  EnqueueResult enqueueResult = const Queued();
  Object? enqueueError;
  final List<ApiOperation> read = <ApiOperation>[];
  final List<String?> readPaths = <String?>[];
  final List<Map<String, Object?>> enqueued = <Map<String, Object?>>[];
  final StreamController<OutboxOutcome> outcomeController = StreamController<OutboxOutcome>.broadcast();

  @override
  Future<ApiResponse> get(ApiOperation operation, {String? path}) async {
    read.add(operation);
    readPaths.add(path);
    if (getError != null) throw getError!;
    final ApiResponse? response = responses[operation.operationId];
    if (response == null) throw StateError('lecture non prévue : ${operation.operationId}');
    return response;
  }

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  }) async {
    enqueued.add(<String, Object?>{
      'operation': operation,
      'path': path,
      'body': body,
      'occurredAt': occurredAt,
    });
    if (enqueueError != null) throw enqueueError!;
    return enqueueResult;
  }

  @override
  Stream<OutboxOutcome> get outcomes => outcomeController.stream;

  /// Clé en attente rendue par [pendingKey], par `operationId`.
  final Map<String, String> pending = <String, String>{};

  @override
  Future<String?> pendingKey(ApiOperation operation, {String? path}) async {
    pendingPaths.add(path);
    return pending[operation.operationId];
  }

  final List<String?> pendingPaths = <String?>[];

  /// Chemin en attente rendu par [pendingPath], par `operationId`.
  final Map<String, String> pendingRealPaths = <String, String>{};

  @override
  Future<String?> pendingPath(ApiOperation operation, {required bool Function(String path) matches}) async {
    final String? path = pendingRealPaths[operation.operationId];
    return path != null && matches(path) ? path : null;
  }
}

Map<String, Object?> shiftJson({String status = 'OPEN', Object? odometer = 12486}) => <String, Object?>{
  'id': '11111111-2222-4333-8444-555555555555',
  'driverId': '99999999-2222-4333-8444-555555555555',
  'vehicle': <String, Object?>{
    'id': 'aaaaaaaa-2222-4333-8444-555555555555',
    'plateNumber': 'DEMO-ZG-02',
    'fleetNumber': '02',
  },
  'status': status,
  'startedAt': '2026-12-05T07:04:00Z',
  'endedAt': null,
  'startOdometerKm': odometer,
};

ApiResponse ok(int status, Object? json) =>
    ApiResponse(status: status, headers: const <String, String>{}, json: json);

void main() {
  late FakeTransport transport;
  late ApiShiftGateway gateway;
  final DateTime at = DateTime.utc(2026, 12, 5, 7, 4);

  setUp(() {
    transport = FakeTransport();
    gateway = ApiShiftGateway(transport);
  });

  group('opérations du contrat', () {
    test('openShift, getCurrentShift et getTabletReportingConfig sont déclarées', () {
      expect(ApiOperation.openShift.method, 'POST');
      expect(ApiOperation.openShift.path, '/api/v1/driver/shifts');
      expect(ApiOperation.openShift.isModification, isTrue);
      expect(ApiOperation.getCurrentShift.path, '/api/v1/driver/shifts/current');
      expect(ApiOperation.getTabletReportingConfig.path, '/api/v1/tracking/reporting-config');
      expect(
        ApiOperation.declared,
        containsAll(<ApiOperation>[
          ApiOperation.openShift,
          ApiOperation.getCurrentShift,
          ApiOperation.getTabletReportingConfig,
        ]),
      );
    });
  });

  group('loadContext', () {
    test('sans service ouvert (204) : véhicule et dernier relevé de la configuration', () async {
      transport.responses['getCurrentShift'] = ok(204, null);
      transport.responses['getTabletReportingConfig'] = ok(200, <String, Object?>{
        'vehicleId': 'aaaaaaaa-2222-4333-8444-555555555555',
        'vehicle': <String, Object?>{
          'id': 'aaaaaaaa-2222-4333-8444-555555555555',
          'plateNumber': 'DEMO-ZG-02',
          'fleetNumber': '02',
        },
        'lastOdometerKm': 12480,
        'reportingIntervals': null,
        'operatingHours': null,
        'maxBatchSize': null,
      });

      final ServiceContext context = await gateway.loadContext();

      expect(context.openShift, isNull);
      expect(context.tablet.vehicle?.plateNumber, 'DEMO-ZG-02');
      expect(context.tablet.vehicle?.fleetNumber, '02');
      expect(context.tablet.lastOdometerKm, 12480);
      expect(transport.read.map((ApiOperation o) => o.operationId), <String>[
        'getCurrentShift',
        'getTabletReportingConfig',
      ]);
    });

    test('clés absentes : véhicule et dernier relevé valent null (règle du contrat)', () async {
      transport.responses['getCurrentShift'] = ok(204, null);
      transport.responses['getTabletReportingConfig'] = ok(200, <String, Object?>{});

      final ServiceContext context = await gateway.loadContext();

      expect(context.tablet.vehicle, isNull);
      expect(context.tablet.lastOdometerKm, isNull);
    });

    test('service ouvert (200) : rendu tel quel, la configuration n\'est pas lue', () async {
      transport.responses['getCurrentShift'] = ok(200, shiftJson());

      final ServiceContext context = await gateway.loadContext();

      expect(context.openShift?.startOdometerKm, 12486);
      expect(context.openShift?.startedAt, at);
      expect(transport.read, hasLength(1));
    });

    test('service ouvert illisible : exception, rien n\'est affirmé', () async {
      transport.responses['getCurrentShift'] = ok(200, shiftJson(status: 'CLOSED'));

      expect(gateway.loadContext(), throwsA(isA<UnexpectedShiftResponse>()));
    });

    test('la coupure et le refus du cœur remontent à l\'appelant', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.timeout);
      expect(gateway.loadContext(), throwsA(isA<NetworkUnavailable>()));

      transport.getError = const ApiProblem(status: 403, code: 'TABLET_REVOKED');
      expect(gateway.loadContext(), throwsA(isA<ApiProblem>()));
    });
  });

  group('openShift', () {
    test('le corps porte le relevé et l\'heure de l\'action, jamais de véhicule', () async {
      transport.enqueueResult = Sent(ok(201, shiftJson()));

      await gateway.openShift(startOdometerKm: 12486, occurredAt: at);

      final Map<String, Object?> call = transport.enqueued.single;
      expect(call['operation'], ApiOperation.openShift);
      expect(call['body'], <String, Object>{
        'startOdometerKm': 12486,
        'occurredAt': '2026-12-05T07:04:00.000Z',
      });
      expect(call['occurredAt'], at);
      expect((call['body']! as Map<String, Object>).containsKey('vehicleId'), isFalse);
    });

    test('201 : service ouvert', () async {
      transport.enqueueResult = Sent(ok(201, shiftJson()));

      final OpenShiftResult result = await gateway.openShift(startOdometerKm: 12486, occurredAt: at);

      expect(result, isA<ShiftOpened>());
      expect((result as ShiftOpened).shift.vehicle.fleetNumber, '02');
    });

    test('201 sans service lisible : état inconnu, ni ouvert ni refusé', () async {
      transport.enqueueResult = Sent(ok(201, <String, Object?>{'id': 'x'}));

      final OpenShiftResult result = await gateway.openShift(startOdometerKm: 1, occurredAt: at);

      expect(result, isA<ShiftUnknown>());
    });

    test('refus 422 ODOMETER_INVALID : relevé trop bas, avec la trace', () async {
      transport.enqueueResult = const Rejected(
        ApiProblem(status: 422, code: 'ODOMETER_INVALID', traceId: 'trace-7'),
      );

      final OpenShiftResult result = await gateway.openShift(startOdometerKm: 12400, occurredAt: at);

      expect(result, isA<ShiftRefused>());
      expect((result as ShiftRefused).failure, ServiceFailure.odometerInvalid);
      expect(result.traceId, 'trace-7');
    });

    test('coupure : l\'ouverture est gardée dans la file avec sa clé, jamais ouverte', () async {
      transport.enqueueResult = const Queued(idempotencyKey: 'k-ouv');

      final OpenShiftResult result = await gateway.openShift(startOdometerKm: 12486, occurredAt: at);

      expect(result, isA<ShiftQueued>());
      expect((result as ShiftQueued).idempotencyKey, 'k-ouv');
    });

    test('aucune session : rien n\'est enregistré, reconnexion demandée', () async {
      transport.enqueueError = const OutboxRefusedException('aucune session ouverte');

      final OpenShiftResult result = await gateway.openShift(startOdometerKm: 12486, occurredAt: at);

      expect((result as ShiftRefused).failure, ServiceFailure.sessionRequired);
    });
  });

  group('failureFromProblem', () {
    ServiceFailure of(int status, String? code) => failureFromProblem(ApiProblem(status: status, code: code));

    test('range les codes de openShift', () {
      expect(of(422, 'ODOMETER_INVALID'), ServiceFailure.odometerInvalid);
      expect(of(409, 'SHIFT_ALREADY_OPEN'), ServiceFailure.shiftAlreadyOpen);
      expect(of(409, 'VEHICLE_IN_SHIFT'), ServiceFailure.vehicleInShift);
      expect(of(409, 'VEHICLE_NOT_AVAILABLE'), ServiceFailure.vehicleNotAvailable);
      expect(of(409, 'TABLET_NOT_ASSOCIATED'), ServiceFailure.tabletNotAssociated);
      expect(of(403, 'TABLET_REVOKED'), ServiceFailure.tabletRefused);
      expect(of(403, 'TABLET_IDENTITY_REQUIRED'), ServiceFailure.tabletRefused);
      expect(of(403, 'ACCOUNT_DISABLED'), ServiceFailure.accountDisabled);
    });

    test('401 : session ; code inconnu ou absent : refus générique', () {
      expect(of(401, 'UNAUTHENTICATED'), ServiceFailure.sessionRequired);
      expect(of(400, 'VALIDATION_ERROR'), ServiceFailure.refused);
      expect(of(409, 'CODE_DU_FUTUR'), ServiceFailure.refused);
      expect(of(404, null), ServiceFailure.refused);
    });
  });

  group('pendingOpeningKey', () {
    test('rend la clé de l\'ouverture en file, jamais celle d\'une autre action', () async {
      transport.pending['openShift'] = 'cle-ouverture';
      transport.pending['autreAction'] = 'cle-autre';

      expect(await gateway.pendingOpeningKey(), 'cle-ouverture');
    });

    test('aucune ouverture en file : null', () async {
      transport.pending['autreAction'] = 'cle-autre';

      expect(await gateway.pendingOpeningKey(), isNull);
    });
  });

  group('queuedOutcomes', () {
    test('la réponse de l\'ouverture (même clé) devient « ouvert »', () async {
      final Future<OpenShiftResult> first = gateway.queuedOutcomes('k1').first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(201, shiftJson()))));

      expect(await first, isA<ShiftOpened>());
    });

    test('le refus de l\'ouverture est retenu', () async {
      final Future<OpenShiftResult> first = gateway.queuedOutcomes('k1').first;
      await pumpEventQueue();
      transport.outcomeController
          .add(OutboxOutcome('k1', const Rejected(ApiProblem(status: 409, code: 'VEHICLE_IN_SHIFT'))));

      expect((await first as ShiftRefused).failure, ServiceFailure.vehicleInShift);
    });

    test('le refus ou la réponse d\'une autre action est ignoré', () async {
      final Future<List<OpenShiftResult>> got = gateway.queuedOutcomes('k1').take(1).toList();
      await pumpEventQueue();
      transport.outcomeController
        ..add(OutboxOutcome('k-autre', const Rejected(ApiProblem(status: 422, code: 'ODOMETER_INVALID'))))
        ..add(OutboxOutcome('k-autre2', Sent(ok(201, shiftJson()))))
        ..add(OutboxOutcome('k1', const Rejected(ApiProblem(status: 409, code: 'SHIFT_ALREADY_OPEN'))));

      final List<OpenShiftResult> received = await got;
      expect((received.single as ShiftRefused).failure, ServiceFailure.shiftAlreadyOpen);
    });

    test('réponse illisible de l\'ouverture : état inconnu', () async {
      final Future<OpenShiftResult> first = gateway.queuedOutcomes('k1').first;
      await pumpEventQueue();
      transport.outcomeController.add(OutboxOutcome('k1', Sent(ok(201, <String, Object?>{'x': 1}))));

      expect(await first, isA<ShiftUnknown>());
    });
  });

  group('lecture des réponses', () {
    test('Shift.tryParse refuse un statut fermé, un relevé non entier et un véhicule absent', () {
      expect(Shift.tryParse(shiftJson()), isNotNull);
      expect(Shift.tryParse(shiftJson(status: 'CLOSED')), isNull);
      expect(Shift.tryParse(shiftJson(odometer: '12486')), isNull);
      expect(Shift.tryParse(<String, Object?>{...shiftJson(), 'vehicle': null}), isNull);
      expect(Shift.tryParse('texte'), isNull);
    });

    test('un numéro de parc vide vaut absent', () {
      final VehicleInfo? vehicle = VehicleInfo.tryParse(<String, Object?>{
        'plateNumber': 'DEMO-ZG-03',
        'fleetNumber': '',
      });
      expect(vehicle?.fleetNumber, isNull);
    });
  });
}
