import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import 'receipt_sms_controller.dart';
import 'receipt_sms_sender.dart';

/// Sous le reçu : « Recevoir le reçu par SMS » (maquette `p_recu`), puis ce qu'il en est.
class ReceiptSmsSection extends ConsumerWidget {
  const ReceiptSmsSection({super.key, required this.rideId});

  final String rideId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final ReceiptSmsState state = ref.watch(receiptSmsProvider);
    if (state.rideId != rideId) return const SizedBox.shrink();
    // Le message qui remplace ou suit le bouton est amené à l'écran.
    ref.listen<ReceiptSmsPhase>(receiptSmsProvider.select((ReceiptSmsState s) => s.phase), (
      ReceiptSmsPhase? previous,
      ReceiptSmsPhase next,
    ) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (context.mounted) {
          unawaited(
            Scrollable.ensureVisible(
              context,
              alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd,
            ),
          );
        }
      });
    });

    final Widget? message = switch (state.phase) {
      ReceiptSmsPhase.idle || ReceiptSmsPhase.sending => null,
      ReceiptSmsPhase.sent => StatusBanner(
        key: const ValueKey<String>('receipt-sms-sent'),
        message: switch (state.maskedPhone) {
          final String phone => l10n.receiptSmsSent(phone),
          null => l10n.receiptSmsSentNoNumber,
        },
        variant: StatusBannerVariant.success,
      ),
      ReceiptSmsPhase.kept =>
        state.wait == ReceiptSmsWait.offline
            ? OfflineBanner(
                key: const ValueKey<String>('receipt-sms-kept'),
                message: l10n.receiptSmsKeptOffline,
              )
            : StatusBanner(
                key: const ValueKey<String>('receipt-sms-kept'),
                message: l10n.receiptSmsKeptPending,
                variant: StatusBannerVariant.warning,
              ),
      ReceiptSmsPhase.refused => StatusBanner(
        key: const ValueKey<String>('receipt-sms-refused'),
        message: _failureText(l10n, state.failure!),
        // Une limite n'est pas une panne : avertissement.
        variant: state.failure == ReceiptSmsFailure.limited
            ? StatusBannerVariant.warning
            : StatusBannerVariant.error,
      ),
    };
    final bool button = switch (state.phase) {
      ReceiptSmsPhase.idle || ReceiptSmsPhase.sending => true,
      ReceiptSmsPhase.refused => state.failure!.canRetry,
      ReceiptSmsPhase.kept || ReceiptSmsPhase.sent => false,
    };
    final bool sending = state.phase == ReceiptSmsPhase.sending;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ?message,
        if (message != null && button) const SizedBox(height: FidjuSpacing.sm),
        if (button)
          FidjuButton(
            key: const ValueKey<String>('receipt-sms-send'),
            label: l10n.receiptSmsButton,
            icon: Icons.sms_outlined,
            variant: FidjuButtonVariant.link,
            busy: sending,
            disabledReason: sending ? l10n.receiptSmsSending : null,
            onPressed: sending
                ? null
                : () => unawaited(ref.read(receiptSmsProvider.notifier).send()),
          ),
      ],
    );
  }

  static String _failureText(AppLocalizations l10n, ReceiptSmsFailure failure) => switch (failure) {
    ReceiptSmsFailure.offline => l10n.receiptSmsOffline,
    ReceiptSmsFailure.limited => l10n.receiptSmsLimited,
    ReceiptSmsFailure.notPaid => l10n.receiptSmsNotPaid,
    ReceiptSmsFailure.noRecipient => l10n.receiptSmsNoRecipient,
    ReceiptSmsFailure.session => l10n.receiptSessionEnded,
    ReceiptSmsFailure.forbidden => l10n.receiptSmsForbidden,
    ReceiptSmsFailure.notFound => l10n.receiptNotFound,
    ReceiptSmsFailure.unavailable => l10n.receiptSmsUnavailable,
  };
}
