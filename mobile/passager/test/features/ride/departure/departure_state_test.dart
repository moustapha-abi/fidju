import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/landmark.dart';

import 'support.dart';

const GeoPoint phonePoint = GeoPoint(lat: 12.58, lng: -16.27);

ProviderContainer containerWith(FakeLocationReader reader, {Duration? timeLimit}) {
  final ProviderContainer container = ProviderContainer(
    overrides: [
      locationReaderProvider.overrideWithValue(reader),
      if (timeLimit != null) locationTimeLimitProvider.overrideWithValue(timeLimit),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

DepartureNotifier notifierOf(ProviderContainer c) => c.read(departureProvider.notifier);

DepartureState stateOf(ProviderContainer c) => c.read(departureProvider);

void main() {
  group('position du téléphone accordée', () {
    test('lue à l\'ouverture : le départ est la position, la carte est recentrée dessus', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);

      await notifierOf(container).start();

      final DepartureState state = stateOf(container);
      expect(state.phase, LocationPhase.ready);
      expect(state.departure, phonePoint);
      expect(state.origin, DepartureOrigin.phone);
      expect(state.userPosition, phonePoint);
      expect(state.approximate, isFalse);
      expect(state.target, isNotNull);
      expect(state.target!.point, phonePoint);
      expect(state.target!.zoom, positionZoom);
      expect(container.read(departurePointProvider), phonePoint);
      expect(reader.reads, 1);
      expect(reader.requests, 0, reason: 'aucune demande au système : l\'autorisation existait');
    });

    test('lecture ponctuelle avec une limite de temps, paramétrable', () async {
      final FakeLocationReader reader = FakeLocationReader();
      await notifierOf(containerWith(reader, timeLimit: const Duration(seconds: 7))).start();
      expect(reader.lastTimeLimit, const Duration(seconds: 7));

      final FakeLocationReader byDefault = FakeLocationReader();
      await notifierOf(containerWith(byDefault)).start();
      expect(byDefault.lastTimeLimit, const Duration(seconds: 10));
    });

    test('start pendant une lecture en cours : sans effet', () async {
      final FakeLocationReader reader = FakeLocationReader()
        ..pendingRead = Completer<LocationFix>();
      final ProviderContainer container = containerWith(reader);

      final Future<void> first = notifierOf(container).start();
      await Future<void>.delayed(Duration.zero);
      await notifierOf(container).start();
      reader.pendingRead!.complete(sampleFix);
      await first;

      expect(reader.reads, 1);
      expect(reader.checks, 1);
    });

    test('chaque ouverture réévalue l\'autorisation et relit la position', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      reader.fix = const LocationFix(latitude: 12.60, longitude: -16.25);
      await notifierOf(container).start();

      expect(reader.checks, 2);
      expect(reader.reads, 2);
      expect(stateOf(container).userPosition, const GeoPoint(lat: 12.60, lng: -16.25));
      expect(stateOf(container).departure, const GeoPoint(lat: 12.60, lng: -16.25));
    });

    test('réouverture après retrait de l\'autorisation : plus de position périmée', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      expect(stateOf(container).userPosition, phonePoint);

      reader.access = LocationAccess.deniedForever;
      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.deniedForever);
      expect(stateOf(container).userPosition, isNull);
      expect(stateOf(container).departure, isNull);
      expect(stateOf(container).origin, DepartureOrigin.none);
      expect(reader.reads, 1);
    });

    test('réouverture après un échec : la lecture est retentée', () async {
      final FakeLocationReader reader = FakeLocationReader(failure: LocationFailure.timeout);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      expect(stateOf(container).phase, LocationPhase.failed);

      reader.failure = null;
      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.ready);
      expect(stateOf(container).departure, phonePoint);
    });

    test('réouverture : un départ placé à la main est conservé', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      const GeoPoint placed = GeoPoint(lat: 12.55, lng: -16.30);
      notifierOf(container).mapCameraSettled(placed, byUser: true);
      final MapTarget before = stateOf(container).target!;

      await notifierOf(container).start();

      expect(stateOf(container).departure, placed);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).userPosition, phonePoint);
      expect(stateOf(container).target, same(before), reason: 'pas de recentrage de force');
      expect(reader.reads, 2);
    });

    test('réouverture avec échec : le départ placé à la main reste, la position périmée part', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      const GeoPoint placed = GeoPoint(lat: 12.55, lng: -16.30);
      notifierOf(container).mapCameraSettled(placed, byUser: true);

      reader.failure = LocationFailure.serviceDisabled;
      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.serviceDisabled);
      expect(stateOf(container).departure, placed);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).userPosition, isNull);
    });

    test('position approximative : acceptée, signalée, le passager ajuste', () async {
      final FakeLocationReader reader = FakeLocationReader(
        fix: const LocationFix(latitude: 12.58, longitude: -16.27, approximate: true),
      );
      final ProviderContainer container = containerWith(reader);

      await notifierOf(container).start();

      expect(stateOf(container).approximate, isTrue);
      expect(stateOf(container).departure, phonePoint);
      expect(reader.requests, 0, reason: 'aucune demande de précision complète');
    });

    test('position hors bornes ou illisible : lecture considérée comme échouée', () async {
      for (final LocationFix fix in const <LocationFix>[
        LocationFix(latitude: double.nan, longitude: -16.27),
        LocationFix(latitude: 91, longitude: 0),
        LocationFix(latitude: 0, longitude: 181),
        LocationFix(latitude: double.infinity, longitude: 0),
      ]) {
        final ProviderContainer container = containerWith(FakeLocationReader(fix: fix));
        await notifierOf(container).start();
        expect(stateOf(container).phase, LocationPhase.failed);
        expect(stateOf(container).departure, isNull);
        expect(stateOf(container).userPosition, isNull);
      }
    });
  });

  group('autorisation pas encore accordée', () {
    test('l\'explication vient avant toute demande au système', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final ProviderContainer container = containerWith(reader);

      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.askConsent);
      expect(reader.requests, 0);
      expect(reader.reads, 0);
      expect(stateOf(container).departure, isNull);
    });

    test('« Utiliser ma position » : demande au système, puis lecture', () async {
      final FakeLocationReader reader = FakeLocationReader(
        access: LocationAccess.notGranted,
        accessAfterRequest: LocationAccess.granted,
      );
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      await notifierOf(container).acceptConsent();

      expect(reader.requests, 1);
      expect(reader.reads, 1);
      expect(stateOf(container).phase, LocationPhase.ready);
      expect(stateOf(container).departure, phonePoint);
    });

    test('le système refuse : la carte reste sur la ville, le passager place le départ', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      await notifierOf(container).acceptConsent();

      expect(reader.requests, 1);
      expect(reader.reads, 0);
      expect(stateOf(container).phase, LocationPhase.denied);
      expect(stateOf(container).departure, isNull);
      expect(stateOf(container).userPosition, isNull);
      expect(stateOf(container).target, isNull, reason: 'pas de recentrage : la carte reste sur la ville');
    });

    test('le système refuse pour de bon : message de réglages', () async {
      final FakeLocationReader reader = FakeLocationReader(
        access: LocationAccess.notGranted,
        accessAfterRequest: LocationAccess.deniedForever,
      );
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      await notifierOf(container).acceptConsent();

      expect(stateOf(container).phase, LocationPhase.deniedForever);
    });

    test('« Placer le départ moi-même » : aucune demande au système', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      notifierOf(container).declineConsent();

      expect(stateOf(container).phase, LocationPhase.denied);
      expect(reader.requests, 0);
      expect(reader.reads, 0);
    });

    test('acceptConsent et declineConsent sans explication affichée : sans effet', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);

      await notifierOf(container).acceptConsent();
      notifierOf(container).declineConsent();

      expect(stateOf(container).phase, LocationPhase.initial);
      expect(reader.requests, 0);
    });

    test('« Ma position » après un refus : l\'explication revient', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      notifierOf(container).declineConsent();

      await notifierOf(container).useMyPosition();

      expect(stateOf(container).phase, LocationPhase.askConsent);
      expect(reader.requests, 0);
    });
  });

  group('autorisation refusée pour de bon ou lecture impossible', () {
    test('refusée pour de bon à l\'ouverture : ni demande ni lecture', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.deniedForever);
      final ProviderContainer container = containerWith(reader);

      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.deniedForever);
      expect(reader.requests, 0);
      expect(reader.reads, 0);
      expect(stateOf(container).departure, isNull);
    });

    test('« Ouvrir les réglages » ouvre les réglages de l\'app, puis ceux de la localisation', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.deniedForever);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      await notifierOf(container).openSettings();
      expect(reader.appSettingsOpened, 1);
      expect(reader.locationSettingsOpened, 0);

      final FakeLocationReader off = FakeLocationReader(failure: LocationFailure.serviceDisabled);
      final ProviderContainer offContainer = containerWith(off);
      await notifierOf(offContainer).start();
      await notifierOf(offContainer).openSettings();
      expect(off.locationSettingsOpened, 1);
      expect(off.appSettingsOpened, 0);
    });

    test('chaque cause d\'échec de lecture a son état, sans départ ni point du passager', () async {
      final Map<LocationFailure, LocationPhase> expected = <LocationFailure, LocationPhase>{
        LocationFailure.denied: LocationPhase.denied,
        LocationFailure.serviceDisabled: LocationPhase.serviceDisabled,
        LocationFailure.timeout: LocationPhase.failed,
        LocationFailure.unknown: LocationPhase.failed,
      };
      for (final MapEntry<LocationFailure, LocationPhase> entry in expected.entries) {
        final ProviderContainer container = containerWith(FakeLocationReader(failure: entry.key));
        await notifierOf(container).start();
        expect(stateOf(container).phase, entry.value, reason: entry.key.name);
        expect(stateOf(container).departure, isNull);
        expect(stateOf(container).userPosition, isNull);
        expect(stateOf(container).origin, DepartureOrigin.none);
      }
    });

    test('une exception inattendue du lecteur ne casse pas l\'écran', () async {
      final ProviderContainer container = containerWith(
        FakeLocationReader(checkError: StateError('pas de plugin')),
      );

      await notifierOf(container).start();

      expect(stateOf(container).phase, LocationPhase.failed);
    });

    test('après un échec, « Ma position » relit la position', () async {
      final FakeLocationReader reader = FakeLocationReader(failure: LocationFailure.timeout);
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      expect(stateOf(container).phase, LocationPhase.failed);

      reader.failure = null;
      await notifierOf(container).useMyPosition();

      expect(stateOf(container).phase, LocationPhase.ready);
      expect(stateOf(container).departure, phonePoint);
      expect(reader.reads, 2);
    });
  });

  group('départ placé sur la carte', () {
    test('un geste du passager déplace le départ sous le viseur', () {
      final ProviderContainer container = containerWith(FakeLocationReader());
      const GeoPoint moved = GeoPoint(lat: 12.56, lng: -16.28);

      notifierOf(container).mapCameraSettled(moved, byUser: true);

      expect(stateOf(container).departure, moved);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).mapCenter, moved);
    });

    test('un déplacement de la carte par l\'app ne change pas le départ', () async {
      final ProviderContainer container = containerWith(FakeLocationReader());
      await notifierOf(container).start();
      const GeoPoint elsewhere = GeoPoint(lat: 12.50, lng: -16.20);

      notifierOf(container).mapCameraSettled(elsewhere, byUser: false);

      expect(stateOf(container).departure, phonePoint);
      expect(stateOf(container).origin, DepartureOrigin.phone);
      expect(stateOf(container).mapCenter, elsewhere);
    });

    test('sans position, « Valider ce départ » retient le point sous le viseur', () async {
      final ProviderContainer container = containerWith(
        FakeLocationReader(access: LocationAccess.deniedForever),
      );
      await notifierOf(container).start();
      const GeoPoint center = GeoPoint(lat: 12.575, lng: -16.265);
      notifierOf(container).mapCameraSettled(center, byUser: false);
      expect(stateOf(container).departure, isNull);

      notifierOf(container).confirmMapCenter();

      expect(stateOf(container).departure, center);
      expect(stateOf(container).origin, DepartureOrigin.manual);
    });

    test('sans rapport de la carte, « Valider ce départ » retient le centre-ville', () {
      final ProviderContainer container = containerWith(FakeLocationReader());

      notifierOf(container).confirmMapCenter();

      expect(stateOf(container).departure, ziguinchorCenter);
      expect(ziguinchorCenter, const GeoPoint(lat: 12.57, lng: -16.27));
    });

    test('une lecture automatique tardive ne déplace pas un départ placé à la main', () async {
      final FakeLocationReader reader = FakeLocationReader()
        ..pendingRead = Completer<LocationFix>();
      final ProviderContainer container = containerWith(reader);
      final Future<void> starting = notifierOf(container).start();
      await Future<void>.delayed(Duration.zero);
      expect(stateOf(container).phase, LocationPhase.reading);

      const GeoPoint placed = GeoPoint(lat: 12.55, lng: -16.30);
      notifierOf(container).mapCameraSettled(placed, byUser: true);
      reader.pendingRead!.complete(sampleFix);
      await starting;

      expect(stateOf(container).departure, placed);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).userPosition, phonePoint, reason: 'le point du passager est tout de même dessiné');
      expect(stateOf(container).target, isNull, reason: 'la carte ne revient pas de force');
      expect(stateOf(container).phase, LocationPhase.ready);
    });

    test('« Ma position » reprend le départ même après un point placé à la main', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      final MapTarget first = stateOf(container).target!;
      notifierOf(container).mapCameraSettled(const GeoPoint(lat: 12.55, lng: -16.30), byUser: true);

      await notifierOf(container).useMyPosition();

      expect(stateOf(container).departure, phonePoint);
      expect(stateOf(container).origin, DepartureOrigin.phone);
      expect(stateOf(container).target, isNot(same(first)), reason: 'nouvelle demande de recentrage, même point');
      expect(stateOf(container).target!.point, phonePoint);
    });

    test('« Ma position » : un ajustement fait pendant la lecture l\'emporte', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      final MapTarget first = stateOf(container).target!;
      reader.pendingRead = Completer<LocationFix>();

      final Future<void> pressing = notifierOf(container).useMyPosition();
      await Future<void>.delayed(Duration.zero);
      expect(stateOf(container).phase, LocationPhase.reading);
      const GeoPoint adjusted = GeoPoint(lat: 12.55, lng: -16.30);
      notifierOf(container).mapCameraSettled(adjusted, byUser: true);
      reader.pendingRead!.complete(sampleFix);
      await pressing;

      expect(stateOf(container).departure, adjusted);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).target, same(first), reason: 'la carte ne recentre pas');
      expect(stateOf(container).userPosition, phonePoint);
      expect(stateOf(container).phase, LocationPhase.ready);
    });

    test('« Utiliser ma position » : un ajustement fait pendant l\'attente l\'emporte', () async {
      final FakeLocationReader reader = FakeLocationReader(
        access: LocationAccess.notGranted,
        accessAfterRequest: LocationAccess.granted,
      )..pendingRead = Completer<LocationFix>();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();

      final Future<void> accepting = notifierOf(container).acceptConsent();
      await Future<void>.delayed(Duration.zero);
      const GeoPoint adjusted = GeoPoint(lat: 12.55, lng: -16.30);
      notifierOf(container).mapCameraSettled(adjusted, byUser: true);
      reader.pendingRead!.complete(sampleFix);
      await accepting;

      expect(stateOf(container).departure, adjusted);
      expect(stateOf(container).origin, DepartureOrigin.manual);
      expect(stateOf(container).target, isNull);
      expect(stateOf(container).userPosition, phonePoint);
    });

    test('« Valider ce départ » pendant la lecture compte aussi comme un ajustement', () async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = containerWith(reader);
      await notifierOf(container).start();
      reader.pendingRead = Completer<LocationFix>();

      final Future<void> pressing = notifierOf(container).useMyPosition();
      await Future<void>.delayed(Duration.zero);
      const GeoPoint center = GeoPoint(lat: 12.575, lng: -16.265);
      notifierOf(container).mapCameraSettled(center, byUser: false);
      notifierOf(container).confirmMapCenter();
      reader.pendingRead!.complete(sampleFix);
      await pressing;

      expect(stateOf(container).departure, center);
      expect(stateOf(container).origin, DepartureOrigin.manual);
    });

    test('« Ma position » pendant une lecture : une seule lecture', () async {
      final FakeLocationReader reader = FakeLocationReader()
        ..pendingRead = Completer<LocationFix>();
      final ProviderContainer container = containerWith(reader);
      final Future<void> starting = notifierOf(container).start();
      await Future<void>.delayed(Duration.zero);

      await notifierOf(container).useMyPosition();
      reader.pendingRead!.complete(sampleFix);
      await starting;

      expect(reader.reads, 1);
    });
  });

  group('position en mémoire seulement', () {
    test('l\'état ne montre jamais de coordonnées dans son texte', () async {
      final ProviderContainer container = containerWith(FakeLocationReader());
      await notifierOf(container).start();

      final String text = stateOf(container).toString();

      expect(text, isNot(contains('12.58')));
      expect(text, isNot(contains('16.27')));
      expect(const LocationFix(latitude: 12.58, longitude: -16.27).toString(), isNot(contains('12.58')));
      expect(const LocationReadException(LocationFailure.timeout).toString(), isNot(contains('12')));
    });
  });
}
