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

/// Marge entre un bord de la carte et ce qui s'y superpose (ligne de position, attribution).
const double _edge = FidjuSpacing.sm;

/// Hauteur libre, entre la ligne du haut et l'attribution, pour le tricycle (halo de 20 dp)
/// et son repère.
const double _freeBand = 80;

/// Bande libre : plus haute quand le texte est très agrandi, pour que le message de la carte en
/// échec y tienne. Le défilement est admis à 200 %.
double _freeBandFor(TextScaler scaler) {
  final double over = ((_scaleOf(scaler) - _overlayMaxScale) / 0.7).clamp(0.0, 1.0).toDouble();
  return _freeBand + 90 * over;
}

/// Au-delà de ce facteur de texte, la ligne de position quitte la carte et passe dessous : à
/// 200 % elle y prendrait la moitié de la hauteur. À la taille normale et jusqu'à 130 %
/// (« plus grand » d'Android), elle est posée sur la carte, sur fond blanc.
const double _overlayMaxScale = 1.3;

/// Place réservée, à côté du repère, à sa légende (« Destination » à 130 % tient dedans).
const double trackingLabelRoom = 124;

/// Écart entre le centre du repère et sa légende : hors du halo du tricycle (20 dp).
const double _labelGap = 24;

/// Facteur de texte au-delà duquel la légende du repère cesse de grossir (elle doit tenir
/// dans [trackingLabelRoom]). Le texte complet de la carte reste lu par le lecteur d'écran.
const double _labelMaxScale = 1.3;

double _scaleOf(TextScaler scaler) => scaler.scale(10) / 10;

/// Vrai quand la ligne de position est posée sur la carte (sinon, sous la carte).
bool trackingLineOverlaid(TextScaler scaler) => _scaleOf(scaler) <= _overlayMaxScale;

/// Espace réservé en haut de la carte : la ligne de position sur deux lignes au plus, quand
/// elle est posée sur la carte.
double trackingTopInset(TextScaler scaler) {
  if (!trackingLineOverlaid(scaler)) return _edge;
  return _edge + 2 * 20 * _scaleOf(scaler) + 12;
}

/// Espace réservé en bas de la carte : l'attribution (48 dp au moins, plus quand elle passe
/// à la ligne), qui reste toujours visible.
double trackingBottomInset(TextScaler scaler) {
  final double scale = _scaleOf(scaler);
  final int lines = scale <= 1.15 ? 1 : (scale <= 1.5 ? 2 : 3);
  return _edge + math.max(48.0, lines * 17 * scale + 12);
}

/// Hauteur de la carte du suivi : la bande libre du tricycle et de son repère, plus les deux
/// espaces réservés. 196 dp au texte de taille normale, qui laisse le bouton « Alerte » dans
/// un écran de 360 × 800 dp ; elle grandit avec le texte parce que les espaces réservés grandissent.
double trackingMapHeightFor(TextScaler scaler) =>
    trackingTopInset(scaler) + _freeBandFor(scaler) + trackingBottomInset(scaler);

