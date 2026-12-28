import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../destination/landmark.dart';
import 'departure_map.dart';
import 'departure_state.dart';

/// Ouvre une adresse dans le navigateur de l'appareil. Remplaçable en test.
final Provider<Future<bool> Function(Uri)> externalLinkOpenerProvider =
    Provider<Future<bool> Function(Uri)>(
      (Ref ref) =>
          (Uri uri) => launchUrl(uri, mode: LaunchMode.externalApplication),
    );

/// Ouvre la page des droits de la carte (attribution ODbL) dans le navigateur ; si elle ne
/// s'ouvre pas, un message le dit. Commun aux cartes de l'app (départ et suivi).
Future<void> openMapCopyright(BuildContext context, WidgetRef ref) async {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
  bool opened;
  try {
    opened = await ref.read(externalLinkOpenerProvider)(MapConfig.copyrightUrl);
  } catch (_) {
    opened = false;
  }
  if (!opened && context.mounted) {
    messenger.showSnackBar(SnackBar(content: Text(l10n.mapAttributionOpenError)));
  }
}

/// Carte du départ : la carte, le viseur fixe au centre, « Ma position » et
/// l'attribution OpenStreetMap, toujours visible (ADR 0068, décision 3).
///
/// Le point sous le viseur est le départ : le passager déplace la carte, pas le viseur.
///
/// [bottomOverlap] est la bande du bas recouverte par le volet (charte, section 4).
/// Le panneau mesure la zone visible plus cette bande ; le viseur, les boutons et
/// l'attribution restent dans la zone visible, et la carte est agrandie de la même
/// bande en haut et en bas pour que son centre (le point lu) soit celui de la zone visible.
class DepartureMapPanel extends ConsumerStatefulWidget {
  /// Crée le panneau.
  const DepartureMapPanel({super.key, this.bottomOverlap = 0});

  /// Hauteur recouverte par le volet, en dp.
  final double bottomOverlap;

  @override
  ConsumerState<DepartureMapPanel> createState() => _DepartureMapPanelState();
}

class _DepartureMapPanelState extends ConsumerState<DepartureMapPanel> {
  // Ouverture de la carte : sur le départ déjà choisi, sinon sur la ville. Figée à la
  // création : les déplacements suivants passent par `DepartureState.target`.
  late final DepartureMapParams _initial;

  @override
  void initState() {
    super.initState();
    final DepartureState state = ref.read(departureProvider);
    final GeoPoint? start = state.departure ?? state.mapCenter;
    _initial = DepartureMapParams(
      initialCenter: start ?? ziguinchorCenter,
      initialZoom: state.departure != null ? positionZoom : cityZoom,
      userPosition: null,
      target: null,
      onCameraSettled: (GeoPoint center, {required bool byUser}) =>
          ref.read(departureProvider.notifier).mapCameraSettled(center, byUser: byUser),
    );
  }

  Future<void> _openCopyright() => openMapCopyright(context, ref);

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final DepartureState state = ref.watch(departureProvider);
    final DepartureMapBuilder buildMap = ref.watch(departureMapBuilderProvider);
    final DepartureMapParams params = DepartureMapParams(
      initialCenter: _initial.initialCenter,
      initialZoom: _initial.initialZoom,
      userPosition: state.userPosition,
      target: state.target,
      onCameraSettled: _initial.onCameraSettled,
    );
    final double overlap = widget.bottomOverlap;
    // En lecture, le bouton garde sa hauteur : la raison est dite par la ligne « Départ »
    // du volet (zone vivante) et par l'indication du bouton, jamais écrite sur la carte.
    final bool reading = state.phase == LocationPhase.reading;
    return ClipRect(
      child: Stack(
        fit: StackFit.expand,
        children: <Widget>[
          Positioned(
            key: const ValueKey<String>('departure-map-area'),
            left: 0,
            right: 0,
            top: -overlap,
            bottom: 0,
            child: Semantics(
              label: l10n.mapSemantics,
              container: true,
              child: buildMap(context, params),
            ),
          ),
          Padding(
            key: const ValueKey<String>('departure-visible-area'),
            padding: EdgeInsets.only(bottom: overlap),
            child: const _Crosshair(),
          ),
          Positioned(
            right: FidjuSpacing.md,
            bottom: overlap + FidjuSpacing.md + _attributionHeight,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 220),
              child: Semantics(
                container: true,
                enabled: !reading,
                hint: reading ? l10n.departureReading : null,
                child: Opacity(
                  opacity: reading ? 0.6 : 1,
                  child: FidjuButton(
                    key: const ValueKey<String>('departure-my-position'),
                    label: l10n.departureMyPosition,
                    icon: Icons.my_location,
                    variant: FidjuButtonVariant.secondary,
                    // Pendant la lecture, l'appui ne fait rien (le notifier l'ignore aussi).
                    onPressed: () {
                      if (!reading) unawaited(ref.read(departureProvider.notifier).useMyPosition());
                    },
                  ),
                ),
              ),
            ),
          ),
          Positioned(
            left: FidjuSpacing.sm,
            bottom: overlap + FidjuSpacing.sm,
            child: MapAttribution(onTap: _openCopyright),
          ),
        ],
      ),
    );
  }
}

