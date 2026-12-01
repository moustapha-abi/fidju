import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../order/order_controller.dart';
import '../order/order_models.dart';
import '../price/price_providers.dart';
import '../price/xof_format.dart';

/// Suivi de la course, troisième écran du parcours, dans son premier état :
/// « Recherche d'un chauffeur… » (maquette `p_recherche` du prototype, statut
/// `RECHERCHE`). La course vient d'être commandée ; elle est proposée au tricycle
/// le plus proche.
///
/// Le suivi en direct (chauffeur, étapes, carte) vient avec L1-RID-04, et
/// l'annulation de la demande avec sa propre story : aucun bouton ne les
/// promet d'ici là.
class SearchingScreen extends ConsumerWidget {
  /// Crée l'écran.
  const SearchingScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final PlacedRide? ride = ref.watch(orderProvider.select((OrderState s) => s.ride));

    return Scaffold(
      backgroundColor: FidjuColors.gray50,
      body: SafeArea(
        child: Column(
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Align(
                alignment: AlignmentDirectional.centerStart,
                child: FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
              ),
            ),
            const Spacer(),
            DecoratedBox(
              key: const ValueKey<String>('tracking-panel'),
              decoration: const BoxDecoration(
                color: FidjuColors.white,
                borderRadius: BorderRadius.vertical(
                  top: Radius.circular(FidjuRadii.bottomSheet),
                ),
                border: Border(top: BorderSide(color: FidjuColors.gray200, width: 2)),
              ),
              child: Padding(
                padding: const EdgeInsets.all(FidjuSpacing.xl),
                child: ride == null
                    ? _NoRide(text: text)
                    : _Searching(ride: ride, text: text),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _NoRide extends StatelessWidget {
  const _NoRide({required this.text});

  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        StatusBanner(message: l10n.trackingNoRide, variant: StatusBannerVariant.warning),
        const SizedBox(height: FidjuSpacing.lg),
        FidjuButton(
          label: l10n.trackingBackHome,
          icon: Icons.home_outlined,
          onPressed: () => GoRouter.maybeOf(context)?.go('/'),
        ),
      ],
    );
  }
}

class _Searching extends StatelessWidget {
  const _Searching({required this.ride, required this.text});

  final PlacedRide ride;
  final TextTheme text;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String method = switch (ride.paymentMethod) {
      PassengerPaymentMethod.wave => l10n.pricePaymentWave,
      PassengerPaymentMethod.cash => l10n.pricePaymentCash,
    };
    final String summary = l10n.trackingSummary(
      formatXofNumber(ride.amountDueXof),
      method,
    );
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Semantics(
          liveRegion: true,
          child: Row(
            children: <Widget>[
              // Disque noir : garde l'anneau jaune identifiable (contraste > 3).
              ExcludeSemantics(
                child: Container(
                  padding: const EdgeInsets.all(FidjuSpacing.sm),
                  decoration: const BoxDecoration(
                    color: FidjuColors.black,
                    shape: BoxShape.circle,
                  ),
                  child: const SizedBox.square(
                    dimension: 44,
                    child: CircularProgressIndicator(
                      color: FidjuColors.yellow,
                      backgroundColor: FidjuColors.black,
                      strokeWidth: 4,
                    ),
                  ),
                ),
              ),
              const SizedBox(width: FidjuSpacing.lg),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(l10n.trackingSearchingTitle, style: text.titleLarge),
                    const SizedBox(height: FidjuSpacing.xs),
                    Text(l10n.trackingSearchingText, style: text.bodyLarge),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Semantics(
          container: true,
          label: l10n.trackingSummaryLabel,
          child: DecoratedBox(
            key: const ValueKey<String>('tracking-summary'),
            decoration: BoxDecoration(
              color: FidjuColors.gray50,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.md),
              child: Row(
                children: <Widget>[
                  const ExcludeSemantics(child: Icon(Icons.flag_outlined)),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Text(ride.destinationName, style: text.labelLarge),
                        Text(summary, style: text.bodyMedium),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }
}
