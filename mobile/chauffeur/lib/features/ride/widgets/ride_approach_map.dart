import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:maplibre/maplibre.dart';

import '../../../core/api_providers.dart';
import '../../../l10n/generated/app_localizations.dart';
import '../ride_map_health.dart';
import '../ride_models.dart';

/// Fond de la carte (charte : `--carte`), montré avant le premier rendu et sous le message.
const Color rideMapBackground = Color(0xFFEEF0E6);

/// Zoom sur la prise en charge (même niveau que le départ de l'app passager).
const double _zoom = 16;

/// Bande gardée libre pour le repère, entre le bandeau et l'attribution.
const double _markerBand = 48;

/// Taille du repère (épingle noire : départ, charte).
const double _markerSize = 48;

/// Hauteur, dans le pictogramme, de la pointe de l'épingle sous son centre.
const double _markerTip = _markerSize * 10 / 24;

/// Hauteur du repère au-dessus du point qu'il désigne.
const double _markerAbove = _markerSize / 2 + _markerTip;

/// Haut arrondi du panneau, qui chevauche la carte (charte, gabarit « course »).
const double _panelOverlap = FidjuRadii.dialog;

/// Marge haute et basse du texte de l'attribution dans son cartouche.
const double _attributionPadding = 2;

TextStyle _attributionStyle(BuildContext context) =>
    FidjuTypography.of(context).bodySmall!.copyWith(color: FidjuColors.black);

/// Ce que l'écran demande à la carte : le point de prise en charge, et rien d'autre. Ni
/// position du tricycle, ni tracé : le GPS n'est pas lu pour la carte.
class RideMapParams {
  const RideMapParams({required this.pickup, required this.onUnavailable});

  /// Point au centre de la carte.
  final RidePoint pickup;

  /// La carte le signale quand elle ne peut pas s'afficher : un message la remplace.
  final VoidCallback onUnavailable;

  /// Aucune coordonnée dans le texte (journaux, rapports d'erreur).
  @override
  String toString() => 'RideMapParams(coordonnées masquées)';
}

/// Fabrique de la carte, remplaçable en test par un double (pas de carte native).
typedef RideMapBuilder = Widget Function(BuildContext context, RideMapParams params);

/// Carte de « Vers le passager ». Par défaut la carte MapLibre.
final Provider<RideMapBuilder> rideMapBuilderProvider = Provider<RideMapBuilder>(
  (Ref ref) =>
      (BuildContext context, RideMapParams params) => MapLibreRideMap(params: params),
);

/// Origine du fond de carte (`FIDJU_MAP_BASE_URL`, sinon l'adresse du cœur suivie de `/carte`,
/// ADR 0068, décision 3).
final Provider<MapConfig> rideMapConfigProvider = Provider<MapConfig>(
  (Ref ref) => MapConfig.fromEnvironment(api: ref.watch(apiConfigProvider)),
);

/// Style de la carte, lu dans les actifs et rempli avec l'adresse de la carte. Sans nouvel
/// essai automatique : en échec, le message remplace la carte.
final FutureProvider<String> rideMapStyleProvider = FutureProvider<String>(
  (Ref ref) async => FidjuMapStyle.load(ref.watch(rideMapConfigProvider)),
  retry: (int retryCount, Object error) => null,
);

/// Carte du haut de « Vers le passager » (L1-RID-04) : fond de FIDJU centré sur la prise en
/// charge, son repère et l'attribution OpenStreetMap (texte seul, qui n'ouvre rien). La carte
/// ne prend aucun geste.
///
/// Le texte passe avant elle : sa place est ce que le panneau laisse, dite par ses
/// contraintes (`maxHeight` la hauteur, `minHeight` la part du haut sous le bandeau). Sans
/// place pour un repère entier au-dessus de l'attribution, rien n'est montré ni chargé.
///
/// Le point reste en mémoire : il n'est ni journalisé ni enregistré.
class RideApproachMap extends ConsumerStatefulWidget {
  const RideApproachMap({super.key, required this.pickup, this.offline = false});

  final RidePoint pickup;

  /// Vrai quand le cœur ne répond pas. Au retour du réseau, une carte en échec est réessayée.
  final bool offline;

  @override
  ConsumerState<RideApproachMap> createState() => _RideApproachMapState();
}

class _RideApproachMapState extends ConsumerState<RideApproachMap> {
  bool _unavailable = false;

  /// Change à chaque nouvel essai : la carte est alors recréée.
  int _attempt = 0;

