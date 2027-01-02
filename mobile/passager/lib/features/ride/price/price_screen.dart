import 'dart:async';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../departure/departure_state.dart';
import '../destination/destination_providers.dart';
import '../destination/destination_screen.dart';
import '../destination/landmark.dart';
import '../order/order_bar.dart';
import '../order/order_controller.dart';
import '../order/order_models.dart';
import 'price_estimate.dart';
import 'price_providers.dart';
import 'promo_controller.dart';
import 'promo_section.dart';
import 'xof_format.dart';

/// Écran « Prix et paiement », deuxième du parcours (destination, prix et
/// paiement, suivi).
///
/// Il montre le trajet, le prix estimé par le cœur (francs CFA entiers) et le
/// choix du mode de paiement, qui est une intention : rien n'est débité
/// (ADR 0009). « Commander le tricycle » envoie la commande
/// (`createPassengerRide`, voir `OrderController`) : la connexion n'est
/// demandée qu'à ce moment-là (ADR 0061, décision 3), la commande part d'elle-même
/// au retour, puis l'écran passe au suivi.
class PriceScreen extends ConsumerWidget {
  /// Crée l'écran.
  const PriceScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final PriceRequest? request = ref.watch(priceRequestProvider);
    final PassengerPaymentMethod? payment = ref.watch(paymentChoiceProvider);
    final PromoState promo = ref.watch(promoProvider);
    _followSession(context, ref, promo);
    bool priceShown = false;

    final List<Widget> content = <Widget>[
      Align(
        alignment: AlignmentDirectional.centerStart,
        // Largeur du contenu seulement : le bouton se cale à gauche au lieu de remplir la ligne.
        child: IntrinsicWidth(
          child: FidjuButton(
            label: l10n.destinationBack,
            icon: Icons.arrow_back,
            variant: FidjuButtonVariant.link,
            onPressed: () => _backToDestination(context),
          ),
        ),
      ),
      Semantics(
        header: true,
        child: Text(l10n.priceTitle, style: text.headlineLarge),
      ),
      const SizedBox(height: FidjuSpacing.lg),
    ];
    String? orderReason;

    if (request == null) {
      content.addAll(<Widget>[
        StatusBanner(message: l10n.priceIncompleteMessage, variant: StatusBannerVariant.warning),
        const SizedBox(height: FidjuSpacing.lg),
        FidjuButton(
          label: l10n.priceChooseDestination,
          icon: Icons.place_outlined,
          onPressed: () => _backToDestination(context),
        ),
      ]);
    } else {
      content.addAll(<Widget>[const _TripSummary(), const SizedBox(height: FidjuSpacing.lg)]);
      final AsyncValue<PriceEstimate> estimate = ref.watch(priceEstimateProvider);
      content.addAll(
        estimate.when(
          loading: () {
            orderReason = l10n.priceOrderNeedsPrice;
            return <Widget>[
              const SizedBox(height: FidjuSpacing.lg),
              Center(child: LoadingState(message: l10n.priceLoading)),
            ];
          },
          error: (Object error, StackTrace stackTrace) {
            orderReason = l10n.priceOrderNeedsPrice;
            final PriceFailure failure = error is PriceFailure
                ? error
                : const PriceFailure(PriceFailureKind.failed);
            return <Widget>[
              _FailureView(
                failure: failure,
                onRetry: () => ref.read(priceEstimateProvider.notifier).retry(),
                onChangeDestination: () => _backToDestination(context),
              ),
            ];
          },
          data: (PriceEstimate data) {
            priceShown = true;
            orderReason = payment == null ? l10n.priceOrderNeedsPayment : null;
            return <Widget>[
              // Code appliqué : l'encart montre les montants de l'estimation qui le porte.
              _OfferCard(estimate: promo.applied ?? data),
              const SizedBox(height: FidjuSpacing.md),
              const PromoSection(),
              const SizedBox(height: FidjuSpacing.xxl),
              _PaymentChoice(
                selected: payment,
                onChoose: (PassengerPaymentMethod method) {
                  ref.read(paymentChoiceProvider.notifier).choose(method);
                  // Un autre mode, c'est une autre commande : l'échec affiché ne la concerne plus.
                  ref.read(orderProvider.notifier).clearFailure();
                },
              ),
            ];
          },
        ),
      );
    }

