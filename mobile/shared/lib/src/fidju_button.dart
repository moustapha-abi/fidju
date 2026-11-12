import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

enum FidjuButtonVariant { primary, secondary, dark, danger, link }

/// Bouton dont la hauteur minimale augmente avec les libellés et leur échelle.
class FidjuButton extends StatelessWidget {
  const FidjuButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.variant = FidjuButtonVariant.primary,
    this.icon,
    this.disabledReason,
  }) : assert(label != ''),
       assert(onPressed != null || (disabledReason != null && disabledReason != ''));

  final String label;
  final VoidCallback? onPressed;
  final FidjuButtonVariant variant;
  final IconData? icon;
  final String? disabledReason;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final (Color background, Color foreground) = disabled
        ? (FidjuColors.gray200, FidjuColors.gray600)
        : switch (variant) {
            FidjuButtonVariant.primary => (FidjuColors.yellow, FidjuColors.black),
            FidjuButtonVariant.secondary || FidjuButtonVariant.link =>
              (FidjuColors.white, FidjuColors.black),
            FidjuButtonVariant.dark => (FidjuColors.black, FidjuColors.white),
            FidjuButtonVariant.danger => (FidjuColors.red, FidjuColors.white),
          };
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(
      color: foreground,
      fontWeight: variant == FidjuButtonVariant.link ? FontWeight.w600 : FontWeight.w700,
      decoration: variant == FidjuButtonVariant.link ? TextDecoration.underline : null,
    );
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TextButton(
          onPressed: onPressed,
          style: ButtonStyle(
            minimumSize: WidgetStatePropertyAll(Size(
              FidjuMetrics.touchTarget(context), FidjuMetrics.buttonHeight(context),
            )),
            padding: const WidgetStatePropertyAll(EdgeInsets.symmetric(
              horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md,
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
          Text(disabledReason!, style: FidjuTypography.of(context).bodySmall),
        ],
      ],
    );
  }
}
