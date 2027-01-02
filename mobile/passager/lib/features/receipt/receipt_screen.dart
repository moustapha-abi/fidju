import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/price/xof_format.dart';
import 'receipt_controller.dart';
import 'receipt_models.dart';
import 'receipt_sms_controller.dart';
import 'receipt_sms_section.dart';
import 'receipt_sms_sender.dart';

/// Lien « Voir mon reçu » de l'écran « Course payée ». Le reçu s'ouvre par-dessus : la note en
/// cours de saisie reste en place dessous, et rien ne passe par une adresse.
class ReceiptLink extends StatelessWidget {
  const ReceiptLink({super.key, required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context) => FidjuButton(
    key: const ValueKey<String>('receipt-open'),
    label: AppLocalizations.of(context).receiptOpen,
    icon: Icons.receipt_long_outlined,
    variant: FidjuButtonVariant.link,
    onPressed: () => openReceiptScreen(context, rideId),
  );
}

/// Ouvre le reçu de la course [rideId] par-dessus l'écran courant : « Retour » y revient, et
/// rien ne passe par une adresse.
void openReceiptScreen(BuildContext context, String rideId) {
  FocusManager.instance.primaryFocus?.unfocus();
  unawaited(
    Navigator.of(context).push<void>(
      MaterialPageRoute<void>(builder: (BuildContext context) => ReceiptScreen(rideId: rideId)),
    ),
  );
}

/// Reçu d'une course payée (L1-PAY-04, maquette `p_recu`) : chargement, reçu, reçu déjà chargé
/// sans réseau, erreurs et demande d'envoi par SMS ([ReceiptSmsSection]).
class ReceiptScreen extends ConsumerStatefulWidget {
  const ReceiptScreen({super.key, required this.rideId});

  final String rideId;

  @override
  ConsumerState<ReceiptScreen> createState() => _ReceiptScreenState();
}

class _ReceiptScreenState extends ConsumerState<ReceiptScreen> {
  @override
  void initState() {
    super.initState();
    // Un fournisseur ne se modifie pas pendant la construction.
    unawaited(Future<void>.microtask(_load));
  }