/// Zone tactile de l'attribution (48 dp, charte section 4).
const double _attributionHeight = 48;

/// Hauteur de la zone tactile de l'attribution, pour les autres cartes de l'app.
const double mapAttributionHeight = _attributionHeight;

/// Viseur fixe : épingle noire dont la pointe est au centre de la carte (charte,
/// section 7), doublée du libellé « Départ ».
class _Crosshair extends StatelessWidget {
  const _Crosshair();

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return IgnorePointer(
      child: Center(
        // Remonte la colonne de la moitié de sa hauteur : la pointe tombe au centre.
        child: FractionalTranslation(
          translation: const Offset(0, -0.5),
          child: Semantics(
            label: l10n.departureCrosshairSemantics,
            excludeSemantics: true,
            child: Column(
              key: const ValueKey<String>('departure-crosshair'),
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: FidjuColors.black,
                    borderRadius: BorderRadius.circular(FidjuRadii.small),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: FidjuSpacing.md,
                      vertical: FidjuSpacing.xs,
                    ),
                    child: Text(
                      l10n.departureSectionLabel,
                      style: text.bodyMedium!.copyWith(
                        color: FidjuColors.white,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                ),
                const Icon(Icons.location_on, size: 48, color: FidjuColors.black),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Attribution OpenStreetMap, toujours visible sur une carte (ADR 0068, décision 3) : un
/// lien de 48 dp au moins vers la page des droits.
class MapAttribution extends StatelessWidget {
  /// Crée l'attribution.
  const MapAttribution({super.key, required this.onTap});

  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Semantics(
      button: true,
      label: l10n.mapAttributionSemantics,
      excludeSemantics: true,
      onTap: onTap,
      child: Material(
        color: const Color(0xE6FFFFFF),
        borderRadius: BorderRadius.circular(FidjuRadii.small),
        child: InkWell(
          key: const ValueKey<String>('map-attribution'),
          borderRadius: BorderRadius.circular(FidjuRadii.small),
          onTap: onTap,
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: _attributionHeight),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.md),
              child: Align(
                alignment: Alignment.centerLeft,
                widthFactor: 1,
                heightFactor: 1,
                child: Text(
                  l10n.mapAttribution,
                  style: text.bodySmall!.copyWith(
                    color: FidjuColors.black,
                    decoration: TextDecoration.underline,
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Ligne du départ, explication avant la demande d'autorisation et messages de
/// repli, à poser dans le volet sous le titre « Où allez-vous ? ».
class DepartureSection extends ConsumerWidget {
  /// Crée la section.
  const DepartureSection({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final DepartureState state = ref.watch(departureProvider);
    final DepartureNotifier notifier = ref.read(departureProvider.notifier);
    final TextTheme text = FidjuTypography.of(context);

    final String lineText = state.phase == LocationPhase.reading
        ? l10n.departureReading
        : switch (state.origin) {
            DepartureOrigin.phone => l10n.departureFromPhone,
            DepartureOrigin.manual => l10n.departureFromMap,
            DepartureOrigin.none => l10n.departureUnset,
          };
    final bool noPosition = switch (state.phase) {
      LocationPhase.denied ||
      LocationPhase.deniedForever ||
      LocationPhase.serviceDisabled ||
      LocationPhase.failed => true,
      _ => false,
    };
    final String? message = switch (state.phase) {
      LocationPhase.denied => l10n.departureDeniedMessage,
      LocationPhase.deniedForever => l10n.departureBlockedMessage,
      LocationPhase.serviceDisabled => l10n.departureServiceOffMessage,
      LocationPhase.failed => l10n.departureFailedMessage,
      _ => null,
    };

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(
          container: true,
          liveRegion: true,
          child: DecoratedBox(
            key: const ValueKey<String>('departure-line'),
            decoration: BoxDecoration(
              color: FidjuColors.white,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
              border: Border.all(color: FidjuColors.gray200, width: 2),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.md),
              child: Row(
                children: <Widget>[
                  Container(
                    width: 40,
                    height: 40,
                    decoration: const BoxDecoration(
                      color: FidjuColors.black,
                      shape: BoxShape.circle,
                    ),
                    child: const ExcludeSemantics(
                      child: Icon(Icons.my_location, color: FidjuColors.white),
                    ),
                  ),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Text(
                          l10n.departureSectionLabel,
                          style: text.bodySmall!.copyWith(color: FidjuColors.gray600),
                        ),
                        Text(lineText, style: text.labelLarge),
                        if (state.origin == DepartureOrigin.phone && state.approximate)
                          Text(
                            l10n.departureApproximate,
                            style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
                          ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
        if (state.phase == LocationPhase.askConsent) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          _ConsentCard(
            onAccept: () => unawaited(notifier.acceptConsent()),
            onDecline: notifier.declineConsent,
          ),
        ] else if (message != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          StatusBanner(message: message, variant: StatusBannerVariant.warning),
          if (state.phase == LocationPhase.deniedForever)
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: FidjuButton(
                label: l10n.departureOpenSettings,
                icon: Icons.settings_outlined,
                variant: FidjuButtonVariant.link,
                onPressed: () => unawaited(notifier.openSettings()),
              ),
            ),
          if (state.phase == LocationPhase.serviceDisabled)
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: FidjuButton(
                label: l10n.departureOpenLocationSettings,
                icon: Icons.settings_outlined,
                variant: FidjuButtonVariant.link,
                onPressed: () => unawaited(notifier.openSettings()),
              ),
            ),
        ],
        if (noPosition && state.departure == null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          FidjuButton(
            key: const ValueKey<String>('departure-confirm'),
            label: l10n.departureConfirmHere,
            icon: Icons.check,
            onPressed: notifier.confirmMapCenter,
          ),
        ],
      ],
    );
  }
}

class _ConsentCard extends StatelessWidget {
  const _ConsentCard({required this.onAccept, required this.onDecline});

  final VoidCallback onAccept;
  final VoidCallback onDecline;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return DecoratedBox(
      key: const ValueKey<String>('departure-consent'),
      decoration: BoxDecoration(
        color: FidjuColors.yellowLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.yellow, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Semantics(header: true, child: Text(l10n.departureConsentTitle, style: text.labelLarge)),
            const SizedBox(height: FidjuSpacing.sm),
            Text(l10n.departureConsentBody, style: text.bodyMedium),
            const SizedBox(height: FidjuSpacing.lg),
            FidjuButton(
              key: const ValueKey<String>('departure-consent-accept'),
              label: l10n.departureConsentAccept,
              icon: Icons.my_location,
              onPressed: onAccept,
            ),
            const SizedBox(height: FidjuSpacing.sm),
            FidjuButton(
              key: const ValueKey<String>('departure-consent-decline'),
              label: l10n.departureConsentDecline,
              variant: FidjuButtonVariant.link,
              onPressed: onDecline,
            ),
          ],
        ),
      ),
    );
  }
}
