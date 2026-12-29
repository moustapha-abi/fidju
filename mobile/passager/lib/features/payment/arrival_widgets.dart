import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/price/xof_format.dart';
import '../ride/tracking/tracked_ride.dart';

/// « Vous êtes arrivé » et la destination (maquette `p_arrivee`).
class ArrivalHeader extends StatelessWidget {
  const ArrivalHeader({super.key, required this.ride, required this.text});

  final TrackedRide ride;
  final TextTheme text;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: Row(
      children: <Widget>[
        const ExcludeSemantics(
          child: Icon(Icons.flag_outlined, color: FidjuColors.green, size: 32),
        ),
        const SizedBox(width: FidjuSpacing.md),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(AppLocalizations.of(context).trackingCompletedTitle, style: text.titleLarge),
              if (ride.destinationName != null)
                Text(ride.destinationName!, style: text.bodyLarge),
            ],
          ),
        ),
      ],
    ),
  );
}

/// Encart « Montant dû ». [compact] : centré, sans la mention du prix fixé (écrans Wave).
class AmountDueCard extends StatelessWidget {
  const AmountDueCard({
    super.key,
    required this.ride,
    required this.text,
    this.compact = false,
    this.showDestination = false,
  });

  final TrackedRide ride;
  final TextTheme text;
  final bool compact;

  /// Accueil « Une course reste à payer » : le nom de l'arrivée, s'il est connu,
  /// remplace la mention du prix fixé.
  final bool showDestination;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String amount = l10n.priceAmount(formatXofNumber(ride.amountDueXof));
    return Semantics(
      container: true,
      child: DecoratedBox(
        key: const ValueKey<String>('tracking-amount-due'),
        decoration: BoxDecoration(
          color: FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          child: Column(
            crossAxisAlignment: compact ? CrossAxisAlignment.center : CrossAxisAlignment.start,
            children: <Widget>[
              Text(l10n.trackingAmountDueLabel, style: text.bodyMedium),
              // Réduit au lieu de se couper (« FCF / A ») quand le texte est agrandi.
              FittedBox(
                fit: BoxFit.scaleDown,
                alignment: compact ? Alignment.center : AlignmentDirectional.centerStart,
                child: Text(amount, style: text.displayLarge, maxLines: 1, softWrap: false),
              ),
              if (showDestination && ride.destinationName != null)
                Text(ride.destinationName!, style: text.bodyMedium),
              if (!compact && !showDestination)
                Text(l10n.priceOfferFixed, style: text.bodyMedium),
            ],
          ),
        ),
      ),
    );
  }
}
