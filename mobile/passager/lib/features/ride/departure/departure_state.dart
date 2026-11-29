import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../destination/landmark.dart';
import 'geolocator_location_reader.dart';

/// D'où vient le départ choisi.
enum DepartureOrigin {
  /// Aucun départ choisi.
  none,

  /// Position du téléphone.
  phone,

  /// Point placé par le passager en déplaçant la carte sous le viseur.
  manual,
}

/// Où en est la position du téléphone.
enum LocationPhase {
  /// Rien n'a encore été lu ni demandé.
  initial,

  /// L'autorisation peut être demandée : l'app explique d'abord pourquoi.
  askConsent,

  /// Lecture en cours.
  reading,

  /// Position lue.
  ready,

  /// Position non autorisée ou refusée par le passager (elle peut être redemandée).
  denied,

  /// Autorisation refusée pour de bon : seuls les réglages du téléphone peuvent la rendre.
  deniedForever,

  /// Localisation du téléphone coupée.
  serviceDisabled,

  /// Lecture impossible (délai dépassé ou autre cause).
  failed,
}

/// Demande de recentrage de la carte. Deux demandes se distinguent par leur
/// identité, même sur le même point : la carte ne recentre qu'à une nouvelle demande.
class MapTarget {
  /// Crée une demande de recentrage sur [point] au zoom [zoom].
  MapTarget(this.point, this.zoom);

  /// Point à placer sous le viseur.
  final GeoPoint point;

  /// Niveau de zoom demandé.
  final double zoom;
}

/// État du départ, tenu en mémoire seulement (ADR 0068, point 6) : jamais
/// écrit sur l'appareil, jamais journalisé, envoyé nulle part dans cette partie.
class DepartureState {
  /// Crée un état.
  const DepartureState({
    this.phase = LocationPhase.initial,
    this.departure,
    this.origin = DepartureOrigin.none,
    this.userPosition,
    this.approximate = false,
    this.mapCenter,
    this.target,
  });

  /// Où en est la position du téléphone.
  final LocationPhase phase;

  /// Départ choisi, lu par l'écran du prix. `null` tant que le passager n'en a pas choisi.
  final GeoPoint? departure;

  /// Origine du départ.
  final DepartureOrigin origin;

  /// Dernière position lue, dessinée comme point du passager. `null` sans position.
  final GeoPoint? userPosition;

  /// Vrai si la position lue est approximative.
  final bool approximate;

  /// Centre de la carte, sous le viseur, après le dernier déplacement.
  final GeoPoint? mapCenter;

  /// Dernier recentrage demandé à la carte.
  final MapTarget? target;

  /// Copie avec des champs changés. Le départ ne s'efface pas : il n'y a pas de retour à « aucun ».
  DepartureState copyWith({
    LocationPhase? phase,
    GeoPoint? departure,
    DepartureOrigin? origin,
    GeoPoint? userPosition,
    bool? approximate,
    GeoPoint? mapCenter,
    MapTarget? target,
  }) => DepartureState(
    phase: phase ?? this.phase,
    departure: departure ?? this.departure,
    origin: origin ?? this.origin,
    userPosition: userPosition ?? this.userPosition,
    approximate: approximate ?? this.approximate,
    mapCenter: mapCenter ?? this.mapCenter,
    target: target ?? this.target,
  );

  /// Jamais de coordonnées dans un texte (journal, rapport de plantage).
  @override
  String toString() => 'DepartureState(phase: ${phase.name}, origin: ${origin.name})';
}

/// Lecteur de position de l'app (`geolocator`, ADR 0068). À remplacer par un faux en test.
final Provider<LocationReader> locationReaderProvider = Provider<LocationReader>(
  (Ref ref) => const GeolocatorLocationReader(),
);

/// Durée maximale d'une lecture de position : paramètre technique de l'app, pas
/// une règle métier. La lecture est ponctuelle, jamais continue (ADR 0068, point 2).
final Provider<Duration> locationTimeLimitProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 10),
);

/// Centre-ville de Ziguinchor (12,57 N ; 16,27 O, ADR 0068, point 2) : la carte
/// s'y ouvre quand la position du téléphone manque.
const GeoPoint ziguinchorCenter = GeoPoint(lat: 12.57, lng: -16.27);

/// Zoom d'ouverture sur la ville, sans position.
const double cityZoom = 13;

/// Zoom d'un recentrage sur la position du téléphone.
const double positionZoom = 16;

/// Départ du passager : position du téléphone, ou point placé sur la carte.
///
/// Lecture ponctuelle (à l'ouverture de l'écran et à « Ma position »), jamais de
/// flux. L'autorisation n'est demandée au système qu'après l'explication en
/// français. Sans position, la carte reste sur la ville et le passager place le
/// départ lui-même.
class DepartureNotifier extends Notifier<DepartureState> {
  int _read = 0;

  @override
  DepartureState build() => const DepartureState();

  LocationReader get _reader => ref.read(locationReaderProvider);

  /// À l'ouverture de l'écran : lit la position si l'autorisation est déjà
  /// accordée, sinon prépare l'explication. N'agit qu'une fois.
  Future<void> start() async {
    if (state.phase != LocationPhase.initial) return;
    await _checkThen(onGranted: () => _readPosition(force: false));
  }

