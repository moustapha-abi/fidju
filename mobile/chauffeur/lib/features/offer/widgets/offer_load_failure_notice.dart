import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

import 'offer_button.dart';

/// Fond des cartes sur le panneau noir (même valeur que le message de fin de proposition).
const Color _card = Color(0xFF262626);

/// Échec de lecture de la proposition en attente, écrit sur l'écran Disponible : un
/// message court et « Actualiser », bouton secondaire (64 dp, contour blanc) qui relit le
/// cœur. Pendant un délai demandé par le cœur (`Retry-After`), [onRefresh] est `null` : le
/// bouton est inactif et [waitText] en écrit la raison. Le message est une région vive.
class OfferLoadFailureNotice extends StatelessWidget {
  const OfferLoadFailureNotice({
    super.key,
    required this.text,
    required this.refreshLabel,
    required this.onRefresh,
    this.offline = false,
    this.waitText,
  });

  final String text;
  final String refreshLabel;

  /// `null` : « Actualiser » est inactif.
  final VoidCallback? onRefresh;

  /// Pas de réseau : pictogramme dédié (l'information ne repose pas sur lui seul, le
  /// texte la dit).
  final bool offline;

  /// Raison écrite quand « Actualiser » est inactif.
  final String? waitText;

  @override
  Widget build(BuildContext context) {
    final TextTheme theme = FidjuTypography.of(context);
    return Container(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      decoration: BoxDecoration(
        color: _card,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          // Message et raison d'attente dans la même région vive, la raison alignée sur
          // la colonne de texte après le pictogramme.
          Semantics(
            liveRegion: true,
            container: true,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                ExcludeSemantics(
                  child: Icon(
                    offline ? Icons.wifi_off_outlined : Icons.error_outline,
                    size: 28,
                    color: FidjuColors.yellow,
                  ),
                ),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.white)),
                      if (waitText != null) ...<Widget>[
                        const SizedBox(height: FidjuSpacing.sm),
                        Text(
                          waitText!,
                          style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
                        ),
                      ],
                    ],
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: FidjuSpacing.md),
          OfferButton(label: refreshLabel, onPressed: onRefresh),
        ],
      ),
    );
  }
}