/// Ce que l'écran demande à la carte du suivi. La carte réelle ([MapLibreTrackingMap]) et le
/// double des tests ([TrackingMapBuilder]) reçoivent les mêmes paramètres.
class TrackingMapParams {
  /// Crée les paramètres de la carte.
  const TrackingMapParams({
    required this.driver,
    required this.target,
    required this.targetIsDestination,
    required this.live,
    this.unavailable,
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

  /// La carte y écrit « vrai » quand elle ne peut pas s'afficher : l'écran retire alors les
  /// légendes des repères, qui n'ont plus de repère à légender.
  final ValueNotifier<bool>? unavailable;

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
const double _minZoom = 9;
const double _maxZoom = 18;

/// Écart le plus grand, en dp, entre le tricycle et son repère : à l'horizontale, la place de
/// la légende reste libre ; à la verticale, le tricycle et son repère restent dans la bande
/// libre (halo compris).
const double _spanX = 90;
const double _spanY = 36;

/// Pixels du monde à un zoom : 512 dp × 2^zoom (projection de Mercator, comme MapLibre).
Offset _world(GeoPoint point, double zoom) {
  final double scale = 512 * math.pow(2, zoom).toDouble();
  final double x = (point.lng + 180) / 360 * scale;
  final double sin = math.sin(point.lat * math.pi / 180).clamp(-0.9999, 0.9999).toDouble();
  final double y = (0.5 - math.log((1 + sin) / (1 - sin)) / (4 * math.pi)) * scale;
  return Offset(x, y);
}

GeoPoint _geo(Offset world, double zoom) {
  final double scale = 512 * math.pow(2, zoom).toDouble();
  final double lng = world.dx / scale * 360 - 180;
  final double n = math.pi * (1 - 2 * world.dy / scale);
  final double lat = math.atan((math.exp(n) - math.exp(-n)) / 2) * 180 / math.pi;
  return GeoPoint(lat: lat, lng: lng);
}

/// Vrai quand la légende du repère se pose à droite du repère : le tricycle est alors à sa
/// gauche (ou au même endroit), jamais du côté de la légende.
bool trackingLabelOnRight(GeoPoint driver, GeoPoint target) => target.lng >= driver.lng;

/// Cadrage qui montre le tricycle et, s'il existe, son repère, sans rien sous les superpositions
/// de la carte : le zoom le plus fort qui garde l'écart dans [_spanX] et [_spanY] ; le centre
/// décalé pour que le tout (halo du tricycle, repère, légende) soit centré dans la bande libre,
/// entre la ligne du haut et l'attribution.
/// Calcul d'affichage, sans règle métier.
MapFraming trackingFraming(
  GeoPoint driver,
  GeoPoint? target, {
  TextScaler scaler = TextScaler.noScaling,
}) {
  // Décalage vertical : la bande libre n'est pas centrée dans la carte.
  final double down = (trackingTopInset(scaler) - trackingBottomInset(scaler)) / 2;
  if (target == null) {
    final Offset world = _world(driver, _soloZoom);
    return MapFraming(_geo(world - Offset(0, down), _soloZoom), _soloZoom);
  }
  final Offset a = _world(driver, 0);
  final Offset b = _world(target, 0);
  final double spanX = (a.dx - b.dx).abs();
  final double spanY = (a.dy - b.dy).abs();
  final List<double> zooms = <double>[
    if (spanX > 0) math.log(_spanX / spanX) / math.ln2,
    if (spanY > 0) math.log(_spanY / spanY) / math.ln2,
  ];
  final double zoom = zooms.isEmpty
      ? _maxZoom
      : zooms.reduce(math.min).clamp(_minZoom, _maxZoom).toDouble();
  final Offset middle = (_world(driver, zoom) + _world(target, zoom)) / 2;
  // Le tout est halo + écart + légende : le milieu du couple est décalé du côté opposé.
  final double side = (trackingLabelRoom + _labelGap - 20) / 2;
  final double right = trackingLabelOnRight(driver, target) ? -side : side;
  return MapFraming(_geo(middle - Offset(right, down), zoom), zoom);
}

/// Position, dans la carte de [size], d'un point du cadrage [framing].
Offset trackingMarkerOffset(MapFraming framing, GeoPoint point, Size size) =>
    size.center(Offset.zero) + (_world(point, framing.zoom) - _world(framing.center, framing.zoom));

/// Carte du suivi (L1-RID-04) : fond de FIDJU, le tricycle, le repère et sa légende, la ligne
/// de position, l'attribution OpenStreetMap, et le texte qui dit la même chose que la carte
/// (lecteur d'écran, heure de la mesure en heure de Dakar).
///
/// Aucune fraîcheur n'est calculée avec l'horloge du téléphone : la carte dit l'heure de la
/// mesure et marque la position comme ancienne ([live] faux) quand le suivi le lui dit : direct
/// coupé, ou aucune nouvelle position depuis [driverPositionStaleDelay].
class TrackingMapCard extends ConsumerStatefulWidget {
  /// Crée la carte.
  const TrackingMapCard({
    super.key,
    required this.ride,
    required this.position,
    required this.live,
    this.stale = false,
  });

  /// Course suivie (repère et libellé du repère).
  final TrackedRide ride;

  /// Dernière position du tricycle.
  final DriverPosition position;

  /// Vrai quand [position] vient du direct ouvert et n'est pas périmée.
  final bool live;

  /// Vrai quand [position] est ancienne faute de nouvelle position (direct ouvert).
  final bool stale;

  @override
  ConsumerState<TrackingMapCard> createState() => _TrackingMapCardState();
}

class _TrackingMapCardState extends ConsumerState<TrackingMapCard> {
  final ValueNotifier<bool> _unavailable = ValueNotifier<bool>(false);

  @override
  void dispose() {
    _unavailable.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TrackedRide ride = widget.ride;
    final DriverPosition position = widget.position;
    final bool live = widget.live;
    final TextScaler scaler = MediaQuery.textScalerOf(context);
    final TrackingMapBuilder buildMap = ref.watch(trackingMapBuilderProvider);
    final bool toDestination = ride.stage == TrackingStage.inProgress;
    final GeoPoint? target = ride.mapTargetPoint;
    final String freshness = trackingFreshnessText(l10n, position, live, stale: widget.stale);
    final String? place = ride.mapTargetName;
    final String semantics = <String>[
      l10n.trackingMapSemantics,
      if (target != null && place != null)
        toDestination
            ? l10n.trackingMapSemanticsDropoff(place)
            : l10n.trackingMapSemanticsPickup(place),
      freshness,
    ].join(' ');
    final bool overlaid = trackingLineOverlaid(scaler);
    final double height = trackingMapHeightFor(scaler);
    final MapFraming framing = trackingFraming(position.point, target, scaler: scaler);
    return Column(
      key: const ValueKey<String>('tracking-map-card'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ClipRRect(
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          child: SizedBox(
            height: height,
            child: LayoutBuilder(
              builder: (BuildContext context, BoxConstraints constraints) {
                final Size size = Size(constraints.maxWidth, height);
                return Stack(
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
                              unavailable: _unavailable,
                            ),
                          ),
                        ),
                      ),
                    ),
                    if (target != null)
                      ValueListenableBuilder<bool>(
                        valueListenable: _unavailable,
                        builder: (BuildContext context, bool unavailable, Widget? child) =>
                            unavailable ? const SizedBox.shrink() : child!,
                        child: _TargetLabel(
                          key: const ValueKey<String>('tracking-map-label'),
                          destination: toDestination,
                          onRight: trackingLabelOnRight(position.point, target),
                          at: trackingMarkerOffset(framing, target, size),
                          width: size.width,
                        ),
                      ),
                    if (overlaid)
                      Positioned(
                        top: _edge,
                        left: _edge,
                        right: _edge,
                        child: Align(
                          alignment: AlignmentDirectional.topStart,
                          // Le texte est déjà dans l'équivalent texte de la carte.
                          child: ExcludeSemantics(
                            child: _PositionLine(text: freshness, live: live, overlaid: true),
                          ),
                        ),
                      ),
                    // Largeur bornée à celle de la carte : à 200 % le texte passe à la ligne au
                    // lieu d'être coupé, l'attribution reste lisible en entier.
                    Positioned(
                      left: _edge,
                      right: _edge,
                      bottom: _edge,
                      child: Align(
                        alignment: AlignmentDirectional.bottomStart,
                        child: MapAttribution(
                          onTap: () => unawaited(openMapCopyright(context, ref)),
                        ),
                      ),
                    ),
                  ],
                );
              },
            ),
          ),
        ),
        if (!overlaid) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          _PositionLine(text: freshness, live: live, overlaid: false),
        ],
      ],
    );
  }
}