  /// Bouton « Ma position » : relit la position et remet le départ dessus,
  /// même si le passager avait placé un autre point.
  Future<void> useMyPosition() async {
    if (state.phase == LocationPhase.reading) return;
    await _checkThen(onGranted: () => _readPosition(force: true));
  }

  /// « Utiliser ma position » sur l'explication : demande l'autorisation au système.
  Future<void> acceptConsent() async {
    if (state.phase != LocationPhase.askConsent) return;
    state = state.copyWith(phase: LocationPhase.reading);
    final int token = ++_read;
    LocationAccess access;
    try {
      access = await _reader.requestAccess();
    } catch (_) {
      access = LocationAccess.notGranted;
    }
    if (!ref.mounted || token != _read) return;
    switch (access) {
      case LocationAccess.granted:
        await _readPosition(force: true);
      case LocationAccess.notGranted:
        state = state.copyWith(phase: LocationPhase.denied);
      case LocationAccess.deniedForever:
        state = state.copyWith(phase: LocationPhase.deniedForever);
    }
  }

  /// « Placer le départ moi-même » sur l'explication : aucune demande au système.
  void declineConsent() {
    if (state.phase != LocationPhase.askConsent) return;
    state = state.copyWith(phase: LocationPhase.denied);
  }

  /// La carte a fini de bouger. [byUser] vrai pour un geste du passager : le
  /// point sous le viseur devient le départ.
  void mapCameraSettled(GeoPoint center, {required bool byUser}) {
    if (byUser) {
      // Un geste du passager l'emporte sur une lecture encore en cours.
      state = state.copyWith(mapCenter: center, departure: center, origin: DepartureOrigin.manual);
    } else {
      state = state.copyWith(mapCenter: center);
    }
  }

  /// « Valider ce départ » : retient le point sous le viseur.
  void confirmMapCenter() {
    state = state.copyWith(
      departure: state.mapCenter ?? ziguinchorCenter,
      origin: DepartureOrigin.manual,
    );
  }

  /// Ouvre les réglages de l'app ou de la localisation, selon la situation.
  Future<void> openSettings() async {
    try {
      if (state.phase == LocationPhase.serviceDisabled) {
        await _reader.openLocationSettings();
      } else {
        await _reader.openAppSettings();
      }
    } catch (_) {
      // Rien à faire de plus : le message reste affiché.
    }
  }

  Future<void> _checkThen({required Future<void> Function() onGranted}) async {
    LocationAccess access;
    try {
      access = await _reader.checkAccess();
    } catch (_) {
      if (ref.mounted) state = state.copyWith(phase: LocationPhase.failed);
      return;
    }
    if (!ref.mounted) return;
    switch (access) {
      case LocationAccess.granted:
        await onGranted();
      case LocationAccess.notGranted:
        state = state.copyWith(phase: LocationPhase.askConsent);
      case LocationAccess.deniedForever:
        state = state.copyWith(phase: LocationPhase.deniedForever);
    }
  }

  Future<void> _readPosition({required bool force}) async {
    final int token = ++_read;
    state = state.copyWith(phase: LocationPhase.reading);
    try {
      final LocationFix fix = await _reader.read(timeLimit: ref.read(locationTimeLimitProvider));
      if (!ref.mounted || token != _read) return;
      if (!_valid(fix)) {
        state = state.copyWith(phase: LocationPhase.failed);
        return;
      }
      final GeoPoint point = GeoPoint(lat: fix.latitude, lng: fix.longitude);
      // Une lecture automatique tardive ne déplace pas un départ déjà placé à la main.
      final bool takeDeparture = force || state.origin != DepartureOrigin.manual;
      state = state.copyWith(
        phase: LocationPhase.ready,
        userPosition: point,
        approximate: fix.approximate,
        departure: takeDeparture ? point : null,
        origin: takeDeparture ? DepartureOrigin.phone : null,
        target: takeDeparture ? MapTarget(point, positionZoom) : null,
      );
    } on LocationReadException catch (e) {
      if (!ref.mounted || token != _read) return;
      state = state.copyWith(
        phase: switch (e.failure) {
          LocationFailure.denied => LocationPhase.denied,
          LocationFailure.serviceDisabled => LocationPhase.serviceDisabled,
          LocationFailure.timeout || LocationFailure.unknown => LocationPhase.failed,
        },
      );
    } catch (_) {
      if (!ref.mounted || token != _read) return;
      state = state.copyWith(phase: LocationPhase.failed);
    }
  }

  bool _valid(LocationFix fix) =>
      fix.latitude.isFinite &&
      fix.longitude.isFinite &&
      fix.latitude.abs() <= 90 &&
      fix.longitude.abs() <= 180;
}

/// État du départ, lu par l'écran de destination et, ensuite, par l'écran du prix.
final NotifierProvider<DepartureNotifier, DepartureState> departureProvider =
    NotifierProvider<DepartureNotifier, DepartureState>(DepartureNotifier.new);

/// Point de départ choisi, `null` tant que le passager n'en a pas choisi.
final Provider<GeoPoint?> departurePointProvider = Provider<GeoPoint?>(
  (Ref ref) => ref.watch(departureProvider.select((DepartureState s) => s.departure)),
);
