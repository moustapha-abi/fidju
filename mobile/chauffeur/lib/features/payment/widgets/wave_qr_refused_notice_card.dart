import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../wave_qr_availability.dart';

/// Avis sur « Disponible » : une déclaration « payé par Wave » gardée sur le téléphone a été
/// refusée par le cœur (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`, réglage inactif, ADR 0089) alors
/// que le chauffeur avait quitté l'écran. Même titre et même texte que le refus affiché à
/// l'écran « Paiement par Wave ». Reste jusqu'à « Fermer » ou jusqu'à l'encaissement de la
/// course ; remis à zéro au changement de chauffeur. Absent sans refus : aucun bouton n'est
/// désactivé.
class WaveQrRefusedNoticeCard extends ConsumerWidget {
  const WaveQrRefusedNoticeCard({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (ref.watch(waveQrRefusedNoticeProvider) == null) return const SizedBox.shrink();
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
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
                      l10n.serviceClose,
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
}
