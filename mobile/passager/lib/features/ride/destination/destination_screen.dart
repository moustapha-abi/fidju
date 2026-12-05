import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../departure/departure_panel.dart';
import '../departure/departure_state.dart';
import '../price/price_route.dart';
import 'destination_providers.dart';
import 'landmark.dart';
import 'landmark_search.dart';

/// Adresse de l'écran. Accessible sans session : la connexion n'est demandée
/// qu'à « Commander » (ADR 0061, décision 3).
const String destinationRoutePath = '/destination';

/// Écran « Où allez-vous ? » : le passager choisit sa destination parmi les
/// repères de la liste validée, par une recherche locale (ni adresse postale,
/// ni service tiers). Le choix est publié par [destinationSelectionProvider].
///
/// Premier écran du parcours (destination, prix et paiement, suivi) : la carte du
/// départ est en haut, le volet « Où allez-vous ? » dessous, comme l'accueil de
/// la maquette. Le départ (position du téléphone, ou point placé sous le viseur)
/// est publié par [departureProvider] pour l'écran du prix.
class DestinationScreen extends ConsumerStatefulWidget {
  /// Crée l'écran.
  const DestinationScreen({super.key});

  @override
  ConsumerState<DestinationScreen> createState() => _DestinationScreenState();
}

class _DestinationScreenState extends ConsumerState<DestinationScreen>
    with WidgetsBindingObserver {
  final TextEditingController _controller = TextEditingController();
  String _query = '';

  // Vrai quand le passager a touché un repère sans avoir de départ : un message
  // lui dit de choisir son départ d'abord. Il disparaît dès qu'un départ existe.
  bool _needsDeparture = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    // Le catalogue survit à l'écran : sa fraîcheur est réévaluée à chaque ouverture.
    Future<void>.microtask(_revalidate);
    // Position du téléphone : lue si l'autorisation est déjà accordée, sinon expliquée d'abord.
    Future<void>.microtask(_startDeparture);
  }

  void _startDeparture() {
    if (mounted) unawaited(ref.read(departureProvider.notifier).start());
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _revalidate();
  }

  void _revalidate() {
    if (mounted) unawaited(ref.read(landmarkCatalogProvider.notifier).revalidate());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _controller.dispose();
    super.dispose();
  }

  void _choose(Landmark landmark) {
    FocusScope.of(context).unfocus();
    ref.read(destinationSelectionProvider.notifier).select(landmark);
    final GoRouter? router = GoRouter.maybeOf(context);
    if (router == null) {
      // Écran hors du routeur de l'app : il rend le choix à l'écran qui l'a ouvert.
      if (Navigator.canPop(context)) Navigator.pop(context, DestinationSelection.fromLandmark(landmark));
      return;
    }
    // Le prix se calcule du départ à l'arrivée : sans départ, l'écran suivant n'a rien à estimer.
    if (ref.read(departurePointProvider) == null) {
      setState(() => _needsDeparture = true);
      return;
    }
    router.push(priceRoutePath);
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final AsyncValue<LandmarkCatalog> catalog = ref.watch(landmarkCatalogProvider);
    final String? selectedId = ref.watch(destinationSelectionProvider)?.id;
    final bool showNeedsDeparture = _needsDeparture && ref.watch(departurePointProvider) == null;
    final TextTheme text = FidjuTypography.of(context);

    final List<Widget> header = <Widget>[
      if (Navigator.canPop(context))
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: FidjuButton(
            label: l10n.destinationBack,
            icon: Icons.arrow_back,
            variant: FidjuButtonVariant.link,
            onPressed: () => Navigator.pop(context),
          ),
        ),
      Semantics(
        header: true,
        child: Text(l10n.destinationTitle, style: text.headlineLarge),
      ),
      const SizedBox(height: FidjuSpacing.md),
      const DepartureSection(),
      const SizedBox(height: FidjuSpacing.lg),
      if (showNeedsDeparture) ...<Widget>[
        StatusBanner(message: l10n.destinationNeedsDeparture, variant: StatusBannerVariant.warning),
        const SizedBox(height: FidjuSpacing.lg),
      ],
    ];

    final List<Widget> body = catalog.when(
      loading: () => <Widget>[
        ...header,
        const SizedBox(height: FidjuSpacing.xxxl),
        Center(child: LoadingState(message: l10n.destinationLoading)),
      ],
      error: (Object error, StackTrace stackTrace) => <Widget>[
        ...header,
        StatusBanner(message: l10n.destinationLoadError, variant: StatusBannerVariant.error),
        const SizedBox(height: FidjuSpacing.lg),
        FidjuButton(
          label: l10n.destinationRetry,
          icon: Icons.refresh,
          onPressed: () => ref.read(landmarkCatalogProvider.notifier).retry(),
        ),
      ],
      data: (LandmarkCatalog data) {
        final List<Landmark> results = searchLandmarks(data.items, _query);
        return <Widget>[
          ...header,
          if (data.offline) ...<Widget>[
            OfflineBanner(message: l10n.destinationOfflineBanner),
            const SizedBox(height: FidjuSpacing.lg),
          ],
          FidjuTextField(
            key: const ValueKey<String>('destination-field'),
            label: l10n.destinationFieldLabel,
            hintText: l10n.destinationFieldHint,
            icon: Icons.search,
            controller: _controller,
            textInputAction: TextInputAction.search,
            onChanged: (String value) => setState(() => _query = value),
          ),
          const SizedBox(height: FidjuSpacing.lg),
          if (results.isEmpty)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xl),
              child: Semantics(
                liveRegion: true,
                child: Column(
                  children: <Widget>[
                    Text(
                      l10n.destinationNoMatch,
                      textAlign: TextAlign.center,
                      style: text.bodyLarge,
                    ),
                    const SizedBox(height: FidjuSpacing.sm),
                    Text(
                      l10n.destinationNoMatchHint,
                      textAlign: TextAlign.center,
                      style: text.bodyMedium,
                    ),
                  ],
                ),
              ),
            )
          else
            for (final Landmark landmark in results)
              _LandmarkTile(
                key: ValueKey<String>(landmark.id),
                landmark: landmark,
                selected: landmark.id == selectedId,
                onTap: () => _choose(landmark),
              ),
        ];
      },
    );
    // Clavier ouvert : la carte se met de côté (elle reste en mémoire) pour laisser la place aux résultats.
    final bool keyboardOpen = MediaQuery.viewInsetsOf(context).bottom > 0;
    return Scaffold(
      body: SafeArea(
        child: LayoutBuilder(
          builder: (BuildContext context, BoxConstraints constraints) {
            final double mapHeight = (constraints.maxHeight * 0.42).clamp(200.0, 320.0).toDouble();
            final double overlap = FidjuRadii.bottomSheet;
            // Clavier ouvert : le volet monte en haut, la carte reste en mémoire sans être vue.
            final double sheetTop = keyboardOpen ? 0 : mapHeight;
            return Stack(
              children: <Widget>[
                Positioned(
                  left: 0,
                  right: 0,
                  top: 0,
                  height: mapHeight + overlap,
                  child: Offstage(
                    offstage: keyboardOpen,
                    child: DepartureMapPanel(bottomOverlap: overlap),
                  ),
                ),
                Positioned(
                  left: 0,
                  right: 0,
                  top: sheetTop,
                  bottom: 0,
                  child: DecoratedBox(
                    key: const ValueKey<String>('destination-sheet'),
                    decoration: const BoxDecoration(
                      color: FidjuColors.white,
                      borderRadius: BorderRadius.vertical(
                        top: Radius.circular(FidjuRadii.bottomSheet),
                      ),
                      boxShadow: <BoxShadow>[
                        BoxShadow(color: Color(0x26141414), blurRadius: 12, offset: Offset(0, -2)),
                      ],
                    ),
                    child: ClipRRect(
                      borderRadius: const BorderRadius.vertical(
                        top: Radius.circular(FidjuRadii.bottomSheet),
                      ),
                      child: ListView(
                        key: const ValueKey<String>('destination-list'),
                        padding: const EdgeInsets.all(FidjuSpacing.lg),
                        keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
                        children: body,
                      ),
                    ),
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

class _LandmarkTile extends StatelessWidget {
  const _LandmarkTile({
    super.key,
    required this.landmark,
    required this.selected,
    required this.onTap,
  });

  final Landmark landmark;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final String? neighborhood = landmark.neighborhood;
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
      child: Semantics(
        button: true,
        selected: selected,
        label: neighborhood == null
            ? landmark.name
            : l10n.destinationLandmarkLabel(landmark.name, neighborhood),
        excludeSemantics: true,
        onTap: onTap,
        child: Material(
          color: selected ? FidjuColors.yellowLight : FidjuColors.white,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            side: BorderSide(
              color: selected ? FidjuColors.yellow : FidjuColors.gray200,
              width: 2,
            ),
          ),
          child: InkWell(
            customBorder: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            onTap: onTap,
            child: ConstrainedBox(
              constraints: const BoxConstraints(minHeight: 56),
              child: Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: FidjuSpacing.md,
                  vertical: FidjuSpacing.sm,
                ),
                child: Row(
                  children: <Widget>[
                    // Pictogramme générique : le contrat n'a pas de catégorie de repère.
                    Container(
                      width: 40,
                      height: 40,
                      decoration: const BoxDecoration(
                        color: FidjuColors.yellow,
                        shape: BoxShape.circle,
                      ),
                      child: const Icon(Icons.place_outlined, color: FidjuColors.black),
                    ),
                    const SizedBox(width: FidjuSpacing.md),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: <Widget>[
                          Text(
                            landmark.name,
                            style: text.labelLarge,
                          ),
                          if (neighborhood != null)
                            Text(
                              neighborhood,
                              style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
                            ),
                        ],
                      ),
                    ),
                    if (selected)
                      const Icon(Icons.check_circle, color: FidjuColors.green),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
