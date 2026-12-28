import 'dart:convert';

import 'package:chauffeur/features/held/held_report.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

const String driverA = '11111111-1111-4111-8111-111111111111';
const String driverB = '22222222-2222-4222-8222-222222222222';
const String shiftId = '33333333-3333-4333-8333-333333333333';
const String rideId = '44444444-4444-4444-8444-444444444444';

final DateTime start = DateTime.utc(2026, 12, 20, 7);
final DateTime reportedAt = DateTime.utc(2026, 12, 27, 12);

HeldAction action(String userId, String path, int hour, {String method = 'POST'}) =>
    HeldAction(userId: userId, method: method, path: path, createdAt: DateTime.utc(2026, 12, 27, hour));

HeldReport build({
  List<HeldAction> actions = const <HeldAction>[],
  List<HeldExpiredCount> expired = const <HeldExpiredCount>[],
}) => buildHeldReport(
  HeldSnapshot(countersStartedAt: start, actions: actions, expired: expired),
  reportedAt: reportedAt,
);

List<Map<String, Object?>> drivers(HeldReport report) => report.body['drivers']! as List<Map<String, Object?>>;

void main() {
  test('chaque opération du contrat donne son type', () {
    final Map<String, HeldActionType> expected = <String, HeldActionType>{
      'POST /api/v1/driver/shifts': HeldActionType.shiftOpen,
      'POST /api/v1/driver/shifts/{id}/close': HeldActionType.shiftClose,
      'POST /api/v1/rides/{id}/arrive': HeldActionType.rideStatus,
      'POST /api/v1/rides/{id}/start': HeldActionType.rideStatus,
      'PUT /api/v1/rides/{id}/dropoff': HeldActionType.rideStatus,
      'POST /api/v1/rides/{id}/complete': HeldActionType.rideStatus,
      'POST /api/v1/driver/hailed-rides': HeldActionType.hailedRide,
      'POST /api/v1/dispatch/offers/{id}/accept': HeldActionType.dispatchResponse,
      'POST /api/v1/dispatch/offers/{id}/decline': HeldActionType.dispatchResponse,
      'POST /api/v1/payments/cash': HeldActionType.cashPayment,
      'POST /api/v1/rides/{id}/payments/wave-qr': HeldActionType.waveQrDeclaration,
      'POST /api/v1/safety/alerts': HeldActionType.safetyAlert,
      'POST /api/v1/rides/{id}/cancel': HeldActionType.other,
    };
    for (final MapEntry<String, HeldActionType> entry in expected.entries) {
      final List<String> parts = entry.key.split(' ');
      expect(heldActionTypeOf(parts[0], parts[1]), entry.value, reason: entry.key);
    }
  });

  test('rien de gardé : liste des chauffeurs vide', () {
    expect(build().body, <String, Object?>{
      'reportedAt': '2026-12-27T12:00:00.000Z',
      'countersStartedAt': '2026-12-20T07:00:00.000Z',
      'drivers': <Map<String, Object?>>[],
    });
  });

  test('un chauffeur sans alerte de sécurité : corps exact', () {
    final HeldReport report = build(
      actions: <HeldAction>[
        action(driverA, '/api/v1/payments/cash', 9),
        action(driverA, '/api/v1/rides/$rideId/complete', 8),
        action(driverA, '/api/v1/payments/cash', 10),
        action(driverA, '/api/v1/driver/shifts/$shiftId/close', 11),
      ],
    );
    expect(drivers(report).single, <String, Object?>{
      'driverId': driverA,
      'shiftId': shiftId,
      'heldActions': <Map<String, Object?>>[
        <String, Object?>{'type': 'SHIFT_CLOSE', 'count': 1},
        <String, Object?>{'type': 'RIDE_STATUS', 'count': 1},
        <String, Object?>{'type': 'CASH_PAYMENT', 'count': 2},
      ],
      'oldestHeldAt': '2026-12-27T08:00:00.000Z',
      'expiredActionTotals': <Map<String, Object?>>[],
    });
  });

  test('alerte de sécurité gardée : son heure propre, pas celle de la plus ancienne action', () {
    final HeldReport report = build(
      actions: <HeldAction>[
        action(driverA, '/api/v1/payments/cash', 8),
        action(driverA, '/api/v1/safety/alerts', 11),
        action(driverA, '/api/v1/safety/alerts', 10),
      ],
    );
    final Map<String, Object?> driver = drivers(report).single;
    expect(driver['oldestHeldAt'], '2026-12-27T08:00:00.000Z');
    expect(driver['oldestHeldSafetyAlertAt'], '2026-12-27T10:00:00.000Z');
    expect(driver['shiftId'], isNull);
  });

  test('plusieurs chauffeurs, chacun une fois, avec leurs seules actions', () {
    final HeldReport report = build(
      actions: <HeldAction>[
        action(driverB, '/api/v1/driver/shifts', 10),
        action(driverA, '/api/v1/payments/cash', 8),
      ],
    );
    expect(drivers(report).map((Map<String, Object?> d) => d['driverId']), <String>[driverA, driverB]);
  });

  test('à égalité d\'ancienneté, l\'ordre suit driverId quel que soit l\'ordre de lecture', () {
    final List<HeldAction> actions = <HeldAction>[
      action(driverB, '/api/v1/payments/cash', 8),
      action(driverA, '/api/v1/payments/cash', 8),
    ];
    final HeldReport first = build(actions: actions);
    final HeldReport second = build(actions: actions.reversed.toList());
    expect(drivers(first).map((Map<String, Object?> d) => d['driverId']), <String>[driverA, driverB]);
    expect(first.sameContentAs(second), isTrue);
  });

  group('suppressions à 72 heures', () {
    const HeldExpiredCount start72 = HeldExpiredCount(
      userId: driverA,
      method: 'POST',
      route: '/api/v1/rides/{id}/start',
      total: 1,
    );
    const HeldExpiredCount complete72 = HeldExpiredCount(
      userId: driverA,
      method: 'POST',
      route: '/api/v1/rides/{id}/complete',
      total: 2,
      acknowledged: 2,
    );

    test('total pas encore reçu : chauffeur listé avec heldActions vide, totaux cumulés par type', () {
      final HeldReport report = build(expired: <HeldExpiredCount>[start72, complete72]);
      expect(drivers(report).single, <String, Object?>{
        'driverId': driverA,
        'shiftId': null,
        'heldActions': <Map<String, Object?>>[],
        'oldestHeldAt': null,
        'expiredActionTotals': <Map<String, Object?>>[
          <String, Object?>{'type': 'RIDE_STATUS', 'count': 3},
        ],
      });
      expect(report.sentExpired, <HeldExpiredCount>[start72, complete72]);
    });

    test('totaux déjà reçus et rien de gardé : chauffeur absent', () {
      expect(drivers(build(expired: <HeldExpiredCount>[complete72])), isEmpty);
    });

    test('totaux déjà reçus et actions gardées : le total cumulé est renvoyé tel quel', () {
      final HeldReport report = build(
        actions: <HeldAction>[action(driverA, '/api/v1/payments/cash', 8)],
        expired: <HeldExpiredCount>[complete72],
      );
      expect(drivers(report).single['expiredActionTotals'], <Map<String, Object?>>[
        <String, Object?>{'type': 'RIDE_STATUS', 'count': 2},
      ]);
    });
  });

  test('dix chauffeurs au plus, ceux qui ont des actions gardées d\'abord', () {
    final HeldReport report = build(
      actions: <HeldAction>[
        for (int i = 0; i < 10; i++) action('driver-$i', '/api/v1/payments/cash', i),
      ],
      expired: const <HeldExpiredCount>[
        HeldExpiredCount(userId: 'a', method: 'POST', route: '/api/v1/payments/cash', total: 1),
      ],
    );
    expect(drivers(report), hasLength(heldReportMaxDrivers));
    expect(report.sentExpired, isEmpty);
  });

  group('alertes de sécurité gardées et limite de dix chauffeurs', () {
    List<Object?> ids(HeldReport report) => drivers(report).map((Map<String, Object?> d) => d['driverId']).toList();

    // Dix chauffeurs sans alerte, aux actions plus anciennes que celles des alertes.
    final List<HeldAction> older = <HeldAction>[
      for (int i = 0; i < 10; i++) action('driver-$i', '/api/v1/payments/cash', i),
    ];

    test('au-delà de dix, les chauffeurs avec une alerte passent d\'abord', () {
      final HeldReport report = build(
        actions: <HeldAction>[
          ...older,
          action('alert-c', '/api/v1/safety/alerts', 12),
          // Plus ancienne action gardée de alert-z : elle le place avant les autres alertes,
          // même si son alerte est la plus récente.
          action('alert-z', '/api/v1/payments/cash', 11),
          action('alert-z', '/api/v1/safety/alerts', 13),
          action('alert-b', '/api/v1/safety/alerts', 12),
        ],
      );
      expect(ids(report), <String>[
        'alert-z',
        'alert-b',
        'alert-c',
        for (int i = 0; i < 7; i++) 'driver-$i',
      ]);
    });

    test('onze chauffeurs : celui à l\'alerte la plus récente est envoyé, ordre stable entre deux lectures', () {
      final List<HeldAction> actions = <HeldAction>[...older, action('alert', '/api/v1/safety/alerts', 11)];
      final HeldReport first = build(actions: actions);
      final HeldReport second = build(actions: actions.reversed.toList());
      expect(ids(first), <String>['alert', for (int i = 0; i < 9; i++) 'driver-$i']);
      expect(ids(second), ids(first));
      expect(first.sameContentAs(second), isTrue);
    });

    test('à dix chauffeurs, l\'ordre reste celui de l\'ancienneté', () {
      final HeldReport report = build(
        actions: <HeldAction>[...older.take(9), action('alert', '/api/v1/safety/alerts', 11)],
      );
      expect(ids(report), <String>[for (int i = 0; i < 9; i++) 'driver-$i', 'alert']);
    });
  });

  test('aucune donnée interdite dans le corps', () {
    final HeldReport report = build(
      actions: <HeldAction>[
        action(driverA, '/api/v1/rides/$rideId/start', 8),
        action(driverA, '/api/v1/safety/alerts', 9),
      ],
    );
    expect(report.body.keys, unorderedEquals(<String>['reportedAt', 'countersStartedAt', 'drivers']));
    expect(
      drivers(report).single.keys,
      unorderedEquals(<String>[
        'driverId',
        'shiftId',
        'heldActions',
        'oldestHeldAt',
        'oldestHeldSafetyAlertAt',
        'expiredActionTotals',
      ]),
    );
    final String json = jsonEncode(report.body);
    expect(json, isNot(contains(rideId)));
    expect(json, isNot(contains('/api/')));
  });
}
