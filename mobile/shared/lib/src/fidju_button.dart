import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

enum FidjuButtonVariant { primary, secondary, dark, danger, link }

/// Bouton dont la hauteur minimale augmente avec les libellés et leur échelle.
///
/// La variante [FidjuButtonVariant.link] est un texte souligné sans fond, sur
/// une zone tactile de 48 dp (64 dp en tablette) : à poser sur un fond clair.
/// Si le bouton est désactivé, [disabledReason] est affichée sous le bouton et
/// fusionnée à sa sémantique : les lecteurs d'écran lisent le libellé puis la raison.
class FidjuButton extends StatelessWidget {
  const FidjuButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.variant = FidjuButtonVariant.primary,
    this.icon,
    this.disabledReason,
    this.busy = false,
  }) : assert(label != ''),
       assert(onPressed != null || (disabledReason != null && disabledReason != ''));

  final String label;
  final VoidCallback? onPressed;
  final FidjuButtonVariant variant;
  final IconData? icon;
  final String? disabledReason;

  /// Action en cours : le bouton est désactivé et un anneau jaune (charte, section 8)
  /// précède la raison, qui dit ce qui se passe. Ignoré si [onPressed] n'est pas nul.
  final bool busy;

  static const Color _transparent = Color(0x00000000);

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final bool link = variant == FidjuButtonVariant.link;
    final (Color background, Color foreground) = disabled
        ? (link ? _transparent : FidjuColors.gray200, FidjuColors.gray600)
        : switch (variant) {
            FidjuButtonVariant.primary => (FidjuColors.yellow, FidjuColors.black),
            FidjuButtonVariant.secondary => (FidjuColors.white, FidjuColors.black),
            FidjuButtonVariant.link => (_transparent, FidjuColors.black),
            FidjuButtonVariant.dark => (FidjuColors.black, FidjuColors.white),
            FidjuButtonVariant.danger => (FidjuColors.red, FidjuColors.white),
          };
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(
      color: foreground,
      fontWeight: link ? FontWeight.w600 : FontWeight.w700,
      decoration: link ? TextDecoration.underline : null,
    );
    final double minHeight =
        link ? FidjuMetrics.touchTarget(context) : FidjuMetrics.buttonHeight(context);
    final Widget content = Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TextButton(
          onPressed: onPressed,
          style: ButtonStyle(
            minimumSize: WidgetStatePropertyAll(Size(
              FidjuMetrics.touchTarget(context), minHeight,
            )),
            padding: WidgetStatePropertyAll(EdgeInsets.symmetric(
              horizontal: link ? FidjuSpacing.md : FidjuSpacing.xl,
              vertical: link ? FidjuSpacing.sm : FidjuSpacing.md,
            )),
            backgroundColor: WidgetStatePropertyAll(background),
            foregroundColor: WidgetStatePropertyAll(foreground),
            textStyle: WidgetStatePropertyAll(textStyle),
            visualDensity: VisualDensity.standard,
            side: WidgetStatePropertyAll(
              variant == FidjuButtonVariant.secondary && !disabled
                  ? const BorderSide(color: FidjuColors.black, width: 2)
                  : BorderSide.none,
            ),
            shape: WidgetStatePropertyAll(RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(FidjuRadii.button),
            )),
          ),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              if (icon != null) ...[
                ExcludeSemantics(child: Icon(icon, size: 24)),
                const SizedBox(width: FidjuSpacing.sm),
              ],
              Flexible(child: Text(label, textAlign: TextAlign.center, style: textStyle)),
            ],
          ),
        ),
        if (disabled) ...[
          const SizedBox(height: FidjuSpacing.sm),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              if (busy) ...[
                // Disque noir : garde l'anneau jaune identifiable (contraste > 3).
                ExcludeSemantics(child: Container(
                  padding: const EdgeInsets.all(FidjuSpacing.xs),
                  decoration: const BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
                  child: const SizedBox.square(dimension: 20, child: CircularProgressIndicator(
                    color: FidjuColors.yellow, backgroundColor: FidjuColors.black, strokeWidth: 3,
                  )),
                )),
                const SizedBox(width: FidjuSpacing.sm),
              ],
              Flexible(child: Text(
                disabledReason!, textAlign: TextAlign.center,
                style: FidjuTypography.of(context).bodySmall,
              )),
            ],
          ),
        ],
      ],
    );
    // Désactivé : bouton et raison forment un seul élément pour les lecteurs
    // d'écran, qui lisent le libellé puis la raison.
    return disabled ? MergeSemantics(child: content) : content;
  }
}
