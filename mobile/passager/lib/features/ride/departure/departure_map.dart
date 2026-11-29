import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:maplibre/maplibre.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../destination/landmark.dart';
import 'departure_state.dart';

/// Fond de la carte (charte, section 2 : `--carte`), montré avant le premier rendu.
const Color mapBackgroundColor = Color(0xFFEEF0E6);

/// Ce que l'écran demande à la carte. La carte réelle ([MapLibreDepartureMap]) et
/// le double des tests ([DepartureMapBuilder]) reçoivent les mêmes paramètres.
class DepartureMapParams {
  /// Crée les paramètres de la carte.
  const DepartureMapParams({
    required this.initialCenter,
    required this.initialZoom,
    required this.userPosition,
    required this.target,
    required this.onCameraSettled,
  });

  /// Centre à l'ouverture. Les changements ultérieurs passent par [target].
  final GeoPoint initialCenter;

  /// Zoom à l'ouverture.
  final double initialZoom;

  /// Position du téléphone, dessinée comme point du passager. `null` sans position.
  final GeoPoint? userPosition;

  /// Dernier recentrage demandé : la carte s'y déplace dès qu'il change (identité).
  final MapTarget? target;

  /// Appelée quand la carte a fini de bouger, avec le point sous le viseur.
  /// [byUser] est vrai pour un geste du passager.
  final void Function(GeoPoint center, {required bool byUser}) onCameraSettled;
}

/// Fabrique de la carte, remplaçable en test par un double (pas de carte native).
typedef DepartureMapBuilder = Widget Function(BuildContext context, DepartureMapParams params);

/// Carte de l'écran de destination. Par défaut la carte MapLibre.
final Provider<DepartureMapBuilder> departureMapBuilderProvider = Provider<DepartureMapBuilder>(
  (Ref ref) =>
      (BuildContext context, DepartureMapParams params) => MapLibreDepartureMap(params: params),
);

/// Origine du fond de carte (`FIDJU_MAP_BASE_URL`, ADR 0068, décision 3).
/// Lève une exception de configuration à la première lecture si l'adresse est refusée.
final Provider<MapConfig> mapConfigProvider = Provider<MapConfig>(
  (Ref ref) => MapConfig.fromEnvironment(),
);

/// Style de la carte, lu dans les actifs et rempli avec l'adresse de la carte.
final FutureProvider<String> mapStyleProvider = FutureProvider<String>(
  (Ref ref) async => FidjuMapStyle.load(ref.watch(mapConfigProvider)),
);

/// Carte MapLibre du départ (ADR 0068, décision 1) : fond PMTiles de FIDJU,
/// glyphes auto-hébergés, aucun service tiers, aucune clé.
///
/// Rotation et inclinaison coupées : le viseur reste fixe au centre et le nord
/// reste en haut. Cette classe n'est pas couverte par les tests unitaires (carte
/// native) : l'écran passe par [DepartureMapBuilder].
class MapLibreDepartureMap extends ConsumerStatefulWidget {
  /// Crée la carte.
  const MapLibreDepartureMap({super.key, required this.params});

  /// Paramètres donnés par l'écran.
  final DepartureMapParams params;

  @override
  ConsumerState<MapLibreDepartureMap> createState() => _MapLibreDepartureMapState();
}

class _MapLibreDepartureMapState extends ConsumerState<MapLibreDepartureMap> {
  MapController? _controller;
  MapTarget? _pending;
  bool _problem = false;

  @override
  void didUpdateWidget(MapLibreDepartureMap oldWidget) {
    super.didUpdateWidget(oldWidget);
    final MapTarget? target = widget.params.target;
    if (target != null && !identical(target, oldWidget.params.target)) _recenter(target);
  }

  void _recenter(MapTarget target) {
    final MapController? controller = _controller;
    if (controller == null) {
      _pending = target;
      return;
    }
    unawaited(_animate(controller, target));
  }

  Future<void> _animate(MapController controller, MapTarget target) async {
    try {
      await controller.animateCamera(
        CameraUpdate.position(
          center: Geographic(lon: target.point.lng, lat: target.point.lat),
          zoom: target.zoom,
        ),
      );
    } catch (_) {
      // Un recentrage manqué n'a pas de conséquence : le passager déplace la carte.
    }
  }

  void _onMapCreated(MapController controller) {
    _controller = controller;
    final MapTarget? pending = _pending;
    _pending = null;
    if (pending != null) _recenter(pending);
  }

  void _onCameraMoveEnd(MapEventCameraMoveEnd event) {
    final Geographic center = event.camera.center;
    widget.params.onCameraSettled(
      GeoPoint(lat: center.lat, lng: center.lon),
      byUser: event.reason == CameraChangeReason.gesture,
    );
  }

  void _setProblem(bool value) {
    if (_problem == value || !mounted) return;
    setState(() => _problem = value);
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final AsyncValue<String> style = ref.watch(mapStyleProvider);
    return style.when(
      loading: () => const ColoredBox(color: mapBackgroundColor, child: SizedBox.expand()),
      error: (Object error, StackTrace stackTrace) => ColoredBox(
        color: mapBackgroundColor,
        child: Align(
          alignment: Alignment.topCenter,
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.lg),
            child: StatusBanner(message: l10n.mapUnavailable, variant: StatusBannerVariant.error),
          ),
        ),
      ),
      data: (String json) => Stack(
        fit: StackFit.expand,
        children: <Widget>[
          MapLibreMap(
            options: MapOptions(
              style: MapStyle.json(json),
              initCamera: CameraUpdate.position(
                center: Geographic(
                  lon: widget.params.initialCenter.lng,
                  lat: widget.params.initialCenter.lat,
                ),
                zoom: widget.params.initialZoom,
              ),
              // Tuiles jusqu'au zoom 15 (ADR 0068) : au-delà, la carte agrandit le dernier niveau.
              minZoom: 10,
              maxZoom: 18,
              movements: const MapMovements(rotate: false, pitch: false),
            ),
            onMapCreated: _onMapCreated,
            onCameraMoveStart: (MapEventCameraMoveStart event) => _setProblem(false),
            onCameraMoveEnd: _onCameraMoveEnd,
            // Le message d'erreur de la plateforme n'est ni lu ni journalisé : il peut citer des adresses.
            onError: (MapEventError event) => _setProblem(true),
            layers: [..._passengerLayers(widget.params.userPosition)],
          ),
          if (_problem)
            Align(
              alignment: Alignment.topCenter,
              child: Padding(
                padding: const EdgeInsets.all(FidjuSpacing.md),
                child: OfflineBanner(message: l10n.mapPartial),
              ),
            ),
        ],
      ),
    );
  }

  /// Point du passager : point noir cerclé de blanc, avec halo (charte, section 7).
  List<CircleLayer> _passengerLayers(GeoPoint? position) {
    if (position == null) return const <CircleLayer>[];
    final List<Feature<Point>> points = <Feature<Point>>[
      Feature<Point>(geometry: Point(Geographic(lon: position.lng, lat: position.lat))),
    ];
    return <CircleLayer>[
      CircleLayer(
        id: 'passenger-halo',
        points: points,
        radius: const Expression<num>.literal(18),
        color: const Expression<Color>.literal(Color(0x33141414)),
      ),
      CircleLayer(
        id: 'passenger-dot',
        points: points,
        radius: const Expression<num>.literal(7),
        color: const Expression<Color>.literal(Color(0xFF141414)),
        strokeColor: const Expression<Color>.literal(Color(0xFFFFFFFF)),
        strokeWidth: const Expression<num>.literal(3),
      ),
    ];
  }
}
