import 'package:chauffeur/features/alert/alert_position.dart';
import 'package:chauffeur/features/service/open_shift.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../tracking/tracking_fakes.dart' show FakeLocationReader;

const LocationFix _fix = LocationFix(latitude: 12.5833, longitude: -16.2719);

void main() {
  late FakeLocationReader reader;
  late int opened;

  setUp(() {
    reader = FakeLocationReader()..known = _fix;
    opened = 0;
  });

  ProviderContainer container({bool positions = true, String? shiftId = 'shift-1'}) {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        if (positions) trackingConfigRefreshIntervalProvider.overrideWithValue(const Duration(minutes: 1)),
        openShiftIdProvider.overrideWithValue(shiftId),
        trackingLocationReaderProvider.overrideWith((Ref ref) {
          opened++;
          return reader;
        }),
      ],
    );
    addTearDown(c.dispose);
    return c;
  }

  LocationFix? read(ProviderContainer c) => c.read(alertPositionProvider)();

  test('positions allumées et service ouvert : la position connue, sans lecture ni demande', () {
    expect(read(container()), same(_fix));
    expect(reader.reads, 0);
    expect(reader.requests, 0);
  });

  test('aucune position connue (refusée, GPS coupé, pas encore reçue) : rien, sans attendre', () {
    reader.known = null;

    expect(read(container()), isNull);
    expect(reader.reads, 0);
    expect(reader.requests, 0);
  });

  test('positions éteintes à la compilation (ADR 0087) : le lecteur n\'est pas touché', () {
    expect(read(container(positions: false)), isNull);
    expect(opened, 0);
  });

  test('hors service (ADR 0065) : le lecteur n\'est pas touché', () {
    expect(read(container(shiftId: null)), isNull);
    expect(opened, 0);
  });
}
