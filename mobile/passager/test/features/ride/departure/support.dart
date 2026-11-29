import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:passager/features/ride/departure/departure_map.dart';
import 'package:passager/features/ride/departure/departure_panel.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/landmark.dart';

/// Position de test : Ziguinchor, près du centre-ville.
const LocationFix sampleFix = LocationFix(latitude: 12.5800, longitude: -16.2700);

/// Lecteur de position simulé : aucun GPS, aucune autorisation réelle.
class FakeLocationReader implements LocationReader {
  FakeLocationReader({
    this.access = LocationAccess.granted,
    this.accessAfterRequest,
    this.fix = sampleFix,
    this.failure,
    this.checkError,
  });

  /// Autorisation rendue par [checkAccess].
  LocationAccess access;

  /// Autorisation obtenue après [requestAccess] (par défaut, inchangée).
  LocationAccess? accessAfterRequest;

  /// Position rendue par [read].
  LocationFix fix;

  /// Échec rendu par [read] (sinon la position [fix]).
  LocationFailure? failure;

  /// Si défini, [checkAccess] le lève.
  Object? checkError;

  /// Si défini, [read] attend cette lecture au lieu de répondre aussitôt.
  Completer<LocationFix>? pendingRead;

  int checks = 0;
  int requests = 0;
  int reads = 0;
  int appSettingsOpened = 0;
  int locationSettingsOpened = 0;
  Duration? lastTimeLimit;

  @override
  Future<LocationAccess> checkAccess() async {
    checks++;
    final Object? error = checkError;
    if (error != null) throw error;
    return access;
  }

  @override
  Future<LocationAccess> requestAccess() async {
    requests++;
    access = accessAfterRequest ?? access;
    return access;
  }

  @override
  Future<LocationFix> read({required Duration timeLimit}) async {
    reads++;
    lastTimeLimit = timeLimit;
    final Completer<LocationFix>? pending = pendingRead;
    if (pending != null) return pending.future;
    final LocationFailure? error = failure;
    if (error != null) throw LocationReadException(error);
    return fix;
  }

  @override
  Future<bool> openAppSettings() async {
    appSettingsOpened++;
    return true;
  }

  @override
  Future<bool> openLocationSettings() async {
    locationSettingsOpened++;
    return true;
  }
}

/// Double de la carte : un simple fond, qui garde les derniers paramètres reçus
/// et laisse le test simuler un déplacement de la carte.
class MapDouble {
  DepartureMapParams? params;
  int builds = 0;

  /// Simule la fin d'un déplacement de la carte sous le viseur.
  void settle(double lat, double lng, {required bool byUser}) =>
      params!.onCameraSettled(GeoPoint(lat: lat, lng: lng), byUser: byUser);

  Widget build(BuildContext context, DepartureMapParams value) {
    params = value;
    builds++;
    return const ColoredBox(
      key: ValueKey<String>('map-double'),
      color: mapBackgroundColor,
      child: SizedBox.expand(),
    );
  }
}

/// Adresses ouvertes dans le navigateur, sans navigateur.
class OpenedLinks {
  final List<Uri> opened = <Uri>[];
  bool succeed = true;

  Future<bool> open(Uri uri) async {
    opened.add(uri);
    return succeed;
  }
}

/// Surcharges de l'écran du départ : lecteur de position, carte et navigateur simulés.
List<Override> departureOverrides({
  FakeLocationReader? reader,
  MapDouble? map,
  OpenedLinks? links,
}) => <Override>[
  locationReaderProvider.overrideWithValue(reader ?? FakeLocationReader()),
  departureMapBuilderProvider.overrideWithValue((map ?? MapDouble()).build),
  externalLinkOpenerProvider.overrideWithValue((links ?? OpenedLinks()).open),
];
