import 'dart:async';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:maplibre/maplibre.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../departure/departure_map.dart';
import '../departure/departure_panel.dart';
import '../destination/landmark.dart';
import 'driver_position.dart';
import 'tracked_ride.dart';

/// Hauteur de la carte du suivi (dp) au texte de taille normale. La page défile pour atteindre
/// les boutons : la carte ne s'étire pas avec la page.
const double trackingMapHeight = 220;

/// Hauteur de la carte pour une taille de texte donnée : une ligne de texte de plus (24 dp à
/// 100 %) par tranche de 100 % au-delà de la normale, pour que l'attribution, qui passe à la
/// ligne quand le texte grossit, ne recouvre pas le tricycle.
double trackingMapHeightFor(TextScaler scaler) =>
    trackingMapHeight + math.max(0.0, scaler.scale(24) - 24);

/// Ce que l'écran demande à la carte du suivi. La carte réelle ([MapLibreTrackingMap]) et le
/// double des tests ([TrackingMapBuilder]) reçoivent les mêmes paramètres.
class TrackingMapParams {
  /// Crée les paramètres de la carte.
  const TrackingMapParams({
    required this.driver,
    required this.target,
    required this.targetIsDestination,
    required this.live,
  });

  /// Position du tricycle.
  final GeoPoint driver;

  /// Repère : le point de départ avant la prise en charge, la destination ensuite ; `null`
  /// s'il n'est pas servi.
  final GeoPoint? target;

  /// Vrai quand [target] est la destination (épingle verte), faux pour le départ (épingle noire).
  final bool targetIsDestination;

  /// Vrai quand la position vient du direct ouvert ; faux : marqueur atténué (position ancienne).
  final bool live;

  /// Aucune coordonnée dans le texte (journaux, rapports d'erreur).
  @override
  String toString() => 'TrackingMapParams(live: $live, coordonnées masquées)';
}

/// Fabrique de la carte du suivi, remplaçable en test par un double (pas de carte native).
typedef TrackingMapBuilder = Widget Function(BuildContext context, TrackingMapParams params);

/// Carte du suivi. Par défaut la carte MapLibre.
final Provider<TrackingMapBuilder> trackingMapBuilderProvider = Provider<TrackingMapBuilder>(
  (Ref ref) =>
      (BuildContext context, TrackingMapParams params) => MapLibreTrackingMap(params: params),
);

/// Cadrage de la carte : centre et zoom.
class MapFraming {
  /// Crée un cadrage.
  const MapFraming(this.center, this.zoom);

  /// Centre de la carte.
  final GeoPoint center;

  /// Niveau de zoom.
  final double zoom;
}

/// Zoom quand seul le tricycle est connu (même niveau que le départ, `positionZoom`).
const double _soloZoom = 16;
const double _minZoom = 12;
const double _maxZoom = 17;

/// Cadrage qui montre le tricycle et, s'il existe, son repère : le milieu des deux, et le
/// zoom le plus fort qui garde les deux dans une zone de 80 dp (la carte fait 220 dp de haut
/// et plus de 300 dp de large : les repères restent à 40 dp au plus du centre, donc au-dessus
/// de l'attribution de 48 dp, en bas).
/// Calcul d'affichage, sans règle métier.
MapFraming trackingFraming(GeoPoint driver, GeoPoint? target) {
  if (target == null) return MapFraming(driver, _soloZoom);
  final GeoPoint center = GeoPoint(
    lat: (driver.lat + target.lat) / 2,
    lng: (driver.lng + target.lng) / 2,
  );
  final double cosLat = math.cos(center.lat * math.pi / 180).abs().clamp(0.2, 1.0).toDouble();
  // Projection de Mercator : un degré de latitude est étiré de 1 / cos(latitude).
  final double span = math.max(
    (driver.lng - target.lng).abs(),
    (driver.lat - target.lat).abs() / cosLat,
  );
  if (span <= 0) return MapFraming(center, _maxZoom);
  // Une carte de zoom z fait 512 × 2^z dp pour 360 degrés.
  final double zoom = math.log(80 * 360 / (512 * span)) / math.ln2;
  return MapFraming(center, zoom.clamp(_minZoom, _maxZoom).toDouble());
}

