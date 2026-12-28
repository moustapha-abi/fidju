import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/price/xof_format.dart';
import 'wave_payment_controller.dart';
import 'wave_payment_gateway.dart';
import 'wave_payment_models.dart';

/// Ligne sous « Course payée » : ce que le cœur dit du paiement réussi. Tant qu'il n'a rien
/// dit (lecture en cours ou en échec, plusieurs paiements réussis), « Votre paiement est
/// enregistré. ». Une déclaration du chauffeur n'est jamais dite « reçue ».
class PaidSummary extends ConsumerStatefulWidget {
  const PaidSummary({super.key, required this.rideId});

  final String rideId;

  @override
  ConsumerState<PaidSummary> createState() => _PaidSummaryState();
}

class _PaidSummaryState extends ConsumerState<PaidSummary> {
  RidePayment? _payment;

  @override
  void initState() {
    super.initState();
    unawaited(Future<void>.microtask(_load));
  }

  Future<void> _load() async {
    if (!mounted) return;
    try {
      final PaymentsResult result = await ref
          .read(wavePaymentGatewayProvider)
          .list(widget.rideId);
      if (!mounted || result is! PaymentsLoaded) return;
      final List<RidePayment> paid = result.payments
          .where((RidePayment p) => p.status == RidePaymentStatus.succeeded)
          .toList();
      if (paid.length == 1) setState(() => _payment = paid.single);
    } on Object {
      // La phrase générale reste.
    }
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final bool already = ref.watch(
      wavePaymentProvider.select(
        (WavePaymentState s) => s.rideId == widget.rideId && s.step == WaveStep.alreadyPaid,
      ),
    );
    final RidePayment? payment = _payment;
    String line = l10n.trackingPaidText;
    if (already) {
      line = l10n.paidAlready;
    } else if (payment != null) {
      final String amount = l10n.priceAmount(formatXofNumber(payment.amountXof));
      if (payment.channel == RidePaymentChannel.merchantQr) {
        line = l10n.paidDeclared;
      } else if (payment.channel == RidePaymentChannel.cash) {
        line = l10n.paidInCash(amount);
      } else if (payment.isOnlineWave) {
        line = l10n.paidByWave(amount);
      }
    }
    return Text(
      line,
      key: const ValueKey<String>('rate-paid-text'),
      style: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.gray600),
    );
  }
}