    final PriceEstimate? discounted = priceShown ? promo.applied : null;
    final Widget? bar = request == null
        ? null
        : DecoratedBox(
            key: const ValueKey<String>('price-order-bar'),
            decoration: const BoxDecoration(
              color: FidjuColors.white,
              border: Border(top: BorderSide(color: FidjuColors.gray200, width: 2)),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  if (discounted != null) ...<Widget>[
                    PromoDueRecap(estimate: discounted),
                    const SizedBox(height: FidjuSpacing.md),
                  ],
                  // Pas de commande pendant la vérification : le montant peut changer.
                  if (promo.verifying)
                    _OrderButton(label: l10n.priceOrder, reason: null)
                  else if (orderReason == null)
                    OrderBar(onChangeDestination: () => _backToDestination(context))
                  else
                    _OrderButton(label: l10n.priceOrder, reason: orderReason),
                ],
              ),
            ),
          );
    // Grand texte avec un code (maquette, proposition 74) : le pied défile avec
    // le contenu au lieu de prendre toute la hauteur.
    final bool barScrolls =
        MediaQuery.textScalerOf(context).scale(10) >= 13 &&
        (discounted != null ||
            ref.watch(
              orderProvider.select(
                (OrderState s) =>
                    s.failure == OrderFailureKind.promoRefused ||
                    s.failure == OrderFailureKind.promoTooManyAttempts,
              ),
            ));

    final Widget scaffold = Scaffold(
      body: SafeArea(
        child: Column(
          children: <Widget>[
            Expanded(
              child: ListView(
                key: const ValueKey<String>('price-list'),
                padding: const EdgeInsets.all(FidjuSpacing.lg),
                children: <Widget>[
                  ...content,
                  if (bar != null && barScrolls) bar,
                ],
              ),
            ),
            if (bar != null && !barScrolls) bar,
          ],
        ),
      ),
    );
    return OrderFlowListener(child: scaffold);
  }
}

/// Réagit à la session quand un code l'attend (vérification après la connexion)
/// ou quand un code est appliqué (autre compte : la réduction est retirée).
void _followSession(BuildContext context, WidgetRef ref, PromoState promo) {
  if (!promo.awaitingLogin && promo.owner == null) return;
  final SessionState? session = ref.watch(sessionControllerProvider).value;
  final bool act = promo.awaitingLogin
      ? session is SessionSignedIn
      : session is SessionSignedOut ||
            (session is SessionSignedIn && session.userId != promo.owner);
  if (!act) return;
  WidgetsBinding.instance.addPostFrameCallback((_) {
    if (context.mounted) unawaited(ref.read(promoProvider.notifier).onSession());
  });
}

/// Retour à l'écran de la destination : dépile l'écran, ou y va directement
/// quand il a été ouvert sans écran derrière lui.
void _backToDestination(BuildContext context) {
  final NavigatorState navigator = Navigator.of(context);
  if (navigator.canPop()) {
    navigator.pop();
    return;
  }
  GoRouter.maybeOf(context)?.go(destinationRoutePath);
}

/// Départ et arrivée du trajet.
class _TripSummary extends ConsumerWidget {
  const _TripSummary();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final DepartureOrigin origin = ref.watch(
      departureProvider.select((DepartureState s) => s.origin),
    );
    final DestinationSelection? destination = ref.watch(destinationSelectionProvider);
    final String departure = switch (origin) {
      DepartureOrigin.phone => l10n.departureFromPhone,
      DepartureOrigin.manual => l10n.departureFromMap,
      DepartureOrigin.none => l10n.departureUnset,
    };
    return DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.white,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.gray200, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
        child: Column(
          children: <Widget>[
            _TripRow(
              key: const ValueKey<String>('price-departure'),
              icon: Icons.my_location_outlined,
              label: l10n.departureSectionLabel,
              value: departure,
            ),
            const SizedBox(height: FidjuSpacing.sm),
            _TripRow(
              key: const ValueKey<String>('price-arrival'),
              icon: Icons.place_outlined,
              label: l10n.priceArrivalLabel,
              value: destination?.name ?? '',
            ),
          ],
        ),
      ),
    );
  }
}

class _TripRow extends StatelessWidget {
  const _TripRow({super.key, required this.icon, required this.label, required this.value});