  @override
  void didUpdateWidget(RideApproachMap oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_unavailable && oldWidget.offline && !widget.offline) {
      _unavailable = false;
      _attempt++;
      ref.invalidate(rideMapStyleProvider);
    }
  }

  void _onUnavailable(int attempt) {
    // Hors de la construction, et jamais pour une carte déjà remplacée.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && attempt == _attempt && !_unavailable) setState(() => _unavailable = true);
    });
    WidgetsBinding.instance.ensureVisualUpdate();
  }

  /// Hauteur de l'attribution dans une carte large de [width] (texte agrandi compris).
  double _attributionHeight(BuildContext context, AppLocalizations l10n, double width) {
    final TextStyle style = DefaultTextStyle.of(context).style.merge(_attributionStyle(context));
    final double textWidth = math.max(0, width - 4 * FidjuSpacing.sm);
    double height = 2 * _attributionPadding;
    for (final String line in <String>[l10n.rideMapAttribution, l10n.rideMapAttributionAddress]) {
      final TextPainter painter = TextPainter(
        text: TextSpan(text: line, style: style),
        textDirection: Directionality.of(context),
        textScaler: MediaQuery.textScalerOf(context),
      )..layout(maxWidth: textWidth);
      height += painter.height;
      painter.dispose();
    }
    return height;
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    // Lu ici : `ref.watch` n'a pas sa place dans le constructeur d'un [LayoutBuilder].
    final RideMapBuilder buildMap = ref.watch(rideMapBuilderProvider);
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) {
        final Size size = constraints.biggest;
        final double covered = constraints.minHeight;
        final double free =
            size.height -
            _panelOverlap -
            _attributionHeight(context, l10n, size.width) -
            FidjuSpacing.sm -
            covered;
        return SizedBox.fromSize(
          size: size,
          child: free < _markerBand ? null : _map(context, l10n, buildMap, covered),
        );
      },
    );
  }

  Widget _map(BuildContext context, AppLocalizations l10n, RideMapBuilder buildMap, double covered) {
    final int attempt = _attempt;
    return ClipRect(
      child: ColoredBox(
        color: rideMapBackground,
        child: CustomMultiChildLayout(
          delegate: _MapLayout(covered: covered),
          children: <Widget>[
            if (!_unavailable) ...<Widget>[
              LayoutId(
                id: _Slot.map,
                child: Semantics(
                  label: l10n.rideMapSemantics,
                  container: true,
                  child: ExcludeSemantics(
                    child: IgnorePointer(
                      child: KeyedSubtree(
                        key: ValueKey<int>(attempt),
                        child: buildMap(
                          context,
                          RideMapParams(
                            pickup: widget.pickup,
                            onUnavailable: () => _onUnavailable(attempt),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
              LayoutId(
                id: _Slot.marker,
                child: const IgnorePointer(
                  child: ExcludeSemantics(
                    child: Icon(
                      Icons.location_on,
                      key: ValueKey<String>('ride-map-marker'),
                      size: _markerSize,
                      color: FidjuColors.black,
                    ),
                  ),
                ),
              ),
              LayoutId(id: _Slot.attribution, child: const _Attribution()),
            ] else
              LayoutId(
                id: _Slot.message,
                child: _Unavailable(message: l10n.rideMapUnavailable),
              ),
            LayoutId(
              id: _Slot.panelTop,
              child: const DecoratedBox(
                decoration: BoxDecoration(
                  color: FidjuColors.black,
                  borderRadius: BorderRadius.vertical(top: Radius.circular(_panelOverlap)),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

enum _Slot { map, marker, attribution, message, panelTop }

/// Place l'attribution au-dessus du panneau, et le repère (donc le centre de la carte) dans la
/// place libre entre le bandeau et elle : le bandeau ne le cache jamais.
class _MapLayout extends MultiChildLayoutDelegate {
  _MapLayout({required this.covered});

  /// Hauteur du haut de la carte couverte par le bandeau.
  final double covered;

  static const double _edge = FidjuSpacing.sm;

  @override
  void performLayout(Size size) {
    final double width = size.width;
    // Bas utile : au-dessus du haut arrondi du panneau.
    final double bottom = math.max(0, size.height - _panelOverlap);
    layoutChild(_Slot.panelTop, BoxConstraints.tightFor(width: width, height: _panelOverlap));
    positionChild(_Slot.panelTop, Offset(0, bottom));

    final BoxConstraints inner = BoxConstraints(
      minWidth: 0,
      maxWidth: math.max(0, width - 2 * _edge),
      maxHeight: bottom,
    );
    double freeBottom = bottom;
    if (hasChild(_Slot.attribution)) {
      final Size attribution = layoutChild(_Slot.attribution, inner);
      freeBottom = math.max(0, bottom - attribution.height - _edge);
      positionChild(_Slot.attribution, Offset(_edge, freeBottom));
    }
    final double freeTop = covered;
    // L'épingle monte de [_markerAbove] au-dessus de sa pointe : sur une carte basse, le centre
    // descend pour qu'elle reste entière sous le bandeau.
    final double middle = math.max((freeTop + freeBottom) / 2, freeTop + _markerAbove);
    if (hasChild(_Slot.map)) {
      // La carte couvre toute la place et déborde (elle est coupée) pour que son centre
      // soit [middle].
      final double height = 2 * math.max(middle, size.height - middle);
      layoutChild(_Slot.map, BoxConstraints.tightFor(width: width, height: height));
      positionChild(_Slot.map, Offset(0, middle - height / 2));
    }
    if (hasChild(_Slot.marker)) {
      final Size marker = layoutChild(_Slot.marker, const BoxConstraints());
      positionChild(
        _Slot.marker,
        Offset((width - marker.width) / 2, middle - marker.height / 2 - _markerTip),
      );
    }
    if (hasChild(_Slot.message)) {
      final Size message = layoutChild(
        _Slot.message,
        BoxConstraints.tightFor(width: math.max(0, width - 2 * FidjuSpacing.lg)).copyWith(
          minHeight: 0,
          maxHeight: math.max(0, bottom - freeTop),
        ),
      );
      positionChild(
        _Slot.message,
        Offset(FidjuSpacing.lg, freeTop + math.max(0, (bottom - freeTop - message.height) / 2)),
      );
    }
  }

  @override
  bool shouldRelayout(_MapLayout oldDelegate) => oldDelegate.covered != covered;
}

/// Attribution OpenStreetMap toujours visible (ADR 0068). Texte seul : le téléphone est en
/// mode kiosque, sans navigateur ; aucun toucher n'ouvre quoi que ce soit.
class _Attribution extends StatelessWidget {
  const _Attribution();

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextStyle style = _attributionStyle(context);
    return Align(
      alignment: AlignmentDirectional.bottomStart,
      widthFactor: 1,
      heightFactor: 1,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: const Color(0xE6FFFFFF),
          borderRadius: BorderRadius.circular(FidjuRadii.small),
        ),
        child: Padding(
          padding: const EdgeInsets.symmetric(
            horizontal: FidjuSpacing.sm,
            vertical: _attributionPadding,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(l10n.rideMapAttribution, style: style),
              Text(l10n.rideMapAttributionAddress, style: style),
            ],
          ),
        ),
      ),
    );
  }
}

/// Message neutre à la place de la carte. La course reste utilisable dessous.
class _Unavailable extends StatelessWidget {
  const _Unavailable({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) => SingleChildScrollView(
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: <Widget>[
        const ExcludeSemantics(
          child: Icon(Icons.map_outlined, size: 32, color: FidjuColors.gray600),
        ),
        const SizedBox(height: FidjuSpacing.sm),
        Text(
          message,
          textAlign: TextAlign.center,
          style: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.black),
        ),
      ],
    ),
  );
}

/// Carte MapLibre (ADR 0068) : même style et même origine que l'app passager, sans service
/// tiers ni jeton. Aucun geste, ni rotation, ni inclinaison, ni position du téléphone. Cette
/// classe n'est pas couverte par les tests (carte native) : l'écran passe par
/// [RideMapBuilder], et la décision de repli est dans [RideMapHealth].
class MapLibreRideMap extends ConsumerStatefulWidget {
  const MapLibreRideMap({super.key, required this.params});

  final RideMapParams params;

  @override
  ConsumerState<MapLibreRideMap> createState() => _MapLibreRideMapState();
}

class _MapLibreRideMapState extends ConsumerState<MapLibreRideMap> {
  final RideMapHealth _health = RideMapHealth();

  @override
  Widget build(BuildContext context) {
    final AsyncValue<String> style = ref.watch(rideMapStyleProvider);
    const Widget blank = ColoredBox(color: rideMapBackground, child: SizedBox.expand());
    return style.when(
      loading: () => blank,
      error: (Object error, StackTrace stackTrace) {
        widget.params.onUnavailable();
        return blank;
      },
      data: (String json) => MapLibreMap(
        options: MapOptions(
          style: MapStyle.json(json),
          initCamera: CameraUpdate.position(
            center: Geographic(lon: widget.params.pickup.lng, lat: widget.params.pickup.lat),
            zoom: _zoom,
          ),
          movements: const MapMovements(rotate: false, pitch: false),
        ),
        // Le message d'erreur de la plateforme n'est ni lu ni journalisé.
        onError: (MapEventError event) {
          if (_health.onError(event.kind)) widget.params.onUnavailable();
        },
        onTile: (MapEventTile event) => _health.onTile(event.operation),
        onIdle: (MapEventIdle event) {
          if (_health.onIdle()) widget.params.onUnavailable();
        },
      ),
    );
  }
}
