import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';

/// Gabarit des écrans de service (maquette du chauffeur en portrait) : bandeau
/// noir avec le logo et le véhicule, puis panneau à coins supérieurs arrondis qui
/// porte le contenu défilant et, collées en bas, les actions.
///
/// Part maximale de la hauteur du panneau réservée au bloc d'actions.
const double _actionsMaxShare = 0.55;

/// Le contenu défile (texte agrandi, petit écran) ; les actions restent visibles.
class ServiceScaffold extends StatelessWidget {
  const ServiceScaffold({
    super.key,
    this.vehicleTitle,
    this.vehicleSubtitle,
    required this.body,
    this.actions = const <Widget>[],
    this.banner,
    this.dark = false,
    this.scrollHint = false,
    this.tightBody = false,
  });

  /// Ligne forte de l'en-tête, par exemple « Tricycle 02 ». `null` quand le
  /// véhicule n'est pas lu : le côté droit reste vide, la hauteur ne change pas.
  final String? vehicleTitle;

  /// Ligne secondaire de l'en-tête, par exemple l'immatriculation.
  final String? vehicleSubtitle;

  final Widget body;

  /// Boutons et raison, empilés en bas du panneau.
  final List<Widget> actions;

  /// Bandeau posé entre l'en-tête et le panneau (hors réseau).
  final Widget? banner;

  /// Panneau noir au lieu de blanc (écran « Disponible »).
  final bool dark;

  /// Indice visible quand le corps défile encore vers le bas : dégradé de 24 dp et
  /// chevron au pied du corps (texte agrandi). Sans effet quand tout tient à l'écran.
  final bool scrollHint;

  /// Marge haute du corps réduite, pour que tout tienne sans défiler (avis d'un signalement
  /// resté sans suite sur « Disponible »).
  final bool tightBody;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Scaffold(
      backgroundColor: FidjuColors.black,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          SafeArea(
            bottom: false,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(
                FidjuSpacing.lg,
                FidjuSpacing.md,
                FidjuSpacing.lg,
                FidjuSpacing.lg,
              ),
              child: Row(
                children: <Widget>[
                  FidjuLogo(semanticLabel: l10n.logoLabel, width: 120),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: vehicleTitle == null
                        ? const SizedBox.shrink()
                        : Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: <Widget>[
                        // Une ligne qui rétrécit plutôt que de passer à la ligne : l'en-tête
                        // garde la même hauteur sur tous les écrans.
                        FittedBox(
                          fit: BoxFit.scaleDown,
                          alignment: Alignment.centerRight,
                          child: Text(
                            vehicleTitle!,
                            softWrap: false,
                            textAlign: TextAlign.end,
                            style: text.titleLarge!.copyWith(color: FidjuColors.white),
                          ),
                        ),
                        if (vehicleSubtitle != null)
                          Text(
                            vehicleSubtitle!,
                            textAlign: TextAlign.end,
                            style: text.bodyMedium!.copyWith(color: FidjuColors.gray200),
                          ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
          if (banner != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(
                FidjuSpacing.lg,
                0,
                FidjuSpacing.lg,
                FidjuSpacing.lg,
              ),
              child: banner,
            ),
          Expanded(
            child: DecoratedBox(
              decoration: BoxDecoration(
                color: dark ? FidjuColors.black : FidjuColors.white,
                borderRadius: const BorderRadius.vertical(
                  top: Radius.circular(FidjuRadii.dialog),
                ),
              ),
              child: SafeArea(
                top: false,
                child: LayoutBuilder(
                  builder: (BuildContext context, BoxConstraints constraints) {
                    // Les actions ne prennent jamais plus d'une part du panneau : au-delà
                    // (texte à 200 %, petit écran) elles défilent à leur tour, et le
                    // corps garde de quoi défiler au-dessus d'elles sans être recouvert.
                    final double actionsMaxHeight = constraints.maxHeight * _actionsMaxShare;
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: <Widget>[
                        Expanded(
                          child: HintedScroll(
                            hint: scrollHint,
                            background: dark ? FidjuColors.black : FidjuColors.white,
                            padding: EdgeInsets.fromLTRB(
                              FidjuSpacing.lg,
                              tightBody ? FidjuSpacing.md : FidjuSpacing.xl,
                              FidjuSpacing.lg,
                              FidjuSpacing.sm,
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
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Corps défilant, avec un indice optionnel « il y a la suite » au pied : dégradé de
/// 24 dp et chevron, visibles seulement tant qu'il reste du contenu sous le bord.
class HintedScroll extends StatefulWidget {
  const HintedScroll({
    super.key,
    required this.hint,
    required this.background,
    required this.padding,
    required this.child,
  });

  final bool hint;
  final Color background;
  final EdgeInsets padding;
  final Widget child;

  @override
  State<HintedScroll> createState() => HintedScrollState();
}

class HintedScrollState extends State<HintedScroll> {
  final ScrollController _controller = ScrollController();
  bool _more = false;

  @override
  void initState() {
    super.initState();
    _controller.addListener(_update);
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _update() {
    if (!mounted || !_controller.hasClients) return;
    final ScrollPosition position = _controller.position;
    final bool more = position.pixels < position.maxScrollExtent - 1;
    if (more != _more) setState(() => _more = more);
  }

  @override
  Widget build(BuildContext context) {
    final Widget scroll = NotificationListener<ScrollMetricsNotification>(
      onNotification: (ScrollMetricsNotification _) {
        // Les dimensions changent (texte agrandi, contenu qui évolue) : relire après la mise en page.
        WidgetsBinding.instance.addPostFrameCallback((Duration _) => _update());
        return false;
      },
      child: SingleChildScrollView(
        controller: _controller,
        padding: widget.padding,
        child: widget.child,
      ),
    );
    if (!widget.hint) return scroll;
    return Stack(
      // Le corps garde les contraintes reçues : plein panneau (contraintes serrées) ou à sa
      // hauteur de contenu (contraintes souples), l'indice se pose au pied dans les deux cas.
      fit: StackFit.passthrough,
      children: <Widget>[
        scroll,
        if (_more)
          Positioned(
            left: 0,
            right: 0,
            bottom: 0,
            height: 24,
            child: IgnorePointer(
              child: ExcludeSemantics(
                child: DecoratedBox(
                  key: const ValueKey<String>('scroll-hint'),
                  decoration: BoxDecoration(
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: <Color>[widget.background.withAlpha(0), widget.background],
                    ),
                  ),
                  child: Align(
                    alignment: Alignment.bottomCenter,
                    child: Icon(
                      Icons.keyboard_arrow_down,
                      size: 24,
                      color: widget.background == FidjuColors.black
                          ? FidjuColors.white
                          : FidjuColors.black,
                    ),
                  ),
                ),
              ),
            ),
          ),
      ],
    );
  }
}