  Future<void> _load() async {
    if (!mounted) return;
    ref.read(receiptSmsProvider.notifier).open(widget.rideId);
    await ref.read(receiptProvider.notifier).load(widget.rideId);
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final String? user = ref.watch(sessionControllerProvider.select(receiptUserId));
    // Session rouverte sur cet écran : le reçu est relu pour ce compte.
    ref.listen<String?>(sessionControllerProvider.select(receiptUserId), (
      String? previous,
      String? next,
    ) {
      if (next != null) unawaited(Future<void>.microtask(_load));
    });
    final ReceiptState state = ref.watch(receiptProvider);
    final bool current = state.rideId == widget.rideId && state.ownerId == user;
    final Receipt? receipt = user != null && current ? state.receipt : null;
    final ReceiptFailure? failure = user == null
        ? ReceiptFailure.session
        : (current ? state.failure : null);
    final bool loading = user != null && (!current || state.loading);
    // Compte désactivé pendant une demande du reçu par SMS : le refus est dit comme tel.
    final bool smsForbidden = ref.watch(
      receiptSmsProvider.select(
        (ReceiptSmsState s) =>
            s.rideId == widget.rideId && s.failure == ReceiptSmsFailure.forbidden,
      ),
    );
    final bool retry = failure == ReceiptFailure.offline || failure == ReceiptFailure.unavailable;

    return Scaffold(
      backgroundColor: FidjuColors.white,
      body: SafeArea(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Expanded(
              child: SingleChildScrollView(
                key: const ValueKey<String>('receipt-scroll'),
                padding: const EdgeInsets.all(FidjuSpacing.lg),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: <Widget>[
                    Align(
                      alignment: AlignmentDirectional.centerStart,
                      child: FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
                    ),
                    const SizedBox(height: FidjuSpacing.md),
                    Semantics(
                      header: true,
                      child: Text(l10n.receiptTitle, style: text.headlineLarge),
                    ),
                    const SizedBox(height: FidjuSpacing.md),
                    if (receipt != null) ...<Widget>[
                      if (failure == ReceiptFailure.offline)
                        OfflineBanner(
                          key: const ValueKey<String>('receipt-offline-kept'),
                          message: l10n.receiptOfflineKept,
                        )
                      else if (failure == ReceiptFailure.unavailable)
                        StatusBanner(
                          key: const ValueKey<String>('receipt-stale'),
                          message: l10n.receiptStale,
                          variant: StatusBannerVariant.warning,
                        )
                      else
                        StatusBanner(
                          key: const ValueKey<String>('receipt-paid'),
                          message: l10n.receiptPaidBanner,
                          variant: StatusBannerVariant.success,
                        ),
                      const SizedBox(height: FidjuSpacing.md),
                      _ReceiptCard(receipt: receipt),
                      const SizedBox(height: FidjuSpacing.md),
                      ReceiptSmsSection(rideId: widget.rideId),
                    ] else if (loading)
                      LoadingState(
                        key: const ValueKey<String>('receipt-loading'),
                        message: l10n.receiptLoading,
                      )
                    else if (failure == ReceiptFailure.offline)
                      OfflineBanner(
                        key: const ValueKey<String>('receipt-offline'),
                        message: l10n.receiptOffline,
                      )
                    else if (failure != null)
                      StatusBanner(
                        key: const ValueKey<String>('receipt-error'),
                        message: user == null && smsForbidden
                            ? l10n.receiptSmsForbidden
                            : _failureText(l10n, failure),
                        variant: StatusBannerVariant.error,
                      ),
                  ],
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(
                FidjuSpacing.lg,
                FidjuSpacing.sm,
                FidjuSpacing.lg,
                FidjuSpacing.lg,
              ),
              // Après un échec de lecture, « Réessayer » est l'action principale.
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  if (retry) ...<Widget>[
                    FidjuButton(
                      key: const ValueKey<String>('receipt-retry'),
                      label: l10n.receiptRetry,
                      icon: Icons.refresh,
                      onPressed: () =>
                          unawaited(ref.read(receiptProvider.notifier).load(widget.rideId)),
                    ),
                    const SizedBox(height: FidjuSpacing.sm),
                  ],
                  FidjuButton(
                    key: const ValueKey<String>('receipt-back'),
                    label: l10n.receiptBack,
                    icon: Icons.arrow_back,
                    variant: retry ? FidjuButtonVariant.secondary : FidjuButtonVariant.primary,
                    onPressed: () => Navigator.of(context).pop(),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  static String _failureText(AppLocalizations l10n, ReceiptFailure failure) => switch (failure) {
    ReceiptFailure.offline => l10n.receiptOffline,
    ReceiptFailure.unavailable => l10n.receiptUnavailable,
    ReceiptFailure.session => l10n.receiptSessionEnded,
    ReceiptFailure.forbidden => l10n.receiptForbidden,
    ReceiptFailure.notFound => l10n.receiptNotFound,
    ReceiptFailure.notPaid => l10n.receiptNotPaid,
  };
}

/// Le reçu, dans l'ordre de la maquette : date, départ, arrivée, prix annoncé, réduction,
/// montant dû (écart en espèces seulement), montant payé, mode, référence, remboursements.
class _ReceiptCard extends StatelessWidget {
  const _ReceiptCard({required this.receipt});

  final Receipt receipt;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    String money(int amount) => l10n.priceAmount(formatXofNumber(amount));
    final String? code = receipt.promoCode;
    final String? pickup = receipt.pickupLabel;
    final String? dropoff = receipt.dropoffLabel;
    final String? reference = receipt.providerReference;

    return DecoratedBox(
      key: const ValueKey<String>('receipt-card'),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(FidjuRadii.button),
        border: Border.all(color: FidjuColors.gray200, width: 1.5),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            MergeSemantics(
              child: Wrap(
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                spacing: FidjuSpacing.md,
                children: <Widget>[
                  Text(
                    l10n.receiptNumber(receipt.receiptNumber),
                    style: text.bodyMedium!.copyWith(
                      color: FidjuColors.gray600,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  Text(money(receipt.amountPaidXof), style: text.headlineLarge),
                ],
              ),
            ),
            const Divider(color: FidjuColors.gray200, height: FidjuSpacing.xxl, thickness: 1.5),
            _Line(
              id: 'date',
              label: l10n.receiptDate,
              value: DakarTime.formatDateTime(receipt.paidAt),
            ),
            if (pickup != null) _Line(id: 'pickup', label: l10n.receiptPickup, value: pickup),
            if (dropoff != null) _Line(id: 'dropoff', label: l10n.receiptDropoff, value: dropoff),
            _Line(
              id: 'price',
              label: l10n.receiptAnnouncedPrice,
              value: money(receipt.announcedPriceXof),
            ),
            if (receipt.discountXof > 0)
              _Line(
                id: 'discount',
                label: code == null ? l10n.receiptDiscount : l10n.receiptDiscountCode(code),
                value: l10n.receiptDiscountValue(money(receipt.discountXof)),
              ),
            if (receipt.showsAmountDue)
              _Line(id: 'due', label: l10n.receiptAmountDue, value: money(receipt.amountDueXof)),
            _Line(
              id: 'paid',
              label: l10n.receiptAmountPaid,
              value: money(receipt.amountPaidXof),
              strong: true,
            ),
            _Line(
              id: 'method',
              label: l10n.receiptMethod,
              value: switch (receipt.paymentMethod) {
                ReceiptPaymentMethod.cash => l10n.pricePaymentCash,
                ReceiptPaymentMethod.wave => l10n.pricePaymentWave,
                ReceiptPaymentMethod.orangeMoney => l10n.pricePaymentOrangeMoney,
              },
            ),
            if (reference != null && receipt.paymentMethod != ReceiptPaymentMethod.cash)
              _Line(id: 'reference', label: l10n.receiptReference, value: reference),
            for (final (int index, ReceiptRefund refund) in receipt.refunds.indexed)
              _Line(
                id: 'refund-$index',
                label: l10n.receiptRefundedOn(DakarTime.formatDate(refund.refundedAt)),
                value: money(refund.amountXof),
              ),
          ],
        ),
      ),
    );
  }
}

/// Une ligne « libellé, valeur », lue d'un seul tenant. La valeur passe sous le libellé quand
/// la place manque (texte agrandi, repère long).
class _Line extends StatelessWidget {
  _Line({required this.id, required this.label, required this.value, this.strong = false})
    : super(key: ValueKey<String>('receipt-line-$id'));

  final String id;
  final String label;
  final String value;
  final bool strong;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xs),
      child: MergeSemantics(
        child: Wrap(
          alignment: WrapAlignment.spaceBetween,
          spacing: FidjuSpacing.md,
          children: <Widget>[
            Text(label, style: text.bodyLarge!.copyWith(color: FidjuColors.gray600)),
            Text(
              value,
              style: text.bodyLarge!.copyWith(
                fontWeight: strong ? FontWeight.w800 : FontWeight.w600,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
