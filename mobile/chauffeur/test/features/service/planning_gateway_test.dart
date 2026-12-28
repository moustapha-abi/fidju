import 'package:chauffeur/features/service/planning/planning_gateway.dart';
import 'package:chauffeur/features/service/planning/planning_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'api_shift_gateway_test.dart' show FakeTransport, ok;

Map<String, Object?> plannedJson({
  String id = 'cccccccc-2222-4333-8444-000000000001',
  String status = 'PLANNED',
  String startsAt = '2026-12-05T07:00:00Z',
  String endsAt = '2026-12-05T15:00:00Z',
  Object? vehicle = const <String, Object?>{
    'id': 'aaaaaaaa-2222-4333-8444-555555555555',
    'plateNumber': 'DEMO-ZG-02',
    'fleetNumber': '02',
  },
}) => <String, Object?>{
  'id': id,
  'driverId': '99999999-2222-4333-8444-555555555555',
  'driverName': 'Modou DÉMO',
  'vehicle': vehicle,
  'startsAt': startsAt,
  'endsAt': endsAt,
  'status': status,
  'shiftId': null,
  'note': null,
  'createdAt': '2026-12-01T10:00:00Z',
};

Map<String, Object?> pageJson(List<Object?> items, {String? nextCursor}) => <String, Object?>{
  'items': items,
  'nextCursor': nextCursor,
};

void main() {
  late FakeTransport transport;
  late ApiPlanningGateway gateway;

  setUp(() {
    transport = FakeTransport();
    gateway = ApiPlanningGateway(transport);
  });

  test('listMyPlannedShifts est déclarée au contrat : GET /api/v1/driver/planned-shifts', () {
    expect(ApiOperation.listMyPlannedShifts.method, 'GET');
    expect(ApiOperation.listMyPlannedShifts.path, '/api/v1/driver/planned-shifts');
    expect(ApiOperation.listMyPlannedShifts.isModification, isFalse);
    expect(ApiOperation.declared, contains(ApiOperation.listMyPlannedShifts));
  });

  test('succès : lit la première page, sans paramètre, créneaux dans l\'ordre rendu', () async {
    transport.responses['listMyPlannedShifts'] = ok(
      200,
      pageJson(<Object?>[
        plannedJson(),
        plannedJson(
          id: 'cccccccc-2222-4333-8444-000000000002',
          status: 'STARTED',
          startsAt: '2026-12-06T07:00:00Z',
          endsAt: '2026-12-06T15:00:00Z',
        ),
      ]),
    );

    final List<PlannedShift> shifts = await gateway.load();

    expect(transport.read, <ApiOperation>[ApiOperation.listMyPlannedShifts]);
    expect(transport.readPaths, <String?>[null], reason: 'ni curseur, ni from, ni to, ni limit');
    expect(shifts, hasLength(2));
    expect(shifts[0].startsAt, DateTime.utc(2026, 12, 5, 7));
    expect(shifts[0].endsAt, DateTime.utc(2026, 12, 5, 15));
    expect(shifts[0].vehicle.fleetNumber, '02');
    expect(shifts[1].status, PlannedShiftStatus.started);
  });

  test('pagination ignorée : seule la première page est lue même avec un curseur suivant', () async {
    transport.responses['listMyPlannedShifts'] = ok(200, pageJson(<Object?>[plannedJson()], nextCursor: 'abc'));

    final List<PlannedShift> shifts = await gateway.load();

    expect(shifts, hasLength(1));
    expect(transport.read, hasLength(1), reason: 'aucune seconde lecture');
  });

  test('page vide : liste vide (lecture réussie sans créneau)', () async {
    transport.responses['listMyPlannedShifts'] = ok(200, pageJson(<Object?>[]));

    expect(await gateway.load(), isEmpty);
  });

  test('créneaux passés sans service, annulés ou de statut inconnu : non affichés', () async {
    transport.responses['listMyPlannedShifts'] = ok(
      200,
      pageJson(<Object?>[
        plannedJson(status: 'MISSED'),
        plannedJson(id: 'cccccccc-2222-4333-8444-000000000003', status: 'CANCELLED'),
        plannedJson(id: 'cccccccc-2222-4333-8444-000000000004', status: 'AUTRE'),
        plannedJson(id: 'cccccccc-2222-4333-8444-000000000005'),
      ]),
    );

    final List<PlannedShift> shifts = await gateway.load();

    expect(shifts.map((PlannedShift s) => s.id), <String>['cccccccc-2222-4333-8444-000000000005']);
  });

  test('immatriculation sans numéro de parc : véhicule lu', () async {
    transport.responses['listMyPlannedShifts'] = ok(
      200,
      pageJson(<Object?>[
        plannedJson(vehicle: const <String, Object?>{'id': 'v', 'plateNumber': 'DEMO-ZG-09'}),
      ]),
    );

    final List<PlannedShift> shifts = await gateway.load();

    expect(shifts.single.vehicle.plateNumber, 'DEMO-ZG-09');
    expect(shifts.single.vehicle.fleetNumber, isNull);
  });

  group('échec', () {
    test('sans réseau : NetworkUnavailable remontée', () async {
      transport.getError = const NetworkUnavailable(NetworkFailure.timeout);

      expect(gateway.load(), throwsA(isA<NetworkUnavailable>()));
    });

    test('refus du cœur : ApiProblem remontée', () async {
      transport.getError = const ApiProblem(status: 403, code: 'FORBIDDEN');

      expect(gateway.load(), throwsA(isA<ApiProblem>()));
    });

    test('statut autre que 200 : réponse inattendue, jamais « aucun créneau »', () async {
      transport.responses['listMyPlannedShifts'] = ok(204, null);

      expect(gateway.load(), throwsA(isA<UnexpectedPlanningResponse>()));
    });

    test('page sans items : réponse inattendue', () async {
      transport.responses['listMyPlannedShifts'] = ok(200, <String, Object?>{'nextCursor': null});

      expect(gateway.load(), throwsA(isA<UnexpectedPlanningResponse>()));
    });

    test('un seul créneau illisible : toute la page est refusée, rien n\'est montré à moitié', () async {
      transport.responses['listMyPlannedShifts'] = ok(
        200,
        pageJson(<Object?>[plannedJson(), plannedJson(startsAt: 'pas une date')]),
      );

      expect(gateway.load(), throwsA(isA<UnexpectedPlanningResponse>()));
    });

    test('véhicule absent : réponse inattendue', () async {
      transport.responses['listMyPlannedShifts'] = ok(200, pageJson(<Object?>[plannedJson(vehicle: null)]));

      expect(gateway.load(), throwsA(isA<UnexpectedPlanningResponse>()));
    });
  });
}
