import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:geolocator/geolocator.dart';

/// Lecteur de position de l'app chauffeur, sur `geolocator` (même interface que
/// l'app passager, `LocationReader` du socle).
///
/// Lecture ponctuelle au premier plan seulement : aucun flux, aucune lecture en
/// arrière-plan (partie suivante de L1-TRK-01). Aucune coordonnée n'est écrite dans
/// un journal ni dans une exception.
class GeolocatorLocationReader implements LocationReader {
  /// Crée le lecteur.
  const GeolocatorLocationReader();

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
      return LocationFix(
        latitude: position.latitude,
        longitude: position.longitude,
        measuredAt: position.timestamp,
      );
    } on LocationReadException {
      rethrow;
    } on TimeoutException {
      throw const LocationReadException(LocationFailure.timeout);
    } on LocationServiceDisabledException {
      throw const LocationReadException(LocationFailure.serviceDisabled);
    } on PermissionDeniedException {
      throw const LocationReadException(LocationFailure.denied);
    } catch (_) {
      throw const LocationReadException(LocationFailure.unknown);
    }
  }

  @override
  Future<bool> openAppSettings() => Geolocator.openAppSettings();

  @override
  Future<bool> openLocationSettings() => Geolocator.openLocationSettings();
}
