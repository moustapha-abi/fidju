import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../service/widgets/service_scaffold.dart' show HintedScroll;

/// Part maximale de la hauteur disponible réservée au bloc d'actions.
const double _actionsMaxShare = 0.5;

/// Part maximale de la hauteur de l'écran réservée au bandeau du haut : au-delà
/// (texte à 200 %), il défile, pour ne jamais pousser le panneau hors de l'écran.
const double _bannerMaxShare = 0.40;

/// Gabarit des écrans de course (maquette du chauffeur en portrait) : le haut de
/// l'écran porte le logo et, quand le réseau manque, le bandeau « Hors réseau » ;
/// le panneau noir à coins supérieurs arrondis est collé en bas, avec le contenu
/// défilant puis les actions.
///
/// Avec [map] (« Vers le passager », L1-RID-04), le texte passe avant la carte : le
/// panneau prend sa hauteur entière, la carte n'a que la place restante au-dessus, et le
/// bandeau se pose sur elle. Sans [map], cette place reste noire.
class RideScaffold extends StatelessWidget {
  const RideScaffold({
    super.key,
    required this.body,
    this.actions = const <Widget>[],
    this.banner,
    this.map,
    this.scrollHint = false,
    this.scrollAll = false,
  });

  final Widget body;

  /// Boutons, empilés en bas du panneau.
  final List<Widget> actions;

  /// Bandeau posé sous le logo (hors réseau).
  final Widget? banner;

  /// Carte de l'écran, posée dans la place que le panneau laisse, sous le bandeau. Ses
  /// contraintes disent la place : `maxHeight` toute la place au-dessus du panneau,
  /// `minHeight` la part du haut couverte par le bandeau (0 sans bandeau). La carte décide
  /// seule si ce qui reste suffit à la montrer. Ignorée avec [scrollAll] (écrans de saisie).
  final Widget? map;

  /// Indice « il y a la suite » au pied du corps tant qu'il reste du contenu à faire défiler
  /// (charte : indice de défilement).
  final bool scrollHint;

