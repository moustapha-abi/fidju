import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/tracking/driver_position.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';

import '../order/support.dart' show rideId;
import 'support.dart';

const String _otherRideId = '0192b6f0-9999-7000-8000-000000000099';

StompEnvelope _envelope({
  String type = 'DRIVER_POSITION',
  Object? data,
}) {
  final StompEnvelope? parsed = StompEnvelope.tryParse(
    jsonEncode(<String, Object?>{
      'type': type,
      'messageId': 'm-1',
      'sentAt': '2026-12-18T10:41:15Z',
      'data': data ?? _data(),
    }),
  );
  return parsed!;
}

Map<String, Object?> _data({
  Object? rid = rideId,
  Object? point = const <String, Object?>{'lat': 12.5620, 'lng': -16.2712},
  Object? recordedAt = '2026-12-18T10:41:13Z',
  Object? eta = 120,
}) => <String, Object?>{
  'rideId': rid,
  'point': point,
  'headingDegrees': null,
  'recordedAt': recordedAt,
  'pickupEtaSeconds': eta,
};

void main() {
  setUpAll(DakarTime.ensureInitialized);

  group('DriverPosition.fromEnvelope', () {
    test('message du contrat : point, heure de mesure, temps d\'arrivée', () {
      final DriverPosition? position = DriverPosition.fromEnvelope(
        _envelope(),
        rideId: rideId,
      );

      expect(position, isNotNull);
      expect(position!.point, const GeoPoint(lat: 12.5620, lng: -16.2712));
      expect(position.recordedAt, DateTime.utc(2026, 12, 18, 10, 41, 13));
      expect(position.pickupEtaSeconds, 120);
      expect(position.recordedAtLabel, '10:41');
    });

    test('cap absent ou nul, temps d\'arrivée nul ou absent : position valable, aucune durée', () {
      final Map<String, Object?> withoutEta = _data()..remove('pickupEtaSeconds');
      for (final Map<String, Object?> data in <Map<String, Object?>>[
        _data(eta: null),
        withoutEta,
      ]) {
        final DriverPosition? position = DriverPosition.fromEnvelope(
          _envelope(data: data),
          rideId: rideId,
        );
        expect(position, isNotNull);
        expect(position!.pickupEtaSeconds, isNull);
      }
    });

    test('temps d\'arrivée négatif, décimal ou texte : pas de durée, position gardée', () {
      for (final Object eta in <Object>[-1, 12.5, '120']) {
        final DriverPosition? position = DriverPosition.fromEnvelope(
          _envelope(data: _data(eta: eta)),
          rideId: rideId,
        );
        expect(position, isNotNull, reason: '$eta');
        expect(position!.pickupEtaSeconds, isNull, reason: '$eta');
      }
    });

    test('ignorée : autre course, autre type, contenu illisible, point ou heure invalides', () {
      final List<(String, StompEnvelope)> rejected = <(String, StompEnvelope)>[
        ('autre course', _envelope(data: _data(rid: _otherRideId))),
        ('course absente', _envelope(data: _data(rid: null))),
        ('autre type', _envelope(type: 'RIDE_UPDATED')),
        ('data texte', _envelope(data: 'position')),
        ('point absent', _envelope(data: _data(point: null))),
        ('point incomplet', _envelope(data: _data(point: <String, Object?>{'lat': 12.5}))),
        ('latitude hors bornes', _envelope(data: _data(point: <String, Object?>{'lat': 95, 'lng': -16.2}))),
        ('longitude hors bornes', _envelope(data: _data(point: <String, Object?>{'lat': 12.5, 'lng': -190}))),
        ('coordonnée texte', _envelope(data: _data(point: <String, Object?>{'lat': '12.5', 'lng': -16.2}))),
        ('heure absente', _envelope(data: _data(recordedAt: null))),
        ('heure illisible', _envelope(data: _data(recordedAt: 'hier'))),
        ('heure sans fuseau', _envelope(data: _data(recordedAt: '2026-12-18T10:41:13'))),
        ('heure en nombre', _envelope(data: _data(recordedAt: 1766054473))),
      ];
      for (final (String name, StompEnvelope envelope) in rejected) {
        expect(DriverPosition.fromEnvelope(envelope, rideId: rideId), isNull, reason: name);
      }
    });

    test('l\'heure de mesure est écrite en heure de Dakar, pas avec le fuseau du téléphone', () {
      final DriverPosition position = DriverPosition(
        point: const GeoPoint(lat: 12.5, lng: -16.2),
        recordedAt: DateTime.utc(2026, 12, 18, 23, 59, 59),
      );

      expect(position.recordedAtLabel, '23:59');
    });
  });

  group('absence de coordonnée dans toString', () {
    const GeoPoint point = GeoPoint(lat: 12.56201, lng: -16.27123);

    test('DriverPosition', () {
      final DriverPosition position = DriverPosition(
        point: point,
        recordedAt: DateTime.utc(2026, 12, 18, 10, 41),
        pickupEtaSeconds: 90,
      );

      final String text = position.toString();
      expect(text, isNot(contains('12.56')));
      expect(text, isNot(contains('16.27')));
      expect('$position', isNot(contains('90')));
    });

    test('TrackingState et paramètres de la carte', () {
      final TrackingState state = TrackingState(
        ride: TrackedRide.fromJson(
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
        ),
        position: DriverPosition(point: point, recordedAt: DateTime.utc(2026, 12, 18, 10, 41)),
        positionLive: true,
      );
      const TrackingMapParams params = TrackingMapParams(
        driver: point,
        target: point,
        targetIsDestination: false,
        live: true,
      );

      for (final String text in <String>[state.toString(), params.toString()]) {
        expect(text, isNot(contains('12.56')));
        expect(text, isNot(contains('16.27')));
        expect(text, isNot(contains('12.58')), reason: 'départ de la course');
      }
    });

    test('TrackedRide garde ses points hors du texte', () {
      final TrackedRide ride = TrackedRide.fromJson(trackedRideJson());

      expect(ride.pickupPoint, const GeoPoint(lat: 12.58, lng: -16.27));
      expect(ride.toString(), 'TrackedRide(ACCEPTEE)');
    });
  });

  group('etaMinutes', () {
    test('minutes entières, arrondies à la minute supérieure, jamais 0', () {
      expect(etaMinutes(1), 1);
      expect(etaMinutes(59), 1);
      expect(etaMinutes(60), 1);
      expect(etaMinutes(61), 2);
      expect(etaMinutes(119), 2);
      expect(etaMinutes(120), 2);
      expect(etaMinutes(125), 3);
      expect(etaMinutes(3600), 60);
    });

    test('sans durée, durée nulle ou négative : rien à dire', () {
      expect(etaMinutes(null), isNull);
      expect(etaMinutes(0), isNull);
      expect(etaMinutes(-30), isNull);
    });
  });

  group('trackingFraming', () {
    const GeoPoint driver = GeoPoint(lat: 12.5620, lng: -16.2712);

    test('sans repère : centré sur le tricycle', () {
      final MapFraming framing = trackingFraming(driver, null);

      expect(framing.center, driver);
      expect(framing.zoom, 16);
    });

    test('avec repère : centre au milieu, zoom plus faible quand ils sont éloignés', () {
      const GeoPoint near = GeoPoint(lat: 12.5630, lng: -16.2720);
      const GeoPoint far = GeoPoint(lat: 12.6200, lng: -16.2000);

      final MapFraming close = trackingFraming(driver, near);
      final MapFraming wide = trackingFraming(driver, far);

      expect(close.center, GeoPoint(lat: (12.5620 + 12.5630) / 2, lng: (-16.2712 + -16.2720) / 2));
      expect(close.zoom, greaterThan(wide.zoom));
      expect(wide.zoom, inInclusiveRange(12, 17));
      expect(close.zoom, inInclusiveRange(12, 17));
    });

    test('même point : zoom maximal, jamais d\'infini', () {
      final MapFraming framing = trackingFraming(driver, driver);

      expect(framing.zoom, 17);
    });
  });
}
