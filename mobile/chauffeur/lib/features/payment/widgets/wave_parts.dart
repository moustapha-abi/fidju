import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import '../../ride/widgets/offline_strip.dart';

/// Carte du paiement Wave d'une course `TERMINEE` (maquette `c_paiement`, états
/// « Paiement Wave en attente » et « Paiement Wave refusé ») : pictogramme et titre,
/// montant dû, phrase de consigne, et, sans réseau, l'indication que la confirmation de
/// Wave ne peut pas arriver. Fond sombre `#262626` comme les autres cartes du panneau
/// noir, texte blanc.
///
/// Aucune durée n'est écrite ici : le délai d'attente du paiement est un paramètre du
/// cœur (L1-PAY-02).
class WavePaymentCard extends StatelessWidget {
  const WavePaymentCard({
    super.key,
    required this.waiting,
    required this.title,
    required this.text,
    this.amountLabel,
    this.amount,
    this.offlineHint,
    this.stoppedTitle,
    this.stoppedText,
    this.compactAmount = false,
  }) : assert((stoppedTitle == null) == (stoppedText == null));

  /// Attente en cours (anneau animé) ; sinon, paiement refusé (croix).
  final bool waiting;

  final String title;

  /// Phrase de consigne sous le montant.
  final String text;

  /// Étiquette du montant (« Montant dû »), avec [amount].
  final String? amountLabel;

  /// Montant dû, unité comprise (`500 FCFA`) ; absent si le cœur n'a pas servi de montant.
  final String? amount;

  /// La relecture du paiement est arrêtée par un refus du cœur : titre et phrase du message,
  /// dans la carte, au-dessus de la consigne, et le montant est écrit plus petit pour que le
  /// message se lise sans défiler (issue #755). En attente, l'anneau ne tourne plus et un sablier
  /// immobile le remplace. Les deux vont ensemble.
  final String? stoppedTitle;
  final String? stoppedText;

  bool get _stopped => stoppedTitle != null;

  /// Étiquette et montant sur une seule ligne, espaces resserrés autour : pour « non reçu » avec
  /// relecture arrêtée, où le bouton d'encaissement, plus haut, laisse moins de place au
  /// message (issue #765). La ligne unique ne vaut que jusqu'à [maxInlineTextScale] ; au-delà,
  /// l'étiquette repasse au-dessus du montant.
  final bool compactAmount;

  /// Grossissement du texte jusqu'auquel l'étiquette et le montant partagent une ligne. Plus
  /// grand, l'étiquette ne laisserait plus sa place au montant, qui rétrécirait sous elle.
  static const double maxInlineTextScale = 1.5;

  /// Indication « Pas de réseau », avec son pictogramme ; absente quand le réseau répond.
  final String? offlineHint;

  Widget _amountLabel(TextTheme theme) =>
      Text(amountLabel!, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray200));

  /// Un grand montant (10 000 FCFA) rétrécit plutôt que de déborder.
  Widget _amountValue(TextTheme theme) => FittedBox(
    fit: BoxFit.scaleDown,
    alignment: AlignmentDirectional.centerStart,
    child: Text(
      amount!,
      style: (_stopped ? theme.headlineLarge! : theme.displayLarge!).copyWith(color: FidjuColors.white),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    final double labelSize = theme.bodyMedium!.fontSize!;
    final bool inlineAmount =
        compactAmount &&
        MediaQuery.textScalerOf(context).scale(labelSize) <= labelSize * maxInlineTextScale;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: RideOfflineStrip.background,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                ExcludeSemantics(
                  child: waiting && _stopped
                      ? const Icon(Icons.hourglass_top, size: 34, color: FidjuColors.yellow)
                      : waiting
                      ? const SizedBox.square(
                          dimension: 34,
                          child: CircularProgressIndicator(
                            value: null,
                            color: FidjuColors.yellow,
                            backgroundColor: FidjuColors.gray600,
                            strokeWidth: 4,
                          ),
                        )
                      : const Icon(Icons.close, size: 34, color: FidjuColors.yellow),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Semantics(
                    header: true,
                    liveRegion: true,
                    child: Text(title, style: theme.titleLarge!.copyWith(color: FidjuColors.white)),
                  ),
                ),
              ],
            ),
            if (amount != null) ...<Widget>[
              SizedBox(height: compactAmount ? FidjuSpacing.sm : FidjuSpacing.md),
              if (inlineAmount)
                Row(
                  crossAxisAlignment: CrossAxisAlignment.baseline,
                  textBaseline: TextBaseline.alphabetic,
                  children: <Widget>[
                    if (amountLabel != null) ...<Widget>[
                      _amountLabel(theme),
                      const SizedBox(width: FidjuSpacing.sm),
                    ],
                    Expanded(child: _amountValue(theme)),
                  ],
                )
              else ...<Widget>[
                if (amountLabel != null) _amountLabel(theme),
                _amountValue(theme),
              ],
            ],
            if (stoppedTitle != null && stoppedText != null) ...<Widget>[
              SizedBox(height: compactAmount ? FidjuSpacing.sm : FidjuSpacing.md),
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  const ExcludeSemantics(
                    child: Icon(Icons.error_outline, size: 20, color: FidjuColors.yellow),
                  ),
                  const SizedBox(width: FidjuSpacing.sm),
                  Expanded(
                    child: Semantics(
                      liveRegion: true,
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: <Widget>[
                          Text(
                            stoppedTitle!,
                            style: theme.bodyMedium!.copyWith(
                              color: FidjuColors.white,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          Text(
                            stoppedText!,
                            style: theme.bodyMedium!.copyWith(color: FidjuColors.white),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ],
            const SizedBox(height: FidjuSpacing.md),
            Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.white)),
            if (offlineHint != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  const ExcludeSemantics(
                    child: Icon(Icons.wifi_off, size: 20, color: FidjuColors.yellow),
                  ),
                  const SizedBox(width: FidjuSpacing.sm),
                  Expanded(
                    child: Semantics(
                      liveRegion: true,
                      child: Text(
                        offlineHint!,
                        style: theme.bodyMedium!.copyWith(
                          color: FidjuColors.white,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }
}