  /// Tout l'écran défile d'un bloc (logo, bandeau, corps et boutons) au lieu de garder les
  /// boutons fixés en bas : pour un écran de saisie dont le champ doit rester visible quand la
  /// place manque (texte agrandi, clavier ouvert). Sans effet de défilement quand tout tient.
  final bool scrollAll;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    if (scrollAll) {
      return Scaffold(
        backgroundColor: FidjuColors.black,
        body: SafeArea(
          child: HintedScroll(
            hint: scrollHint,
            background: FidjuColors.black,
            padding: const EdgeInsets.fromLTRB(
              FidjuSpacing.lg,
              FidjuSpacing.md,
              FidjuSpacing.lg,
              FidjuSpacing.lg,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: FidjuLogo(semanticLabel: l10n.logoLabel, width: 120),
                ),
                const SizedBox(height: FidjuSpacing.md),
                ?banner,
                if (banner != null) const SizedBox(height: FidjuSpacing.md),
                body,
                for (final Widget action in actions) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.sm),
                  action,
                ],
              ],
            ),
          ),
        ),
      );
    }
    final Widget header = SafeArea(
      bottom: false,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(
          FidjuSpacing.lg,
          FidjuSpacing.md,
          FidjuSpacing.lg,
          FidjuSpacing.lg,
        ),
        child: Align(
          alignment: AlignmentDirectional.centerStart,
          child: FidjuLogo(semanticLabel: l10n.logoLabel, width: 120),
        ),
      ),
    );
    final Widget panel = SafeArea(
      top: false,
      child: LayoutBuilder(
        builder: (BuildContext context, BoxConstraints constraints) {
          // Les actions ne prennent jamais plus d'une part de l'espace : au-delà
          // (texte agrandi, petit écran) elles défilent à leur tour, et le corps
          // garde de quoi défiler au-dessus d'elles sans être recouvert.
          final double actionsMaxHeight = constraints.maxHeight * _actionsMaxShare;
          return Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Flexible(
                child: HintedScroll(
                  hint: scrollHint,
                  background: FidjuColors.black,
                  padding: EdgeInsets.fromLTRB(
                    FidjuSpacing.lg,
                    FidjuSpacing.xl,
                    FidjuSpacing.lg,
                    // Sans action sous lui, le corps garde une marge basse franche.
                    actions.isEmpty ? FidjuSpacing.xl : FidjuSpacing.sm,
                  ),
                  child: body,
                ),
              ),
              if (actions.isNotEmpty)
                ConstrainedBox(
                  constraints: BoxConstraints(maxHeight: actionsMaxHeight),
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.fromLTRB(
                      FidjuSpacing.lg,
                      FidjuSpacing.sm,
                      FidjuSpacing.lg,
                      FidjuSpacing.lg,
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: <Widget>[
                        for (int i = 0; i < actions.length; i++) ...<Widget>[
                          if (i > 0) const SizedBox(height: FidjuSpacing.sm),
                          actions[i],
                        ],
                      ],
                    ),
                  ),
                ),
            ],
          );
        },
      ),
    );
    final Widget? map = this.map;
    if (map != null) {
      return Scaffold(
        backgroundColor: FidjuColors.black,
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            header,
            Expanded(
              child: CustomMultiChildLayout(
                delegate: _MapAreaLayout(
                  bannerMaxHeight: MediaQuery.sizeOf(context).height * _bannerMaxShare,
                ),
                // Ordre de dessin : le bandeau par-dessus la carte.
                children: <Widget>[
                  LayoutId(id: _Area.map, child: map),
                  LayoutId(id: _Area.panel, child: panel),
                  if (banner != null)
                    LayoutId(id: _Area.banner, child: SingleChildScrollView(child: banner)),
                ],
              ),
            ),
          ],
        ),
      );
    }
    return Scaffold(
      backgroundColor: FidjuColors.black,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          header,
          if (banner != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(FidjuSpacing.lg, 0, FidjuSpacing.lg, FidjuSpacing.lg),
              child: ConstrainedBox(
                constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * _bannerMaxShare),
                child: SingleChildScrollView(child: banner),
              ),
            ),
          Expanded(
            child: Align(
              alignment: Alignment.bottomCenter,
              child: DecoratedBox(
                decoration: const BoxDecoration(
                  color: FidjuColors.black,
                  borderRadius: BorderRadius.vertical(top: Radius.circular(FidjuRadii.dialog)),
                ),
                child: panel,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

enum _Area { map, panel, banner }

/// Zone sous le logo quand l'écran a une carte : le bandeau, puis le panneau collé en bas à
/// sa hauteur de contenu (mêmes contraintes que sans carte), et la carte dans ce qui reste.
class _MapAreaLayout extends MultiChildLayoutDelegate {
  _MapAreaLayout({required this.bannerMaxHeight});

  final double bannerMaxHeight;

  @override
  void performLayout(Size size) {
    // Place réservée en haut : le bandeau et ses deux marges.
    double reserved = 0;
    if (hasChild(_Area.banner)) {
      final Size banner = layoutChild(
        _Area.banner,
        BoxConstraints.tightFor(width: math.max(0, size.width - 2 * FidjuSpacing.lg)).copyWith(
          minHeight: 0,
          maxHeight: math.min(bannerMaxHeight, size.height),
        ),
      );
      positionChild(_Area.banner, const Offset(FidjuSpacing.lg, FidjuSpacing.sm));
      reserved = banner.height + 2 * FidjuSpacing.sm;
    }
    final Size panel = layoutChild(
      _Area.panel,
      BoxConstraints.tightFor(width: size.width).copyWith(
        minHeight: 0,
        maxHeight: math.max(0, size.height - reserved),
      ),
    );
    positionChild(_Area.panel, Offset(0, size.height - panel.height));
    final double room = math.max(0, size.height - panel.height);
    layoutChild(
      _Area.map,
      BoxConstraints.tightFor(width: size.width).copyWith(
        // Part couverte par le bandeau et sa marge haute.
        minHeight: math.min(room, math.max(0, reserved - FidjuSpacing.sm)),
        maxHeight: room,
      ),
    );
    positionChild(_Area.map, Offset.zero);
  }

  @override
  bool shouldRelayout(_MapAreaLayout oldDelegate) => oldDelegate.bannerMaxHeight != bannerMaxHeight;
}
