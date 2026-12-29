import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:geolocator/geolocator.dart';

/// Lecteur de position de l'app chauffeur, sur `geolocator` (même interface que
/// l'app passager, `LocationReader` du socle).
///
/// Au premier plan seulement : lecture ponctuelle ([read]) et flux continu ([updates]),
/// que `ContinuousLocationReader` n'ouvre que pendant un service. Aucune lecture en
/// arrière-plan (partie suivante de L1-TRK-01). Aucune coordonnée n'est écrite dans un
/// journal ni dans une exception.
class GeolocatorLocationReader implements LocationReader {
  /// Crée le lecteur.
  const GeolocatorLocationReader();

  /// Intervalle demandé au système entre deux positions du flux : valeur technique, plus
  /// courte que les cadences d'envoi, qui restent celles du cœur.
  static const Duration updateInterval = Duration(seconds: 2);

  /// Vrai si la localisation de l'appareil est allumée.
  Future<bool> serviceEnabled() => Geolocator.isLocationServiceEnabled();

  /// Flux continu de positions ; ses erreurs sont des [LocationReadException]. Aucune
  /// notification ni service de premier plan n'est démarré (`foregroundNotificationConfig` absent).
  Stream<LocationFix> updates() => Geolocator.getPositionStream(
    locationSettings: AndroidSettings(accuracy: LocationAccuracy.high, intervalDuration: updateInterval),
  ).map(_fix).handleError((Object error) => throw _failure(error));

  LocationFix _fix(Position position) => LocationFix(
    latitude: position.latitude,
    longitude: position.longitude,
    measuredAt: position.timestamp,
  );

  LocationReadException _failure(Object error) => switch (error) {
    final LocationReadException failure => failure,
    TimeoutException() => const LocationReadException(LocationFailure.timeout),
    LocationServiceDisabledException() => const LocationReadException(LocationFailure.serviceDisabled),
    PermissionDeniedException() => const LocationReadException(LocationFailure.denied),
    _ => const LocationReadException(LocationFailure.unknown),
  };

  @override
  Future<LocationAccess> checkAccess() async => _access(await Geolocator.checkPermission());

  @override
  Future<LocationAccess> requestAccess() async => _access(await Geolocator.requestPermission());

  LocationAccess _access(LocationPermission permission) => switch (permission) {
    LocationPermission.whileInUse || LocationPermission.always => LocationAccess.granted,
    LocationPermission.deniedForever => LocationAccess.deniedForever,
    LocationPermission.denied || LocationPermission.unableToDetermine => LocationAccess.notGranted,
  };

  @override
  Future<LocationFix> read({required Duration timeLimit}) async {
    try {
      if (!await Geolocator.isLocationServiceEnabled()) {
        throw const LocationReadException(LocationFailure.serviceDisabled);
      }
      final Position position = await Geolocator.getCurrentPosition(
        locationSettings: LocationSettings(accuracy: LocationAccuracy.high, timeLimit: timeLimit),
      );
      return _fix(position);
    } on Object catch (error) {
      throw _failure(error);
    }
  }

  @override
  Future<bool> openAppSettings() => Geolocator.openAppSettings();

  @override
  Future<bool> openLocationSettings() => Geolocator.openLocationSettings();
}
