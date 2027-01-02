import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../auth/return_location.dart';
import '../price/price_providers.dart';
import '../price/price_route.dart';
import '../price/promo_controller.dart';
import '../price/xof_format.dart';
import '../tracking/tracking_route.dart';
import 'busy_order_button.dart';
import 'order_controller.dart';
import 'order_models.dart';

/// Suit la commande pour l'écran du prix : à la création de la course, passe au
/// suivi ; au retour de la connexion, reprend la commande qui attendait la
/// session (au cas où la session s'est ouverte avant que l'écran ne soit
/// reconstruit).
class OrderFlowListener extends ConsumerStatefulWidget {
  /// Crée l'écouteur autour de [child].
  const OrderFlowListener({super.key, required this.child});

  /// Écran suivi.
  final Widget child;

  @override
  ConsumerState<OrderFlowListener> createState() => _OrderFlowListenerState();
}

class _OrderFlowListenerState extends ConsumerState<OrderFlowListener> {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final OrderState order = ref.read(orderProvider);
      if (order.phase == OrderPhase.placed) {
        _openTracking();
      } else if (order.phase == OrderPhase.awaitingLogin &&
          ref.read(sessionControllerProvider).value is SessionSignedIn) {
        unawaited(ref.read(orderProvider.notifier).resume());
      }
    });
  }

  void _openTracking() => GoRouter.maybeOf(context)?.go(trackingRoutePath);

  @override
  Widget build(BuildContext context) {
    ref.listen<OrderState>(orderProvider, (OrderState? previous, OrderState next) {
      if (next.phase == OrderPhase.placed && previous?.phase != OrderPhase.placed) {
        _openTracking();
      }
    });
    return widget.child;
  }
}

/// Pied de l'écran du prix quand la commande est possible : l'échec éventuel,
/// puis le bouton. Occupé pendant l'envoi (un second appui ne fait rien) ; après
/// un échec qui se renvoie tel quel, le bouton devient « Réessayer la commande »
/// et repart avec la même clé d'idempotence.
class OrderBar extends ConsumerWidget {
  /// Crée le pied de l'écran. [onChangeDestination] ramène au choix de la destination.
  const OrderBar({super.key, required this.onChangeDestination});

  /// Retour à l'écran de la destination.
  final VoidCallback onChangeDestination;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final OrderState order = ref.watch(orderProvider);
    final OrderController controller = ref.read(orderProvider.notifier);
    final OrderFailureKind? failure = order.phase == OrderPhase.failed ? order.failure : null;
    // Prix en vigueur sans réduction, redit quand le code est refusé à la commande.
    final String fullPrice = formatXofNumber(
      ref.watch(priceEstimateProvider).value?.amountDueXof ?? 0,
    );
    // « En attente de connexion » n'occupe pas le bouton : si le passager ferme la
    // connexion sans se connecter, il peut recommander (même clé).
    final bool busy = order.phase == OrderPhase.sending;

    void submit() {
      // Visiteur qui a saisi un code (proposition 74) : « Commander » ouvre la
      // connexion, le code est vérifié au retour et rien n'est commandé d'office.
      if (ref.read(sessionControllerProvider).value is! SessionSignedIn &&
          ref.read(promoProvider).holdsCodeForLogin) {
        ref.read(promoProvider.notifier).waitForLogin();
        pushLogin(context, returnTo: priceRoutePath);
        return;
      }
      final bool signedIn = requireSession(
        context,
        ref,
        returnTo: priceRoutePath,
        onLoginClosed: controller.abandonLogin,
      );
      unawaited(controller.order(signedIn: signedIn));
    }

    const ValueKey<String> buttonKey = ValueKey<String>('order-button');
    final Widget button;
    if (busy) {
      button = BusyOrderButton(
        key: buttonKey,
        label: l10n.priceOrder,
        message: l10n.priceOrderSending,
      );
    } else {
      button = switch (failure) {
        OrderFailureKind.outsideZone => FidjuButton(
          key: buttonKey,
          label: l10n.priceChangeDestination,
          icon: Icons.place_outlined,
          onPressed: () {
            controller.clearFailure();
            onChangeDestination();
          },
        ),
        OrderFailureKind.estimateExpired => FidjuButton(
          key: buttonKey,
          label: l10n.priceRecalculate,
          icon: Icons.refresh,
          onPressed: () {
            controller.clearFailure();
            ref.invalidate(priceEstimateProvider);
          },
        ),
        OrderFailureKind.promoRefused ||
        OrderFailureKind.promoTooManyAttempts => FidjuButton(
          key: buttonKey,
          label: l10n.priceOrderAt(fullPrice),
          onPressed: submit,
        ),
        OrderFailureKind.sessionExpired => FidjuButton(
          key: buttonKey,
          label: l10n.priceOrderLogin,
          icon: Icons.login,
          // Session ouverte : la commande repart sans rouvrir la connexion.
          onPressed: submit,
        ),
        OrderFailureKind.offline ||
        OrderFailureKind.failed ||
        OrderFailureKind.busy => FidjuButton(
          key: buttonKey,
          label: l10n.priceOrderRetry,
          icon: Icons.refresh,
          onPressed: submit,
        ),
        _ => FidjuButton(key: buttonKey, label: l10n.priceOrder, onPressed: submit),
      };
    }

    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (failure != null) ...<Widget>[
          _OrderFailureBanner(kind: failure, fullPrice: fullPrice),
          const SizedBox(height: FidjuSpacing.md),
        ],
        button,
      ],
    );
  }
}

/// Message d'une commande qui n'a pas abouti, en français, tiré du fichier de traduction.
class _OrderFailureBanner extends StatelessWidget {
  const _OrderFailureBanner({required this.kind, required this.fullPrice});

  final OrderFailureKind kind;
  final String fullPrice;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return switch (kind) {
      OrderFailureKind.offline => OfflineBanner(message: l10n.orderErrorOffline),
      OrderFailureKind.failed => StatusBanner(
        message: l10n.orderErrorFailed,
        variant: StatusBannerVariant.error,
      ),
      OrderFailureKind.busy => StatusBanner(
        message: l10n.orderErrorBusy,
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.rideAlreadyOpen => StatusBanner(
        message: l10n.orderErrorAlreadyOpen,
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.outsideZone => StatusBanner(
        message: l10n.priceOutsideMessage,
        variant: StatusBannerVariant.error,
      ),
      OrderFailureKind.estimateExpired => StatusBanner(
        message: l10n.orderErrorExpired,
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.priceChanged => StatusBanner(
        message: l10n.orderErrorPriceChanged,
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.paymentUnavailable => StatusBanner(
        message: l10n.orderErrorPayment,
        variant: StatusBannerVariant.error,
      ),
      OrderFailureKind.sessionExpired => StatusBanner(
        message: l10n.orderErrorSession,
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.accountDisabled => StatusBanner(
        message: l10n.loginErrorAccountDisabled,
        variant: StatusBannerVariant.error,
      ),
      OrderFailureKind.promoRefused => StatusBanner(
        message: l10n.promoRefusedAtOrder(fullPrice),
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.promoTooManyAttempts => StatusBanner(
        message: l10n.promoTooManyAttemptsAtOrder(fullPrice),
        variant: StatusBannerVariant.warning,
      ),
      OrderFailureKind.rejected => StatusBanner(
        message: l10n.orderErrorRejected,
        variant: StatusBannerVariant.error,
      ),
    };
  }
}