  final IconData icon;
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return ConstrainedBox(
      constraints: const BoxConstraints(minHeight: 48),
      child: Row(
        children: <Widget>[
          ExcludeSemantics(
            child: Container(
              width: 40,
              height: 40,
              decoration: const BoxDecoration(color: FidjuColors.yellow, shape: BoxShape.circle),
              child: Icon(icon, color: FidjuColors.black),
            ),
          ),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Text(label, style: text.bodyMedium!.copyWith(color: FidjuColors.gray600)),
                Text(value, style: text.labelLarge),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// Encart du prix (charte, section « Cartes et encarts » : fond jaune clair,
/// contour jaune, montant en gros). Le montant dû est celui du cœur.
class _OfferCard extends StatelessWidget {
  const _OfferCard({required this.estimate});

  final PriceEstimate estimate;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return DecoratedBox(
      key: const ValueKey<String>('price-offer'),
      decoration: BoxDecoration(
        color: FidjuColors.yellowLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.yellow, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                ExcludeSemantics(
                  child: Container(
                    width: 48,
                    height: 48,
                    decoration: const BoxDecoration(
                      color: FidjuColors.yellow,
                      shape: BoxShape.circle,
                    ),
                    child: const Icon(Icons.electric_rickshaw, color: FidjuColors.black),
                  ),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Text(l10n.priceOfferTitle, style: text.labelLarge),
                      Text(l10n.priceOfferSeats, style: text.bodyMedium),
                      Text(l10n.priceOfferFixed, style: text.bodyMedium),
                    ],
                  ),
                ),
              ],
            ),
            const SizedBox(height: FidjuSpacing.md),
            if (estimate.discountXof > 0)
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: Text(
                  key: const ValueKey<String>('price-before-discount'),
                  l10n.priceAmount(formatXofNumber(estimate.priceXof)),
                  semanticsLabel: l10n.promoFullPriceSemantics(formatXofNumber(estimate.priceXof)),
                  style: text.bodyLarge!.copyWith(
                    color: FidjuColors.gray600,
                    decoration: TextDecoration.lineThrough,
                  ),
                ),
              ),
            Align(
              alignment: AlignmentDirectional.centerEnd,
              // Très grand texte : le montant rétrécit au lieu de se couper.
              child: FittedBox(
                fit: BoxFit.scaleDown,
                child: Text(
                  key: const ValueKey<String>('price-amount'),
                  l10n.priceAmount(formatXofNumber(estimate.amountDueXof)),
                  style: text.displayLarge,
                ),
              ),
            ),
            if (estimate.discountXof > 0)
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: Text(l10n.promoDueLabel, style: text.bodyMedium),
              ),
          ],
        ),
      ),
    );
  }
}

/// Choix du mode de paiement : Wave ou espèces, avec Orange Money affiché grisé
/// « Bientôt » (décision du product owner du 30 novembre 2026, ADR 0009). Une
/// intention, rien n'est débité.
class _PaymentChoice extends StatelessWidget {
  const _PaymentChoice({required this.selected, required this.onChoose});

  final PassengerPaymentMethod? selected;
  final ValueChanged<PassengerPaymentMethod> onChoose;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Semantics(
          header: true,
          child: Text(l10n.pricePaymentTitle, style: text.titleLarge),
        ),
        const SizedBox(height: FidjuSpacing.md),
        _PaymentTile(
          key: const ValueKey<String>('payment-wave'),
          icon: Icons.smartphone_outlined,
          label: l10n.pricePaymentWave,
          selected: selected == PassengerPaymentMethod.wave,
          onTap: () => onChoose(PassengerPaymentMethod.wave),
        ),
        // Orange Money : ligne inerte, jamais un choix possible au lot 1 (ordre du prototype).
        const _SoonPaymentTile(key: ValueKey<String>('payment-orange-money')),
        _PaymentTile(
          key: const ValueKey<String>('payment-cash'),
          icon: Icons.payments_outlined,
          label: l10n.pricePaymentCash,
          selected: selected == PassengerPaymentMethod.cash,
          onTap: () => onChoose(PassengerPaymentMethod.cash),
        ),
        const SizedBox(height: FidjuSpacing.xs),
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            const ExcludeSemantics(child: Icon(Icons.info_outline, size: 20)),
            const SizedBox(width: FidjuSpacing.sm),
            Expanded(child: Text(l10n.pricePaymentIntent, style: text.bodyMedium)),
          ],
        ),
      ],
    );
  }
}