/// Carte du suivi (L1-RID-04) : fond de FIDJU, le tricycle, le repère, l'attribution
/// OpenStreetMap et le texte qui dit la même chose que la carte (lecteur d'écran, heure de la
/// mesure en heure de Dakar).
///
/// Aucune fraîcheur n'est calculée avec l'horloge du téléphone : la carte dit l'heure de la
/// mesure et marque la position comme ancienne quand le direct est coupé ([live] faux).
class TrackingMapCard extends ConsumerWidget {
  /// Crée la carte.
  const TrackingMapCard({
    super.key,
    required this.ride,
    required this.position,
    required this.live,
  });

  /// Course suivie (repère et libellé du repère).
  final TrackedRide ride;

  /// Dernière position du tricycle.
  final DriverPosition position;

  /// Vrai quand [position] vient du direct ouvert.
  final bool live;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final TrackingMapBuilder buildMap = ref.watch(trackingMapBuilderProvider);
    final bool toDestination = ride.stage == TrackingStage.inProgress;
    final GeoPoint? target = ride.mapTargetPoint;
    final String? time = position.recordedAtLabel;
    final String freshness = live
        ? (time != null ? l10n.trackingPositionAt(time) : l10n.trackingPositionLive)
        : (time != null ? l10n.trackingPositionOldAt(time) : l10n.trackingPositionOld);
    final String? place = ride.mapTargetName;
    final String semantics = <String>[
      l10n.trackingMapSemantics,
      if (target != null && place != null)
        toDestination
            ? l10n.trackingMapSemanticsDropoff(place)
            : l10n.trackingMapSemanticsPickup(place),
      freshness,
    ].join(' ');
    return Column(
      key: const ValueKey<String>('tracking-map-card'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ClipRRect(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          child: SizedBox(
            height: trackingMapHeightFor(MediaQuery.textScalerOf(context)),
            child: Stack(
              fit: StackFit.expand,
              children: <Widget>[
                Semantics(
                  label: semantics,
                  container: true,
                  child: ExcludeSemantics(
                    // La carte ne prend aucun geste : la page défile par-dessus.
                    child: IgnorePointer(
                      child: buildMap(
                        context,
                        TrackingMapParams(
                          driver: position.point,
                          target: target,
                          targetIsDestination: toDestination,
                          live: live,
                        ),
                      ),
                    ),
                  ),
                ),
                // Largeur bornée à celle de la carte : à 200 % le texte passe à la ligne au lieu
                // d'être coupé, l'attribution reste lisible en entier.
                Positioned(
                  left: FidjuSpacing.sm,
                  right: FidjuSpacing.sm,
                  bottom: FidjuSpacing.sm,
                  child: Align(
                    alignment: AlignmentDirectional.bottomStart,
                    child: MapAttribution(
                      onTap: () => unawaited(openMapCopyright(context, ref)),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.sm),
        Row(
          key: const ValueKey<String>('tracking-position-line'),
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            ExcludeSemantics(
              child: Icon(
                live ? Icons.my_location : Icons.history,
                size: 20,
                color: live ? FidjuColors.black : FidjuColors.gray600,
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
            Expanded(
              child: Text(
                freshness,
                style: text.bodyMedium!.copyWith(
                  color: live ? FidjuColors.black : FidjuColors.gray600,
                ),
              ),
            ),
          ],
        ),
      ],
    );
  }
}

/// Couleurs du tricycle : jaune cerclé de noir en direct, gris atténué pour une position
/// ancienne (charte, section 7 : « marqueur grisé si la position est ancienne »).
const Color _driverLive = Color(0xFFF6C21C);
const Color _driverLiveHalo = Color(0x55F6C21C);
const Color _driverOld = Color(0xFFB9BBB3);
const Color _driverOldHalo = Color(0x33B9BBB3);
const Color _driverOldStroke = Color(0xFF5A5D55);

/// Carte MapLibre du suivi (ADR 0068) : même style, même origine, même repli que la carte du
/// départ. Rotation, inclinaison et gestes sont coupés : le suivi se lit, il ne se manipule pas.
/// Cette classe n'est pas couverte par les tests unitaires (carte native) : l'écran passe par
/// [TrackingMapBuilder].
class MapLibreTrackingMap extends ConsumerStatefulWidget {
  /// Crée la carte.
  const MapLibreTrackingMap({super.key, required this.params});

  /// Paramètres donnés par l'écran.
  final TrackingMapParams params;

  @override
  ConsumerState<MapLibreTrackingMap> createState() => _MapLibreTrackingMapState();
}

class _MapLibreTrackingMapState extends ConsumerState<MapLibreTrackingMap> {
  MapController? _controller;
  bool _problem = false;

  @override
  void didUpdateWidget(MapLibreTrackingMap oldWidget) {
    super.didUpdateWidget(oldWidget);
    final MapFraming before = trackingFraming(oldWidget.params.driver, oldWidget.params.target);
    final MapFraming after = trackingFraming(widget.params.driver, widget.params.target);
    if (before.center != after.center || before.zoom != after.zoom) unawaited(_reframe(after));
  }

  Future<void> _reframe(MapFraming framing) async {
    final MapController? controller = _controller;
    if (controller == null) return;
    try {
      await controller.animateCamera(
        CameraUpdate.position(
          center: Geographic(lon: framing.center.lng, lat: framing.center.lat),
          zoom: framing.zoom,
        ),
      );
    } catch (_) {
      // Un recadrage manqué n'a pas de conséquence : le prochain message recadre.
    }
  }

  void _setProblem(bool value) {
    if (_problem == value || !mounted) return;
    setState(() => _problem = value);
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final AsyncValue<String> style = ref.watch(mapStyleProvider);
    final TrackingMapParams params = widget.params;
    final MapFraming framing = trackingFraming(params.driver, params.target);
    return style.when(
      loading: () => const ColoredBox(color: mapBackgroundColor, child: SizedBox.expand()),
      error: (Object error, StackTrace stackTrace) => ColoredBox(
        color: mapBackgroundColor,
        child: Align(
          alignment: Alignment.topCenter,
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.md),
            child: StatusBanner(
              message: l10n.trackingMapUnavailable,
              variant: StatusBannerVariant.warning,
            ),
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
                center: Geographic(lon: framing.center.lng, lat: framing.center.lat),
                zoom: framing.zoom,
              ),
              minZoom: 10,
              maxZoom: 18,
              movements: const MapMovements(rotate: false, pitch: false),
            ),
            onMapCreated: (MapController controller) => _controller = controller,
            onCameraMoveStart: (MapEventCameraMoveStart event) => _setProblem(false),
            // Le message d'erreur de la plateforme n'est ni lu ni journalisé : il peut citer des adresses.
            onError: (MapEventError event) => _setProblem(true),
            layers: <CircleLayer>[..._targetLayers(params), ..._driverLayers(params)],
          ),
          if (_problem)
            Align(
              alignment: Alignment.topCenter,
              child: Padding(
                padding: const EdgeInsets.all(FidjuSpacing.sm),
                child: OfflineBanner(message: l10n.mapPartial),
              ),
            ),
        ],
      ),
    );
  }

  /// Repère : départ en noir, arrivée en vert (charte, section 7), cerclé de blanc.
  List<CircleLayer> _targetLayers(TrackingMapParams params) {
    final GeoPoint? target = params.target;
    if (target == null) return const <CircleLayer>[];
    return <CircleLayer>[
      CircleLayer(
        id: 'target-dot',
        points: <Feature<Point>>[
          Feature<Point>(geometry: Point(Geographic(lon: target.lng, lat: target.lat))),
        ],
        radius: const Expression<num>.literal(9),
        color: Expression<Color>.literal(
          params.targetIsDestination ? const Color(0xFF1B7A2E) : const Color(0xFF141414),
        ),
        strokeColor: const Expression<Color>.literal(Color(0xFFFFFFFF)),
        strokeWidth: const Expression<num>.literal(3),
      ),
    ];
  }

  /// Tricycle : disque jaune cerclé de noir avec halo ; atténué en gris quand la position est ancienne.
  List<CircleLayer> _driverLayers(TrackingMapParams params) {
    final List<Feature<Point>> points = <Feature<Point>>[
      Feature<Point>(
        geometry: Point(Geographic(lon: params.driver.lng, lat: params.driver.lat)),
      ),
    ];
    return <CircleLayer>[
      CircleLayer(
        id: 'driver-halo',
        points: points,
        radius: const Expression<num>.literal(20),
        color: Expression<Color>.literal(params.live ? _driverLiveHalo : _driverOldHalo),
      ),
      CircleLayer(
        id: 'driver-dot',
        points: points,
        radius: const Expression<num>.literal(11),
        color: Expression<Color>.literal(params.live ? _driverLive : _driverOld),
        strokeColor: Expression<Color>.literal(
          params.live ? const Color(0xFF141414) : _driverOldStroke,
        ),
        strokeWidth: const Expression<num>.literal(3),
      ),
    ];
  }
}