/// Texte de la ligne de position : l'heure de la mesure, en direct ou comme position ancienne.
/// [stale] distingue l'absence de nouvelle position (direct ouvert) de la coupure du direct.
String trackingFreshnessText(
  AppLocalizations l10n,
  DriverPosition position,
  bool live, {
  bool stale = false,
}) {
  final String? time = position.recordedAtLabel;
  if (live) return time != null ? l10n.trackingPositionAt(time) : l10n.trackingPositionLive;
  if (stale) {
    return time != null ? l10n.trackingPositionStaleAt(time) : l10n.trackingPositionStale;
  }
  return time != null ? l10n.trackingPositionOldAt(time) : l10n.trackingPositionOld;
}

/// Ce que l'écran garde d'une position quand l'app a quitté le premier plan : les seuls textes
/// dont la hauteur est mesurée pour tenir leur place, sans aucune coordonnée.
class HiddenPosition {
  /// Crée les textes à mesurer.
  const HiddenPosition({required this.freshness, this.minutes});

  /// Textes de [position], ou `null` sans position.
  static HiddenPosition? of(
    AppLocalizations l10n,
    DriverPosition? position, {
    required bool live,
    bool stale = false,
  }) {
    if (position == null) return null;
    return HiddenPosition(
      freshness: trackingFreshnessText(l10n, position, live, stale: stale),
      minutes: live ? etaMinutes(position.pickupEtaSeconds) : null,
    );
  }

