import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../ride/ride_controller.dart' show rideControllerProvider;
import '../../ride/ride_models.dart';
import '../../ride/ride_state.dart' show RideState;
import '../../offer/offer_format.dart' show formatXof;
import '../wave_qr_availability.dart';

/// Avis sur « Disponible » : une déclaration « payé par Wave » gardée sur le téléphone a été
/// refusée par le cœur (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`, réglage inactif, ADR 0089) alors
/// que le chauffeur avait quitté l'écran. Même titre et même texte que le refus affiché à
/// l'écran « Paiement par Wave ». Reste jusqu'à « J'ai lu » ou jusqu'à l'encaissement de la
/// course ; remis à zéro au changement de chauffeur. Absent sans refus : aucun bouton n'est
/// désactivé.
class WaveQrRefusedNoticeCard extends ConsumerWidget {
  const WaveQrRefusedNoticeCard({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final WaveQrRefusedRide? refused = ref.watch(waveQrRefusedNoticeProvider);
    if (refused == null) return const SizedBox.shrink();
    // Course vue payée par l'écran de la course : l'avis n'a plus lieu d'être. Rien n'est
    // modifié pendant la construction : l'avis est caché tout de suite et retiré après l'image.
    final DriverRide? seen = ref.watch(rideControllerProvider.select((RideState s) => s.ride));
    if (seen != null && seen.id == refused.rideId && seen.status == RideStatus.paid) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!context.mounted) return;
        ref.read(waveQrRefusedNoticeProvider.notifier).clear(rideId: refused.rideId);
      });
      return const SizedBox.shrink();
    }
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final String? rideLine = _rideLine(l10n, refused);
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
      child: Semantics(
        key: const ValueKey<String>('avis-declaration-wave-refusee'),
        container: true,
        liveRegion: true,
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: const Color(0xFF262626),
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.yellow, width: 2),
          ),
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.md),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    const ExcludeSemantics(
                      child: Icon(Icons.info_outline, color: FidjuColors.yellow, size: 26),
                    ),
                    const SizedBox(width: FidjuSpacing.md),
                    Expanded(
                      child: Text(
                        l10n.waveQrUnavailableTitle,
                        style: text.bodyMedium!.copyWith(
                          color: FidjuColors.white,
                          fontSize: 17,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                  ],
                ),
                if (rideLine != null) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.xs),
                  Text(
                    rideLine,
                    key: const ValueKey<String>('avis-declaration-wave-course'),
                    style: text.bodyMedium!.copyWith(
                      color: FidjuColors.white,
                      fontSize: 15.5,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ],
                const SizedBox(height: FidjuSpacing.sm),
                Text(
                  l10n.waveQrFailureUnavailable,
                  style: text.bodyMedium!.copyWith(color: FidjuColors.white, fontSize: 15.5),
                ),
                Align(
                  alignment: AlignmentDirectional.centerEnd,
                  child: TextButton(
                    style: TextButton.styleFrom(
                      minimumSize: const Size(64, 48),
                      foregroundColor: FidjuColors.yellow,
                    ),
                    onPressed: () => ref.read(waveQrRefusedNoticeProvider.notifier).clear(),
                    child: Text(
                      l10n.waveQrNoticeRead,
                      style: text.bodyMedium!.copyWith(
                        color: FidjuColors.yellow,
                        fontWeight: FontWeight.w800,
                        decoration: TextDecoration.underline,
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  /// « Course de 500 FCFA terminée à 14:32 » (heure de Dakar), « Course de 500 FCFA » sans
  /// heure ; `null` sans montant : pas de ligne. Aucune donnée du passager.
  static String? _rideLine(AppLocalizations l10n, WaveQrRefusedRide ride) {
    final int? amount = ride.amountXof;
    if (amount == null) return null;
    final String amountText = l10n.offerAmountValue(formatXof(amount));
    final DateTime? completedAt = ride.completedAt;
    if (completedAt == null) return l10n.waveQrNoticeRide(amountText);
    return l10n.waveQrNoticeRideAt(amountText, DakarTime.formatTime(completedAt));
  }
}
