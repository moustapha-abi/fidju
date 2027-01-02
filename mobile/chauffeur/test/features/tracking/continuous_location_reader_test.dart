import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/tracking/continuous_location_reader.dart';
import 'package:chauffeur/features/tracking/shared_access_location_reader.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'tracking_fakes.dart' show FakeLocationReader;

const Duration _limit = Duration(milliseconds: 50);

/// Flux, lecteur ponctuel et temps écoulé, tenus par le test.
class _Device {
  _Device() {
    reader = ContinuousLocationReader(
      inner: single,
      openUpdates: () {
        opened++;
        // Chaque ouverture a son propre contrôleur, comme le flux du système.
        final StreamController<LocationFix> next = StreamController<LocationFix>(onCancel: () => closed++);
        updates = next;
        return next.stream;
      },
      serviceEnabled: () async => enabled,
      elapsed: () => elapsed,
    );
  }

  final FakeLocationReader single = FakeLocationReader();
  late final ContinuousLocationReader reader;
  StreamController<LocationFix>? updates;
  bool enabled = true;
  Duration elapsed = Duration.zero;
  int opened = 0;
  int closed = 0;

  Future<void> emit(double latitude) async {
    updates!.add(LocationFix(latitude: latitude, longitude: -16.2));
    await pumpEventQueue();
  }

  Future<LocationFix> read() => reader.read(timeLimit: _limit);
}

Matcher _failsWith(LocationFailure failure) =>
    throwsA(isA<LocationReadException>().having((LocationReadException e) => e.failure, 'failure', failure));

void main() {
  late _Device device;
  setUp(() => device = _Device());

  test('sans suivi demandé : lecture ponctuelle, aucun flux ouvert', () async {
    await device.read();

    expect(device.single.reads, 1);
    expect(device.opened, 0);
  });

  test('suivi demandé : le flux ne s\'ouvre qu\'à la première lecture, qui attend une position', () async {
    device.reader.startUpdates();
    expect(device.opened, 0);

    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    expect(device.opened, 1);
    await device.emit(12.1);

    expect((await first).latitude, 12.1);
    expect(device.single.reads, 0);
  });

  test('position déjà connue : rendue sans lecture, sans ouvrir de flux, oubliée à l\'arrêt', () async {
    expect(device.reader.recentFix, isNull);
    device.reader.startUpdates();
    expect(device.reader.recentFix, isNull);
    expect(device.opened, 0);

    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    await device.emit(12.1);
    await first;

    expect(device.reader.recentFix?.latitude, 12.1);
    expect(SharedAccessLocationReader(device.reader).recentFix?.latitude, 12.1);
    expect(device.single.reads, 0);

    device.reader.stopUpdates();
    expect(device.reader.recentFix, isNull);
  });

  test('flux devenu muet : au-delà de l\'âge maximal, plus de position connue', () async {
    device.reader.startUpdates();
    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    await device.emit(12.1);
    await first;

    device.elapsed = device.reader.maxFixAge;
    expect(device.reader.recentFix?.latitude, 12.1);
    device.elapsed = device.reader.maxFixAge + const Duration(milliseconds: 1);
    expect(device.reader.recentFix, isNull);
  });

  test('chaque lecture rend la dernière position reçue, sans rouvrir le flux', () async {
    device.reader.startUpdates();
    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    await device.emit(12.1);
    await first;

    device.elapsed = const Duration(seconds: 14);
    await device.emit(12.2);
    await device.emit(12.3);
    device.elapsed = const Duration(seconds: 15);

    expect((await device.read()).latitude, 12.3);
    expect(device.opened, 1);
  });

  test('une position trop ancienne n\'est jamais rendue : la lecture attend la suivante', () async {
    device.reader.startUpdates();
    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    await device.emit(12.1);
    await first;

    device.elapsed = const Duration(seconds: 5);
    final Future<LocationFix> second = device.read();
    await pumpEventQueue();
    await device.emit(12.2);

    expect((await second).latitude, 12.2);
  });

  test('flux muet : délai dépassé, flux fermé, puis rouvert à la lecture suivante', () async {
    device.reader.startUpdates();

    await expectLater(device.read(), _failsWith(LocationFailure.timeout));
    expect(device.closed, 1);

    final Future<LocationFix> again = device.read();
    await pumpEventQueue();
    expect(device.opened, 2);
    await device.emit(12.4);
    expect((await again).latitude, 12.4);
  });

  test('erreur du flux : rendue à la lecture en attente, puis le flux se rouvre', () async {
    device.reader.startUpdates();
    final Future<void> failed = expectLater(device.read(), _failsWith(LocationFailure.denied));
    await pumpEventQueue();
    device.updates!.addError(const LocationReadException(LocationFailure.denied));
    await failed;

    final Future<LocationFix> again = device.read();
    await pumpEventQueue();
    expect(device.opened, 2);
    await device.emit(12.5);
    expect((await again).latitude, 12.5);
  });

  test('localisation coupée : cause distincte, flux fermé, position gardée oubliée', () async {
    device.reader.startUpdates();
    final Future<LocationFix> first = device.read();
    await pumpEventQueue();
    await device.emit(12.1);
    await first;

    device.enabled = false;

    await expectLater(device.read(), _failsWith(LocationFailure.serviceDisabled));
    expect(device.closed, 1);
  });

  test('arrêt : flux fermé, lecture en attente interrompue, puis lecture ponctuelle', () async {
    device.reader.startUpdates();
    final Future<void> interrupted = expectLater(device.read(), _failsWith(LocationFailure.unknown));
    await pumpEventQueue();

    device.reader.stopUpdates();
    await interrupted;
    await pumpEventQueue();
    expect(device.closed, 1);

    await device.read();
    expect(device.single.reads, 1);
    expect(device.opened, 1);
  });

  test('le lecteur partagé transmet la demande et l\'arrêt du suivi', () async {
    final SharedAccessLocationReader shared = SharedAccessLocationReader(device.reader)..startUpdates();
    final Future<LocationFix> first = shared.read(timeLimit: _limit);
    await pumpEventQueue();
    await device.emit(12.1);
    await first;
    expect(device.opened, 1);

    shared.stopUpdates();
    await pumpEventQueue();
    expect(device.closed, 1);
  });

  test('manifeste : service du plugin gardé (flux), sans type de premier plan ni arrière-plan', () {
    final String manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();

    expect(
      manifest,
      contains(
        RegExp(
          r'<service\s+android:name="com\.baseflow\.geolocator\.GeolocatorLocationService"\s+'
          r'tools:remove="android:foregroundServiceType"\s*/>',
        ),
      ),
    );
    expect(manifest, isNot(contains('ACCESS_BACKGROUND_LOCATION')));
    expect(manifest, isNot(contains('FOREGROUND_SERVICE_LOCATION')));
  });
}