  /// Texte de la ligne de position.
  final String freshness;

  /// Minutes du bandeau, ou `null` quand il n'en disait pas.
  final int? minutes;
}

/// Cadre vide qui tient la place de [TrackingMapCard] quand l'app a quitté le premier plan
/// (`inactive`) : même hauteur, y compris la ligne de position quand elle est sous la carte,
/// pour que les boutons de l'écran ne bougent pas. Il ne montre ni carte, ni position, ni
/// heure, ni durée : [freshness] ne sert qu'à mesurer la hauteur de la ligne.
class TrackingMapPlaceholder extends StatelessWidget {
  /// Crée le cadre.
  const TrackingMapPlaceholder({super.key, required this.freshness});

  /// Texte de la ligne de position, jamais dessiné : seule sa hauteur est mesurée.
  final String freshness;

  @override
  Widget build(BuildContext context) {
    final TextScaler scaler = MediaQuery.textScalerOf(context);
    return Column(
      key: const ValueKey<String>('tracking-map-placeholder'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        SizedBox(
          height: trackingMapHeightFor(scaler),
          child: DecoratedBox(
            decoration: BoxDecoration(
              color: mapBackgroundColor,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
          ),
        ),
        if (!trackingLineOverlaid(scaler)) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          LayoutBuilder(
            builder: (BuildContext context, BoxConstraints constraints) {
              final TextPainter painter = TextPainter(
                text: TextSpan(
                  text: freshness,
                  // Comme `Text` : le style du texte se pose sur celui dont il hérite.
                  style: DefaultTextStyle.of(context).style.merge(FidjuTypography.of(context).bodyMedium),
                ),
                textDirection: Directionality.of(context),
                textScaler: scaler,
              )..layout(maxWidth: math.max(0, constraints.maxWidth - 20 - FidjuSpacing.sm));
              final double height = math.max(20.0, painter.height);
              painter.dispose();
              return SizedBox(height: height);
            },
          ),
        ],
      ],
    );
  }
}

/// Ligne « Position du tricycle à 10:41. » ou « Direct coupé… » : sur la carte, sur fond blanc,
/// à la taille normale ; sous la carte quand le texte est très agrandi.
class _PositionLine extends StatelessWidget {
  const _PositionLine({required this.text, required this.live, required this.overlaid});

  final String text;
  final bool live;
  final bool overlaid;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    final Color color = live ? FidjuColors.black : FidjuColors.gray600;
    final Widget row = Row(
      key: const ValueKey<String>('tracking-position-line'),
      mainAxisSize: overlaid ? MainAxisSize.min : MainAxisSize.max,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        ExcludeSemantics(
          child: Icon(live ? Icons.my_location : Icons.history, size: 20, color: color),
        ),
        const SizedBox(width: FidjuSpacing.sm),
        Flexible(
          child: Text(text, style: theme.bodyMedium!.copyWith(color: color)),
        ),
      ],
    );
    if (!overlaid) return row;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: const Color(0xF2FFFFFF),
        borderRadius: BorderRadius.circular(FidjuRadii.small),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.md, vertical: 6),
        child: row,
      ),
    );
  }
}

