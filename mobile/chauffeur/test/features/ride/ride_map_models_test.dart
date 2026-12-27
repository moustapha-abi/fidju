import 'dart:io';

import 'package:chauffeur/features/ride/ride_map_health.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:maplibre/maplibre.dart';

import 'ride_map_fakes.dart';

DriverRide? parse(Object? pickup, {RideStatus status = RideStatus.accepted}) =>
    DriverRide.tryParse(<String, Object?>{'id': 'r1', 'status': status.wire, 'pickup': pickup});

const Map<String, Object?> servedPickup = <String, Object?>{
  'label': 'Boucotte',
  'point': <String, Object?>{'lat': 12.5732, 'lng': -16.2681},
};

void main() {
  group('lecture de pickup.point', () {
    test('point lisible', () {
      final DriverRide ride = parse(<String, Object?>{
        'label': 'Boucotte',
        'point': <String, Object?>{'lat': 12.5732, 'lng': -16.2681},
      })!;
      expect(ride.pickupPoint, demoPickup);
      expect(ride.pickupLabel, 'Boucotte');
    });

    test('entiers acceptés, bornes du contrat comprises', () {
      expect(
        RidePoint.tryParse(<String, Object?>{'lat': 90, 'lng': -180}),
        const RidePoint(lat: 90, lng: -180),
      );
    });

    final Map<String, Object?> unreadable = <String, Object?>{
      'lieu absent (course anonymisée)': null,
      'lieu sans point': <String, Object?>{'label': 'Boucotte'},
      'point nul': <String, Object?>{'point': null},
      'point mal typé': <String, Object?>{'point': '12.5,-16.2'},
      'longitude absente': <String, Object?>{
        'point': <String, Object?>{'lat': 12.5},
      },
      'latitude en texte': <String, Object?>{
        'point': <String, Object?>{'lat': '12.5', 'lng': -16.2},
      },
      'latitude hors bornes': <String, Object?>{
        'point': <String, Object?>{'lat': 91, 'lng': -16.2},
      },
      'longitude hors bornes': <String, Object?>{
        'point': <String, Object?>{'lat': 12.5, 'lng': 181},
      },
      'valeur non finie': <String, Object?>{
        'point': <String, Object?>{'lat': double.nan, 'lng': -16.2},
      },
    };
    unreadable.forEach((String name, Object? pickup) {
      test('$name : aucun point, la course reste lue', () {
        final DriverRide? ride = parse(pickup);
        expect(ride, isNotNull);
        expect(ride!.pickupPoint, isNull);
      });
    });

    test('course acceptée : le point suit la copie qui garde l\'origine', () {
      final DriverRide known = DriverRide.tryParse(<String, Object?>{
        'id': 'r1',
        'status': 'ACCEPTEE',
        'origin': 'APP',
      })!;
      final DriverRide ride = parse(servedPickup)!.keepingOriginOf(known);
      expect(ride.origin, RideOrigin.app);
      expect(ride.pickupPoint, demoPickup);
    });

    for (final RideStatus status in RideStatus.values) {
      if (status == RideStatus.accepted) continue;
      test('${status.wire} : le point n\'est pas gardé, le libellé reste', () {
        final DriverRide ride = parse(servedPickup, status: status)!;
        expect(ride.pickupPoint, isNull);
        expect(ride.pickupLabel, 'Boucotte');

        final DriverRide known = DriverRide.tryParse(<String, Object?>{
          'id': 'r1',
          'status': 'ACCEPTEE',
          'origin': 'APP',
          'pickup': servedPickup,
        })!;
        expect(ride.keepingOriginOf(known).pickupPoint, isNull);
      });
    }

    test('copie au statut PAYEE (asPaid) : le point est écarté', () {
      expect(parse(servedPickup)!.asPaid().pickupPoint, isNull);
    });

    test('aucune coordonnée dans le texte du point (journaux)', () {
      expect(demoPickup.toString(), isNot(contains('12.5')));
      expect(demoPickup.toString(), isNot(contains('16.2')));
    });
  });

  group('repli de la carte', () {
    test('style, source ou rendu en échec : message', () {
      for (final MapErrorKind kind in <MapErrorKind>[
        MapErrorKind.style,
        MapErrorKind.source,
        MapErrorKind.render,
      ]) {
        expect(RideMapHealth().onError(kind), isTrue, reason: kind.name);
      }
    });

    test('glyphes ou pictogrammes manquants : la carte reste', () {
      for (final MapErrorKind kind in <MapErrorKind>[
        MapErrorKind.glyphs,
        MapErrorKind.sprite,
        MapErrorKind.other,
      ]) {
        expect(RideMapHealth().onError(kind), isFalse, reason: kind.name);
      }
    });

    test('réseau coupé sans tuiles : message quand la carte a fini', () {
      final RideMapHealth health = RideMapHealth()
        ..onTile(MapTileOperation.requestedFromNetwork)
        ..onTile(MapTileOperation.error);
      expect(health.onIdle(), isTrue);
    });

    test('des tuiles gardées s\'affichent : la carte reste', () {
      final RideMapHealth health = RideMapHealth()
        ..onTile(MapTileOperation.loadFromCache)
        ..onTile(MapTileOperation.error);
      expect(health.onIdle(), isFalse);
    });
  });

  test('la carte ne lit pas le GPS et ne joint ni jeton ni service tiers ; '
      'aucun fichier de lib/ n\'importe url_launcher', () {
    final List<File> sources = Directory('lib')
        .listSync(recursive: true)
        .whereType<File>()
        .where((File file) => file.path.endsWith('.dart'))
        .toList();
    expect(sources, isNotEmpty);
    for (final File file in sources) {
      // `package:url_launcher` couvre aussi les paquets de plateforme (`url_launcher_android`…).
      expect(
        file.readAsStringSync().contains('package:url_launcher'),
        isFalse,
        reason: '${file.path} importe url_launcher',
      );
    }

    for (final String path in <String>[
      'lib/features/ride/widgets/ride_approach_map.dart',
      'lib/features/ride/ride_map_health.dart',
    ]) {
      final String source = File(path).readAsStringSync();
      for (final String forbidden in <String>[
        'geolocator',
        'LocationReader',
        'features/tracking',
        'AccessTokenSource',
        'https://',
        'debugPrint',
        'print(',
        'event.message',
      ]) {
        expect(source.contains(forbidden), isFalse, reason: '$path contient $forbidden');
      }
    }
  });

  test('manifeste : l\'activité de navigateur de url_launcher_android est retirée', () {
    final String manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();
    expect(manifest, contains('xmlns:tools="http://schemas.android.com/tools"'));
    expect(
      manifest,
      matches(
        RegExp(
          r'<activity\s+android:name="io\.flutter\.plugins\.urllauncher\.WebViewActivity"'
          r'\s+tools:node="remove"\s*/>',
        ),
      ),
    );
  });
}