class _PaymentTile extends StatelessWidget {
  const _PaymentTile({
    super.key,
    required this.icon,
    required this.label,
    required this.selected,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
      child: Semantics(
        button: true,
        inMutuallyExclusiveGroup: true,
        checked: selected,
        label: label,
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
              constraints: const BoxConstraints(minHeight: 64),
              child: Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: FidjuSpacing.md,
                  vertical: FidjuSpacing.sm,
                ),
                child: Row(
                  children: <Widget>[
                    Icon(icon, color: FidjuColors.black),
                    const SizedBox(width: FidjuSpacing.md),
                    Expanded(child: Text(label, style: text.labelLarge)),
                    if (selected) const Icon(Icons.check_circle, color: FidjuColors.green),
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

/// Ligne Orange Money, grisée et non sélectionnable : aucun geste, aucun état
/// choisi. Le contrat refuse ce mode au lot 1 (`PAYMENT_PROVIDER_NOT_AVAILABLE`).
/// « Bientôt » est écrit, pas seulement suggéré par la couleur ; texte gris
/// 600 sur gris 50 (contraste AA).
class _SoonPaymentTile extends StatelessWidget {
  const _SoonPaymentTile({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
      child: Semantics(
        button: true,
        enabled: false,
        label: l10n.pricePaymentOrangeMoneySoonSemantics,
        excludeSemantics: true,
        child: Container(
          constraints: const BoxConstraints(minHeight: 64),
          padding: const EdgeInsets.symmetric(
            horizontal: FidjuSpacing.md,
            vertical: FidjuSpacing.sm,
          ),
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.gray200, width: 2),
          ),
          child: Row(
            children: <Widget>[
              const Icon(Icons.smartphone_outlined, color: FidjuColors.gray600),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Text(
                  l10n.pricePaymentOrangeMoney,
                  style: text.labelLarge!.copyWith(color: FidjuColors.gray600),
                ),
              ),
              Text(
                l10n.pricePaymentSoon,
                style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Message d'un prix qui n'a pas pu être donné, et l'action qui en sort.
class _FailureView extends StatelessWidget {
  const _FailureView({
    required this.failure,
    required this.onRetry,
    required this.onChangeDestination,
  });

  final PriceFailure failure;
  final VoidCallback onRetry;
  final VoidCallback onChangeDestination;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final Widget banner = switch (failure.kind) {
      PriceFailureKind.offline => OfflineBanner(message: l10n.priceOfflineMessage),
      PriceFailureKind.outsideZone => StatusBanner(
        message: l10n.priceOutsideMessage,
        variant: StatusBannerVariant.error,
      ),
      PriceFailureKind.rateLimited => StatusBanner(
        message: _rateLimitedMessage(l10n, failure.retryAfter),
        variant: StatusBannerVariant.warning,
      ),
      PriceFailureKind.accountDisabled => StatusBanner(
        message: l10n.loginErrorAccountDisabled,
        variant: StatusBannerVariant.error,
      ),
      // Les refus de code n'arrivent pas ici : l'estimation affichée est demandée sans code.
      PriceFailureKind.failed ||
      PriceFailureKind.unauthorized ||
      PriceFailureKind.promoInvalid ||
      PriceFailureKind.promoExhausted ||
      PriceFailureKind.promoPassengerLimit ||
      PriceFailureKind.promoTooManyAttempts => StatusBanner(
        message: l10n.priceFailedMessage,
        variant: StatusBannerVariant.error,
      ),
    };
    final Widget action = failure.kind == PriceFailureKind.outsideZone
        ? FidjuButton(
            label: l10n.priceChangeDestination,
            icon: Icons.place_outlined,
            onPressed: onChangeDestination,
          )
        : FidjuButton(label: l10n.priceRetry, icon: Icons.refresh, onPressed: onRetry);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[banner, const SizedBox(height: FidjuSpacing.lg), action],
    );
  }

  static String _rateLimitedMessage(AppLocalizations l10n, Duration? wait) {
    if (wait == null || wait <= Duration.zero) return l10n.priceRateLimitedMessage;
    final int seconds = math.max(1, (wait.inMilliseconds / 1000).ceil());
    return l10n.priceRateLimitedWait(seconds);
  }
}

/// Bouton « Commander le tricycle » inactif : [reason] dit ce qui manque (prix,
/// mode de paiement) ; elle est écrite au corps de texte de la charte (15 sp,
/// adaptable à la taille du système).
class _OrderButton extends StatelessWidget {
  const _OrderButton({required this.label, required this.reason});

  final String label;
  final String? reason;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final String? why = reason;
    return MergeSemantics(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Semantics(
            button: true,
            enabled: false,
            label: label,
            excludeSemantics: true,
            child: Container(
              constraints: BoxConstraints(minHeight: FidjuMetrics.buttonHeight(context)),
              alignment: Alignment.center,
              padding: const EdgeInsets.symmetric(
                horizontal: FidjuSpacing.xl,
                vertical: FidjuSpacing.md,
              ),
              decoration: BoxDecoration(
                color: FidjuColors.gray200,
                borderRadius: BorderRadius.circular(FidjuRadii.button),
              ),
              child: Text(
                label,
                textAlign: TextAlign.center,
                style: text.labelLarge!.copyWith(color: FidjuColors.gray600),
              ),
            ),
          ),
          if (why != null) ...<Widget>[
            const SizedBox(height: FidjuSpacing.sm),
            Text(why, style: text.bodyMedium),
          ],
        ],
      ),
    );
  }
}