/// Légende du repère, écrite sur la carte : « Départ » en noir, « Destination » en vert. Elle se
/// lit sans la couleur. Posée du côté opposé au tricycle, hors de son halo.
class _TargetLabel extends StatelessWidget {
  const _TargetLabel({
    super.key,
    required this.destination,
    required this.onRight,
    required this.at,
    required this.width,
  });

  final bool destination;
  final bool onRight;

  /// Centre du repère, dans la carte.
  final Offset at;

  /// Largeur de la carte.
  final double width;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final Color color = destination ? FidjuColors.green : FidjuColors.black;
    final Widget chip = MediaQuery.withClampedTextScaling(
      maxScaleFactor: _labelMaxScale,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: trackingLabelRoom),
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: const Color(0xF2FFFFFF),
            borderRadius: BorderRadius.circular(FidjuRadii.small),
            border: Border.all(color: color, width: 1.5),
          ),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
            child: FittedBox(
              fit: BoxFit.scaleDown,
              child: Text(
                destination ? l10n.trackingMapLabelDropoff : l10n.trackingMapLabelPickup,
                maxLines: 1,
                style: FidjuTypography.of(context).labelMedium!.copyWith(
                  fontWeight: FontWeight.w700,
                  color: color,
                ),
              ),
            ),
          ),
        ),
      ),
    );
    return Positioned(
      top: at.dy,
      left: onRight ? at.dx + _labelGap : null,
      right: onRight ? null : width - (at.dx - _labelGap),
      // Centrée sur le repère, à la verticale.
      child: FractionalTranslation(
        translation: const Offset(0, -0.5),
        child: ExcludeSemantics(child: IgnorePointer(child: chip)),
      ),
    );
  }
}

/// Couleurs du tricycle : jaune cerclé de noir en direct, gris atténué pour une position
/// ancienne (direct coupé ou position périmée) (charte, section 7 : « marqueur grisé si la position est ancienne »).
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
    final TextScaler scaler = MediaQuery.textScalerOf(context);
    final MapFraming before = trackingFraming(
      oldWidget.params.driver,
      oldWidget.params.target,
      scaler: scaler,
    );
    final MapFraming after = trackingFraming(
      widget.params.driver,
      widget.params.target,
      scaler: scaler,
    );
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

  /// Dit à l'écran que la carte ne s'affiche pas (les légendes des repères disparaissent).
  void _reportUnavailable(bool value) {
    final ValueNotifier<bool>? notifier = widget.params.unavailable;
    if (notifier == null || notifier.value == value) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) notifier.value = value;
    });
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
    final TextScaler scaler = MediaQuery.textScalerOf(context);
    final MapFraming framing = trackingFraming(params.driver, params.target, scaler: scaler);
    return style.when(
      loading: () {
        _reportUnavailable(false);
        return const ColoredBox(color: mapBackgroundColor, child: SizedBox.expand());
      },
      error: (Object error, StackTrace stackTrace) {
        _reportUnavailable(true);
        return ColoredBox(
          color: mapBackgroundColor,
          child: Align(
            alignment: Alignment.topCenter,
            child: Padding(
              // Entre la ligne de position, en haut, et l'attribution, en bas.
              padding: EdgeInsets.fromLTRB(
                FidjuSpacing.md,
                trackingTopInset(scaler),
                FidjuSpacing.md,
                trackingBottomInset(scaler),
              ),
              child: StatusBanner(
                message: l10n.trackingMapUnavailable,
                variant: StatusBannerVariant.warning,
              ),
            ),
          ),
        );
      },
      data: (String json) {
        _reportUnavailable(false);
        return Stack(
          fit: StackFit.expand,
          children: <Widget>[
            MapLibreMap(
              options: MapOptions(
                style: MapStyle.json(json),
                initCamera: CameraUpdate.position(
                  center: Geographic(lon: framing.center.lng, lat: framing.center.lat),
                  zoom: framing.zoom,
                ),
                minZoom: 9,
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
                  // Sous la ligne de position, qui reste lisible.
                  padding: EdgeInsets.fromLTRB(
                    FidjuSpacing.sm,
                    trackingTopInset(scaler),
                    FidjuSpacing.sm,
                    0,
                  ),
                  child: OfflineBanner(message: l10n.mapPartial),
                ),
              ),
          ],
        );
      },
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
