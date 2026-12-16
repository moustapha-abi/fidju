import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../price/price_providers.dart';
import '../price/xof_format.dart';
import 'tracked_ride.dart';

/// Rappel de la destination, du montant dû et du mode de paiement.
class RideSummary extends StatelessWidget {
  /// Crée le rappel. [boxKey] repère la carte quand deux écrans en portent une.
  const RideSummary({super.key, required this.ride, required this.text, this.boxKey});

  final TrackedRide ride;
  final TextTheme text;

  /// Clé de la carte ; celle du suivi par défaut.
  final Key? boxKey;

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
    return Semantics(
      container: true,
      label: l10n.trackingSummaryLabel,
      child: DecoratedBox(
        key: boxKey ?? const ValueKey<String>('tracking-summary'),
        decoration: BoxDecoration(
          color: FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.md),
          child: Row(
            children: <Widget>[
              // Sans nom d'arrivée, pas de drapeau : il désignerait une arrivée absente.
              ExcludeSemantics(
                child: Icon(
                  ride.destinationName != null
                      ? Icons.flag_outlined
                      : (ride.paymentMethod == PassengerPaymentMethod.wave
                            ? Icons.smartphone_outlined
                            : Icons.payments_outlined),
                ),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    if (ride.destinationName != null) ...<Widget>[
                      Text(ride.destinationName!, style: text.labelLarge),
                      Text(summary, style: text.bodyMedium),
                    ] else
                      Text(summary, style: text.labelLarge),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
