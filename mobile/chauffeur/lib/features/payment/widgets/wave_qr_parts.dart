import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Carte blanche « Paiement par Wave » (maquette 03, proposition 40) : pictogramme et
/// titre, « À payer par Wave », montant dû en grand, pictogramme générique de
/// l'autocollant QR avec sa consigne, encart jaune clair des trois vérifications à faire
/// sur l'écran du passager, et, sans réseau, l'indication que la déclaration partira au
/// retour du réseau.
///
/// Aucun QR réel, aucun numéro et aucun nom de compte n'est dessiné ni écrit : le
/// pictogramme est générique et le nom du marchand reste « [à fournir] » (issue #12).
/// Texte noir ou gris foncé sur blanc ou jaune clair (contrastes AA).
class WaveQrCard extends StatelessWidget {
  const WaveQrCard({
    super.key,
    required this.title,
    required this.dueLabel,
    required this.amount,
    required this.showText,
    required this.stickerLabel,
    required this.checkTitle,
    required this.checks,
    this.offlineHint,
  });

  final String title;

  /// « À payer par Wave ».
  final String dueLabel;

  /// Montant dû, unité comprise (`500 FCFA`).
  final String amount;

  /// Consigne : montrer l'autocollant QR.
  final String showText;

  /// Libellé accessible du pictogramme du QR.
  final String stickerLabel;

  /// Titre de l'encart des vérifications.
  final String checkTitle;

  /// Les trois vérifications, dans l'ordre.
  final List<String> checks;

  /// Indication « Pas de réseau » ; absente quand le réseau répond.
  final String? offlineHint;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.white,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.lg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                const ExcludeSemantics(
                  child: Icon(Icons.qr_code_2, size: 32, color: FidjuColors.black),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Semantics(
                    header: true,
                    child: Text(
                      title,
                      style: theme.titleLarge!.copyWith(
                        color: FidjuColors.black,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: FidjuSpacing.sm),
            Text(dueLabel, style: theme.bodyMedium!.copyWith(color: FidjuColors.gray600)),
            // Un grand montant (10 000 FCFA) rétrécit plutôt que de déborder.
            FittedBox(
              fit: BoxFit.scaleDown,
              alignment: AlignmentDirectional.centerStart,
              child: Text(
                amount,
                style: theme.displayLarge!.copyWith(color: FidjuColors.black, fontSize: 44),
              ),
            ),
            const SizedBox(height: FidjuSpacing.md),
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Semantics(
                  image: true,
                  label: stickerLabel,
                  child: ExcludeSemantics(
                    child: DecoratedBox(
                      decoration: BoxDecoration(
                        color: FidjuColors.gray50,
                        border: Border.all(color: FidjuColors.black, width: 2),
                        borderRadius: BorderRadius.circular(FidjuRadii.small),
                      ),
                      child: const SizedBox.square(
                        dimension: 64,
                        child: Icon(Icons.qr_code_2, size: 48, color: FidjuColors.black),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Text(showText, style: theme.bodyLarge!.copyWith(color: FidjuColors.black)),
                ),
              ],
            ),
            const SizedBox(height: FidjuSpacing.md),
            DecoratedBox(
              decoration: BoxDecoration(
                color: FidjuColors.yellowLight,
                border: Border.all(color: FidjuColors.yellow, width: 2),
                borderRadius: BorderRadius.circular(FidjuRadii.small),
              ),
              child: Padding(
                padding: const EdgeInsets.all(FidjuSpacing.md),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(
                      checkTitle,
                      style: theme.bodyLarge!.copyWith(
                        color: FidjuColors.black,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                    for (final String check in checks) ...<Widget>[
                      const SizedBox(height: FidjuSpacing.xs),
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: <Widget>[
                          const ExcludeSemantics(
                            child: Icon(Icons.check, size: 22, color: FidjuColors.green),
                          ),
                          const SizedBox(width: FidjuSpacing.sm),
                          Expanded(
                            child: Text(
                              check,
                              style: theme.bodyLarge!.copyWith(
                                color: FidjuColors.black,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ],
                ),
              ),
            ),
            if (offlineHint != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              // Pastille sombre comme le bandeau « Hors réseau » (maquette 04) : texte blanc,
              // pictogramme jaune.
              DecoratedBox(
                decoration: BoxDecoration(
                  color: FidjuColors.black,
                  borderRadius: BorderRadius.circular(FidjuRadii.small),
                ),
                child: Padding(
                  padding: const EdgeInsets.all(FidjuSpacing.md),
                  child: Row(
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
                            style: theme.bodyMedium!.copyWith(color: FidjuColors.white),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
